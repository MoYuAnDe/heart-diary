package cn.heartdiary.m1.lab.data

import android.icu.text.BreakIterator
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object SuggestionRules {
 const val PROCESSING_NOTE_LIMIT=5000
 fun canProcess(account:String,serverAllows:Boolean)=serverAllows&&account in listOf("peng","admin")
 fun count(value:String):Int {val iterator=BreakIterator.getCharacterInstance(java.util.Locale.ROOT);iterator.setText(value);var n=0;iterator.first();while(iterator.next()!=BreakIterator.DONE)n++;return n}
 fun valid(title:String,description:String)=title.trim().isNotEmpty()&&count(title)<=100&&count(description)<=5000
}
fun checkedSuggestionId(id:String)=id.also{require(it.length in 1..200)}
fun suggestionPath(id:String)="/api/v2/suggestions/"+java.net.URLEncoder.encode(checkedSuggestionId(id),"UTF-8").replace("+","%20")
internal object SuggestionRuntimeProbe {
 @Volatile var afterRead:(suspend(PageStamp)->Unit)?=null
 @Volatile var beforePersist:(suspend(PageStamp)->Unit)?=null
}
data class SuggestionForm(val id:String="",val title:String="",val description:String="",val status:String="idea",val revision:Long?=null,val canEditDescription:Boolean=false,val canChangeStatus:Boolean=false,val frozen:String?=null,val phase:String="EDIT",val message:String="",val remote:JSONObject?=null,val pending:Boolean=false,val leaving:Boolean=false,
 val statusChanged:Boolean=false,val processingNote:String="",val processingNoteChanged:Boolean=false,val supportsProcessingNote:Boolean=false){
 val canEditProcessingNote get()=canChangeStatus&&supportsProcessingNote
 val hasPermittedEdit get()=canEditDescription||canChangeStatus&&(statusChanged||processingNoteChanged)
}

