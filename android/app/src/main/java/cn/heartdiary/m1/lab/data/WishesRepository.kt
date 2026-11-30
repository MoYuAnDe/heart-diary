package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

data class WishForm(val id:String="",val text:String="",val done:Boolean=false,val entryId:String="",val doneDate:String="",val revision:Long?=null,val frozen:String?=null,val method:String="PUT",val phase:String="EDIT",val message:String="",val remote:JSONObject?=null,val pending:Boolean=false,val leaving:Boolean=false)

/** The wire contract uses an ISO completion date; Boolean false is never a date. */
internal fun remoteWishForm(j:JSONObject):WishForm {
 val date=(j.opt("done") as? String)?.let{runCatching{LocalDate.parse(it).toString()}.getOrNull()}.orEmpty()
 return WishForm(id=j.getString("id"),text=j.optString("text").takeUnless{it=="null"}.orEmpty(),
  done=date.isNotEmpty()||j.opt("done")==true,entryId=j.optString("entry").takeUnless{it=="null"}.orEmpty(),
  doneDate=date,revision=j.getLong("revision"),phase=if(!j.isNull("deletedAt"))"REMOTE_DELETED"else"EDIT",
  message=if(j.isNull("text"))"旧愿望内容未记载，请核对后明确保存"else"",remote=j)
}

internal object WishFormRuntimeProbe {
 @Volatile var beforePersist:(suspend (PageStamp)->Unit)?=null
 suspend fun persist(p:PageStamp){if(BuildConfig.DEBUG)beforePersist?.invoke(p)}
}

