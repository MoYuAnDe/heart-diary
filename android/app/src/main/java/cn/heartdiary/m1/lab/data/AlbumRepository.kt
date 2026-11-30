package cn.heartdiary.m1.lab.data

import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.*
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.util.UUID

object AlbumRules {
 fun validDate(date:String,precision:String):Boolean=try {when(precision){
  "unknown"->date.isEmpty()
  "year"->date.matches(Regex("[0-9]{4}"))&&Year.parse(date).value in 1..9999
  "month"->date.matches(Regex("[0-9]{4}-[0-9]{2}"))&&YearMonth.parse(date).year in 1..9999
  "day"->date.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))&&LocalDate.parse(date).year in 1..9999
  else->false
 }}catch(_:Exception){false}
 fun graphemes(text:String):Int {val b=android.icu.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT);b.setText(text);var n=0;while(b.next()!=android.icu.text.BreakIterator.DONE)n++;return n}
 fun captionValid(text:String)=text.length<=10000&&graphemes(text)<=200
 fun canAppend(existing:Int,incoming:Int)=existing>=0&&incoming>0&&existing+incoming<=12
 fun dateLabel(date:String?,precision:String)=when(precision){"year"->"${date.orEmpty()} 年";"month"->date.orEmpty().replace("-"," 年 ")+" 月";"day"->date.orEmpty();else->"日期未知"}
 fun filterQuery(filter:String):String {if(filter.isEmpty())return "";val kind=filter.substringBefore(':');val date=filter.substringAfter(':');require(kind in listOf("year","month","day")&&validDate(date,kind));return "?${if(kind=="day")"date"else kind}=$date"}
}
fun checkedAlbumId(id:String)=id.also{require(it.length in 1..200&&it!="."&&it!=".."&&it.none{c->c=='/'||c=='\\'||c.code<=32||c.code in 127..159})}
fun albumPath(id:String)="/api/v2/album/"+java.net.URLEncoder.encode(checkedAlbumId(id),"UTF-8").replace("+","%20")
fun albumApiPathAllowed(path:String):Boolean=runCatching {
 if(path=="/api/v2/album")true
 else if(path.startsWith("/api/v2/album/"))albumPath(java.net.URLDecoder.decode(path.removePrefix("/api/v2/album/"),"UTF-8"))==path
 else if(path.startsWith("/api/v2/album?")){val parts=path.substringAfter('?').split('&');val pairs=parts.map{require(it.count{c->c=='='}==1);it.substringBefore('=') to it.substringAfter('=')};val keys=pairs.map{it.first};keys.distinct().size==keys.size&&keys.all{it in listOf("year","month","date","cursor")}&&keys.count{it!="cursor"}<=1&&pairs.all{(key,value)->if(key=="cursor")value.matches(Regex("[A-Za-z0-9_-]{1,2048}"))else AlbumRules.validDate(value,if(key=="date")"day"else key)}}
 else false
}.getOrDefault(false)
fun albumString(j:JSONObject,key:String):String?=if(!j.has(key)||j.isNull(key))null else j.getString(key)
data class AlbumForm(val id:String,val batchId:String,val date:String="",val precision:String="unknown",val caption:String="",val filename:String="",val local:LocalOriginal?=null,val uploadId:String?=null,val verified:Boolean=false,val revision:Long?=null,val frozen:String?=null,val method:String="PUT",val phase:String="EDIT",val message:String="",val remote:JSONObject?=null,val batchOrder:Int=0,
 val originalTakenAt:String?=null,val hasLocationMetadata:Boolean=false,val locationHint:String="",
 val coordinates:AlbumCoordinates?=null,val locationReadable:Boolean?=null) {
 internal val locationPending get() = hasLocationMetadata
}
data class AlbumEditorState(val batchId:String="",val forms:List<AlbumForm> = emptyList(),val busy:Boolean=false,val pending:Boolean=false,val leaving:Boolean=false,val message:String="")

