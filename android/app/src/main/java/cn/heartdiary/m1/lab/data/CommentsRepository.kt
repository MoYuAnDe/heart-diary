package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID

data class CommentForm(val id:String="",val text:String="",val stickerId:String="",val moodOptionId:String="",val entryId:String="",val revision:Long?=null,val frozen:String?=null,val method:String="PUT",val phase:String="EDIT",val message:String="",val remote:JSONObject?=null,val pending:Boolean=false,val leaving:Boolean=false,val problem:String?=null,val checked:Boolean=false)
internal data class DetailCommentAction(val id:String,val delete:Boolean,val composer:CommentForm)
internal data class DetailComments(val nonce:String="",val entryId:String="",val rows:List<JSONObject> = emptyList(),val phase:String="LOADING",val draftPhase:String="LOADING",val savedId:String?=null,val action:DetailCommentAction?=null)
internal data class InlineCommentScope(val page:PageStamp,val entryId:String)
internal const val COMMENT_DRAFT_SAVE_FAILED="暂时无法保存本机草稿，输入仍然保留。"
fun checkedCommentId(id:String)=id.also{require(it.length in 1..160&&it.none{c->c=='/'||c=='\\'||c.isISOControl()})}
fun commentPath(id:String)="/api/v2/entry-comments/"+java.net.URLEncoder.encode(checkedCommentId(id),"UTF-8").replace("+","%20")

internal object CommentFormRuntimeProbe {
 @Volatile var beforePersist:(suspend (PageStamp)->Unit)?=null
 @Volatile var beforeReply:(suspend (PageStamp)->Unit)?=null
 suspend fun persist(p:PageStamp){if(BuildConfig.DEBUG)beforePersist?.invoke(p)}
 suspend fun reply(p:PageStamp){if(BuildConfig.DEBUG)beforeReply?.invoke(p)}
}