/** Encrypted PageCache only; no Room migration and no diary outbox changes. */
class WishesRepository internal constructor(private val data:PageData,private val pageAccess:PageAccess) {
 val state=MutableStateFlow(WishForm())
 // List composition and row commands never borrow the standalone editor's form.
 val inlineComposer=MutableStateFlow(WishForm())
 val inlineOperation=MutableStateFlow(WishForm())
 val inlineScope=MutableStateFlow<PageStamp?>(null)
 private var inlinePage:PageStamp?=null
 private var inlineSequence=0L
 private val mutex=Mutex()
 private var editSequence=0L
 private var newEditor:Pair<String,String>?=null
 private fun key(p:PageStamp)="wishes-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun inlineKey(p:PageStamp)="wishes-inline|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun checkInline(p:PageStamp){checkPage(p);check(pageAccess.value.screen==Screen.WISHES&&inlinePage==p){"STALE_INLINE_WISH_PAGE"}}
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.WISHES,Screen.WISH_EDITOR)){"STALE_WISH_PAGE"}}
 private fun encode(f:WishForm)=JSONObject().put("id",f.id).put("text",f.text).put("done",f.done).put("entryId",f.entryId).put("doneDate",f.doneDate).put("revision",f.revision?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL).put("method",f.method).put("phase",f.phase).put("message",f.message).put("remote",f.remote?:JSONObject.NULL)
 private fun decode(j:JSONObject)=WishForm(id=j.getString("id"),text=j.optString("text"),done=j.optBoolean("done"),entryId=j.optString("entryId"),doneDate=j.optString("doneDate"),revision=if(j.isNull("revision"))null else j.getLong("revision"),frozen=if(j.isNull("frozen"))null else j.getString("frozen"),method=j.optString("method","PUT"),phase=j.optString("phase","EDIT"),message=j.optString("message"),remote=j.optJSONObject("remote"))
 private suspend fun all(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p),id){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  removeLocalForm(data,pageAccess,p,key(p),id){editSequence++;if(state.value.id==id)state.value=WishForm()}
 }
 private suspend fun save(p:PageStamp,f:WishForm,publish:Boolean=true){checkPage(p);val forms=all(p);checkPage(p);forms.put(f.id,encode(f));check(data.writePageCache(p.scope,key(p),forms.toString(),current={pageAccess.current(p)}));if(publish&&pageAccess.current(p))state.value=f}
 suspend fun drafts(p:PageStamp):List<JSONObject>{checkPage(p);val forms=all(p);checkPage(p);return forms.keys().asSequence().map{forms.getJSONObject(it)}.filter{it.optString("phase") !in listOf("SAVED","DELETED")}.toList()}
 suspend fun load(p:PageStamp,id:String)=mutex.withLock {
  checkPage(p);val cached=all(p).optJSONObject(id)?.let(::decode);checkPage(p)
  if(cached==null&&newEditor==(p.scope.scopeNonce to id)&&state.value.id==id&&state.value.phase=="EDIT"&&state.value.revision==null){
   state.value=state.value.copy(leaving=false)
   return@withLock true
  }
  if(cached!=null&&cached.phase !in listOf("SAVED","DELETED")){state.value=cached.copy(phase=when(cached.phase){"SENDING","AUTH_REQUIRED"->if(cached.frozen!=null)"PENDING"else"EDIT";else->cached.phase},message="本机未完成的修改已保留；请核对后继续");return@withLock true}
  val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/wishes/$id",a.token);checkPage(p)
  if(r.status!=200){if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body));if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404->"NOT_FOUND";409,412->"CHANGED";else->"NETWORK_ERROR"});return@withLock false};val j=r.body;check(j.getString("id")==id)
  state.value=remoteWishForm(j)

  true
 }
 suspend fun create(p:PageStamp):String=mutex.withLock {checkPage(p);val fresh=WishForm(id=UUID.randomUUID().toString());save(p,fresh);newEditor=p.scope.scopeNonce to fresh.id;fresh.id}

 /** One private composer per account/device; pending row operations remain separate forms. */
 suspend fun enterInline(p:PageStamp)=mutex.withLock {
  checkPage(p);check(pageAccess.value.screen==Screen.WISHES)
  if(inlinePage==p)return@withLock
  val retained=data.readPageCache(p.scope,inlineKey(p))?.let{JSONObject(it).optString("id")}
  val cached=retained?.let{all(p).optJSONObject(it)}?.let(::decode)?.takeIf{it.phase !in listOf("SAVED","DELETED")}
  checkPage(p)
  val form=if(cached!=null)cached.copy(phase=if(itNeedsRetry(cached))"PENDING"else cached.phase,leaving=false,pending=false)
   else WishForm(id=UUID.randomUUID().toString())
  check(data.writePageCache(p.scope,inlineKey(p),JSONObject().put("id",form.id).toString(),current={pageAccess.current(p)}))
  checkPage(p);inlinePage=p;inlineSequence++;inlineComposer.value=form;inlineOperation.value=WishForm();inlineScope.value=p
 }
 private fun itNeedsRetry(form:WishForm)=form.frozen!=null&&form.phase in listOf("SENDING","AUTH_REQUIRED")
 fun editInlineVisible(p:PageStamp,text:String):Long? {
  if(!pageAccess.current(p)||pageAccess.value.screen!=Screen.WISHES||inlinePage!=p)return null
  val f=inlineComposer.value
  if(f.id.isBlank()||f.leaving||f.frozen!=null||f.phase!="EDIT")return null
  inlineComposer.value=f.copy(text=text,pending=true,message="正在暂存本机…")
  return ++inlineSequence
 }
 suspend fun persistInlineEdit(p:PageStamp,ticket:Long)=mutex.withLock {
  checkInline(p);if(ticket!=inlineSequence)return@withLock
  val shown=inlineComposer.value;check(shown.frozen==null)
  try{
   WishFormRuntimeProbe.persist(p);checkInline(p);save(p,shown.copy(pending=false),publish=false)
   if(ticket==inlineSequence)inlineComposer.value=inlineComposer.value.copy(pending=false,message="")
  }catch(e:Exception){if(pageAccess.current(p)&&inlinePage==p&&ticket==inlineSequence)inlineComposer.value=inlineComposer.value.copy(message="尚未保存到本机，输入仍保留，请重试。");throw e}
 }
 suspend fun flushInlinePending(p:PageStamp){
  checkPage(p);if(inlinePage!=p)return
  inlineComposer.value=inlineComposer.value.copy(leaving=true)
  try{mutex.withLock{
   checkInline(p)
   if(inlineComposer.value.pending){val latest=inlineComposer.value;save(p,latest.copy(pending=false),publish=false);inlineComposer.value=inlineComposer.value.copy(pending=false)}
  }}catch(e:Exception){cancelInlineLeaving(p);throw e}
 }
 fun cancelInlineLeaving(p:PageStamp){if(pageAccess.current(p)&&inlinePage==p)inlineComposer.value=inlineComposer.value.copy(leaving=false)}
 suspend fun submitInline(p:PageStamp):Boolean=mutex.withLock {
  checkInline(p);check(!inlineComposer.value.leaving)
  submitLocked(p,false,inlineComposer)
  if(inlineComposer.value.phase!="SAVED")return@withLock false
  val fresh=WishForm(id=UUID.randomUUID().toString())
  check(data.writePageCache(p.scope,inlineKey(p),JSONObject().put("id",fresh.id).toString(),current={pageAccess.current(p)}))
  checkInline(p);inlineSequence++;inlineComposer.value=fresh
  true
 }
 /** A row click is an explicit command, bound to the displayed revision and fresh remote row. */
 suspend fun runInlineAction(p:PageStamp,displayed:JSONObject,done:Boolean?=null,delete:Boolean=false,entryId:String?=null):Boolean=mutex.withLock {
  checkInline(p);check(listOf(done!=null,delete,entryId!=null).count{it}==1)
  if(inlineOperation.value.frozen!=null)return@withLock false
  val id=displayed.getString("id");require(id.matches(Regex("[A-Za-z0-9_-]{1,80}")))
  val retained=all(p).optJSONObject(id)?.let(::decode)?.takeIf{it.phase !in listOf("SAVED","DELETED")}
  if(retained!=null){inlineOperation.value=retained.copy(phase="LOCAL_DRAFT",message="这条愿望还有未完成的修改，请先打开核对。");return@withLock false}
  inlineOperation.value=WishForm(id=id,phase="LOADING")
  try{
   val account=data.pageSession(p.scope);val response=data.api.call("GET","/api/v2/wishes/$id",account.token);checkInline(p)
   if(response.status!=200){
    if(response.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,response.body))
    if(pageAccess.current(p))inlineOperation.value=WishForm(id=id,phase="READ_FAILED",message="暂时无法核对这条愿望，请刷新后再试。")
    return@withLock false
   }
   val fresh=remoteWishForm(response.body);check(fresh.id==id)
   if(fresh.phase=="REMOTE_DELETED"||fresh.revision!=displayed.getLong("revision")){
    inlineOperation.value=fresh.copy(phase="CHANGED",message="这条愿望已经变化，请刷新后再操作。")
    return@withLock false
   }
   inlineOperation.value=fresh.copy(done=done?:fresh.done,entryId=entryId?:fresh.entryId)
   submitLocked(p,delete,inlineOperation)
   inlineOperation.value.phase in listOf("SAVED","DELETED")
  }catch(e:CancellationException){throw e}catch(e:Exception){
   if(pageAccess.current(p)&&inlinePage==p&&inlineOperation.value.frozen==null)inlineOperation.value=inlineOperation.value.copy(phase="READ_FAILED",message="暂时无法完成操作，愿望没有被本机标记为成功。")
   false
  }
 }
 suspend fun retryInlineAction(p:PageStamp):Boolean=mutex.withLock {
  checkInline(p);val form=inlineOperation.value;check(form.frozen!=null&&form.phase=="PENDING")
  submitLocked(p,form.method=="DELETE",inlineOperation)
  inlineOperation.value.phase in listOf("SAVED","DELETED")
 }
 suspend fun inlineEntries(p:PageStamp):List<JSONObject>{
  checkInline(p);val account=data.pageSession(p.scope);val response=data.api.call("GET","/api/v2/wish-entries",account.token);checkInline(p)
  if(response.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,response.body))
  check(response.status==200){"WISH_ENTRY_LIST_UNAVAILABLE"}
  val items=response.body.getJSONArray("entries");return (0 until items.length()).map{items.getJSONObject(it)}
 }
 /** Called synchronously from the UI before any coroutine launch, so IME never sees an old value. */
 fun editVisible(p:PageStamp,text:String?=null,done:Boolean?=null,entryId:String?=null,doneDate:String?=null):Long? {
  if(!pageAccess.current(p)||pageAccess.value.screen!=Screen.WISH_EDITOR)return null
  val f=state.value;if(f.leaving||f.frozen!=null||f.phase in listOf("REMOTE_DELETED","DELETED","SAVED","SENDING"))return null
  state.value=f.copy(text=text?:f.text,done=done?:f.done,entryId=entryId?:f.entryId,doneDate=doneDate?:f.doneDate,phase="EDIT",message="正在暂存本机…",pending=true)
  return ++editSequence
 }
 suspend fun persistEdit(p:PageStamp,sequence:Long)=mutex.withLock {
  checkPage(p);if(sequence!=editSequence)return@withLock
  val shown=state.value;check(shown.frozen==null);WishFormRuntimeProbe.persist(p);checkPage(p)
  save(p,shown.copy(pending=false),publish=false)
  if(pageAccess.current(p)&&sequence==editSequence)state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")
 }
 /** Keep the old nonce valid until its last visible snapshot is durable, then navigation may leave. */
 suspend fun flushPending(p:PageStamp){
  if(pageAccess.current(p)&&pageAccess.value.screen==Screen.WISHES){flushInlinePending(p);return}
  checkPage(p);state.value=state.value.copy(leaving=true)
  try{mutex.withLock {
   checkPage(p);state.value=state.value.copy(leaving=true)
   if(state.value.pending){val latest=state.value;save(p,latest.copy(pending=false),publish=false);checkPage(p);state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")}
  }}catch(e:Exception){cancelLeaving(p);throw e}
 }
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p)){if(pageAccess.value.screen==Screen.WISHES)cancelInlineLeaving(p)else state.value=state.value.copy(leaving=false)}}
 fun valid(f:WishForm):Boolean=f.text.trim().length in 1..100
 suspend fun submit(p:PageStamp,delete:Boolean=false)=mutex.withLock {submitLocked(p,delete,state)}
 private suspend fun submitLocked(p:PageStamp,delete:Boolean,target:MutableStateFlow<WishForm>){
  suspend fun persist(form:WishForm){save(p,form,publish=false);checkPage(p);target.value=form}
  checkPage(p);var f=target.value
  if(f.pending&&f.frozen!=null){persist(f.copy(pending=false));f=target.value}
  check(!f.pending){"VISIBLE_WISH_FIELDS_NOT_PERSISTED"};check(f.phase !in listOf("CONFLICT","IDENTITY_CHANGED","REMOTE_DELETED","DELETED","AUTH_REQUIRED","FORBIDDEN","REVIEW_REQUIRED"))
  if(f.frozen==null){require(if(delete)f.revision!=null else valid(f));val payload=JSONObject().put("wishId",f.id);if(!delete){payload.put("text",f.text.trim()).put("done",f.done).put("entryId",f.entryId.ifBlank{null}?:JSONObject.NULL);if(p.scope.accountKey=="admin"&&f.done&&f.doneDate.isNotBlank())payload.put("doneDate",f.doneDate)}
   val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload).toString()
   f=f.copy(frozen=envelope,method=if(delete)"DELETE"else"PUT",phase="PENDING");target.value=f.copy(pending=true);persist(f)
  }
  checkPage(p);target.value=f.copy(phase="SENDING",message="正在同步…")
  var classified:WishForm?=null
  try{val a=data.pageSession(p.scope);val r=data.api.call(f.method,"/api/v2/wishes/${f.id}",a.token,f.frozen,draftSubmission=data.preparePrivateFormSubmission(p.scope,key(p),f.id));checkPage(p)
   when(r.status){
    200->{val result=r.body.getJSONObject("result");check(r.body.getInt("status")==200&&result.getString("kind")=="wish"&&result.getString("id")==f.id&&result.getLong("revision")==((f.revision?:0)+1)){"WISH_RECEIPT_MISMATCH"};persist(f.copy(frozen=null,revision=result.getLong("revision"),phase=if(f.method=="DELETE")"DELETED"else"SAVED",message=if(f.method=="DELETE")"已删除共同愿望"else"已同步到双方共同愿望"))}
    409->{if(r.body.optString("code") in listOf("LINK_UNAVAILABLE","ENTRY_UNAVAILABLE")){classified=f.copy(phase="REVIEW_REQUIRED",message="关联日记已不可用，请明确核对后重新选择或解除关联");persist(classified!!)}else {classified=f.copy(phase="IDENTITY_CHANGED",message="资料空间或身份已变化；原请求保留，不会改投");if(r.body.optString("code") in listOf("REVISION_CONFLICT","WISH_DELETED")){classified=f.copy(phase="CONFLICT",remote=null,message="远端内容已变化，请核对完整远端版本");persist(f.copy(phase="CONFLICT",remote=null,message="远端内容已变化。本机内容和原请求保留，请核对完整远端版本"));val remote=data.api.call("GET","/api/v2/wishes/${f.id}",a.token);checkPage(p);if(remote.status==200)persist(f.copy(phase="CONFLICT",remote=remote.body,message="远端内容已变化。本机内容和原请求保留，请核对完整远端版本"))else protectReadFailure(p,remote.status,remote.body,target)}else persist(f.copy(phase="IDENTITY_CHANGED",remote=null,message="资料空间或身份已变化；原请求保留在原身份空间，不会改投"))}}
    401->{classified=f.copy(phase="AUTH_REQUIRED",message="请重新登录，本机内容和原请求保留");persist(classified!!);data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}
    403->{classified=f.copy(phase="FORBIDDEN",message="当前身份无权维护愿望，本机内容保留");persist(classified!!)}
    412->{classified=f.copy(phase="IDENTITY_CHANGED",message="资料空间已变化，原请求保留且不会改投");persist(classified!!)}
    400,404->{classified=f.copy(phase="REVIEW_REQUIRED",message=if(r.body.optString("code") in listOf("LINK_UNAVAILABLE","ENTRY_UNAVAILABLE"))"关联日记已不可用；请核对原内容后重新选择或明确解除关联"else"服务未接受原请求，请核对；本机内容和原请求保留");persist(classified!!)}
    else->persist(f.copy(phase="PENDING",message="同步未确认；联网后重试同一操作"))
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p)){val protected=target.value.takeIf{it.phase in listOf("CONFLICT","AUTH_REQUIRED","FORBIDDEN","IDENTITY_CHANGED","REVIEW_REQUIRED")}?:classified;if(protected!=null)persist(protected)else persist(f.copy(phase="PENDING",message="同步未确认；本机保留原请求，可重试"))}}
 }
 val entries=MutableStateFlow<List<JSONObject>>(emptyList())
 suspend fun loadEntries(p:PageStamp){checkPage(p);val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/wish-entries",a.token);checkPage(p);when(r.status){200->{val rows=r.body.getJSONArray("entries");entries.value=(0 until rows.length()).map{rows.getJSONObject(it)}};401->{save(p,state.value.copy(phase="AUTH_REQUIRED",message="请重新登录后选择日记"));data.applyUnauthorized(CapturedResponse(p.scope,401,r.body));error("AUTH_REQUIRED")};403->{save(p,state.value.copy(phase="FORBIDDEN",message="无权读取关联日记"));error("FORBIDDEN")};409,412->{save(p,state.value.copy(phase="IDENTITY_CHANGED",message="资料空间变化，请重新核对"));error("IDENTITY_CHANGED")};else->error("READ_UNCONFIRMED")}}
 /** Only a definitive rejection plus an absent receipt permits explicit editing of a new request. */
 suspend fun reopenRefused(p:PageStamp,displayedFrozen:String)=mutex.withLock {
  checkPage(p);val f=state.value;check(f.phase=="REVIEW_REQUIRED"&&f.frozen==displayedFrozen);val envelope=JSONObject(displayedFrozen)
  check(envelope.getString("deviceId")==p.scope.deviceId&&envelope.getString("datasetEpoch")==p.scope.datasetEpoch&&envelope.getJSONObject("payload").getString("wishId")==f.id)
  val a=data.pageSession(p.scope);val reply=data.api.call("GET","/api/v1/operations/${envelope.getString("operationId")}",a.token);checkPage(p)
  when {
   reply.status==404&&reply.body.optString("code")=="NOT_FOUND"->save(p,f.copy(frozen=null,method="PUT",phase="EDIT",message="已核对：原操作未提交。可以修改本机内容，再明确保存；版本与原数据空间保持。"))
   reply.status==401->{save(p,f.copy(phase="AUTH_REQUIRED",message="请重新登录。原请求保留，尚未解冻"));data.applyUnauthorized(CapturedResponse(p.scope,401,reply.body))}
   reply.status==403->save(p,f.copy(phase="FORBIDDEN",message="无权核对原操作；本机内容和原请求保留"))
   reply.status==409->save(p,f.copy(phase="IDENTITY_CHANGED",message="原操作身份或数据空间已变化；原请求保留，不会改投"))
   else->save(p,f.copy(message=if(reply.status==200)"原操作已有服务回执，不能直接解冻。请刷新共同愿望核对；原请求保留。"else"暂时无法确认原操作未提交；原请求保留，请稍后再次核对。"))
  }
 }
 private suspend fun protectReadFailure(p:PageStamp,status:Int,body:JSONObject,target:MutableStateFlow<WishForm> = state){
  if(status !in listOf(401,403,409,412))return
  val next=target.value.copy(phase=when(status){401->"AUTH_REQUIRED";403->"FORBIDDEN";else->"IDENTITY_CHANGED"},message=when(status){401->"请重新登录，本机内容和原请求保留";403->"当前账号无权核对，本机内容和原请求保留";else->"资料空间或身份变化，原请求保留且不会改投"})
  save(p,next,publish=false);target.value=next;if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body))
 }
 /** Re-fetch without rebasing until user has seen and explicitly approved this exact row. */
 suspend fun fetchConflict(p:PageStamp)=mutex.withLock {checkPage(p);val f=state.value;check(f.phase=="CONFLICT");val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/wishes/${f.id}",a.token);checkPage(p);protectReadFailure(p,r.status,r.body);check(r.status==200);save(p,f.copy(remote=r.body))}
 suspend fun review(p:PageStamp,displayed:JSONObject,asNew:Boolean=false):String?=mutex.withLock {
  checkPage(p);val f=state.value;check(f.phase in listOf("CONFLICT","REMOTE_DELETED")&&f.remote?.toString()==displayed.toString());val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/wishes/${f.id}",a.token);checkPage(p)
  protectReadFailure(p,r.status,r.body)
  if(r.status!=200||r.body.toString()!=displayed.toString()){if(r.status==200)save(p,f.copy(remote=r.body,message="远端再次变化，请重新查看完整版本"));error("WISH_CHANGED_AGAIN")}
  val deleted=!displayed.isNull("deletedAt");check(deleted==asNew)
  if(asNew){save(p,f.copy(phase="DELETED",message="已另存本机新愿望"));val next=f.copy(id=UUID.randomUUID().toString(),revision=null,frozen=null,method="PUT",phase="EDIT",remote=null,message="已另存新ID；请明确保存并同步");save(p,next);next.id}
  else {save(p,f.copy(revision=displayed.getLong("revision"),frozen=null,phase="EDIT",remote=r.body,message=if(f.method=="DELETE")"已核对。若仍要删除，请再次点击删除并确认"else"已核对。请再次点击保存并同步"));null}
 }
}
