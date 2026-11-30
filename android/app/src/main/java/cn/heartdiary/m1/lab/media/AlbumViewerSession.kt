package cn.heartdiary.m1.lab.media

import android.graphics.*
import android.os.CancellationSignal
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.util.UUID

data class AlbumViewerState(val photos:List<JSONObject>,val index:Int=0,val phase:String="LOADING",val cursor:String?=null,val moreBusy:Boolean=false,val message:String="",val originalHash:String?=null,val dayLoaded:Boolean=false,val dayFailed:Boolean=false)

internal data class AlbumCityPage(val photos: List<JSONObject>, val next: String?)

/** Album authority and same-day navigation are independent of the diary's nine attachments. */
class AlbumViewerSession internal constructor(private val requests:PageRequests,private val mediaFiles:MediaFiles,private val pageAccess:PageAccess,private val pictures:PersistentPictures,private val privateReads:PrivateReads,val page:PageStamp,initial:JSONObject,private var initialThumbnail:Bitmap?=null,
 cityPage:AlbumCityPage?=null,private val nextCityPage:(suspend (String)->AlbumCityPage)?=null) {
 internal val isCityAlbum = cityPage != null
 val state=MutableStateFlow(
  if(cityPage==null) AlbumViewerState(listOf(JSONObject(initial.toString())))
  else AlbumViewerState(cityPage.photos,
   index=cityPage.photos.indexOfFirst{it.getString("id")==initial.getString("id")}.also{require(it>=0)},
   cursor=cityPage.next),
 )
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 @Volatile private var closed=false;@Volatile private var authoritative=true;@Volatile private var selection=UUID.randomUUID().toString();private var cancellation=CancellationSignal();private var job:Job?=null;private var listJob:Job?=null
 private var original:LocalOriginal?=null;private var view:OriginalViewer?=null
 private val day=albumString(initial,"photoDate").takeIf{initial.optString("datePrecision")=="day"}
 private val store=mediaFiles.originals{isCurrent(it)}
 fun stamp():RequestStamp {val photo=state.value.photos[state.value.index];return page.scope.copy(entityId=photo.getString("id"),draftRevision=photo.getLong("revision"),requestId=photo.getString("assetId"),mediaGeneration=selection)}
 fun isCurrent(s:RequestStamp)=!closed&&authoritative&&pageAccess.current(page)&&s==stamp()
 fun attach(target:OriginalViewer){
  view=target;target.onZoom={zoom(it)};target.onZoomReset={zoomReset()};target.onMove={move(it)}
  target.bindThumbnail(initialThumbnail,stamp());initialThumbnail=null
  load();if(!isCityAlbum&&day!=null)loadDay(initialId=state.value.photos.first().getString("id"))
 }
 private fun loadCityPage(advance:Boolean) {
  val cursor=state.value.cursor ?: return
  val fetch=nextCityPage ?: return
  if(closed||!pageAccess.current(page)||listJob?.isActive==true)return
  listJob=scope.launch {
   state.value=state.value.copy(moreBusy=true,dayFailed=false,message="")
   try {
    val batch=fetch(cursor)
    if(closed||!pageAccess.current(page))return@launch
    val current=state.value
    val photo=current.photos[current.index]
    val index=batch.photos.indexOfFirst{it.getString("id")==photo.getString("id")}
    check(index>=0)
    state.value=current.copy(photos=batch.photos,index=index,cursor=batch.next)
    if(advance&&current.index==current.photos.lastIndex&&index<batch.photos.lastIndex)select(index+1)
   } catch(e:CancellationException){throw e}
   catch(_:Exception){
    if(!closed&&pageAccess.current(page))state.value=state.value.copy(dayFailed=true,message="同城照片加载失败，请重试")
   } finally {
    if(!closed&&pageAccess.current(page))state.value=state.value.copy(moreBusy=false)
   }
  }
 }
 private fun loadDay(initialId:String?=null,advance:Boolean=false){if(closed||!pageAccess.current(page)||listJob?.isActive==true)return;listJob=scope.launch {try{state.value=state.value.copy(moreBusy=true,dayFailed=false);val a=requests.pageSession(page.scope);var cursor=if(initialId!=null)null else state.value.cursor;var collected=if(initialId!=null)emptyList()else state.value.photos
   do {val r=requests.api.call("GET","/api/v2/album?date=$day"+(cursor?.let{"&cursor="+java.net.URLEncoder.encode(it,"UTF-8")}.orEmpty()),a.token);check(pageAccess.current(page)&&!closed);check(r.status==200);val array=r.body.getJSONArray("photos");check(array.length()<=36);val incoming=(0 until array.length()).map{array.getJSONObject(it)};check(incoming.all{it.optString("datePrecision")=="day"&&it.optString("photoDate")==day});collected=(collected+incoming).distinctBy{it.getString("id")};cursor=albumString(r.body,"nextCursor")
   }while(initialId!=null&&collected.none{it.getString("id")==initialId}&&cursor!=null)
   if(!closed&&pageAccess.current(page)){val old=state.value.photos[state.value.index];val found=collected.indexOfFirst{it.getString("id")==old.getString("id")};if(found>=0){state.value=state.value.copy(photos=collected,index=found,cursor=cursor,message="",dayLoaded=true,dayFailed=false);if(collected[found].optLong("revision")!=old.optLong("revision")||collected[found].optString("assetId")!=old.optString("assetId")){authoritative=false;view?.clear();state.value=state.value.copy(phase="LOCKED")}else if(advance&&found<collected.lastIndex)select(found+1)}else state.value=state.value.copy(dayFailed=true,message="当天照片列表已变化，可重试读取或关闭后重新打开")}
  }catch(e:CancellationException){throw e}catch(_:Exception){if(!closed&&pageAccess.current(page))state.value=state.value.copy(dayFailed=true,message="当天其他照片读取未确认，请重试当天照片")}finally{if(!closed&&pageAccess.current(page))state.value=state.value.copy(moreBusy=false)}}}
 // The first read has no cursor. Retrying it preserves the selected photo and decoded original.
 fun more(advance:Boolean=true){if(isCityAlbum){loadCityPage(advance);return};if(day==null)return;if(!state.value.dayLoaded)loadDay(initialId=state.value.photos[state.value.index].getString("id"))else if(state.value.cursor!=null)loadDay(advance=advance)}
 fun move(delta:Int){val next=(state.value.index+delta).coerceIn(0,state.value.photos.lastIndex);if(next==state.value.index){if(delta>0)more();return};select(next)}
 fun select(index:Int){require(index in state.value.photos.indices);selection=UUID.randomUUID().toString();cancellation.cancel();cancellation=CancellationSignal();job?.cancel();view?.clear();initialThumbnail=null;original=null;authoritative=true;state.value=state.value.copy(index=index,phase="LOADING",originalHash=null);load()}
 fun retry(){select(state.value.index)}
 private suspend fun validate(s:RequestStamp):Boolean {if(!isCurrent(s))return false;val photo=state.value.photos[state.value.index];val path=albumPath(photo.getString("id"))
  val body=try{val r=privateReads.get(page,path,{isCurrent(s)});if(r.status==200)r.body else if(r.status>=500)privateReads.snapshot(page,path)else null}
  catch(e:CancellationException){throw e}catch(e:java.io.IOException){privateReads.snapshot(page,path)};if(!isCurrent(s))return false;val valid=body?.optString("id")==photo.getString("id")&&body.optString("assetId")==photo.getString("assetId")&&body.optLong("revision")==photo.getLong("revision");if(!valid){authoritative=false;view?.clear();state.value=state.value.copy(phase="LOCKED")};return valid}
 private suspend fun decode(s:RequestStamp,local:LocalOriginal,area:Rect?=null,variant:String="original"):DecodedImage {
  var created:DecodedImage?=null
  try{return withContext(Dispatchers.IO){val a=requests.pageSession(page.scope);store.openVerified(a.account,local,s).use{read->val d=checkNotNull(BitmapRegionDecoder.newInstance(read.file.path,false));try{val region=area?.let{Rect(it)}?:Rect(0,0,d.width,d.height);require(!region.isEmpty&&Rect(0,0,d.width,d.height).contains(region));var sample=1;while(maxOf(region.width(),region.height())/sample>1280)sample*=2;val bitmap=checkNotNull(d.decodeRegion(region,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888}));created=DecodedImage(bitmap,s,local.sha256,region,sample,variant);check(bitmap.width.toLong()*bitmap.height<=2000000){"ALBUM_PIXEL_LIMIT"};checkNotNull(created)}finally{d.recycle()}}}}
  catch(e:Throwable){created?.bitmap?.takeUnless{it.isRecycled}?.recycle();throw e}
 }
 private fun load(){job?.cancel();val s=stamp();val photo=state.value.photos[state.value.index];job=scope.launch{var local:LocalOriginal?=null;var image:DecodedImage?=null
  try{OriginalLane.use {check(validate(s));val variant=if(photo.optBoolean("hasOriginal"))"original"else"preview";local=pictures.load(page,s,photo.getString("assetId"),variant,store,{isCurrent(s)},cancellation);check(isCurrent(s));original=local;image=decode(s,checkNotNull(local),variant=variant);if(validate(s)&&view?.bind(checkNotNull(image))==true){image=null;if(variant!="original")view?.contentDescription="历史展示图片，旧资料未保留原件";state.value=state.value.copy(phase=if(variant=="original")"ORIGINAL"else"NO_ORIGINAL",originalHash=if(variant=="original")local!!.sha256 else null)}}
  }catch(e:CancellationException){throw e}catch(e:MediaHttpException){if(!closed&&s==stamp()){
   val denied=e.status in missingPrivateRead
   if(denied){authoritative=false;view?.clear()}
   if(denied||isCurrent(s))state.value=state.value.copy(phase=if(denied)"LOCKED"else"RETRY")
   if(e.status==401)requests.applyUnauthorized(CapturedResponse(page.scope,401,JSONObject()))
  }}catch(_:Exception){if(isCurrent(s))state.value=state.value.copy(phase="RETRY")}finally{image?.bitmap?.takeUnless{it.isRecycled}?.recycle()}}}
 private fun zoom(area:Rect){val s=stamp();val local=original?:return;job?.cancel();job=scope.launch{var image:DecodedImage?=null;try{OriginalLane.use{check(validate(s));image=decode(s,local,area);if(validate(s)&&view?.bindDetail(checkNotNull(image))==true){image=null;state.value=state.value.copy(phase="DETAIL")}}}catch(e:CancellationException){throw e}catch(_:Exception){
   // A failed tile leaves the verified full-photo frame and its viewport usable.
  }finally{image?.bitmap?.takeUnless{it.isRecycled}?.recycle()}}}
 fun resetZoom(){view?.resetZoom()}
 private fun zoomReset(){if(original==null||!isCurrent(stamp()))return;job?.cancel();state.value=state.value.copy(phase="ORIGINAL")}
 fun close(){if(closed)return;closed=true;selection=UUID.randomUUID().toString();cancellation.cancel();job?.cancel();listJob?.cancel();scope.cancel();initialThumbnail=null;view?.clear();store.closeReadHandles();original=null}
}