/** Encrypted PageCache only; no Room migration and no diary outbox changes. */
class CommentsRepository internal constructor(private val data:PageData,private val pageAccess:PageAccess,private val privateReads:PrivateReads,private val refreshCatalogs:suspend (PageStamp,Boolean)->Unit,private val catalogSelectionRejected:(PageStamp)->Unit,
 private val mutex:Mutex=Mutex(),private val inlineScope:InlineCommentScope?=null) {
 val state=MutableStateFlow(CommentForm())
 internal val detail=MutableStateFlow(DetailComments())
 // Every card persists into the same encrypted map. Child sessions must share
 // this mutex, otherwise concurrent edits can overwrite a sibling's draft.
 private val inlineSessions=linkedMapOf<InlineCommentScope,CommentsRepository>()
 internal fun inline(p:PageStamp,entryId:String,visible:()->Boolean):CommentsRepository {
  check(inlineScope==null&&pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.HOME,Screen.STORIES)&&visible()){"STALE_INLINE_COMMENT_CARD"}
  val scope=InlineCommentScope(p,checkedCommentId(entryId))
  return inlineSessions.getOrPut(scope){CommentsRepository(data,pageAccess,privateReads,refreshCatalogs,catalogSelectionRejected,mutex,scope)}
 }
 private fun inlineCurrent(p:PageStamp)=inlineScope?.let{it.page==p&&pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.HOME,Screen.STORIES)}==true
 private fun activeInline(p:PageStamp)=inlineSessions.filterKeys{it.page==p}.values.toList()
 internal fun clearInline(){inlineSessions.clear()}
 private var editSequence=0L
 private var newEditor:Pair<String,String>?=null
 private var detailRead=0L
 private fun key(p:PageStamp)="comments-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun checkPage(p:PageStamp){check(if(inlineScope!=null)inlineCurrent(p)else pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.OURS,Screen.COMMENTS,Screen.COMMENT_EDITOR,Screen.DETAIL)){"STALE_COMMENT_PAGE"}}
 private fun currentDetail(p:PageStamp,id:String)=if(inlineScope!=null)inlineCurrent(p)&&inlineScope.entryId==id else pageAccess.current(p)&&pageAccess.value.let{it.screen==Screen.DETAIL&&it.id==id}
 private fun formCurrent(p:PageStamp,f:CommentForm)=pageAccess.current(p)&&pageAccess.value.let{page->
  f.id.isNotEmpty()&&if(inlineScope!=null||page.screen==Screen.DETAIL)currentDetail(p,f.entryId)&&detail.value.let{it.nonce==p.nonce&&it.entryId==f.entryId&&it.draftPhase=="READY"&&(it.action==null||it.action.id==f.id)}
  else page.screen==Screen.COMMENT_EDITOR&&page.id==f.id
 }
 private fun encode(f:CommentForm)=JSONObject().put("id",f.id).put("text",f.text).put("stickerId",f.stickerId).put("moodOptionId",f.moodOptionId).put("entryId",f.entryId).put("revision",f.revision?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL).put("method",f.method).put("phase",f.phase).put("message",f.message).put("remote",f.remote?:JSONObject.NULL).put("problem",f.problem?:JSONObject.NULL)
 private fun decode(j:JSONObject)=CommentForm(id=checkedCommentId(j.getString("id")),text=j.optString("text"),stickerId=j.optString("stickerId"),moodOptionId=j.optString("moodOptionId"),entryId=j.optString("entryId"),revision=if(j.isNull("revision"))null else j.getLong("revision"),frozen=if(j.isNull("frozen"))null else j.getString("frozen"),method=j.optString("method","PUT"),phase=j.optString("phase","EDIT"),message=j.optString("message"),remote=j.optJSONObject("remote"),problem=j.optString("problem").takeIf{!j.isNull("problem")&&it.isNotBlank()})
 suspend fun loadList(p:PageStamp){
  checkPage(p);val entry=pageAccess.value.id?.let(::checkedCommentId);val drafts=drafts(p)
  pageAccess.value=pageAccess.value.copy(phase="READY",busy=entry!=null,panel=JSONObject().put("drafts",JSONArray(drafts)))
  if(entry==null)return
  try{val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/entries/$entry/comments",a.token);checkPage(p)
   if(r.status==200){check(r.body.getString("entryId")==entry);val rows=r.body.getJSONArray("comments").let{ar->(0 until ar.length()).map{ar.getJSONObject(it).also{j->check(j.getString("entryId")==entry)}}};pageAccess.value=pageAccess.value.copy(rows=rows,notice="")}
   else {val invisible=r.status in listOf(403,404)||(r.status==409&&r.body.optString("code")=="ENTRY_DELETED");pageAccess.value=pageAccess.value.copy(rows=if(invisible)emptyList()else pageAccess.value.rows,notice=if(invisible)"原日记或共享留言已不可读；本机原稿仍可打开"else"共享留言暂不可读（${r.status}）；本机原稿仍可打开");if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}
   refreshCatalogs(p,false)
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(notice="共享留言读取未确认；本机原稿仍保留",catalogPhase=if(pageAccess.value.catalogs==null)"NETWORK_ERROR"else pageAccess.value.catalogPhase)}finally{if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(busy=false)}
 }
 internal suspend fun loadDetail(p:PageStamp,refresh:Boolean=false){
  val entry=inlineScope?.entryId?:pageAccess.value.id?:return
  if(!currentDetail(p,entry))return
  checkedCommentId(entry)
  if(detail.value.nonce!=p.nonce)detail.value=DetailComments(nonce=p.nonce,entryId=entry)
  if(p.scope.accountKey in listOf("peng","ping")&&detail.value.draftPhase!="READY"){
   try{mutex.withLock {
    if(!currentDetail(p,entry)||detail.value.draftPhase=="READY")return@withLock
    val forms=drafts(p).filter{it.optString("entryId")==entry&&it.isNull("revision")&&
     (it.optString("text").isNotBlank()||it.optString("stickerId").isNotBlank()||it.optString("moodOptionId").isNotBlank()||!it.isNull("frozen"))}
    val unfinished=(forms.lastOrNull{!it.isNull("frozen")}?:forms.lastOrNull())?.let(::decode)
    if(!currentDetail(p,entry))return@withLock
    editSequence++
    state.value=unfinished?.let{it.copy(phase=if(it.phase in listOf("SENDING","AUTH_REQUIRED"))if(it.frozen!=null)"PENDING"else"EDIT" else it.phase)}?:newInline(entry)
    detail.value=detail.value.copy(draftPhase="READY")
   }}catch(e:CancellationException){throw e}catch(_:Exception){
    if(currentDetail(p,entry))detail.value=detail.value.copy(draftPhase="FAILED")
   }
  }
  if(!currentDetail(p,entry)||(!refresh&&detail.value.phase=="READY"))return
  val ticket=++detailRead
  fun active()=currentDetail(p,entry)&&detailRead==ticket&&detail.value.nonce==p.nonce
  detail.value=detail.value.copy(phase=if(detail.value.phase=="READY"||detail.value.rows.isNotEmpty())"REFRESHING"else"LOADING")
  try{
   fun readRows(j:JSONObject):List<JSONObject>{
    check(j.getString("entryId")==entry)
    val items=j.getJSONArray("comments");val ids=mutableSetOf<String>()
    return (0 until items.length()).map{i->items.getJSONObject(i).also{row->
     check(row.getString("entryId")==entry&&ids.add(checkedCommentId(row.getString("id"))))
    }}
   }
   val r=privateReads.get(p,"/api/v2/entries/$entry/comments",::active){if(detail.value.rows.isEmpty())detail.value=detail.value.copy(rows=readRows(it),phase="REFRESHING")}
   if(!active())return
   if(r.status==200){
    val rows=readRows(r.body)
    if(active())detail.value=detail.value.copy(rows=rows,phase="READY")
    if(active()&&pageAccess.value.catalogPhase=="IDLE"&&rows.any{listOf("stickerId","moodOptionId").any{k->!it.isNull(k)&&it.optString(k).isNotBlank()}})refreshCatalogs(p,false)
   }else{
    val denied=r.status in missingPrivateRead
    detail.value=detail.value.copy(rows=if(denied)emptyList()else detail.value.rows,phase=if(denied)"UNAVAILABLE"else"FAILED")
    if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))
   }
  }catch(e:CancellationException){if(active()&&detail.value.phase in listOf("LOADING","REFRESHING"))detail.value=detail.value.copy(phase="FAILED");throw e}
  catch(_:Exception){if(active())detail.value=detail.value.copy(phase="FAILED")}
 }
 private fun newInline(entry:String)=CommentForm(id=UUID.randomUUID().toString(),entryId=entry)
 internal suspend fun submitDetail(p:PageStamp,displayedId:String){
  val original=state.value
  if(detail.value.action!=null||detail.value.phase=="UNAVAILABLE"||!formCurrent(p,original)||original.id!=displayedId||original.pending||original.leaving||
   original.phase !in listOf("EDIT","PENDING")||original.frozen==null&&!valid(original))return
  submit(p,expectedId=displayedId)
  val saved=state.value
  if(!formCurrent(p,saved)||saved.id!=original.id||saved.phase!="SAVED")return
  detail.value=detail.value.copy(savedId=saved.id)
  state.value=newInline(original.entryId)
  loadDetail(p,refresh=true)
 }
 private fun sharedForm(j:JSONObject)=CommentForm(id=j.getString("id"),text=j.optString("content").takeUnless{it=="null"}.orEmpty(),
  stickerId=j.optString("stickerId").takeUnless{it=="null"}.orEmpty(),moodOptionId=j.optString("moodOptionId").takeUnless{it=="null"}.orEmpty(),
  entryId=j.getString("entryId"),revision=j.getLong("revision"),phase=if(!j.isNull("deletedAt"))"REMOTE_DELETED"else"EDIT",remote=j)
 private fun resumable(f:CommentForm)=f.copy(phase=when(f.phase){
  "SENDING","AUTH_REQUIRED"->if(f.frozen!=null)"PENDING"else"EDIT";else->f.phase
 },message=f.message.ifBlank{"本机未完成的修改已保留；请核对后继续"},checked=false)
 internal suspend fun openDetailAction(p:PageStamp,id:String,delete:Boolean=false)=mutex.withLock {
  checkPage(p)
  val shown=detail.value
  val original=state.value
  if(shown.nonce!=p.nonce||shown.phase!="READY"||shown.action!=null||!formCurrent(p,original)||original.leaving||
   original.phase in listOf("SENDING","SAVED","DELETED")||!currentDetail(p,shown.entryId))return@withLock
  val row=shown.rows.firstOrNull{it.optString("id")==id}?:return@withLock
  check(p.scope.accountKey in listOf("peng","ping")&&row.optString("role")==p.scope.accountKey&&row.isNull("deletedAt"))
  check(row.optBoolean(if(delete)"canDelete"else"canEdit"))
  state.value=original.copy(leaving=true)
  try{
   val composer=original.copy(pending=false,leaving=false)
   if(original.pending||original.message==COMMENT_DRAFT_SAVE_FAILED)save(p,composer,publish=false)
   val cached=all(p).optJSONObject(id)?.let(::decode)?.takeIf{it.entryId==shown.entryId&&it.revision!=null&&it.phase !in listOf("SAVED","DELETED")}
   if(!currentDetail(p,shown.entryId))return@withLock
   editSequence++
   state.value=cached?.let(::resumable)?:sharedForm(row)
   detail.value=detail.value.copy(action=DetailCommentAction(id,delete,composer))
  }catch(e:Exception){if(currentDetail(p,shown.entryId))state.value=original;throw e}
 }
 internal suspend fun closeDetailAction(p:PageStamp,id:String):Unit=mutex.withLock {
  val active=detail.value.action?:return@withLock
  val f=state.value
  if(active.id!=id||!formCurrent(p,f)||f.id!=id||f.phase=="SENDING")return@withLock
  state.value=f.copy(leaving=true)
  try{
   if(f.pending||f.message==COMMENT_DRAFT_SAVE_FAILED)save(p,f.copy(pending=false,leaving=false),publish=false)
   if(!formCurrent(p,f))return@withLock
   editSequence++
   state.value=active.composer
   detail.value=detail.value.copy(action=null)
  }catch(e:Exception){if(formCurrent(p,f))state.value=f;throw e}
 }
 internal suspend fun submitDetailAction(p:PageStamp,id:String,delete:Boolean=false){
  val f=state.value
  if(detail.value.action?.id!=id||!formCurrent(p,f)||f.id!=id||f.pending||f.leaving||
   f.phase !in listOf("EDIT","PENDING"))return
  submit(p,delete=delete,expectedId=id)
  val saved=state.value
  if(detail.value.action?.id!=id||!formCurrent(p,saved)||saved.id!=id||saved.phase !in listOf("SAVED","DELETED"))return
  val revision=checkNotNull(saved.revision)
  // The receipt already confirms these fields. Update the row in place before
  // revalidating, without moving the reader or guessing the server's timestamps.
  detail.value=detail.value.copy(rows=detail.value.rows.mapNotNull{row->
   if(row.optString("id")!=id||row.optLong("revision")>=revision)row
   else if(saved.phase=="DELETED")null
   else JSONObject(row.toString()).put("content",trimmed(saved.text)).put("revision",revision)
    .put("stickerId",saved.stickerId.ifBlank{null}?:JSONObject.NULL).put("moodOptionId",saved.moodOptionId.ifBlank{null}?:JSONObject.NULL)
  })
  closeDetailAction(p,id)
  loadDetail(p,refresh=true)
 }
 private suspend fun all(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p),id){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  removeLocalForm(data,pageAccess,p,key(p),id){editSequence++;if(state.value.id==id)state.value=CommentForm()}
 }
 private suspend fun save(p:PageStamp,f:CommentForm,publish:Boolean=true){
  checkPage(p);val forms=all(p);checkPage(p)
  // An authoritative ACK retires only the local completed form. Shared history
  // stays on the server; every unfinished draft and frozen request stays here.
  for(id in forms.keys().asSequence().toList())if(forms.getJSONObject(id).optString("phase") in listOf("SAVED","DELETED"))forms.remove(id)
  if(f.phase in listOf("SAVED","DELETED"))forms.remove(f.id)else forms.put(f.id,encode(f))
  check(data.writePageCache(p.scope,key(p),forms.toString(),current={pageAccess.current(p)}))
  if(publish&&pageAccess.current(p))state.value=f
 }
 suspend fun drafts(p:PageStamp):List<JSONObject>{checkPage(p);val forms=all(p);checkPage(p);return forms.keys().asSequence().map{forms.getJSONObject(it)}.filter{it.optString("phase") !in listOf("SAVED","DELETED")}.toList()}
 suspend fun load(p:PageStamp,id:String)=mutex.withLock {
  checkPage(p);val cached=all(p).optJSONObject(id)?.let(::decode);checkPage(p)
  if(cached==null&&newEditor==(p.scope.scopeNonce to id)&&state.value.id==id&&state.value.phase=="EDIT"&&state.value.revision==null){
   state.value=state.value.copy(leaving=false)
   return@withLock true
  }
  if(cached!=null&&cached.phase !in listOf("SAVED","DELETED")){
   state.value=resumable(cached)
   if(cached.revision!=null&&cached.remote==null&&cached.frozen==null&&cached.phase=="EDIT")try{
    val auth=data.pageSession(p.scope)
    val result=data.api.call("GET",commentPath(id),auth.token)
    checkPage(p)
    if(result.status==200&&result.body.optString("id")==id&&result.body.optString("entryId")==cached.entryId)
     save(p,state.value.copy(remote=result.body))
    if(result.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,result.body),current={pageAccess.current(p)})
   }catch(e:CancellationException){throw e}catch(_:Exception){checkPage(p)}
   return@withLock true
  }
  val a=data.pageSession(p.scope);val r=data.api.call("GET",commentPath(id),a.token);checkPage(p)
  if(r.status!=200){if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body));if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404->"NOT_FOUND";409,412->"CHANGED";else->"NETWORK_ERROR"});return@withLock false};val j=r.body;check(j.getString("id")==id)
  state.value=sharedForm(j)
  true
 }
 suspend fun create(p:PageStamp):String=mutex.withLock {checkPage(p);check(p.scope.accountKey in listOf("peng","ping"));val fresh=CommentForm(id=UUID.randomUUID().toString(),entryId=checkNotNull(pageAccess.value.id));save(p,fresh);newEditor=p.scope.scopeNonce to fresh.id;fresh.id}
 fun canEdit(p:PageStamp,f:CommentForm)=if(f.revision==null)p.scope.accountKey in listOf("peng","ping")else f.remote?.optBoolean("canEdit")==true
 /** Called synchronously from the UI before any coroutine launch, so IME never sees an old value. */
 fun editVisible(p:PageStamp,text:String?=null,stickerId:String?=null,moodOptionId:String?=null):Long? {
  val f=state.value;if(!formCurrent(p,f)||!canEdit(p,f)||f.phase!="EDIT"||f.leaving||f.frozen!=null)return null
  state.value=f.copy(text=text?:f.text,stickerId=stickerId?:f.stickerId,moodOptionId=moodOptionId?:f.moodOptionId,phase="EDIT",message="正在暂存本机…",pending=true)
  return ++editSequence
 }
 suspend fun persistEdit(p:PageStamp,sequence:Long)=mutex.withLock {
  checkPage(p);if(sequence!=editSequence)return@withLock
  val shown=state.value;if(!formCurrent(p,shown))return@withLock
  check(shown.frozen==null);CommentFormRuntimeProbe.persist(p);checkPage(p)
  try{save(p,shown.copy(pending=false),publish=false)}
  catch(e:CancellationException){throw e}
  catch(e:Exception){if(formCurrent(p,shown)&&sequence==editSequence)state.value=state.value.copy(message=COMMENT_DRAFT_SAVE_FAILED);throw e}
  if(pageAccess.current(p)&&sequence==editSequence)state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")
 }
 internal suspend fun retryEditPersistence(p:PageStamp,id:String){
  val f=state.value
  if(f.id==id&&formCurrent(p,f)&&f.frozen==null&&f.pending)persistEdit(p,editSequence)
 }
 /** Keep the old nonce valid until its last visible snapshot is durable, then navigation may leave. */
 suspend fun flushPending(p:PageStamp){
  if(inlineScope==null&&pageAccess.value.screen in listOf(Screen.HOME,Screen.STORIES)){
   check(pageAccess.current(p)){"STALE_COMMENT_PAGE"}
   try{for(session in activeInline(p))session.flushPending(p)}catch(e:Exception){cancelLeaving(p);throw e}
   return
  }
  checkPage(p);if(!formCurrent(p,state.value))return
  state.value=state.value.copy(leaving=true)
  // Frozen commands are already durable; do not hold navigation behind network.
  if(!state.value.pending&&state.value.message!=COMMENT_DRAFT_SAVE_FAILED)return
  try{mutex.withLock {
   checkPage(p);state.value=state.value.copy(leaving=true)
   if(state.value.pending||state.value.message==COMMENT_DRAFT_SAVE_FAILED){val latest=state.value;save(p,latest.copy(pending=false),publish=false);checkPage(p);state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")}
  }}catch(e:Exception){cancelLeaving(p);throw e}
 }
 fun cancelLeaving(p:PageStamp){for(session in activeInline(p))session.cancelLeaving(p);if(formCurrent(p,state.value))state.value=state.value.copy(leaving=false)}
 // ECMAScript trim whitespace, including FEFF; NEL is deliberately not whitespace.
 fun trimmed(text:String)=text.trim { it in "\u0009\u000a\u000b\u000c\u000d\u0020\u00a0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u2028\u2029\u202f\u205f\u3000\ufeff" }
 fun codePoints(text:String)=trimmed(text).let{it.codePointCount(0,it.length)}
 fun valid(f:CommentForm)=codePoints(f.text)<=200&&(trimmed(f.text).isNotEmpty()||f.stickerId.isNotBlank())
 private fun deliveryCurrent(p:PageStamp,f:CommentForm)=formCurrent(p,f)&&state.value.id==f.id&&state.value.entryId==f.entryId&&state.value.frozen==f.frozen
 private fun original(p:PageStamp,f:CommentForm):String {
  val wire=checkNotNull(f.frozen)
  val id=originalOperation(p,wire,f.revision)
  val payload=JSONObject(wire).getJSONObject("payload")
  check(payload.getString("entryId")==f.entryId&&when(f.method){
   "POST"->f.revision==null&&payload.getString("commentId")==f.id
   "PUT","DELETE"->f.revision!=null
   else->false
  })
  return id
 }
 private fun acknowledges(status:Int,body:JSONObject,f:CommentForm)=
  originalReceiptDecision(status,body,"entry_comment",f.id,(f.revision?:0)+1)=="ACK"&&
   body.optJSONObject("result")?.optString("entryId")==f.entryId
 private suspend fun acknowledge(p:PageStamp,f:CommentForm){
  privateReads.forget(p,"/api/v2/entries/${f.entryId}/comments",commentPath(f.id))
  if(deliveryCurrent(p,f))save(p,f.copy(frozen=null,revision=(f.revision?:0)+1,phase=if(f.method=="DELETE")"DELETED"else"SAVED",
   message=if(f.method=="DELETE")"已删除留言"else"已确认留言已保存",problem=null,checked=false,remote=null))
 }
 suspend fun submit(p:PageStamp,delete:Boolean=false,expectedId:String?=null){
  val f=mutex.withLock {
   checkPage(p);var f=state.value
   if(!formCurrent(p,f)||f.leaving||f.phase=="SENDING"||expectedId!=null&&(f.id!=expectedId||f.phase !in listOf("EDIT","PENDING")))return
   check(!f.pending){"VISIBLE_COMMENT_FIELDS_NOT_PERSISTED"};check(f.phase in listOf("EDIT","PENDING"))
  if(f.frozen==null){require(if(delete)f.remote?.optBoolean("canDelete")==true else valid(f)&&canEdit(p,f));val payload=JSONObject().put("entryId",f.entryId)
   if(delete)payload.put("confirm","这个操作无法撤销。")else {if(f.revision==null)payload.put("commentId",f.id);payload.put("content",trimmed(f.text)).put("stickerId",f.stickerId.ifBlank{null}?:JSONObject.NULL).put("moodOptionId",f.moodOptionId.ifBlank{null}?:JSONObject.NULL)}
   val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload).toString()
   f=f.copy(frozen=envelope,method=if(delete)"DELETE"else if(f.revision==null)"POST"else"PUT",phase="PENDING");state.value=f.copy(pending=true)
   try{save(p,f)}catch(e:Exception){if(formCurrent(p,f))state.value=f.copy(message=COMMENT_DRAFT_SAVE_FAILED);throw e}
  }else if(f.message==COMMENT_DRAFT_SAVE_FAILED)save(p,f)
   if(runCatching{original(p,f)}.isFailure){save(p,f.copy(phase="IDENTITY_CHANGED",message="请恢复原账号和资料空间后核对；本机原稿保留。"));return}
   checkPage(p);state.value=f.copy(phase="SENDING",message="正在同步…",checked=false);f
  }
  var classified:CommentForm?=null
  try{val a=data.pageSession(p.scope);val draftSubmission=if(f.checked&&f.problem=="DRAFT_REVISION_REQUIRED")null else data.preparePrivateFormSubmission(p.scope,key(p),f.id)
   if(!deliveryCurrent(p,f))return
   val r=data.api.call(f.method,if(f.method=="POST")"/api/v2/entries/${f.entryId}/comments"else commentPath(f.id),a.token,f.frozen,draftSubmission=draftSubmission,current={deliveryCurrent(p,f)});CommentFormRuntimeProbe.reply(p)
   if(!deliveryCurrent(p,f))return
   if(r.status in setOf(400,404,409)&&r.body.optString("code") in setOf("STICKER_UNAVAILABLE","MOOD_UNAVAILABLE"))catalogSelectionRejected(p)
   val conflictRemote=if(r.status==409&&r.body.optString("code") in listOf("COMMENT_DELETED","REVISION_CONFLICT"))data.api.call("GET",commentPath(f.id),a.token)else null
   mutex.withLock {
   if(!deliveryCurrent(p,f))return@withLock
   when(r.status){
    200->{check(acknowledges(r.status,r.body,f)){"COMMENT_RECEIPT_MISMATCH"};acknowledge(p,f)}
    409->{val code=r.body.optString("code");classified=f.copy(phase=when(code){"ENTRY_DELETED"->"PARENT_DELETED";"COMMENT_DELETED","REVISION_CONFLICT"->"CONFLICT";"DATASET_CHANGED","DEVICE_MISMATCH"->"IDENTITY_CHANGED";else->"REVIEW_REQUIRED"},message="留言未确认保存，请核对原操作。",remote=null,problem=code,checked=false);save(p,classified!!)
     if(conflictRemote!=null){val remote=conflictRemote;checkPage(p);if(remote.status==200){check(remote.body.getString("id")==f.id&&remote.body.getString("entryId")==f.entryId);save(p,classified!!.copy(remote=remote.body))}else protectReadFailure(p,remote.status,remote.body)}
    }
    401->{classified=f.copy(phase="AUTH_REQUIRED",message="请重新登录，本机内容和原请求保留");save(p,classified!!);data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}
    403->{classified=f.copy(phase="FORBIDDEN",message="当前身份无权维护留言，本机原文和原请求保留",problem=r.body.optString("code","FORBIDDEN"),checked=false);save(p,classified!!)}
    412->{classified=f.copy(phase="IDENTITY_CHANGED",message="资料空间已变化，请恢复原资料空间后核对。",problem="DATASET_CHANGED",checked=false);save(p,classified!!)}
    400,404->{classified=f.copy(phase="REVIEW_REQUIRED",message="服务未接受原请求，请核对；本机内容和原请求保留",problem=r.body.optString("code"),checked=false);save(p,classified!!)}
    else->save(p,f.copy(phase="PENDING",message="同步未确认；联网后重试同一操作"))
   }
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){mutex.withLock {if(deliveryCurrent(p,f)){val protected=state.value.takeIf{it.phase in listOf("CONFLICT","AUTH_REQUIRED","FORBIDDEN","IDENTITY_CHANGED","REVIEW_REQUIRED","PARENT_DELETED")}?:classified;if(protected!=null)save(p,protected)else save(p,f.copy(phase="PENDING",message="同步未确认；本机保留原请求，可重试"))}}}
 }
 internal suspend fun verifyOriginal(p:PageStamp) {
  val resolved=mutex.withLock {
   val f=state.value
   if(!deliveryCurrent(p,f)||f.frozen==null||f.phase=="SENDING"||f.leaving)return@withLock null
   val op=runCatching{original(p,f)}.getOrNull()
   if(op==null){save(p,f.copy(phase="IDENTITY_CHANGED",message="请恢复原设备绑定和资料空间后核对。",checked=false));return@withLock null}
   try {
    val auth=data.pageSession(p.scope)
    suspend fun read(path:String)=data.api.call("GET",path,auth.token,current={deliveryCurrent(p,f)})
    val receipt=read("/api/v1/operations/$op")
    if(!deliveryCurrent(p,f))return@withLock null
    if(acknowledges(receipt.status,receipt.body,f)&&f.problem!="IDEMPOTENCY_MISMATCH"){
     acknowledge(p,f);return@withLock f.id.takeIf{state.value.frozen==null}
    }
    if(receipt.status==401){protectReadFailure(p,401,receipt.body);return@withLock null}
    if(receipt.status!=404||receipt.body.optString("code")!="NOT_FOUND"){
     save(p,f.copy(phase="REVIEW_REQUIRED",checked=false,message=if(receipt.status==200)"回执与本机请求不一致。原稿和原操作保留。"else"暂时无法核对回执，请重试核对。"));return@withLock null
    }
    if(f.problem in setOf("DATASET_CHANGED","DEVICE_MISMATCH","FORBIDDEN","IDEMPOTENCY_MISMATCH","DRAFT_SUBMISSION_TARGET_MISMATCH")){
     val identity=f.problem in setOf("DATASET_CHANGED","DEVICE_MISMATCH","FORBIDDEN")
     save(p,f.copy(phase=if(identity)"IDENTITY_CHANGED"else"REVIEW_REQUIRED",checked=false,
      message=if(identity)"请恢复原账号、设备绑定或资料空间后核对。"else"原操作编号或草稿目标不一致，原稿已保留。"));return@withLock null
    }
    val parent=read("/api/v2/entries/${f.entryId}")
    if(!deliveryCurrent(p,f))return@withLock null
    if(parent.status!=200||parent.body.optString("id")!=f.entryId){
     save(p,f.copy(phase="PARENT_DELETED",checked=false,message="原日记暂时无法核对。原稿和原请求保留。"));return@withLock null
    }
    val current=read(commentPath(f.id))
    if(!deliveryCurrent(p,f))return@withLock null
    val row=current.body.takeIf{current.status==200&&it.optString("id")==f.id&&it.optString("entryId")==f.entryId}
    val mayUpdate=row!=null&&row.optString("role")==p.scope.accountKey&&row.isNull("deletedAt")&&row.optBoolean("canEdit")
    val originalBase=mayUpdate&&row?.optLong("revision")==f.revision ||
     f.revision==null&&current.status==404&&current.body.optString("code")=="NOT_FOUND"
    val next=when {
     mayUpdate&&!originalBase->f.copy(phase="CONFLICT",remote=row,checked=true,message="原操作未保存，共享留言已有新版本。")
     row!=null&&!row.isNull("deletedAt")->f.copy(phase="CONFLICT",remote=row,checked=true,message="共享留言已删除，本机原稿保留。")
     originalBase&&f.problem in setOf("STICKER_UNAVAILABLE","MOOD_UNAVAILABLE","INVALID_COMMENT") ->
      f.copy(phase="REVIEW_REQUIRED",remote=row,checked=true,message="原操作未保存，请核对素材并修改后再保存。")
     originalBase->f.copy(phase="PENDING",remote=row,checked=true,message="未找到原操作的回执，可以重试同一操作。")
     else->f.copy(phase="REVIEW_REQUIRED",remote=null,checked=false,message="原留言已不可用或当前身份无法修改，原稿保留。")
    }
    save(p,next)
   }catch(e:CancellationException){throw e}catch(_:Exception){if(deliveryCurrent(p,f))state.value=f.copy(checked=false,message="暂时无法核对，请稍后重试。")}
   null
  }
  if(resolved!=null&&detail.value.action?.id==resolved){closeDetailAction(p,resolved);loadDetail(p,refresh=true)}
 }
 suspend fun reopenRefused(p:PageStamp,displayedFrozen:String)=mutex.withLock {
  val f=state.value
  if(!deliveryCurrent(p,f)||f.phase!="REVIEW_REQUIRED"||!f.checked||f.frozen!=displayedFrozen)return@withLock
  save(p,f.copy(frozen=null,phase="EDIT",message="可以修改后再次保存。本机内容和素材已保留。",problem=null,checked=false))
 }
 private suspend fun protectReadFailure(p:PageStamp,status:Int,body:JSONObject){
  if(status !in listOf(401,403,409,412))return
  val next=state.value.copy(phase=when(status){401->"AUTH_REQUIRED";403->"FORBIDDEN";else->"IDENTITY_CHANGED"},message=when(status){401->"请重新登录，本机内容和原请求保留";403->"当前账号无权核对，本机内容和原请求保留";else->"资料空间或身份变化，原请求保留且不会改投"})
  save(p,next);if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body))
 }
 /** Revalidate the exact version the user selected before abandoning the old command. */
 suspend fun review(p:PageStamp,displayed:JSONObject,useServer:Boolean=false):Boolean=mutex.withLock {
  val f=state.value
  if(!deliveryCurrent(p,f)||f.phase!="CONFLICT"||!f.checked||f.remote?.toString()!=displayed.toString())return@withLock false
  val auth=data.pageSession(p.scope)
  val receipt=data.api.call("GET","/api/v1/operations/${original(p,f)}",auth.token,current={deliveryCurrent(p,f)})
  if(!deliveryCurrent(p,f))return@withLock false
  if(acknowledges(receipt.status,receipt.body,f)){
   acknowledge(p,f);return@withLock true
  }
  if(receipt.status!=404||receipt.body.optString("code")!="NOT_FOUND")return@withLock false
  val latest=data.api.call("GET",commentPath(f.id),auth.token,current={deliveryCurrent(p,f)})
  if(!deliveryCurrent(p,f))return@withLock false
  val revision=displayed.optLong("revision")
  val row=latest.body
  if(latest.status!=200||row.optLong("revision")!=revision||row.optString("id")!=f.id||row.optString("entryId")!=f.entryId||
   row.optString("role")!=p.scope.accountKey||!row.isNull("deletedAt")||!row.optBoolean("canEdit")){
   save(p,f.copy(checked=false,remote=null,message="共享留言再次变化，请重新核对。"));return@withLock false
  }
  if(useServer)withContext(NonCancellable){
   save(p,f.copy(frozen=null,phase="EDIT"),publish=false)
   val removed=removeLocalForm(data,pageAccess,p,key(p),f.id){state.value=sharedForm(row).copy(phase="SAVED",message="已保留服务端留言")}
   if(!removed&&deliveryCurrent(p,f))save(p,f)
   removed
  }else{
   save(p,f.copy(revision=revision,frozen=null,method="PUT",phase="EDIT",remote=row,problem=null,checked=false,
    message="已核对。本机内容已保留，可继续编辑后保存。"));true
  }
 }
}