/** Account scoped encrypted FORM records in the existing Room cache. No background replay. */
class AlbumRepository internal constructor(private val data:PageData,private val mediaFiles:MediaFiles,private val pageAccess:PageAccess,private val privateReads:PrivateReads,private val pictures:PersistentPictures,trimComment:(String)->String) {
 val state=MutableStateFlow(AlbumEditorState())
 val viewer=MutableStateFlow<AlbumViewerSession?>(null)
 private val mutex=Mutex();private val listMutex=Mutex();private var sequence=0L
 private val listReturn=AlbumListReturnCache()
 internal val comments=AlbumCommentsRepository(data,pageAccess,privateReads,trimComment,listReturn::commentPresence)
 private val viewerReturns=AlbumViewerReturns()
 private fun key(p:PageStamp)="album-forms-v1|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.ALBUM,Screen.ALBUM_DETAIL,Screen.ALBUM_EDITOR)){"STALE_ALBUM_PAGE"}}
 private fun store(p:PageStamp)=mediaFiles.originals{pageAccess.current(p)}
 fun originalStamp(p:PageStamp,f:AlbumForm)=p.scope.copy(entityId=f.id,draftRevision=f.revision?:1)
 private fun encode(p:PageStamp,f:AlbumForm)=JSONObject().put("version",1).put("id",f.id).put("batchId",f.batchId).put("batchOrder",f.batchOrder).put("date",f.date).put("precision",f.precision).put("caption",f.caption).put("filename",f.filename).put("local",f.local?.let{store(p).encode(it)}?:JSONObject.NULL).put("uploadId",f.uploadId?:JSONObject.NULL).put("verified",f.verified).put("revision",f.revision?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL).put("method",f.method).put("phase",f.phase).put("message",f.message).put("remote",f.remote?:JSONObject.NULL)
  .put("originalTakenAt",f.originalTakenAt?:JSONObject.NULL).put("hasLocationMetadata",f.hasLocationMetadata)
  .put("photoCoordinates",f.coordinates?.let{JSONObject().put("latitude",it.latitude).put("longitude",it.longitude)}?:JSONObject.NULL)
  .put("photoLocationReadable",f.locationReadable?:JSONObject.NULL)
  .put("locationHint",f.locationHint)
 private fun decode(p:PageStamp,j:JSONObject):AlbumForm {
  check(j.getInt("version")==1)
  val coordinates=j.optJSONObject("photoCoordinates")?.let{
   AlbumCoordinates(it.optDouble("latitude"),it.optDouble("longitude")).takeIf(AlbumCoordinates::valid)
  }
  return AlbumForm(checkedAlbumId(j.getString("id")),checkedAlbumId(j.getString("batchId")),j.optString("date"),j.getString("precision"),j.optString("caption"),j.optString("filename"),j.optJSONObject("local")?.let{store(p).decode(it)},albumString(j,"uploadId"),j.optBoolean("verified"),if(j.isNull("revision"))null else j.getLong("revision"),albumString(j,"frozen"),j.optString("method","PUT"),j.optString("phase","EDIT"),j.optString("message"),j.optJSONObject("remote"),j.optInt("batchOrder"),albumString(j,"originalTakenAt"),j.optBoolean("hasLocationMetadata"),j.optString("locationHint"),coordinates,
   if(j.isNull("photoLocationReadable"))null else j.optBoolean("photoLocationReadable"))
 }
 private suspend fun all(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p),id){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  if(state.value.pending){persist(p,state.value.forms);state.value=state.value.copy(pending=false)}
  removeLocalForm(data,pageAccess,p,key(p),id){sequence++;state.value=state.value.copy(forms=state.value.forms.filter{it.id!=id})}
 }
 private suspend fun persist(p:PageStamp,forms:List<AlbumForm>){checkPage(p);val all=all(p);checkPage(p);for(f in forms)all.put(f.id,encode(p,f));check(data.writePageCache(p.scope,key(p),all.toString(),current={pageAccess.current(p)}))}
 private suspend fun save(p:PageStamp,f:AlbumForm){persist(p,listOf(f));checkPage(p);state.value=state.value.copy(forms=state.value.forms.map{if(it.id==f.id)f else it})}
 private fun remoteForm(j:JSONObject)=AlbumForm(checkedAlbumId(j.getString("id")),j.getString("id"),albumString(j,"photoDate").orEmpty(),j.optString("datePrecision","unknown"),albumString(j,"caption").orEmpty(),albumString(j,"originalFilename").orEmpty(),revision=j.getLong("revision"),remote=j)
 suspend fun drafts(p:PageStamp):List<JSONObject>{checkPage(p);val a=all(p);checkPage(p);return a.keys().asSequence().map{a.getJSONObject(it)}.filter{it.optString("phase") !in listOf("SAVED","DELETED")}.toList()}
 private fun rows(j:JSONObject)=j.getJSONArray("photos").let{a->check(a.length()<=36);(0 until a.length()).map{a.getJSONObject(it).also{row->checkedAlbumId(row.getString("id"));check(row.getLong("revision")>0)}}}
 private fun cursor(j:JSONObject)=albumString(j,"nextCursor")?.also{require(it.matches(Regex("[A-Za-z0-9_-]{1,2048}")))}
 suspend fun loadList(p:PageStamp,more:Boolean=false,refresh:Boolean=false)=listMutex.withLock {
  checkPage(p);var before=pageAccess.value;check(before.screen==Screen.ALBUM);val drafts=drafts(p);checkPage(p);var preserveRange=refresh
  if(!more&&!refresh)listReturn.restore(p.scope,before)?.let{restored->before=restored.copy(panel=JSONObject(checkNotNull(restored.panel).toString()).put("drafts",JSONArray(drafts)));pageAccess.value=before;preserveRange=true}
  val next=if(more)before.panel?.let(::cursor)?:return@withLock else null
  pageAccess.value=before.copy(phase="READY",busy=true,panel=JSONObject(before.panel?.toString()?:"{}").put("drafts",JSONArray(drafts)))
   try{checkPage(p);val query=AlbumRules.filterQuery(before.filter);val path="/api/v2/album"+query+(next?.let{(if(query.isBlank())"?"else"&")+"cursor="+java.net.URLEncoder.encode(it,"UTF-8")}.orEmpty());var r=privateReads.get(p,path){cached->if(!more&&before.rows.isEmpty()){val panel=JSONObject(cached.toString()).put("drafts",JSONArray(drafts));pageAccess.value=pageAccess.value.copy(rows=rows(cached),panel=panel)}};checkPage(p)
   var append=more;var incoming=if(r.status==200)rows(r.body)else emptyList();var combined=if(append)listReturn.appendRows(before.rows,incoming)else incoming
   if(r.status==200&&append&&combined==null){
    // A known photo moved across the old boundary. Start a new server ordering and count set.
    listReturn.invalidate(p.scope);append=false;r=privateReads.get(p,"/api/v2/album"+query);checkPage(p)
    incoming=if(r.status==200)rows(r.body)else emptyList();combined=incoming
   }
   if(r.status==200&&preserveRange){
    val seen=mutableSetOf<String>()
    while(checkNotNull(combined).size<before.rows.size){
     val nextPage=cursor(r.body)?:break;check(seen.add(nextPage)){"REPEATED_ALBUM_CURSOR"}
     val nextReply=privateReads.get(p,"/api/v2/album"+query+(if(query.isBlank())"?"else"&")+"cursor="+java.net.URLEncoder.encode(nextPage,"UTF-8"));checkPage(p)
     if(nextReply.status!=200){if(nextReply.status in listOf(401,403))listReturn.invalidate(p.scope);if(nextReply.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,nextReply.body),current={pageAccess.current(p)});throw java.io.IOException("ALBUM_REFRESH_UNCONFIRMED")}
     combined=listReturn.appendRows(checkNotNull(combined),rows(nextReply.body))?:throw java.io.IOException("ALBUM_ORDER_CHANGED")
     val counts=JSONObject(r.body.optJSONObject("dayCounts")?.toString()?:"{}");nextReply.body.optJSONObject("dayCounts")?.let{fresh->for(day in fresh.keys())counts.put(day,fresh.get(day))}
     r=nextReply;r.body.put("dayCounts",counts)
    }
   }
   if(r.status==200){cursor(r.body);val panel=JSONObject(r.body.toString()).put("drafts",JSONArray(drafts))
    if(append){val counts=JSONObject(before.panel?.optJSONObject("dayCounts")?.toString()?:"{}");r.body.optJSONObject("dayCounts")?.let{fresh->for(day in fresh.keys())counts.put(day,fresh.get(day))};panel.put("dayCounts",counts)}
    panel.put("listReset",if(append||preserveRange)before.panel?.optString("listReset").orEmpty()else UUID.randomUUID().toString())
    val current=pageAccess.value
    val loaded=current.copy(rows=checkNotNull(combined),panel=panel,phase="READY",busy=false,notice="",scroll=if(append||preserveRange)current.scroll else 0,albumAnchor=current.albumAnchor.takeIf{append||preserveRange})
    listReturn.remember(p.scope,loaded);pageAccess.value=loaded
   }
   else {val denied=r.status in missingPrivateRead;if(denied)listReturn.invalidate(p.scope);pageAccess.value=pageAccess.value.copy(rows=if(denied)emptyList()else pageAccess.value.rows,panel=if(denied)JSONObject().put("drafts",JSONArray(drafts))else pageAccess.value.panel,busy=false,notice="纪念册读取未确认，已查看照片与本机原稿保留，请重试");if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(busy=false,notice="暂时无法读取纪念册，本机原稿仍可继续整理")}
 }
 suspend fun create(p:PageStamp):String=mutex.withLock {checkPage(p);val forms=all(p);val groups=forms.keys().asSequence().map{forms.getJSONObject(it)}.groupBy{it.getString("batchId")};for(batch in groups.values)if(batch.all{it.optString("phase") in listOf("SAVED","DELETED")})for(f in batch)forms.remove(f.getString("id"));check(data.writePageCache(p.scope,key(p),forms.toString(),current={pageAccess.current(p)}));UUID.randomUUID().toString().also{state.value=AlbumEditorState(it)}}
 suspend fun loadEditor(p:PageStamp,id:String)=mutex.withLock {checkPage(p);val a=all(p);checkPage(p);val forms=a.keys().asSequence().map{decode(p,a.getJSONObject(it))}.filter{it.batchId==id&&!(it.id==id&&it.phase in listOf("SAVED","DELETED"))}.map{if(it.phase in listOf("SENDING","AUTH_REQUIRED"))it.copy(phase=if(it.frozen!=null)"PENDING"else"EDIT",message="原请求保留；请核对后手动重试")else it}.sortedBy{it.batchOrder}.toList()
  if(forms.isNotEmpty()){
   state.value=AlbumEditorState(id,forms)
   for(f in forms.filter{it.revision!=null&&it.remote==null&&it.frozen==null&&it.phase=="EDIT"}){
    try{
     val auth=data.pageSession(p.scope)
     val r=data.api.call("GET",albumPath(f.id),auth.token);checkPage(p)
     if(r.status==200&&r.body.optString("id")==f.id)
      save(p,f.copy(remote=r.body))
     if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body),current={pageAccess.current(p)})
    }catch(e:CancellationException){throw e}catch(_:Exception){checkPage(p)}
   }
   return@withLock
  }
  if(state.value.batchId==id&&state.value.forms.isEmpty())return@withLock
  val auth=data.pageSession(p.scope);val r=data.api.call("GET",albumPath(id),auth.token);checkPage(p);if(r.status==200){val f=remoteForm(r.body);state.value=AlbumEditorState(id,listOf(f));persist(p,listOf(f))}else if(r.status==404)state.value=AlbumEditorState(id)else error("ALBUM_UNAVAILABLE")
 }
 private fun unfinished(j:JSONObject?):Boolean {if(j==null||j.optString("phase") in listOf("SAVED","DELETED"))return false;val remote=j.optJSONObject("remote")?:return true;return !j.isNull("frozen")||j.optString("date")!=albumString(remote,"photoDate").orEmpty()||j.optString("precision")!=remote.optString("datePrecision","unknown")||j.optString("caption")!=albumString(remote,"caption").orEmpty()}
 suspend fun loadDetail(p:PageStamp,id:String){
  checkPage(p)
  val pending=unfinished(all(p).optJSONObject(id));checkPage(p)
  fun show(j:JSONObject){check(j.getString("id")==id);pageAccess.value=pageAccess.value.copy(phase="READY",entry=j,panel=JSONObject().put("albumLocalPending",pending))}
  try{val r=privateReads.get(p,albumPath(id)){show(it)};checkPage(p)
   if(r.status==200){listReturn.merge(p.scope,id,r.body);show(r.body)}
   else if(r.status in missingPrivateRead){if(r.status==404||r.status==410){listReturn.merge(p.scope,id,null);privateReads.forgetAlbumPages(p);privateReads.forget(p,albumCommentsPath(id))}else listReturn.invalidate(p.scope)
    pageAccess.value=pageAccess.value.copy(entry=null,phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404,410->"NOT_FOUND";else->"CHANGED"})}
   else if(pageAccess.value.entry==null)pageAccess.value=pageAccess.value.copy(phase="NETWORK_ERROR")
  }catch(e:CancellationException){throw e}catch(e:Exception){if(pageAccess.current(p)&&pageAccess.value.entry==null)throw e}
 }
 fun canEdit(p:PageStamp,f:AlbumForm)=if(f.revision==null)p.scope.accountKey in listOf("peng","ping","admin")else f.remote?.optBoolean("canEdit")==true
 fun editable(p:PageStamp,f:AlbumForm)=canEdit(p,f)&&f.frozen==null&&f.phase=="EDIT"&&!state.value.busy&&!state.value.leaving
 fun editVisible(p:PageStamp,id:String,date:String?=null,precision:String?=null,caption:String?=null):Long? {if(!pageAccess.current(p)||pageAccess.value.screen!=Screen.ALBUM_EDITOR)return null;val f=state.value.forms.find{it.id==id}?:return null;if(!editable(p,f))return null;state.value=state.value.copy(forms=state.value.forms.map{if(it.id!=id)it else it.copy(date=date?:if(precision=="unknown")""else it.date,precision=precision?:it.precision,caption=caption?:it.caption)},pending=true);return ++sequence}
 suspend fun persistEdit(p:PageStamp,ticket:Long)=mutex.withLock {checkPage(p);if(ticket!=sequence)return@withLock;val forms=state.value.forms;persist(p,forms);if(pageAccess.current(p)&&ticket==sequence)state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")}
 suspend fun flushPending(p:PageStamp){checkPage(p);state.value=state.value.copy(leaving=true);try{mutex.withLock{checkPage(p);if(state.value.pending){persist(p,state.value.forms);state.value=state.value.copy(pending=false)}}}catch(e:Exception){cancelLeaving(p);throw e}}
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p))state.value=state.value.copy(leaving=false)}
 suspend fun choose(p:PageStamp,uris:List<Uri>)=mutex.withLock {
  checkPage(p);check(!state.value.busy&&!state.value.leaving);require(AlbumRules.canAppend(state.value.forms.size,uris.size)){"ALBUM_BATCH_LIMIT_12"};state.value=state.value.copy(busy=true,message="正在把原件暂存到本机…")
  try{for(uri in uris){checkPage(p);val id=UUID.randomUUID().toString()
    val name=withContext(Dispatchers.IO){
     runCatching{mediaFiles.context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)
      ?.use{if(it.moveToFirst())it.getString(0)else ""}.orEmpty()}.getOrDefault("")
    }
    checkPage(p)
    val order=(state.value.forms.maxOfOrNull{it.batchOrder}?:-1)+1;var f=AlbumForm(id,state.value.batchId,filename=name.take(255),phase="MISSING",message="原件尚未暂存，请重新选择原照片",batchOrder=order)
    state.value=state.value.copy(forms=state.value.forms+f);persist(p,listOf(f));val originals=store(p);var copy:LocalOriginal?=null
    try{
     val a=data.pageSession(p.scope)
     val stamp=originalStamp(p,f)
     val context=mediaFiles.context
     val metadata=withContext(Dispatchers.IO){
      val readLocation=p.scope.accountKey in listOf("peng","ping")&&context.canReadAlbumPhotoLocation()
	      val local=originals.copyPickedOriginal(uri,a.account,stamp,
	       originalUri=if(readLocation)context.albumOriginalUri(uri)else null)
      copy=local
      try{
       originals.openVerified(a.account,local,stamp).use{
	        readAlbumPhotoMetadata(it.file,readLocation)
       }
      }catch(e:CancellationException){throw e}catch(_:Exception){AlbumPhotoMetadata()}
     }
     checkPage(p)
     withContext(NonCancellable){
      f=f.copy(local=copy,phase="EDIT",message="照片已暂存本机",originalTakenAt=metadata.takenAt,
       hasLocationMetadata=metadata.coordinates!=null,coordinates=metadata.coordinates,
       locationReadable=metadata.locationReadable)
      save(p,f)
      copy=null
     }
    }
    catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))save(p,f.copy(message="这张原件暂存失败；其他照片已保留，请移除此项后重新选择"))}finally{copy?.let{withContext(Dispatchers.IO){originals.discardUnpublished(it)}}}
  }}finally{if(pageAccess.current(p))state.value=state.value.copy(busy=false,message="照片逐张保留在本机。请核对日期后明确上传。")}
 }
 suspend fun removeDraft(p:PageStamp,id:String)=mutex.withLock {checkPage(p);val f=state.value.forms.single{it.id==id};check(f.frozen==null&&f.revision==null&&!state.value.busy);check(data.deletePageDraft(p.scope,key(p),id,current={pageAccess.current(p)}));state.value=state.value.copy(forms=state.value.forms.filter{it.id!=id})}
 fun valid(f:AlbumForm)=AlbumRules.validDate(f.date,f.precision)&&AlbumRules.captionValid(f.caption)&&(f.local!=null||f.revision!=null)
 private fun frozen(p:PageStamp,f:AlbumForm,delete:Boolean=false):AlbumForm {require(canEdit(p,f)&&if(delete)f.revision!=null else valid(f));val payload=JSONObject().put("albumId",f.id);if(delete)payload.put("confirm",true)else {payload.put("photoDate",f.date.ifBlank{null}?:JSONObject.NULL).put("datePrecision",f.precision).put("caption",f.caption);if(f.revision==null)payload.put("assetId",checkNotNull(f.local).assetId).put("originalFilename",f.filename.ifBlank{null}?:JSONObject.NULL).put("originalTakenAt",f.originalTakenAt?:JSONObject.NULL)};val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload).toString();return f.copy(frozen=envelope,method=if(delete)"DELETE"else if(f.revision==null)"PUT"else"PATCH",phase="PENDING")}
 suspend fun submit(p:PageStamp)=submit(p,AlbumAddressLookup(mediaFiles.context))
 internal suspend fun submit(p:PageStamp,addresses:AlbumAddressLookup)=mutex.withLock {
  checkPage(p);check(!state.value.pending&&!state.value.busy&&!state.value.leaving)
  val eligible=state.value.forms.filter{it.phase in listOf("EDIT","PENDING")&&(it.frozen!=null||valid(it)&&canEdit(p,it))}
  require(eligible.isNotEmpty());state.value=state.value.copy(busy=true)
  try {
   for(id in eligible.map(AlbumForm::id)){
    checkPage(p);val original=state.value.forms.first{it.id==id};val retry=original.frozen!=null
    val f=if(retry)original else frozen(p,original);save(p,f);send(p,f,retry)
   }
   // Commit every photo before an address lookup can delay the rest of the batch.
   val submitted=eligible.map(AlbumForm::id).toSet()
   for(f in state.value.forms.filter{it.id in submitted&&it.phase=="SAVED"&&it.locationPending}){
    if(!pageAccess.current(p))break
    recognizeLocation(p,f,addresses)
   }
  }finally{if(pageAccess.current(p)){val forms=state.value.forms;val saved=forms.count{it.phase=="SAVED"};state.value=state.value.copy(busy=false,message=when{forms.all{it.phase=="SAVED"}->"本批照片已全部同步到纪念册";forms.all{it.phase=="DELETED"}->"照片已删除，无法撤销";saved>0->"已同步 $saved / ${forms.size} 张；未完成照片与原请求保留，请手动处理";else->"本机原稿与原请求保留；同步尚未确认，请核对后手动处理"})}}
 }
 suspend fun delete(p:PageStamp,displayed:JSONObject)=mutex.withLock {checkPage(p);check(pageAccess.value.screen==Screen.ALBUM_DETAIL&&pageAccess.value.entry?.toString()==displayed.toString()&&displayed.optBoolean("canEdit"));check(!unfinished(all(p).optJSONObject(displayed.getString("id")))){"ALBUM_LOCAL_DRAFT_PRESERVED"};val f=frozen(p,remoteForm(displayed),true);state.value=AlbumEditorState(f.batchId,listOf(f),busy=true);save(p,f);try{send(p,f,false)}finally{if(pageAccess.current(p))state.value=state.value.copy(busy=false)};if(pageAccess.current(p)&&state.value.forms.single().phase=="DELETED")pageAccess.value=pageAccess.value.copy(notice="",entry=null)}
 private suspend fun acknowledge(p:PageStamp,f:AlbumForm,body:JSONObject){
  val result=body.getJSONObject("result")
  check(body.getInt("status")==200&&result.getString("kind")=="album-photo"&&result.getString("id")==f.id&&result.getLong("revision")==((f.revision?:0)+1)){"ALBUM_RECEIPT_MISMATCH"}
  val saved=f.copy(revision=result.getLong("revision"),phase=if(f.method=="DELETE")"DELETED"else"SAVED",frozen=null,message=if(f.method=="DELETE")"照片已删除，无法撤销"else"已放进纪念册，可准确打开这张照片")
  save(p,saved)
  viewerReturns.acknowledged(pageAccess.value,f)
  listReturn.acknowledge(p.scope,f,result.getLong("revision"))
  privateReads.forget(p,albumPath(f.id))
  if(f.method=="DELETE")privateReads.forget(p,albumCommentsPath(f.id))
  privateReads.forgetAlbumPages(p)
 }
 private suspend fun recognizeLocation(p:PageStamp,f:AlbumForm,addresses:AlbumAddressLookup){
   var finished=false
   val hint=try {
    val auth=data.pageSession(p.scope)
    val input=JSONObject().put("expectedRevision",JSONObject.NULL).put("automatic",true)
    val reply=data.api.call("POST",photoLocationPath(f.id)+"/scan",auth.token,input.toString(),current={pageAccess.current(p)})
    finished=reply.status in listOf(200,400,403,404,426)
    if(reply.status!=200) "拍摄地点暂未识别，可在照片详情补充" else {
     val location=reply.body.optJSONObject("location")?.let { fillPhotoAddress(p,f,auth.token,it,addresses) }
     val label=when {
      location==null -> "添加拍摄地点"
      location.optString("status")=="pending" -> "拍摄地点待确认"
      else -> "拍摄地点：${photoLocationLabel(location)}"
     }
     if(location?.optString("source")=="upload-inferred") "$label · 上传时位置推定" else label
    }
   }catch(e:CancellationException){throw e}catch(_:Exception){"拍摄地点暂未识别，可在照片详情补充"}
   if(pageAccess.current(p))try {
    save(p,f.copy(locationHint=hint,hasLocationMetadata=!finished&&f.hasLocationMetadata,
     coordinates=f.coordinates.takeUnless{finished}))
   }catch(e:CancellationException){throw e}catch(_:Exception){android.util.Log.w("AlbumLocation","result_not_cached")}
 }
 private suspend fun fillPhotoAddress(p:PageStamp,f:AlbumForm,token:String,location:JSONObject,addresses:AlbumAddressLookup):JSONObject {
   if (!pageAccess.current(p) || location.optLong("revision")!=1L ||
    location.optString("source") !in setOf("exif","upload-inferred") ||
    !location.isNull("place") || !location.isNull("address") || location.optString("coordinateSystem")!="WGS84") return location
   return try {
    val city=location.optJSONObject("city")?.let { albumString(it,"name") }
    val point=AlbumCoordinates(location.optDouble("latitude"),location.optDouble("longitude"))
    val preview=f.coordinates.takeIf{location.optString("source")=="exif"}
    val details=addresses.confirmedAddress(point,city,preview) ?: return location
    if (!pageAccess.current(p)) return location
    val body=JSONObject().put("expectedRevision",location.getLong("revision")).put("automaticAddress",true)
     .put("place",details.place ?: JSONObject.NULL).put("address",details.address ?: JSONObject.NULL)
    val response=data.api.call("PUT",photoLocationPath(f.id),token,body.toString(),current={pageAccess.current(p)})
    if (response.status==200) response.body.optJSONObject("location") ?: location else location
   } catch(e:CancellationException){throw e} catch(_:Exception){location}
 }
 suspend fun retrySavedLocations(p:PageStamp)=mutex.withLock {
  checkPage(p);if(state.value.busy)return@withLock
  state.value=state.value.copy(busy=true)
  try{
   val addresses=AlbumAddressLookup(mediaFiles.context)
   for(f in state.value.forms.filter{it.phase=="SAVED"&&it.locationPending})recognizeLocation(p,f,addresses)
  }
  finally{if(pageAccess.current(p))state.value=state.value.copy(busy=false)}
 }
 private suspend fun classify(p:PageStamp,f:AlbumForm,status:Int,body:JSONObject){val phase=when(status){401->"AUTH_REQUIRED";403->"FORBIDDEN";409->if(body.optString("code")=="REVISION_CONFLICT")"CONFLICT"else"IDENTITY_CHANGED";412->"IDENTITY_CHANGED";400,404->"REVIEW_REQUIRED";else->"PENDING"};save(p,f.copy(phase=phase,message=when(phase){"CONFLICT"->"照片已有新版本，本机原稿与原请求保留，请核对照片日期";"AUTH_REQUIRED"->"请重新登录；原件、原稿和原请求保留";"FORBIDDEN"->"当前账号无权维护这张照片，原稿保留";"IDENTITY_CHANGED"->"身份或资料空间已变化，原请求保留且不会改投";"REVIEW_REQUIRED"->"服务未接受此请求，原稿与原请求保留，请核对";else->"上传或同步未确认，可手动重试原操作"}));if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body))}
 private suspend fun send(p:PageStamp,initial:AlbumForm,retry:Boolean){var f=initial
  try{checkPage(p);val auth=data.pageSession(p.scope);val envelope=JSONObject(checkNotNull(f.frozen));check(envelope.getString("deviceId")==p.scope.deviceId&&envelope.getString("datasetEpoch")==p.scope.datasetEpoch&&envelope.getJSONObject("payload").getString("albumId")==f.id)
   if(retry){val receipt=data.api.call("GET","/api/v1/operations/${envelope.getString("operationId")}",auth.token);checkPage(p);if(receipt.status==200){acknowledge(p,f,receipt.body);return};if(receipt.status!=404||receipt.body.optString("code")!="NOT_FOUND"){classify(p,f,receipt.status,receipt.body);return}}
   save(p,f.copy(phase="SENDING",message="正在上传与同步…"));val local=f.local
   if(f.revision==null&&!f.verified){checkNotNull(local);val identity=JSONObject().put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch);val http=mediaFiles.http;val begun=http.json("/api/v1/uploads",auth.token,JSONObject(identity.toString()).put("assetId",local.assetId).put("sha256",local.sha256).put("bytes",local.bytes).put("mime",local.mime));checkPage(p);val upload=begun.getString("uploadId");require(upload.matches(Regex("[A-Za-z0-9_-]{1,80}")));check(begun.getString("assetId")==local.assetId&&(f.uploadId==null||f.uploadId==upload));val status=begun.getString("state");check(status in listOf("uploading","receiving","failed","received","published","verified"));f=f.copy(uploadId=upload);save(p,f)
    if(status !in listOf("received","published","verified"))withContext(Dispatchers.IO){store(p).openVerified(auth.account,local,originalStamp(p,f)).use{read->http.put(upload,auth.token,p.scope,read.file){check(pageAccess.current(p)){"STALE_ALBUM_UPLOAD"}}}}
    checkPage(p);val complete=http.json("/api/v1/uploads/$upload/complete",auth.token,identity);checkPage(p);check(complete.getString("assetId")==local.assetId&&complete.getString("state")=="verified");f=f.copy(verified=true);save(p,f)
   }
   checkPage(p);val r=data.api.call(f.method,albumPath(f.id),auth.token,f.frozen,draftSubmission=data.preparePrivateFormSubmission(p.scope,key(p),f.id));checkPage(p);if(r.status==200)acknowledge(p,f,r.body)else classify(p,f,r.status,r.body)
  }catch(e:CancellationException){throw e}catch(e:MediaHttpException){if(pageAccess.current(p))classify(p,f,e.status,JSONObject())}catch(_:Exception){if(pageAccess.current(p))save(p,f.copy(phase="PENDING",message="上传或同步未确认；原件与原请求保留，其他照片可分别完成"))}
 }
 suspend fun fetchConflict(p:PageStamp,id:String)=mutex.withLock {checkPage(p);val f=state.value.forms.single{it.id==id};check(f.phase=="CONFLICT");val auth=data.pageSession(p.scope);val r=data.api.call("GET",albumPath(id),auth.token);checkPage(p);if(r.status==200)save(p,f.copy(remote=r.body))else if(r.status==404)save(p,f.copy(remote=null,message="这张照片已不存在；本机原稿与原请求仍保留，不能覆盖或自动新建"))else classify(p,f,r.status,r.body)}
 suspend fun review(p:PageStamp,id:String,displayed:JSONObject)=mutex.withLock {checkPage(p);val f=state.value.forms.single{it.id==id};check(f.phase=="CONFLICT"&&f.remote?.toString()==displayed.toString()&&displayed.optBoolean("canEdit"));val auth=data.pageSession(p.scope);val r=data.api.call("GET",albumPath(id),auth.token);checkPage(p);if(r.status!=200){classify(p,f,r.status,r.body);return@withLock};if(r.body.toString()!=displayed.toString()){save(p,f.copy(remote=r.body,message="照片再次变化，请重新核对"));return@withLock};save(p,f.copy(revision=displayed.getLong("revision"),remote=displayed,frozen=null,phase="EDIT",method="PATCH",message="已核对完整版本，请明确再次保存"))}
 suspend fun reopenRefused(p:PageStamp,id:String,displayedFrozen:String)=mutex.withLock {
  checkPage(p)
  val f=state.value.forms.single{it.id==id}
  check(f.phase=="REVIEW_REQUIRED"&&f.frozen==displayedFrozen)
  val auth=data.pageSession(p.scope)
  val r=data.api.call("GET","/api/v1/operations/${JSONObject(displayedFrozen).getString("operationId")}",auth.token)
  checkPage(p)
  when {
   r.status==404&&r.body.optString("code")=="NOT_FOUND" ->
    save(p,f.copy(frozen=null,phase="EDIT",message="已核对原操作没有回执，可以修改后再次保存"))
   r.status==200 -> {
    acknowledge(p,f,r.body)
    if(f.method=="PUT"&&f.locationPending){
     recognizeLocation(p,state.value.forms.single{it.id==id},AlbumAddressLookup(mediaFiles.context))
    }
   }
   else -> classify(p,f,r.status,r.body)
  }
 }
 suspend fun openViewer(p:PageStamp,j:JSONObject)=openViewer(p,j,null)
 internal suspend fun openViewer(p:PageStamp,j:JSONObject,thumbnail:Bitmap?){
  checkPage(p)
  if(pageAccess.value.screen==Screen.ALBUM){
   check(pageAccess.value.rows.any{it.getString("id")==j.getString("id")&&it.getLong("revision")==j.getLong("revision")}){"STALE_ALBUM_PHOTO"}
   comments.flushPending(p);comments.cancelLeaving(p);checkPage(p)
  }
  val current=pageAccess.value
  val entry=current.entry
  val initial=thumbnail?.takeIf{current.screen==Screen.ALBUM_DETAIL&&entry!=null&&
   entry.optString("id")==j.getString("id")&&entry.optString("assetId")==j.getString("assetId")&&entry.optLong("revision")==j.getLong("revision")}
  closeViewer();viewer.value=AlbumViewerSession(data,mediaFiles,pageAccess,pictures,privateReads,p,j,initial)
 }
 internal fun openCityViewer(
  p:PageStamp,photo:JSONObject,thumbnail:Bitmap?,cityPage:AlbumCityPage,nextPage:suspend (String)->AlbumCityPage,
 ) {
  val shown=pageAccess.value
  check(pageAccess.current(p)&&shown.screen in setOf(Screen.FOOTPRINT_CITY,Screen.ALBUM_DETAIL))
  fun matches(row:JSONObject)=row.optString("id")==photo.optString("id")&&
   row.optLong("revision")==photo.optLong("revision")&&row.optString("assetId")==photo.optString("assetId")
  if(shown.screen==Screen.ALBUM_DETAIL&&shown.entry?.let(::matches)!=true)return
  val sequence=if(cityPage.photos.any(::matches))cityPage
   else if(shown.screen==Screen.ALBUM_DETAIL)AlbumCityPage(listOf(photo),null)
   else return
  closeViewer()
  viewer.value=AlbumViewerSession(data,mediaFiles,pageAccess,pictures,privateReads,p,photo,thumbnail,sequence,nextPage)
 }
 internal fun captureViewerReturn(p:PageStamp,photo:JSONObject):AlbumViewerReturn {
  checkPage(p)
  val page=pageAccess.value
  check(page.screen in setOf(Screen.ALBUM,Screen.ALBUM_DETAIL)){"STALE_ALBUM_RETURN"}
  val session=checkNotNull(viewer.value){"ALBUM_VIEWER_CLOSED"}
  val selected=checkNotNull(session.state.value.let{it.photos.getOrNull(it.index)}){"STALE_ALBUM_RETURN"}
  check(session.page==p&&session.isCurrent(session.stamp())&&selected.getString("id")==photo.getString("id")&&selected.getLong("revision")==photo.getLong("revision")){"STALE_ALBUM_RETURN"}
  return AlbumViewerReturn(p.scope,checkedAlbumId(photo.getString("id")),albumString(photo,"photoDate").orEmpty(),photo.optString("datePrecision","unknown"),page.screen,page.id,page.filter)
 }
 internal fun bindViewerReturn(p:PageStamp,intent:AlbumViewerReturn){checkPage(p);check(pageAccess.value.stamp==p);viewerReturns.bind(pageAccess.value,intent)}
 internal fun takeViewerReturn(p:PageStamp):AlbumViewerReturn? {checkPage(p);return viewerReturns.take(pageAccess.value)}
 internal suspend fun restoreViewerReturn(p:PageStamp,intent:AlbumViewerReturn):Boolean {
  checkPage(p)
  if(!intent.matchesOrigin(pageAccess.value))return false
  try{
   val auth=data.pageSession(p.scope)
   val reply=data.api.call("GET",albumPath(intent.photoId),auth.token,current={pageAccess.current(p)&&intent.matchesOrigin(pageAccess.value)})
   checkPage(p)
   if(!intent.matchesOrigin(pageAccess.value))return false
   if(reply.status!=200){
    if(reply.status in missingPrivateRead){listReturn.invalidate(p.scope);privateReads.forget(p,albumPath(intent.photoId))}
    if(reply.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,reply.body),current={pageAccess.current(p)})
    if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(notice="这张照片暂时无法重新打开，请从纪念册重试。")
    return false
   }
   val photo=reply.body
   check(photo.getString("id")==intent.photoId&&photo.getLong("revision")>0){"ALBUM_RETURN_PHOTO_MISMATCH"}
   if(albumString(photo,"photoDate").orEmpty()!=intent.date||photo.optString("datePrecision","unknown")!=intent.precision)return false
   listReturn.merge(p.scope,intent.photoId,photo)
   val page=pageAccess.value
   pageAccess.value=page.copy(rows=page.rows.map{if(it.optString("id")==intent.photoId)JSONObject(photo.toString())else it},entry=if(page.screen==Screen.ALBUM_DETAIL)JSONObject(photo.toString())else page.entry)
   // Fresh GET authorizes this exact photo. The expired viewer and its decoded bytes are never reused.
   closeViewer();viewer.value=AlbumViewerSession(data,mediaFiles,pageAccess,pictures,privateReads,p,photo)
   return true
  }catch(e:CancellationException){throw e}catch(_:Exception){
   if(pageAccess.current(p)&&intent.matchesOrigin(pageAccess.value))pageAccess.value=pageAccess.value.copy(notice="暂时无法重新打开这张照片，请从纪念册重试。")
   return false
  }
 }
 fun closeViewer(){viewer.value?.close();viewer.value=null}
}
