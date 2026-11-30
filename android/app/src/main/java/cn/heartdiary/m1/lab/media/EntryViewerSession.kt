package cn.heartdiary.m1.lab.media

import android.graphics.*
import android.os.CancellationSignal
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*
import java.util.UUID

/** Shared by ordinary remote reads, editing imports and viewer decoding. */
internal object OriginalLane {
 private val mutex=Mutex();@Volatile var active=0;private set;@Volatile var maximum=0;private set
 suspend fun <T> use(action:suspend ()->T):T=mutex.withLock{active++;maximum=maxOf(maximum,active);try{action()}finally{active--}}
}
data class ViewerPhoto(val attachmentId:String,val assetId:String,val local:LocalOriginal?=null)
data class ViewerState(val index:Int,val count:Int,val phase:String="PREVIEW",val bytes:Long=0,val attachmentId:String="",val originalHash:String?=null,val hasPreview:Boolean=false)

/** A route is a snapshot of ONE entry's revision and complete ordered identities. */
class EntryViewerSession internal constructor(private val requests:PageRequests,private val mediaFiles:MediaFiles,private val currentDraft:()->RequestStamp?,private val pageAccess:PageAccess,private val pictures:PersistentPictures,private val validateRemote:suspend (PageStamp,String)->Boolean,val page:PageStamp,val entryId:String,val revision:Long,photos:List<ViewerPhoto>,startId:String,val remoteBinding:String?,private var initialThumbnail:Bitmap?=null){
 val photos=photos.toList();val state:MutableStateFlow<ViewerState>
 @Volatile private var selection=UUID.randomUUID().toString();@Volatile private var closed=false;@Volatile private var authoritative=true
 private var cancellation=CancellationSignal();private var job:Job?=null
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 private var original:LocalOriginal?=null;private var preview:LocalOriginal?=null
 private var showingThumbnail=false
 var view:OriginalViewer?=null;private set
 private val store=mediaFiles.originals{isCurrent(it)}
 init{require(photos.isNotEmpty()&&photos.size<=9&&photos.map{it.attachmentId}.distinct().size==photos.size&&photos.map{it.assetId}.distinct().size==photos.size);val i=photos.indexOfFirst{it.attachmentId==startId};require(i>=0&&revision>0);state=MutableStateFlow(ViewerState(i,photos.size,attachmentId=startId))}
 fun stamp():RequestStamp=page.scope.copy(entityId=entryId,draftRevision=revision,mediaGeneration=selection,requestId=photos[state.value.index].attachmentId)
 fun isCurrent(s:RequestStamp)=!closed&&authoritative&&pageAccess.current(page)&&pageAccess.value.phase=="READY"&&s==stamp()&&if(remoteBinding==null)currentDraft()?.let{it.entityId==entryId&&it.draftRevision==revision}==true else true
 fun attach(target:OriginalViewer){
  view=target;target.onZoom={zoom(it)};target.onZoomReset={resetZoom()};target.onMove={move(it)}
  showingThumbnail=target.bindThumbnail(initialThumbnail,stamp());initialThumbnail=null
  if(showingThumbnail)state.value=state.value.copy(phase="ORIGINAL_LOADING",hasPreview=true)
  load()
 }
 fun move(delta:Int){val i=(state.value.index+delta).coerceIn(0,photos.lastIndex);if(i==state.value.index)return;select(i)}
 fun select(index:Int){require(index in photos.indices);selection=UUID.randomUUID().toString();cancellation.cancel();cancellation=CancellationSignal();job?.cancel();view?.clear();initialThumbnail=null;showingThumbnail=false;original=null;preview=null;authoritative=true;state.value=ViewerState(index,photos.size,attachmentId=photos[index].attachmentId);load()}
 fun retry(){if(showingThumbnail&&isCurrent(stamp()))load()else select(state.value.index)}
 private suspend fun acquire(s:RequestStamp,p:ViewerPhoto,variant:String,onOriginalProgress:((Long,Long)->Unit)?=null):LocalOriginal =
  pictures.load(page,s,p.assetId,variant,store,{isCurrent(s)},cancellation,progress={n,bytes->
   if(isCurrent(s))state.value=state.value.copy(bytes=n)
   if(variant=="original")onOriginalProgress?.invoke(n,bytes)
  })
 private suspend fun decode(s:RequestStamp,local:LocalOriginal,variant:String,area:Rect?=null,dimension:Int=1280):DecodedImage {
  var created:DecodedImage?=null
  try{return withContext(Dispatchers.IO){val a=requests.pageSession(page.scope).account;store.openVerified(a,local,s).use{read->val d=checkNotNull(BitmapRegionDecoder.newInstance(read.file.path,false));try{val region=area?.let{Rect(it)}?:Rect(0,0,d.width,d.height);require(!region.isEmpty&&Rect(0,0,d.width,d.height).contains(region));var sample=1;while(maxOf(region.width(),region.height())/sample>dimension)sample*=2;val b=checkNotNull(d.decodeRegion(region,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888}));created=DecodedImage(b,s,local.sha256,region,sample,variant);check(b.width.toLong()*b.height<=2_000_000);checkNotNull(created)}finally{d.recycle()}}}}
  catch(e:Throwable){created?.bitmap?.takeUnless{it.isRecycled}?.recycle();throw e}
 }
 private suspend fun publish(s:RequestStamp,image:DecodedImage,detail:Boolean=false,before:suspend ()->Unit={}):Boolean {
  var accepted=false
  try{before();if(!revalidate(s))return false;accepted=view?.let{if(detail)it.bindDetail(image)else it.bind(image)}==true;return accepted}
  finally{if(!accepted&&!image.bitmap.isRecycled)image.bitmap.recycle()}
 }
 private suspend fun revalidate(s:RequestStamp):Boolean {
  if(!isCurrent(s))return false
  val same=if(remoteBinding!=null)validateRemote(page,remoteBinding)else currentDraft()?.let{it.entityId==entryId&&it.draftRevision==revision}==true
  if(closed||s!=stamp())return false
  if(!same){authoritative=false;showingThumbnail=false;view?.clear();state.value=state.value.copy(phase="LOCKED",hasPreview=false)}
  return same&&isCurrent(s)
 }
 internal fun load(onOriginalProgress:((Long,Long)->Unit)?=null,onFinished:(()->Unit)?=null,onPhase:suspend (String)->Unit={}){job?.cancel();val s=stamp();val p=photos[state.value.index];job=scope.launch {
  try{OriginalLane.use {
   check(revalidate(s)){"ENTRY_AUTHORITY_CHANGED"}
   if(!showingThumbnail){
    val low=p.local?:acquire(s,p,"preview");preview=low;val previewImage=decode(s,low,"preview",dimension=if(p.local==null)1280 else 320)
    if(!publish(s,previewImage){onPhase("preview-decoded")})return@use
    state.value=state.value.copy(phase="PREVIEW",hasPreview=true);onPhase("preview-drawn")
   }
   if(isCurrent(s))state.value=state.value.copy(phase="ORIGINAL_LOADING",bytes=0)
   val v=p.local?:acquire(s,p,"original",onOriginalProgress);original=v;val image=decode(s,v,"original")
   if(publish(s,image){onPhase("original-decoded")}&&isCurrent(s)){
    showingThumbnail=false;state.value=state.value.copy(phase="ORIGINAL",originalHash=v.sha256,bytes=v.bytes)
   }
  }}catch(e:CancellationException){throw e}catch(e:MediaHttpException){if(!closed&&s==stamp()){
   val denied=e.status in missingPrivateRead
   if(denied){authoritative=false;showingThumbnail=false;view?.clear()}
   if(denied||isCurrent(s))state.value=state.value.copy(phase=if(denied)"LOCKED"else"RETRY",hasPreview=!denied&&state.value.hasPreview)
   if(e.status==401)requests.applyUnauthorized(CapturedResponse(page.scope,401,JSONObject()))
  }}
  catch(_:Exception){if(isCurrent(s))state.value=state.value.copy(phase="RETRY")}finally{onFinished?.invoke()}
 }}
 fun zoom(area:Rect){
  val s=stamp();val local=original?:return
  // Each settled viewport gets an original-resolution tile. The whole image
  // stays underneath it, including while decoding or while a newer drag begins.
  job?.cancel()
  job=scope.launch{try{
   OriginalLane.use{
    if(!isCurrent(s))return@use
    val image=decode(s,local,"original",area)
    if(publish(s,image,detail=true)&&isCurrent(s))state.value=state.value.copy(phase="DETAIL")
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){
   // Tile decoding failed; the verified full-photo frame remains usable.
  }}
 }
 private fun resetZoom(){
  if(original==null||!isCurrent(stamp()))return
  job?.cancel()
  state.value=state.value.copy(phase="ORIGINAL")
 }
 fun close(){closed=true;selection=UUID.randomUUID().toString();cancellation.cancel();job?.cancel();scope.cancel();initialThumbnail=null;view?.clear();store.closeReadHandles()}
 internal suspend fun decodedPreview(area:Rect):DecodedImage=OriginalLane.use{decode(stamp(),checkNotNull(preview),"preview",area)}
}
