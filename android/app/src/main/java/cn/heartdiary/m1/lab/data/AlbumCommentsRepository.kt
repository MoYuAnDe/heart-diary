package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp

import cn.heartdiary.m1.lab.CapturedResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

private val albumCommentIdPattern=Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private fun checkedAlbumCommentId(id:String)=id.also{require(albumCommentIdPattern.matches(it))}
internal fun albumCommentsPath(photoId:String,commentId:String?=null)=
 albumPath(photoId)+"/comments"+(commentId?.let{"/"+checkedAlbumCommentId(it)}?:"")

/** Validate canonical IDs exactly as the other album routes do, without permitting arbitrary paths. */
internal fun albumCommentApiPathAllowed(method:String,path:String):Boolean=runCatching{
 if(!path.startsWith("/api/v2/album/"))return@runCatching false
 val parts=path.removePrefix("/api/v2/album/").split('/')
 if(parts.size !in 2..3||parts[1]!="comments")return@runCatching false
 val photo=java.net.URLDecoder.decode(parts[0],"UTF-8")
 val id=parts.getOrNull(2)
 method in (if(id==null)listOf("GET","POST")else listOf("GET","PATCH","DELETE"))&&albumCommentsPath(photo,id)==path
}.getOrDefault(false)

internal data class AlbumComment(
 val id:String,val photoId:String,val role:String,val content:String,val createdAt:String,
 val revision:Long,val canEdit:Boolean,val canDelete:Boolean,val firstCaption:Boolean=false,val updatedAt:String=""
){
 fun ownEditable(roleKey:String)=role==roleKey&&canEdit
 fun ownDeletable(roleKey:String)=role==roleKey&&canDelete
}

internal data class AlbumCommentDraft(
 val id:String=UUID.randomUUID().toString(),val text:String="",val revision:Long?=null,
 val frozen:String?=null,val method:String?=null,val problem:String?=null,val unchanged:Boolean=false
)

internal data class AlbumCommentsView(
 val nonce:String="",val photoId:String="",val phase:String="LOADING",val loading:Boolean=false,
 val rows:List<AlbumComment> = emptyList(),
 val draft:AlbumCommentDraft=AlbumCommentDraft(),val draftReady:Boolean=false,val persisting:Boolean=false,
 val writing:Boolean=false,val leaving:Boolean=false,val message:String="",val review:AlbumComment?=null,
 val hasSnapshot:Boolean=false,val retryStaleDraft:Boolean=false
){
 val canCompose get()=draftReady&&phase in listOf("READY","REFRESHING","FAILED")
 val canEditText get()=canCompose&&draft.frozen==null&&!writing&&!leaving
 val canManage get()=canEditText&&!persisting&&draft.revision==null&&draft.text.isBlank()
}

/** Album comments are bound to a stable album photo ID, never an entry or a media asset ID.
 * Drafts use the existing account-encrypted Room cache. Network replies are page scoped;
 * a write is always persisted before dispatch and only an exact matching receipt retires it.
 */
internal class AlbumCommentsRepository internal constructor(private val data:PageData,private val pageAccess:PageAccess,private val privateReads:PrivateReads,private val trimComment:(String)->String,private val onPresence:(RequestStamp,String,Boolean)->Unit){
 private val draftsMutex=Mutex()
 private val readSlots=Semaphore(3)
 private var nonce=""
 private val photos=mutableMapOf<String,AlbumPhotoComments>()
 private val generation=MutableStateFlow(0L)
 val refreshes=generation.asStateFlow()
 private val profileState=MutableStateFlow<Map<String,JSONObject>>(emptyMap())
 val profiles=profileState.asStateFlow()