/** Account encrypted existing PageCache; frozen commands remain in their original epoch/device. */
class SuggestionsRepository internal constructor(private val data:PageData,private val pageAccess:PageAccess){
 val state=MutableStateFlow(SuggestionForm())
 private val mutex=Mutex();private var sequence=0L
 private var newEditor:Pair<String,String>?=null
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.SUGGESTIONS,Screen.SUGGESTION_EDITOR)){"STALE_PAGE_SCOPE"}}
 private fun key(p:PageStamp)="suggestions-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun encode(f:SuggestionForm)=JSONObject().put("id",f.id).put("title",f.title).put("description",f.description).put("status",f.status).put("revision",f.revision?:JSONObject.NULL).put("canEditDescription",f.canEditDescription).put("canChangeStatus",f.canChangeStatus).put("frozen",f.frozen?:JSONObject.NULL).put("phase",f.phase).put("message",f.message)
  .put("statusChanged",f.statusChanged).put("processingNote",f.processingNote).put("processingNoteChanged",f.processingNoteChanged).put("supportsProcessingNote",f.supportsProcessingNote)
 private fun decode(j:JSONObject)=SuggestionForm(id=j.getString("id"),title=j.optString("title"),description=j.optString("description"),status=j.optString("status","idea"),revision=if(j.isNull("revision"))null else j.getLong("revision"),canEditDescription=j.optBoolean("canEditDescription"),canChangeStatus=j.optBoolean("canChangeStatus"),frozen=if(j.isNull("frozen"))null else j.getString("frozen"),phase=j.optString("phase","EDIT"),message=j.optString("message"),statusChanged=j.optBoolean("statusChanged",j.optBoolean("canChangeStatus")),processingNote=j.optString("processingNote"),processingNoteChanged=j.optBoolean("processingNoteChanged"),supportsProcessingNote=j.optBoolean("supportsProcessingNote"))
 private suspend fun all(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p),id){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  removeLocalForm(data,pageAccess,p,key(p),id){sequence++;if(state.value.id==id)state.value=SuggestionForm()}
 }
 private suspend fun save(p:PageStamp,f:SuggestionForm,publish:Boolean=true){checkPage(p);val j=all(p);checkPage(p);j.put(f.id,encode(f));check(data.writePageCache(p.scope,key(p),j.toString(),current={pageAccess.current(p)}));if(publish&&pageAccess.current(p))state.value=f}
 private suspend fun request(p:PageStamp,method:String,path:String,body:String?=null,draftSlot:String?=null):ApiReply{checkPage(p);val a=data.pageSession(p.scope);val r=data.api.call(method,path,a.token,body,draftSubmission=draftSlot?.let{data.preparePrivateFormSubmission(p.scope,key(p),it)});if(method=="GET"&&BuildConfig.DEBUG)SuggestionRuntimeProbe.afterRead?.invoke(p);checkPage(p);return r}
 private fun from(p:PageStamp,j:JSONObject)=SuggestionForm(id=j.getString("id"),title=j.optString("title"),description=j.optString("description"),status=j.getString("status"),revision=j.getLong("revision"),canEditDescription=j.getBoolean("canEditDescription"),canChangeStatus=SuggestionRules.canProcess(p.scope.accountKey,j.getBoolean("canChangeStatus")),remote=j,processingNote=j.optString("processingNote"),supportsProcessingNote=!j.isNull("processingNote"))
 private fun SuggestionForm.withRemoteAccess(remote:SuggestionForm)=copy(canEditDescription=remote.canEditDescription,canChangeStatus=remote.canChangeStatus,supportsProcessingNote=remote.supportsProcessingNote,status=if(statusChanged)status else remote.status,processingNote=if(processingNoteChanged)processingNote else remote.processingNote)
 suspend fun loadList(p:PageStamp){checkPage(p);val drafts=all(p);checkPage(p);val d=JSONArray(drafts.keys().asSequence().map{drafts.getJSONObject(it)}.filter{it.optString("phase")!="SAVED"}.toList());pageAccess.value=pageAccess.value.copy(phase="READY",busy=true,panel=JSONObject().put("drafts",d))
  try{val r=request(p,"GET","/api/v2/suggestions");if(r.status==200){val a=r.body.getJSONArray("suggestions");pageAccess.value=pageAccess.value.copy(busy=false,rows=(0 until a.length()).map{a.getJSONObject(it)},notice="")}else if(r.status in listOf(401,403,409,412)){pageAccess.value=pageAccess.value.copy(busy=false,rows=emptyList(),phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";else->"CHANGED"});if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}else pageAccess.value=pageAccess.value.copy(busy=false,notice="建议读取失败；本机暂存仍可查看，请重试")}
  catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(busy=false,notice="建议读取失败；本机暂存仍可查看，请重试")}
 }
 suspend fun load(p:PageStamp,id:String)=mutex.withLock {
  checkPage(p);val cached=all(p).optJSONObject(id)?.let(::decode)?.takeIf{it.phase!="SAVED"}?.let{it.copy(canChangeStatus=SuggestionRules.canProcess(p.scope.accountKey,it.canChangeStatus))};checkPage(p)
  if(cached==null&&newEditor==(p.scope.scopeNonce to id)&&state.value.id==id&&state.value.phase=="EDIT"&&state.value.revision==null){
   state.value=state.value.copy(leaving=false)
   return@withLock true
  }
  state.value=SuggestionForm(id=id)
  if(cached!=null&&(cached.revision==null||cached.frozen!=null)){state.value=cached.copy(phase=when(cached.phase){"CONFLICT","IDENTITY_CHANGED","REVIEW_REQUIRED","FORBIDDEN","NOT_FOUND"->cached.phase;else->if(cached.frozen!=null)"PENDING"else"EDIT"},remote=null,message=when{cached.phase=="CONFLICT"->"内容已被更新，请核对后再保存。本机修改仍保留。";cached.phase in listOf("IDENTITY_CHANGED","FORBIDDEN","NOT_FOUND","REVIEW_REQUIRED")->cached.message;cached.frozen!=null->"上次提交结果尚未确认，可重试确认。";else->"已恢复本机草稿，尚未提交。"});return@withLock true}
  if(cached!=null)state.value=cached.copy(phase=when(cached.phase){"SENDING","AUTH_REQUIRED"->if(cached.frozen!=null)"PENDING"else"EDIT";else->cached.phase},remote=null)
  try{val r=request(p,"GET",suggestionPath(id));if(r.status!=200){protect(p,r,cached);return@withLock cached!=null};check(r.body.getString("id")==id);val remote=from(p,r.body)
   state.value=if(cached==null)remote else state.value.withRemoteAccess(remote).copy(remote=r.body,phase=if(cached.phase in listOf("CONFLICT","IDENTITY_CHANGED","REVIEW_REQUIRED"))cached.phase else "EDIT",message="本机修改保留；共享原文如下，保存时核对版本")
   true
  }catch(e:CancellationException){throw e}catch(_:Exception){checkPage(p);if(cached!=null){state.value=state.value.copy(remote=null,message="暂时无法读取共享原文；本机内容保留");true}else{pageAccess.value=pageAccess.value.copy(phase="NETWORK_ERROR");false}}
 }
 private suspend fun protect(p:PageStamp,r:ApiReply,cached:SuggestionForm?=state.value){checkPage(p);val phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404->"NOT_FOUND";409,412->"IDENTITY_CHANGED";else->"NETWORK_ERROR"};if(cached!=null)save(p,cached.copy(remote=null,phase=phase,message="共享建议当前不可查看；本机修改和原请求保留"))else state.value=SuggestionForm(id=pageAccess.value.id?:"");if(cached==null)pageAccess.value=pageAccess.value.copy(phase=phase,entry=null,rows=emptyList());if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}
 suspend fun create(p:PageStamp):String=mutex.withLock{checkPage(p);check(p.scope.accountKey in listOf("peng","ping"));val f=SuggestionForm(id="suggestion:${p.scope.accountKey}:${UUID.randomUUID()}",canEditDescription=true);save(p,f);newEditor=p.scope.scopeNonce to f.id;f.id}
 fun editVisible(p:PageStamp,title:String?=null,description:String?=null,status:String?=null,processingNote:String?=null):Long?{
  if(!pageAccess.current(p)||pageAccess.value.screen!=Screen.SUGGESTION_EDITOR)return null;val f=state.value;if(f.leaving||f.frozen!=null||f.phase !in listOf("EDIT","PENDING"))return null
  if(title!=null&&f.revision!=null||description!=null&&!f.canEditDescription||status!=null&&!f.canChangeStatus||processingNote!=null&&!f.canEditProcessingNote)return null
  state.value=f.copy(title=title?:f.title,description=description?:f.description,status=status?:f.status,statusChanged=f.statusChanged||status!=null,processingNote=processingNote?:f.processingNote,processingNoteChanged=f.processingNoteChanged||processingNote!=null,pending=true,message="正在暂存本机…");return ++sequence
 }
 suspend fun persistEdit(p:PageStamp,ticket:Long)=mutex.withLock{checkPage(p);if(ticket!=sequence)return@withLock;val f=state.value;if(BuildConfig.DEBUG)SuggestionRuntimeProbe.beforePersist?.invoke(p);checkPage(p);save(p,f.copy(pending=false),false);if(ticket==sequence)state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")}
 suspend fun flushPending(p:PageStamp){checkPage(p);state.value=state.value.copy(leaving=true);try{mutex.withLock{checkPage(p);if(state.value.pending)save(p,state.value.copy(pending=false,leaving=true))}}catch(e:Exception){cancelLeaving(p);throw e}}
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p))state.value=state.value.copy(leaving=false)}
 fun valid(f:SuggestionForm)=if(f.revision==null)SuggestionRules.valid(f.title,f.description)else SuggestionRules.count(f.description)<=5000&&SuggestionRules.count(f.processingNote)<=SuggestionRules.PROCESSING_NOTE_LIMIT
 suspend fun submit(p:PageStamp)=mutex.withLock{
  checkPage(p);var f=state.value;check(!f.pending&&f.phase in listOf("EDIT","PENDING"));val retry=f.frozen!=null
  if(!retry){require(valid(f));check(f.hasPermittedEdit);check(!f.statusChanged||f.canChangeStatus);check(!f.processingNoteChanged||f.canEditProcessingNote);val payload=JSONObject().put("suggestionId",f.id)
   if(f.revision==null){check(p.scope.accountKey in listOf("peng","ping"));payload.put("title",f.title.trim()).put("description",f.description)}else{if(f.canEditDescription)payload.put("description",f.description);if(f.statusChanged)payload.put("status",f.status);if(f.processingNoteChanged)payload.put("processingNote",f.processingNote)}
   val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload).toString();f=f.copy(frozen=envelope,phase="PENDING");save(p,f)
  }
  state.value=f.copy(phase="SENDING",message="正在同步…")
  try{val envelope=JSONObject(f.frozen!!);check(envelope.getString("deviceId")==p.scope.deviceId&&envelope.getString("datasetEpoch")==p.scope.datasetEpoch&&envelope.getJSONObject("payload").getString("suggestionId")==f.id);var r=if(retry)request(p,"GET","/api/v1/operations/${envelope.getString("operationId")}")else null
   if(r==null||r.status==404&&r.body.optString("code")=="NOT_FOUND")r=request(p,if(f.revision==null)"PUT"else"PATCH",suggestionPath(f.id),f.frozen,draftSlot=f.id)
   val reply=checkNotNull(r)
   when(reply.status){200->{val result=reply.body.getJSONObject("result");check(reply.body.getInt("status")==200&&result.getString("kind")=="suggestion"&&result.getString("id")==f.id&&result.getLong("revision")==((f.revision?:0)+1));save(p,f.copy(frozen=null,revision=result.getLong("revision"),phase="SAVED",remote=null,statusChanged=false,processingNoteChanged=false,message="建议已同步"))}
    409->if(reply.body.optString("code")=="REVISION_CONFLICT")save(p,f.copy(phase="CONFLICT",remote=null,message="共享建议已变化。本机内容与原请求保留，请核对完整远端"))else save(p,f.copy(phase="IDENTITY_CHANGED",remote=null,message="身份或资料空间变化；原请求不会改投"))
    401,403,404,412->protect(p,reply,f)
    400->save(p,f.copy(phase="REVIEW_REQUIRED",remote=null,message="服务未接受原请求；请核对后继续修改"))
    else->save(p,f.copy(phase="PENDING",message="同步未确认；请重试同一原操作"))
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))save(p,f.copy(phase="PENDING",message="同步未确认；本机与原请求保留，可重试"))}
 }
 suspend fun fetchConflict(p:PageStamp)=mutex.withLock{checkPage(p);val f=state.value;check(f.phase=="CONFLICT");val r=request(p,"GET",suggestionPath(f.id));if(r.status==200){check(r.body.getString("id")==f.id);save(p,f.copy(remote=r.body))}else protect(p,r,f)}
 private suspend fun absent(p:PageStamp,f:SuggestionForm):Boolean{val frozen=JSONObject(checkNotNull(f.frozen));val r=request(p,"GET","/api/v1/operations/${frozen.getString("operationId")}");return r.status==404&&r.body.optString("code")=="NOT_FOUND"}
 suspend fun review(p:PageStamp,shown:JSONObject)=mutex.withLock{checkPage(p);val f=state.value;check(f.phase=="CONFLICT"&&f.remote?.toString()==shown.toString());check(absent(p,f)){"ORIGINAL_OPERATION_NOT_ABSENT"};val r=request(p,"GET",suggestionPath(f.id));if(r.status!=200){protect(p,r,f);return@withLock};check(r.body.getString("id")==f.id);if(r.body.toString()!=shown.toString()){save(p,f.copy(remote=r.body,message="共享建议再次变化，请重新核对"));return@withLock};save(p,f.withRemoteAccess(from(p,shown)).copy(revision=shown.getLong("revision"),frozen=null,phase="EDIT",message="已核对；本机内容保留。请再次明确保存"))}
 suspend fun reopenRefused(p:PageStamp,shown:String)=mutex.withLock{checkPage(p);val f=state.value;check(f.phase=="REVIEW_REQUIRED"&&f.frozen==shown);if(absent(p,f))save(p,f.copy(frozen=null,phase="EDIT",message="已确认原操作未提交。请检查本机内容后再次保存"))else save(p,f.copy(message="无法确认原操作未提交；原请求保留"))}
}
