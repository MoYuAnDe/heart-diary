package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

internal enum class ReferenceCatalogReason { OPEN, EXPIRED, MANUAL, ADMIN_CHANGED, MISSING_ID, MEDIA_MISMATCH }

internal data class StickerVariantDescriptor(val sha256:String,val bytes:Long,val width:Int,val height:Int,val generatorVersion:String)
internal data class StickerDescriptor(val assetId:String,val thumb:StickerVariantDescriptor?,val preview:StickerVariantDescriptor?,val generation:Long)

internal class ReferenceCatalogSnapshot(
 val body:JSONObject,val manifest:Boolean,val generation:Long,
 val moods:Map<String,JSONObject>,val stickers:Map<String,JSONObject>,val assets:Map<String,StickerDescriptor>,
) {
 fun sticker(id:String)=stickers[id]?.let { row ->
  val asset=(row.opt("asset_id") as? String).orEmpty().ifBlank{(row.opt("assetId") as? String).orEmpty()}
  assets[asset]
 }
}

internal data class ReferenceCatalogState(
 val snapshot:ReferenceCatalogSnapshot?=null,val refreshing:Boolean=false,val status:Int?=null,
 val rejectedMedia:Set<Pair<String,String>> = emptySet(),
) {
 val denied get()=status in missingPrivateRead
 fun descriptorForAsset(assetId:String):StickerDescriptor? {
  val asset=snapshot?.assets?.get(assetId)?:return null
  val thumb=asset.thumb?.takeUnless{(assetId to it.sha256) in rejectedMedia}
  val preview=asset.preview?.takeUnless{(assetId to it.sha256) in rejectedMedia}
  return if(thumb==null&&preview==null)null else asset.copy(thumb=thumb,preview=preview)
 }
}