 fun forPhoto(p:PageStamp,photoId:String):AlbumPhotoComments{
  if(nonce!=p.nonce){nonce=p.nonce;photos.clear();profileState.value=emptyMap()}
  return photos.getOrPut(photoId){AlbumPhotoComments(data,pageAccess,privateReads,trimComment,p.nonce,photoId,draftsMutex,readSlots,onPresence)}
 }
 fun refresh(p:PageStamp){if(pageAccess.current(p)&&pageAccess.value.screen in setOf(Screen.ALBUM,Screen.ALBUM_DETAIL))generation.value++}
 suspend fun loadProfiles(p:PageStamp){
  fun active()=pageAccess.current(p)&&pageAccess.value.screen in setOf(Screen.ALBUM,Screen.ALBUM_DETAIL)
  fun show(j:JSONObject){
   if(!active())return
   val profiles=j.optJSONArray("profiles")?:return
   profileState.value=(0 until profiles.length()).map{profiles.getJSONObject(it)}
    .filter{it.optString("role") in listOf("peng","ping")}.associateBy{it.getString("role")}
  }
  if(!active()||p.scope.accountKey !in listOf("peng","ping"))return
  try{val r=privateReads.get(p,"/api/v2/couple",::active){show(it)};if(r.status==200)show(r.body)}
  catch(e:CancellationException){throw e}catch(_:Exception){/* Role names remain available. */}
 }
 suspend fun flushPending(p:PageStamp){
  if(nonce==p.nonce)try{for(photo in photos.values.toList())photo.flushPending(p)}
  catch(e:Exception){cancelLeaving(p);throw e}
 }
 fun cancelLeaving(p:PageStamp){if(nonce==p.nonce)photos.values.forEach{it.cancelLeaving(p)}}
}

