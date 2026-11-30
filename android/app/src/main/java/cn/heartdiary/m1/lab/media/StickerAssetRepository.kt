package cn.heartdiary.m1.lab.media

import android.os.CancellationSignal
import android.graphics.BitmapFactory
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.data.cacheDigest
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class StickerDescriptorChanged:IOException("STICKER_DESCRIPTOR_CHANGED")

/** Shares verified files, never Bitmaps. Each consumer holds an implicit file lease. */
internal class StickerAssetRepository(private val media:MediaFiles){
 private val disk=StickerCacheLayout(File(media.context.noBackupFilesDir,"media/$STICKER_CACHE_BUCKET"))
 private val jobs=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private val gate=Mutex()
 private data class Owner(val account:String,val fingerprint:String)
 private class Session(val stamp:RequestStamp,val owner:Owner,val flights:StickerFlights<File>){var closed=false}
 private val sessions=mutableListOf<Session>()
 private val retired=mutableSetOf<Owner>()
 private val reserved=mutableMapOf<File,Long>()
 fun cleanupAfterStart(){jobs.launch{gate.withLock{
  if(sessions.isEmpty())try{disk.startup()}catch(_:Exception){/* This is a disposable cache; leave other stores open. */}
 }}}
 private fun owner(stamp:RequestStamp)=Owner(stamp.accountKey,cacheDigest("${BuildConfig.API_BASE}|${stamp.accountKey}|${stamp.datasetEpoch}|${stamp.deviceId}"))
 private fun pins()=sessions.flatMap{it.flights.keys()}.toSet()+reserved.keys
 private fun cleanRetired(){
  val protected=pins()
  sessions.removeAll{it.closed&&it.flights.keys().isEmpty()}
  retired.removeAll{old->
   disk.removeOwner(old.account,old.fingerprint,protected)
   protected.none{it.parentFile?.name==old.account&&it.name.substringBefore('-')==old.fingerprint}
  }
 }
 private fun close(s:Session){
  s.closed=true;s.flights.cancel()
  jobs.launch{
   s.flights.idle().forEach{it.await()}
   gate.withLock{try{cleanRetired()}catch(_:IOException){/* Retry reconciliation on the next access. */}}
  }
 }
 fun detach(stamp:RequestStamp,forget:Boolean){
  jobs.launch{gate.withLock{
   val old=owner(stamp)
   sessions.filter{!it.closed&&it.owner==old&&it.stamp.scopeNonce==stamp.scopeNonce}.forEach(::close)
   if(forget&&sessions.none{it.owner==old&&!it.closed})retired.add(old)
   try{cleanRetired()}catch(_:IOException){/* An uncollected file remains inside the bounded cache. */}
  }}
 }
 private fun objectDir(stamp:RequestStamp,variant:String,sha:String):File {
  val owner=owner(stamp)
  return disk.objectDir(owner.account,owner.fingerprint,cacheDigest("${checkNotNull(stamp.entityId)}|$variant|$sha"))
 }
 suspend fun discard(stamp:RequestStamp,variant:String,sha:String)=withContext(NonCancellable+Dispatchers.IO){
  val dir=objectDir(stamp,variant,sha)
  gate.withLock{sessions.mapNotNull{it.flights.idle(dir)}}.forEach{it.await()}
  gate.withLock{if(dir !in pins())disk.remove(dir)}
 }
 private fun session(stamp:RequestStamp):Session{
  val owner=owner(stamp)
  sessions.firstOrNull{!it.closed&&it.owner==owner&&it.stamp.scopeNonce==stamp.scopeNonce&&it.stamp.sessionGeneration==stamp.sessionGeneration}?.let{return it}
  sessions.filter{!it.closed&&it.owner.account==owner.account}.forEach{
   close(it);if(it.owner!=owner)retired.add(it.owner)
  }
  retired.remove(owner)
  cleanRetired()
  disk.reconcile(owner.account,owner.fingerprint,pins(),reserved)
  return Session(stamp,owner,StickerFlights(jobs)).also(sessions::add)
 }

 suspend fun <T> draw(
  stamp:RequestStamp, credentials:MediaSession, variant:String,sha:String,bytes:Long,width:Int,height:Int,
  scopeValid:()->Boolean, callerValid:()->Boolean, consume:(File)->T,
 ):T=withContext(Dispatchers.IO){
  check(variant in setOf("thumb","preview")&&bytes in 1..1_048_576&&width>0&&height>0&&width.toLong()*height<=400_000)
  val asset=checkNotNull(stamp.entityId)
  val session=gate.withLock{currentCoroutineContext().ensureActive();check(scopeValid());session(stamp)}
  val dir=objectDir(stamp,variant,sha)
  // Auth renewal may replace the flight registry without changing the disk owner.
  // A retiring writer/reader must release the exact path before its new registry uses it.
  gate.withLock{sessions.filter{it!==session&&it.closed}.mapNotNull{it.flights.idle(dir)}}.forEach{it.await()}
  val store=media.originals{scopeValid()}
  fun read(verifyCipher:Boolean)=store.readSticker(dir,credentials.account,stamp,sha,bytes,verifyCipher)
  fun checkDimensions(file:File){
   val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
   BitmapFactory.decodeFile(file.path,bounds)
   if(bounds.outWidth!=width||bounds.outHeight!=height)throw StickerDescriptorChanged()
  }
  suspend fun prepare()=coroutineScope {
   val signal=CancellationSignal()
   val watch=launch(start=CoroutineStart.UNDISPATCHED){try{awaitCancellation()}finally{signal.cancel()}}
   var writing=false;var committed=false
   try{
    gate.withLock{
     check(scopeValid());currentCoroutineContext().ensureActive()
     val cached=disk.complete(dir)&&runCatching{read(true)}.isSuccess
     if(cached){dir.setLastModified(System.currentTimeMillis());return@coroutineScope}
     disk.remove(dir)
     val budget=bytes+29+4096
     disk.makeRoom(dir,budget,reserved,pins())
     reserved[dir]=budget;writing=true
    }
    val local=media.http.get(asset,variant,credentials.token,signal,sticker=true){mime,tag,size,input->
     if(sha!=tag||bytes!=size)throw StickerDescriptorChanged()
     store.copyStickerCache(input,mime,credentials.account,stamp,sha,bytes,dir.name)
    }
    store.openVerified(credentials.account,local,stamp).use{checkDimensions(it.file)}
    gate.withLock{
     check(scopeValid());currentCoroutineContext().ensureActive()
     store.commitSticker(local,credentials.account,stamp);committed=true
    }
   }finally{
    watch.cancel()
    withContext(NonCancellable){gate.withLock{
     if(writing){reserved.remove(dir);if(!committed||!scopeValid())disk.remove(dir)}
    }}
   }
  }
  try{
   session.flights.use(dir,{prepare()}){
    check(scopeValid()&&callerValid());currentCoroutineContext().ensureActive()
    val local=read(false)
    store.openVerified(credentials.account,local,stamp).use{verified->
     check(scopeValid()&&callerValid());checkDimensions(verified.file);consume(verified.file)
    }
   }
  }finally{withContext(NonCancellable){gate.withLock{if(retired.isNotEmpty())cleanRetired()}}}
 }
}
