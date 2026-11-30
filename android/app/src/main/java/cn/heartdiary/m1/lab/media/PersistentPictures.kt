package cn.heartdiary.m1.lab.media

import android.os.CancellationSignal
import android.os.SystemClock
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageData
import cn.heartdiary.m1.lab.data.DisposableReadCache
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.cacheDigest
import cn.heartdiary.m1.lab.data.missingPrivateRead
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException

/** Authorized presentation bytes only. Uses the same protected files as the existing viewer. */
internal class PersistentPictures(private val data:PageData,private val cache:DisposableReadCache,private val http:MediaHttp){
 private val lanes=List(24){Mutex()}
 // Contains resource keys and validators only; verified data remains on encrypted disk.
 private val validated=object:LinkedHashMap<String,Pair<String,Long>>(128,.75f,true){
  override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Pair<String,Long>>?)=size>128
 }

 suspend fun load(page:PageStamp,stamp:RequestStamp,asset:String,variant:String,store:OriginalStore,
   active:()->Boolean,cancel:CancellationSignal,sticker:Boolean=false,showCached:suspend (LocalOriginal)->Unit={},
   onHeaders:(String,String,Long)->Unit={_,_,_->},progress:(Long,Long)->Unit={_,_->}):LocalOriginal {
  require(variant in setOf("thumb","preview","original"))
  val prefix=if(variant=="thumb")"thumb1047|" else "image1047|"
  val key=prefix+cacheDigest("${BuildConfig.API_BASE}|${stamp.datasetEpoch}|${stamp.deviceId}|${stamp.accountKey}|$asset|$variant")
  return lanes[(key.hashCode() and Int.MAX_VALUE)%lanes.size].withLock {
   fun valid(){check(active()){"STALE_MEDIA_SCOPE"};cancel.throwIfCanceled()}
   valid();val session=data.pageSession(page.scope)
   fun decode(raw:String?)=raw?.let{runCatching{store.decode(JSONObject(it))}.getOrNull()}?.takeIf{
    it.bucket=="cache"&&it.accountKey==stamp.accountKey&&it.datasetEpoch==stamp.datasetEpoch&&it.assetId==asset
   }
   val previous=decode(cache.readDisposableCache(page.scope,key))
   // 1046's ordinary diary reader already wrote protected files; reuse on demand.
   val legacy=if(previous==null&&variant!="thumb"&&BuildConfig.API_BASE.startsWith("https://"))
    decode(runCatchingNonCancellation{data.readPageCache(page.scope,"entrymedia|${stamp.datasetEpoch}|$asset|$variant")})else null
   val cached=(previous?:legacy)?.takeIf{
    runCatchingNonCancellation{withContext(Dispatchers.IO){store.openVerified(session.account,it,stamp).use{}};true}==true
   }
   valid()
   if(cached!=null&&legacy==null){
    showCached(cached)
    val recent=synchronized(validated){validated[key]}
    if(recent?.first==cached.sha256&&SystemClock.elapsedRealtime()-recent.second<30_000)return@withLock cached
   }
   fun clean(raw:String?){val obj=raw?.let{runCatching{store.decode(JSONObject(it))}.getOrNull()}
    if(obj!=null&&obj.bucket=="cache"&&obj.accountKey==stamp.accountKey)runCatching{store.discardCache(obj)}}
   suspend fun keep(local:LocalOriginal){
    val retired=cache.writeDisposableCache(page.scope,key,store.encode(local).toString(),if(variant=="thumb")96 else 12,active)
    retired.filter{raw->runCatching{JSONObject(raw).optString("localId")!=local.localId}.getOrDefault(false)}.forEach(::clean)
   }
   var unpublished:LocalOriginal?=null
   try{
    val fetched=http.conditional(asset,variant,session.token,cancel,sticker,cached?.sha256){mime,hash,bytes,input->
     if(variant=="thumb")check(bytes<=1_048_576){"THUMBNAIL_LIMIT"}
     onHeaders(mime,hash,bytes)
     store.copyReadCache(input,mime,session.account,stamp,hash,sticker){progress(it,bytes)}.copy(assetId=asset)
      .also{unpublished=it;check(it.bytes==bytes){"BINARY_LENGTH_MISMATCH"}}
    }
    valid()
    val result=fetched?:checkNotNull(cached){"MISSING_VALIDATED_MEDIA"}
    withContext(NonCancellable){
     if(fetched!=null||legacy!=null)keep(result)
     unpublished=null
    }
    synchronized(validated){validated[key]=result.sha256 to SystemClock.elapsedRealtime()}
    valid();result
   }catch(e:CancellationException){throw e}
   catch(e:MediaHttpException){
    valid()
    if(e.status in missingPrivateRead){
     synchronized(validated){validated.remove(key)}
     clean(cache.removeDisposableCache(page.scope,key,active))
     if(legacy!=null)runCatching{store.discardCache(legacy)}
     if(e.status==401)data.applyUnauthorized(CapturedResponse(page.scope,401,JSONObject()),current=active)
    }
    if(e.status>=500&&cached!=null&&legacy==null)cached else throw e
   }catch(e:IOException){valid();cached?.takeIf{legacy==null}?:throw e}
   finally{unpublished?.let{runCatching{store.discardCache(it)}}}
  }
 }

 private suspend fun <T> runCatchingNonCancellation(block:suspend ()->T):T?=
  try{block()}catch(e:CancellationException){throw e}catch(_:Exception){null}
}