internal class AlbumPhotoComments(
 private val data:PageData,private val pageAccess:PageAccess,private val privateReads:PrivateReads,private val trimComment:(String)->String,
 private val nonce:String,private val id:String,
 private val mutex:Mutex,private val readSlots:Semaphore,private val onPresence:(RequestStamp,String,Boolean)->Unit
){
 private val state=MutableStateFlow(AlbumCommentsView(nonce,id))
 val view=state.asStateFlow()
 private var editSequence=0L
 @Volatile private var readSequence=0L
 private var loadedGeneration:Long?=null
 private fun current(p:PageStamp,id:String=this.id)=id==this.id&&nonce==p.nonce&&pageAccess.current(p)&&
  pageAccess.value.screen in setOf(Screen.ALBUM,Screen.ALBUM_DETAIL)&&p.scope.accountKey in listOf("peng","ping")
 private fun visiblePhoto(p:PageStamp)=current(p)&&pageAccess.value.let{page->
  if(page.screen==Screen.ALBUM_DETAIL)page.entry?.optString("id")==id else page.rows.any{it.optString("id")==id}
 }
 private fun key(p:PageStamp)=PrivateDraftForms.albumCommentKey(p.scope.datasetEpoch,p.scope.deviceId)
 private fun decode(j:JSONObject)=AlbumCommentDraft(checkedAlbumCommentId(j.getString("id")),j.getString("text"),
  if(j.isNull("revision"))null else j.getLong("revision"),albumString(j,"frozen"),albumString(j,"method"),albumString(j,"problem"),j.optBoolean("unchanged"))
 private fun encode(f:AlbumCommentDraft)=JSONObject().put("id",f.id).put("text",f.text)
  .put("revision",f.revision?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL)
  .put("method",f.method?:JSONObject.NULL).put("problem",f.problem?:JSONObject.NULL).put("unchanged",f.unchanged)
 private fun decodeRow(j:JSONObject,photo:String,firstCaption:Boolean=false):AlbumComment{
  check(j.getString("photoId")==photo&&j.isNull("deletedAt"))
  val role=albumString(j,"role").orEmpty()
  check(role in listOf("peng","ping")||firstCaption&&role.isEmpty())
  return AlbumComment(checkedAlbumCommentId(j.getString("id")),photo,role,j.getString("content"),
   albumString(j,"createdAt").orEmpty(),j.getLong("revision").also{check(it>0)},j.optBoolean("canEdit"),j.optBoolean("canDelete"),firstCaption,albumString(j,"updatedAt").orEmpty())
 }
 private fun decodeRows(j:JSONObject,photo:String):List<AlbumComment>{
  check(j.getString("photoId")==photo)
  val array=j.getJSONArray("comments");val ids=mutableSetOf<String>()
  val rows=(0 until array.length()).map{decodeRow(array.getJSONObject(it),photo).also{row->check(ids.add(row.id))}}
  val first=if(j.has("captionComment"))j.optJSONObject("captionComment")?.let{decodeRow(it,photo,firstCaption=true)}
   else compatibleCaption(rows,photo)
  return ordered(if(first==null)rows else rows.filterNot{it.id==first.id}+first)
 }
 private fun compatibleCaption(rows:List<AlbumComment>,photo:String):AlbumComment?{
  val entry=pageAccess.value.entry?.takeIf{it.optString("id")==photo}?:return null
  val caption=albumString(entry,"caption")?.takeIf{it.isNotBlank()}?:return null
  val role=albumString(entry,"uploaderRole")?.takeIf{it in listOf("peng","ping")}.orEmpty()
  return rows.firstOrNull{it.role==role&&it.content==trimmed(caption)}?.copy(firstCaption=true)
   ?:AlbumComment("caption:$photo",photo,"",caption,"",1,false,false,true)
 }
 fun fallbackCaption(p:PageStamp):AlbumComment?=if(visiblePhoto(p)&&state.value.let{it.phase=="FAILED"&&!it.hasSnapshot})
  compatibleCaption(emptyList(),id) else null
 private fun ordered(rows:List<AlbumComment>)=rows.sortedWith(compareByDescending<AlbumComment>{it.firstCaption}.thenBy{
  runCatching{Instant.parse(it.createdAt)}.getOrDefault(Instant.MAX)
 }.thenBy{it.id})
 private suspend fun stored(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 private suspend fun save(p:PageStamp,id:String,draft:AlbumCommentDraft?,localRemoval:Boolean=false){
  check(current(p,id))
  val all=stored(p);check(current(p,id))
  val commentId=draft?.id?:state.value.draft.id
  val slot=PrivateDraftForms.albumCommentSlot(id,commentId)
  val legacy=all.optJSONObject(id)
  val storedSlot=if(legacy?.optString("id")==commentId||legacy==null&&!all.has(slot))id else slot
  if(localRemoval){
   check(!all.has(storedSlot)||data.deletePageDraft(p.scope,key(p),storedSlot,current={current(p,id)}))
   return
  }
  if(draft==null)all.remove(storedSlot)
  else if(draft.revision!=null||draft.frozen!=null||draft.text.isNotEmpty()||all.has(storedSlot))all.put(storedSlot,encode(draft))
  check(data.writePageCache(p.scope,key(p),all.toString(),current={current(p,id)}))
 }
 private fun restore(all:JSONObject):AlbumCommentDraft? {
  val selector=pageAccess.value.filter.takeIf{it.startsWith("comment-draft:")}?.substringAfter(':')
  val drafts=all.keys().asSequence().filter{PrivateDraftForms.albumCommentPhoto(it)==id}
   .mapNotNull{all.optJSONObject(it)}.toList()
  return if(selector!=null)drafts.firstOrNull{it.optString("id")==selector}?.let(::decode)
   else (drafts.firstOrNull{!it.isNull("frozen")}?:drafts.firstOrNull())?.let(::decode)
 }
 fun codePoints(value:String)=trimmed(value).let{it.codePointCount(0,it.length)}
 private fun trimmed(value:String)=trimComment(value)
 fun valid(f:AlbumCommentDraft)=codePoints(f.text) in 1..200

 suspend fun load(p:PageStamp,refresh:Boolean=false,generation:Long?=null){
  if(!visiblePhoto(p))return
  val ticket=mutex.withLock{
   if(!visiblePhoto(p))return
   if(!state.value.draftReady){
    try{
     val local=restore(stored(p))
     if(!current(p,id))return
     state.value=state.value.copy(draft=local?:AlbumCommentDraft(),draftReady=true)
    }catch(e:CancellationException){throw e}catch(_:Exception){
     if(current(p,id))state.value=state.value.copy(message="暂时无法读取这台设备上的留言草稿，请重新加载。")
    }
   }
   if(state.value.loading||!refresh&&state.value.phase=="READY"&&loadedGeneration==generation)return
   if(generation!=null)loadedGeneration=generation
   state.value=state.value.copy(loading=true,phase=if(state.value.phase in listOf("READY","FAILED")||state.value.rows.isNotEmpty())"REFRESHING"else"LOADING")
   ++readSequence
  }
  fun active()=visiblePhoto(p)&&readSequence==ticket
  try{
   val r=readSlots.withPermit{
    if(!active())return
    privateReads.get(p,albumCommentsPath(id),::active){cached->
     if(state.value.rows.isEmpty())runCatching{decodeRows(cached,id)}.getOrNull()?.let{rows->
      if(active())state.value=state.value.copy(rows=rows,phase="REFRESHING",hasSnapshot=true)
     }
    }
   }
   if(!active())return
   if(r.status==200){
    val rows=decodeRows(r.body,id)
    state.value=state.value.copy(rows=rows,phase="READY",loading=false,hasSnapshot=true)
    onPresence(p.scope,id,rows.any{it.content.isNotBlank()})
   }
   else{
    val denied=r.status in missingPrivateRead
    state.value=state.value.copy(rows=if(denied)emptyList()else state.value.rows,
     phase=if(denied)"UNAVAILABLE"else"FAILED",loading=false)
   }
  }catch(e:CancellationException){
   if(current(p)&&readSequence==ticket&&state.value.loading)state.value=state.value.copy(loading=false,phase="FAILED")
   throw e
  }catch(_:Exception){if(current(p)&&readSequence==ticket)state.value=state.value.copy(loading=false,phase="FAILED")}
  finally{if(current(p)&&readSequence==ticket&&state.value.loading)state.value=state.value.copy(loading=false,phase="FAILED")}
 }

 fun editVisible(p:PageStamp,text:String):Long?{
  val v=state.value
  if(!visiblePhoto(p)||!v.canEditText)return null
  state.value=v.copy(draft=v.draft.copy(text=text,unchanged=false),persisting=true)
  return ++editSequence
 }
 suspend fun persistEdit(p:PageStamp,seq:Long)=mutex.withLock{
  if(!current(p)||seq!=editSequence)return@withLock
  val v=state.value
  save(p,v.photoId,v.draft)
  if(current(p)&&seq==editSequence)state.value=state.value.copy(persisting=false,message="")
 }
 suspend fun flushPending(p:PageStamp){
  if(!current(p))return
  state.value=state.value.copy(leaving=true)
  try{mutex.withLock{
   if(!current(p))return@withLock
   val v=state.value
   if(v.persisting){save(p,v.photoId,v.draft);if(current(p))state.value=state.value.copy(persisting=false)}
  }}catch(e:Exception){cancelLeaving(p);throw e}
 }
 fun cancelLeaving(p:PageStamp){if(current(p))state.value=state.value.copy(leaving=false)}

 suspend fun startEdit(p:PageStamp,shown:AlbumComment)=mutex.withLock{
  val v=state.value
  if(!visiblePhoto(p)||!v.canManage||!shown.ownEditable(p.scope.accountKey)||shown !in v.rows)return@withLock
  val f=AlbumCommentDraft(shown.id,shown.content,shown.revision,unchanged=true)
  save(p,v.photoId,f)
  if(current(p)){editSequence++;state.value=state.value.copy(draft=f,message="")}
 }
 suspend fun cancelEdit(p:PageStamp)=mutex.withLock{
  val v=state.value
  if(!current(p)||v.draft.revision==null||v.draft.frozen!=null||v.writing||v.leaving)return@withLock
  save(p,v.photoId,null,localRemoval=true)
  if(current(p)){editSequence++;state.value=state.value.copy(draft=AlbumCommentDraft(),persisting=false,message="",review=null)}
 }

 private fun freeze(p:PageStamp,f:AlbumCommentDraft,method:String):AlbumCommentDraft{
  val payload=when(method){
   "DELETE"->JSONObject().put("confirm","这个操作无法撤销。")
   "POST"->JSONObject().put("commentId",f.id).put("content",trimmed(f.text))
   else->JSONObject().put("content",trimmed(f.text))
  }
  val wire=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId)
   .put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload)
  return f.copy(frozen=wire.toString(),method=method)
 }
 private fun acknowledgement(status:Int,body:JSONObject,id:String,f:AlbumCommentDraft)=
  originalReceiptDecision(status,body,"album_comment",f.id,(f.revision?:0)+1)=="ACK"&&body.optJSONObject("result")?.optString("photoId")==id
 private fun ownsCommand(p:PageStamp,id:String,f:AlbumCommentDraft)=current(p,id)&&state.value.draft.frozen==f.frozen
 private suspend fun acknowledge(p:PageStamp,id:String,f:AlbumCommentDraft):Boolean=mutex.withLock{
  if(!ownsCommand(p,id,f))return@withLock false
  // Retire earlier reads before forgetting the listing; no stale snapshot after a known write.
  readSequence++
  state.value=state.value.copy(loading=false)
  privateReads.forget(p,albumCommentsPath(id))
  privateReads.forgetAlbumPages(p)
  if(state.value.rows.any{it.id==f.id&&it.firstCaption})privateReads.forget(p,albumPath(id))
  if(!ownsCommand(p,id,f))return@withLock false
  save(p,id,null)
  if(!ownsCommand(p,id,f))return@withLock false
  editSequence++;readSequence++
  val v=state.value
  val old=v.rows.find{it.id==f.id}
  val retained=v.rows.filterNot{it.id==f.id}
  // The receipt proves content and revision, but not the server's clock. Omit time until the reread.
  val confirmed=if(f.method=="DELETE")retained else ordered(retained+AlbumComment(
   f.id,id,p.scope.accountKey,trimmed(f.text),old?.createdAt.orEmpty(),(f.revision?:0)+1,true,true,old?.firstCaption==true))
  state.value=v.copy(draft=AlbumCommentDraft(),writing=false,persisting=false,loading=false,
   rows=confirmed,message="",review=null)
  onPresence(p.scope,id,confirmed.any{it.content.isNotBlank()})
  true
 }

 /** Deletion takes the exact row shown in the confirmation, not a freshly rebased revision. */
 suspend fun submit(p:PageStamp,deleting:AlbumComment?=null){
  val (id,f,unlinkedRetry)=mutex.withLock{
   val v=state.value
   if(!visiblePhoto(p)||!v.canCompose||v.writing||v.leaving||v.draft.problem!=null&&!v.retryStaleDraft)return
   val original=v.draft
   val command=if(deleting!=null){
    if(!v.canManage||!deleting.ownDeletable(p.scope.accountKey)||deleting !in v.rows)return
    freeze(p,AlbumCommentDraft(deleting.id,deleting.content,deleting.revision),"DELETE")
   }else if(original.frozen!=null)original else {
    if(!valid(original))return
    freeze(p,original,if(original.revision==null)"POST"else"PATCH")
   }
   // Gate rapid input and double taps synchronously before Room suspends.
   state.value=v.copy(writing=true,message="",review=null)
   try{save(p,v.photoId,command)}catch(e:Exception){if(current(p))state.value=state.value.copy(writing=false);throw e}
   if(!current(p))return
   editSequence++
   state.value=state.value.copy(draft=command,writing=true,persisting=false,retryStaleDraft=false)
   Triple(v.photoId,command,v.retryStaleDraft)
  }
  try{
   val wire=checkNotNull(f.frozen)
   originalOperation(p,wire,f.revision)
   val method=checkNotNull(f.method)
   val path=albumCommentsPath(id,if(method=="POST")null else f.id)
   val session=data.pageSession(p.scope)
   val slot=PrivateDraftForms.albumCommentSlot(id,f.id)
   val association=if(unlinkedRetry)null else data.preparePrivateFormSubmission(p.scope,key(p),slot)
   val reply=data.api.call(method,path,session.token,wire,draftSubmission=association,current={ownsCommand(p,id,f)})
   if(!ownsCommand(p,id,f))return
   if(acknowledgement(reply.status,reply.body,id,f)){if(acknowledge(p,id,f))load(p,refresh=true);return}
   mutex.withLock{
    if(!ownsCommand(p,id,f))return@withLock
    val code=reply.body.optString("code")
    val definitive=reply.status in listOf(400,403,404,409,410,412,426)&&code.isNotBlank()
    val next=if(definitive)f.copy(problem=code)else f
    if(definitive)save(p,id,next)
    if(ownsCommand(p,id,f))state.value=state.value.copy(draft=next,message=if(definitive)
     "这次操作未完成，本机内容已保留。请先核对结果。" else "暂时无法确认留言操作结果，可以重试同一操作。")
   }
   if(reply.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,reply.body),current={ownsCommand(p,id,f)})
  }catch(e:CancellationException){throw e}catch(_:Exception){
   if(ownsCommand(p,id,f))state.value=state.value.copy(message="暂时无法确认留言操作结果，可以重试同一操作。")
  }finally{if(ownsCommand(p,id,f))state.value=state.value.copy(writing=false)}
 }

 /** Never unfreeze an uncertain request on an empty receipt alone. Known revision conflicts
  * require viewing the current own row and explicitly resuming; this does not send a write.
  */
 suspend fun verifyOriginal(p:PageStamp){
  val (id,f)=mutex.withLock{
   val v=state.value
   if(!current(p)||v.writing||v.leaving||v.draft.frozen==null)return
   state.value=v.copy(writing=true,review=null,retryStaleDraft=false)
   v.photoId to v.draft
  }
  try{
   val op=runCatching{originalOperation(p,checkNotNull(f.frozen),f.revision)}.getOrNull()
   if(op==null){if(ownsCommand(p,id,f))state.value=state.value.copy(message="请恢复原账号、设备绑定或资料空间后核对。原稿已保留。");return}
   val session=data.pageSession(p.scope)
   val result=data.api.call("GET","/api/v1/operations/$op",session.token)
   if(!ownsCommand(p,id,f))return
   if(acknowledgement(result.status,result.body,id,f)&&f.problem!="IDEMPOTENCY_MISMATCH"){if(acknowledge(p,id,f))load(p,refresh=true);return}
   if(result.status==401){data.applyUnauthorized(CapturedResponse(p.scope,401,result.body),current={ownsCommand(p,id,f)});return}
   val absent=result.status==404&&result.body.optString("code")=="NOT_FOUND"
   var review:AlbumComment?=null
   var retryStaleDraft=false
   if(absent&&f.problem in setOf("REVISION_CONFLICT","DRAFT_REVISION_REQUIRED","DRAFT_ALREADY_SUBMITTED")){
    val row=data.api.call("GET",albumCommentsPath(id,f.id),session.token)
    val own=if(row.status==200&&row.body.isNull("deletedAt"))decodeRow(row.body,id).takeIf{it.id==f.id&&it.ownEditable(p.scope.accountKey)}else null
    review=own?.takeIf{it.revision!=f.revision}
    retryStaleDraft=f.problem=="DRAFT_REVISION_REQUIRED"&&(f.revision!=null&&own?.revision==f.revision||
     f.revision==null&&row.status==404&&row.body.optString("code")=="NOT_FOUND"&&state.value.hasSnapshot&&state.value.phase=="READY")
    if(row.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,row.body),current={ownsCommand(p,id,f)})
   }
   if(ownsCommand(p,id,f))state.value=state.value.copy(review=review,retryStaleDraft=retryStaleDraft,message=when{
    review!=null->"对方设备上的版本已变化，请先核对当前内容。"
    retryStaleDraft->"未找到原操作的回执，可以重试同一操作。"
    f.problem in setOf("DATASET_CHANGED","DEVICE_MISMATCH","FORBIDDEN")->"请恢复原账号、设备绑定或资料空间后核对。"
    result.status==200->"回执与本机原操作不一致，原稿已保留。"
    absent->"没有找到上次操作的回执，本机内容与原操作仍保留。"
    else->"暂时无法核对结果，本机内容与原操作仍保留。"
   })
  }catch(e:CancellationException){throw e}catch(_:Exception){
   if(ownsCommand(p,id,f))state.value=state.value.copy(message="暂时无法核对结果，本机内容与原操作仍保留。")
  }finally{if(ownsCommand(p,id,f))state.value=state.value.copy(writing=false)}
 }
 suspend fun acceptReview(p:PageStamp,shown:AlbumComment,useServer:Boolean=false):Boolean=mutex.withLock{
  val v=state.value;val f=v.draft
  if(!current(p)||v.writing||v.leaving||v.review!=shown||
   f.id!=shown.id||!shown.ownEditable(p.scope.accountKey))return@withLock false
  val op=originalOperation(p,checkNotNull(f.frozen),f.revision)
  val auth=data.pageSession(p.scope)
  val receipt=data.api.call("GET","/api/v1/operations/$op",auth.token,current={ownsCommand(p,v.photoId,f)})
  if(!ownsCommand(p,v.photoId,f)||receipt.status!=404||receipt.body.optString("code")!="NOT_FOUND")return@withLock false
  val latest=data.api.call("GET",albumCommentsPath(v.photoId,f.id),auth.token,current={ownsCommand(p,v.photoId,f)})
  if(!ownsCommand(p,v.photoId,f))return@withLock false
  if(latest.status!=200||!latest.body.isNull("deletedAt")||decodeRow(latest.body,v.photoId)!=shown){
   state.value=state.value.copy(review=null,message="共享留言再次变化，请重新核对。")
   return@withLock false
  }
  if(useServer){
   withContext(NonCancellable){
    val verified=f.copy(frozen=null,problem=null)
    save(p,v.photoId,verified)
    try{save(p,v.photoId,verified,localRemoval=true)}catch(e:Exception){if(ownsCommand(p,v.photoId,f))save(p,v.photoId,f);throw e}
   }
   if(current(p)){editSequence++;state.value=state.value.copy(draft=AlbumCommentDraft(),review=null,message="已保留服务端留言")}
   return@withLock true
  }
  val next=AlbumCommentDraft(f.id,if(f.method=="DELETE")shown.content else f.text,shown.revision)
  save(p,v.photoId,next)
  if(current(p)){editSequence++;state.value=state.value.copy(draft=next,review=null,message="已保留本机修改，尚未发送。")}
  true
 }
 fun dismissReview(p:PageStamp){if(current(p))state.value=state.value.copy(review=null)}
}