/** One account session owns a refresh, independently of the lifetime of any page that observes it. */
internal class ReferenceCatalogRepository(
 private val origin:String,private val jobs:CoroutineScope,private val current:(RequestStamp)->Boolean,
 private val read:suspend (RequestStamp,String)->String?,
 private val save:suspend (RequestStamp,String,String?)->Unit,
 private val get:suspend (RequestStamp,String,String?)->ApiReply,
 private val unauthorized:suspend (RequestStamp,ApiReply)->Unit,
 private val wall:()->Long,private val elapsed:()->Long,
) {
 private data class Session(val account:String,val device:String,val epoch:String,val nonce:String,val generation:Long)
 private data class Saved(val snapshot:ReferenceCatalogSnapshot,val text:String,val tag:String?,val validatedAt:Long,val legacyAt:Long?)
 private class Active(val stamp:RequestStamp,val key:String) {
  val state=MutableStateFlow(ReferenceCatalogState())
  var initialized=false
  var saved:Saved?=null
  var legacyAt:Long?=null
  var lastFailure:Long?=null
  var lastMissing:Long?=null
  var lastMismatch:Long?=null
  val missing=LinkedHashMap<String,Long>()
  val mismatches=LinkedHashMap<String,Long>()
  var work:Job?=null
  var networkAllowed=false
  var networkStarted=false
  var startedReason:ReferenceCatalogReason?=null
  var pendingForce:ReferenceCatalogReason?=null
 }
 private val lock=Any()
 private var active:Active?=null
 private var generation=0L
 private val empty=MutableStateFlow(ReferenceCatalogState())
 private val completed=Job().apply{complete()}

 private fun RequestStamp.session()=Session(accountKey,deviceId,datasetEpoch,scopeNonce,sessionGeneration)
 private fun RequestStamp.accountScope()=copy(entityId=null,draftRevision=null,submitRevision=null,mediaGeneration=null)
 private fun owns(a:Active)=active===a&&current(a.stamp)
 private fun guard(a:Active)=synchronized(lock){if(!owns(a))throw CancellationException("STALE_CATALOG_SCOPE")}
 private fun bind(stamp:RequestStamp):Active? {
  val scoped=stamp.accountScope()
  if(!current(scoped))return null
  active?.takeIf{it.stamp.session()==scoped.session()}?.let{return it}
  clear()
  return Active(scoped,ReferenceCachePolicy.catalogKey(origin,scoped)).also{active=it}
 }

 fun clear(){synchronized(lock){
  val old=active
  active=null
  old?.state?.value=ReferenceCatalogState()
  old?.work?.cancel()
 }}

 fun observe(scope:RequestStamp):StateFlow<ReferenceCatalogState> = synchronized(lock){bind(scope)?.state?:empty}
 private fun live(scope:RequestStamp)=active?.takeIf{it.stamp.session()==scope.session()&&owns(it)}?.state?.value
 fun resolveSticker(scope:RequestStamp,id:String):StickerDescriptor?=synchronized(lock){
  val state=live(scope)?:return@synchronized null
  state.snapshot?.sticker(id)?.assetId?.let(state::descriptorForAsset)
 }
 fun option(scope:RequestStamp,kind:String,id:String):JSONObject?=synchronized(lock){
  val snapshot=live(scope)?.snapshot?:return@synchronized null
  (if(kind=="sticker")snapshot.stickers else snapshot.moods)[id]
 }
 fun descriptorForAsset(scope:RequestStamp,assetId:String):StickerDescriptor?=synchronized(lock){live(scope)?.descriptorForAsset(assetId)}
 fun manifestAvailable(scope:RequestStamp):Boolean=synchronized(lock){live(scope)?.snapshot?.manifest==true}
 fun mediaDenied(scope:RequestStamp):Boolean=synchronized(lock){live(scope)?.denied==true}
 fun rejectMedia(scope:RequestStamp,assetId:String,sha256:String){synchronized(lock){
  val a=active?.takeIf{it.stamp.session()==scope.session()&&owns(it)}?:return
  val old=a.state.value
  val ref=old.snapshot?.assets?.get(assetId)?:return
  if(ref.thumb?.sha256==sha256||ref.preview?.sha256==sha256)a.state.value=old.copy(rejectedMedia=old.rejectedMedia+(assetId to sha256))
 }}
 suspend fun retryMedia(scope:RequestStamp,assetId:String){
  ensure(scope,ReferenceCatalogReason.MANUAL).join()
  synchronized(lock){
   val a=active?.takeIf{it.stamp.session()==scope.session()&&owns(it)}?:return
   val verified=a.state.value.takeIf{it.status==200&&!it.refreshing&&it.snapshot?.manifest==true}?:return
   a.state.value=verified.copy(rejectedMedia=verified.rejectedMedia.filterNot{it.first==assetId}.toSet())
  }
 }

 fun ensure(scope:RequestStamp,reason:ReferenceCatalogReason,id:String?=null,allowNetwork:Boolean=true):Job=synchronized(lock){
  val a=bind(scope)?:return completed
  a.work?.takeUnless{it.isCompleted}?.let { existing ->
   a.networkAllowed=a.networkAllowed||allowNetwork
   if(reason==ReferenceCatalogReason.ADMIN_CHANGED&&a.pendingForce!=ReferenceCatalogReason.MANUAL)a.pendingForce=reason
   if(reason==ReferenceCatalogReason.MANUAL&&(!a.networkStarted||
     a.startedReason!=reason&&ReferenceCachePolicy.fresh(wall(),a.legacyAt)))a.pendingForce=reason
   return existing
  }
  a.networkAllowed=allowNetwork
  a.networkStarted=false
  a.startedReason=null
  a.pendingForce=null
  jobs.launch(start=CoroutineStart.LAZY){run(a,reason,id)}.also{a.work=it;it.start()}
 }

 private suspend fun run(a:Active,reason:ReferenceCatalogReason,id:String?) {
  val ownJob=currentCoroutineContext().job
  var next=reason
  try {
   if(!a.initialized){
    val restored=try{read(a.stamp,a.key)?.let(::decode)}catch(e:CancellationException){throw e}catch(_:Exception){null}
    synchronized(lock){
     guard(a);a.initialized=true;a.saved=restored;a.legacyAt=restored?.legacyAt
     if(restored!=null)a.state.value=ReferenceCatalogState(snapshot=restored.snapshot,status=200)
    }
   }
   while(true){
    synchronized(lock){
     guard(a)
     a.pendingForce?.let {next=it;a.pendingForce=null}
     if(!a.networkAllowed||!shouldCheck(a,next,id)){
      if(!a.networkAllowed&&a.state.value.snapshot==null&&a.state.value.status==null)a.state.value=ReferenceCatalogState(status=503)
      a.work=null;return
     }
     a.networkStarted=true
     a.startedReason=next
     a.state.value=a.state.value.copy(refreshing=true)
    }
    try{refresh(a,next)}catch(e:CancellationException){throw e}catch(_:Exception){finishFailure(a,503)}
    synchronized(lock){
     guard(a)
     if(a.pendingForce==null){a.work=null;return}
    }
   }
  }finally{
   synchronized(lock){
    if(owns(a)&&a.work===ownJob){
     a.work=null
     if(a.state.value.refreshing)a.state.value=a.state.value.copy(refreshing=false)
    }
   }
  }
 }

 private fun shouldCheck(a:Active,reason:ReferenceCatalogReason,id:String?):Boolean {
  val now=elapsed()
  if(reason in setOf(ReferenceCatalogReason.MANUAL,ReferenceCatalogReason.ADMIN_CHANGED))return true
  if(ReferenceCachePolicy.backingOff(now,a.lastFailure))return false
  if(reason==ReferenceCatalogReason.MISSING_ID||reason==ReferenceCatalogReason.MEDIA_MISMATCH){
   require(!id.isNullOrBlank())
   val missing=reason==ReferenceCatalogReason.MISSING_ID
   if(missing){
    val known=if(id.startsWith("mood:"))a.saved?.snapshot?.moods else a.saved?.snapshot?.stickers
    if(known?.containsKey(id.substringAfter(':'))==true)return false
   }
   val attempts=if(missing)a.missing else a.mismatches
   if(ReferenceCachePolicy.backingOff(now,attempts[id])||ReferenceCachePolicy.backingOff(now,if(missing)a.lastMissing else a.lastMismatch))return false
   attempts[id]=now
   if(attempts.size>512)attempts.remove(attempts.keys.first())
   if(missing)a.lastMissing=now else a.lastMismatch=now
   return true
  }
  return !ReferenceCachePolicy.fresh(wall(),a.saved?.validatedAt)
 }

 private suspend fun refresh(a:Active,reason:ReferenceCatalogReason) {
  val old=a.saved
  val tryManifest=reason==ReferenceCatalogReason.MANUAL||!ReferenceCachePolicy.fresh(wall(),a.legacyAt)
  suspend fun request(path:String):ApiReply {
   val prior=old?.takeIf{it.snapshot.manifest==(path==CATALOG_MANIFEST)}
   suspend fun load(validator:String?):ApiReply {
    guard(a)
    return get(a.stamp,path,validator).also { currentCoroutineContext().ensureActive();guard(a) }
   }
   var reply=load(prior?.tag)
   if(reply.status==304&&(prior?.tag==null||reply.etag!=prior.tag))reply=load(null).let {
    if(it.status==304)ApiReply(502,JSONObject()) else it
   }
   return reply
  }
  var manifest=tryManifest
  var reply=request(if(manifest)CATALOG_MANIFEST else CATALOG_PLAIN)
  if(manifest&&unsupported(reply)){
   manifest=false
   a.legacyAt=wall()
   reply=request(CATALOG_PLAIN)
  }
  if(reply.status in missingPrivateRead){
   // Stop reuse before clearing the persistent row or applying an auth transition.
   synchronized(lock){guard(a);a.saved=null;a.lastFailure=elapsed();a.state.value=a.state.value.copy(snapshot=null,refreshing=false,status=reply.status)}
   try{save(a.stamp,a.key,null)}finally{if(reply.status==401)unauthorized(a.stamp,reply)}
   return
  }
  val now=wall()
  val accepted=when(reply.status){
   304->checkNotNull(old).copy(validatedAt=now,legacyAt=if(manifest)null else a.legacyAt)
   200->{
    val text=reply.rawBody?:reply.body.toString()
    require(text.toByteArray(Charsets.UTF_8).size<=CATALOG_PAYLOAD_LIMIT)
    val tag=reply.etag?.takeIf(ReferenceCachePolicy.digest::matches)
    val snapshot=old?.takeIf{it.snapshot.manifest==manifest&&it.text==text}?.snapshot?:index(reply.body,manifest)
    Saved(snapshot,text,tag,now,if(manifest)null else a.legacyAt)
   }
   else->{finishFailure(a,reply.status);return}
  }
  guard(a)
  try{save(a.stamp,a.key,encode(accepted))}catch(e:CancellationException){throw e}catch(_:Exception){/* Still usable in memory. */}
  synchronized(lock){
   guard(a);a.saved=accepted;a.legacyAt=accepted.legacyAt;a.lastFailure=null
   a.state.value=a.state.value.copy(snapshot=accepted.snapshot,refreshing=false,status=200)
  }
 }

 private fun finishFailure(a:Active,status:Int){synchronized(lock){
  guard(a)
  a.lastFailure=elapsed()
  if(!a.state.value.denied){a.state.value=a.state.value.copy(refreshing=false,status=status)}
  else a.state.value=a.state.value.copy(refreshing=false)
 }}

 private fun unsupported(reply:ApiReply)=reply.status==200&&!hasManifest(reply.body)||
  reply.status in setOf(400,404,405,414,415,422,501)||
  reply.status==413&&reply.body.optString("code")=="CATALOG_MANIFEST_LIMIT"

 private fun integer(j:JSONObject,key:String):Long?=(j.opt(key) as? Number)?.let { n ->
  n.toLong().takeIf{it.toDouble()==n.toDouble()}
 }
 private fun hasManifest(body:JSONObject)=integer(body,"catalogFormat")==1L&&
  (integer(body,"catalogRevision")?:-1)>=0&&body.optJSONObject("stickerMedia")!=null

 private fun variant(j:JSONObject?):StickerVariantDescriptor? {
  if(j==null)return null
  val sha=(j.opt("sha256") as? String)?.takeIf(ReferenceCachePolicy.digest::matches)?:return null
  val bytes=integer(j,"bytes")?.takeIf{it>0}?:return null
  val width=integer(j,"width")?.takeIf{it in 1..Int.MAX_VALUE}?:return null
  val height=integer(j,"height")?.takeIf{it in 1..Int.MAX_VALUE}?:return null
  val version=(j.opt("generatorVersion") as? String)?.takeIf{it.length in 1..200}?:return null
  return StickerVariantDescriptor(sha,bytes,width.toInt(),height.toInt(),version)
 }

 private fun index(body:JSONObject,manifest:Boolean):ReferenceCatalogSnapshot {
  fun rows(key:String):Map<String,JSONObject> {
   val array=body.getJSONArray(key)
   return buildMap {
    for(i in 0 until array.length()){
     val row=array.getJSONObject(i);val id=row.getString("id")
     require(id.isNotBlank()&&put(id,row)==null)
    }
   }
  }
  val revision=synchronized(lock){++generation}
  val assets=buildMap {
   if(manifest){
    val media=body.getJSONObject("stickerMedia")
    for(assetId in media.keys()){
     val entry=media.optJSONObject(assetId)?:continue
     val thumb=variant(entry.optJSONObject("thumb"));val preview=variant(entry.optJSONObject("preview"))
     if(thumb!=null||preview!=null)put(assetId,StickerDescriptor(assetId,thumb,preview,revision))
    }
   }
  }
  return ReferenceCatalogSnapshot(body,manifest,revision,rows("moods"),rows("stickers"),assets)
 }

 // Keep the original response text to avoid re-escaping it beyond the HTTP limit.
 private fun encode(s:Saved)="${if(s.snapshot.manifest)1 else 0}\n${s.validatedAt}\n${s.legacyAt?:""}\n${s.tag.orEmpty()}\n${s.text}"
 private fun decode(raw:String):Saved {
  val (format,time,legacy,tag,text)=raw.split('\n',limit=5)
  val body=JSONObject(text)
  require(format=="0"||format=="1"&&hasManifest(body))
  return Saved(index(body,format=="1"),text,tag.takeIf(ReferenceCachePolicy.digest::matches),
   time.toLong(),legacy.toLongOrNull())
 }
}
