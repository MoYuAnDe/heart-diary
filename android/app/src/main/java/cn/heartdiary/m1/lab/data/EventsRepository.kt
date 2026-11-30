package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

data class EventForm(val id:String="",val title:String="",val date:String="",val annual:Boolean=false,val meeting:Boolean=false,val endDate:String="",val revision:Long?=null,val frozen:String?=null,val method:String="PUT",val phase:String="EDIT",val message:String="",val remote:JSONObject?=null,val pending:Boolean=false,val leaving:Boolean=false)

internal object EventFormRuntimeProbe {
 @Volatile var beforePersist:(suspend (PageStamp)->Unit)?=null
 suspend fun persist(p:PageStamp){if(BuildConfig.DEBUG)beforePersist?.invoke(p)}
}

/** Encrypted PageCache only; no Room migration and no diary outbox changes. */
class EventsRepository internal constructor(private val data:PageData,private val pageAccess:PageAccess) {
 val state=MutableStateFlow(EventForm())
 private val mutex=Mutex()
 private var editSequence=0L
 private var newEditor:Pair<String,String>?=null
 private fun key(p:PageStamp)="events-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.EVENTS,Screen.EVENT_EDITOR)){"STALE_EVENT_PAGE"}}
 private fun encode(f:EventForm)=JSONObject().put("id",f.id).put("title",f.title).put("date",f.date).put("annual",f.annual).put("meeting",f.meeting).put("endDate",f.endDate).put("revision",f.revision?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL).put("method",f.method).put("phase",f.phase).put("message",f.message).put("remote",f.remote?:JSONObject.NULL)
 private fun decode(j:JSONObject)=EventForm(j.getString("id"),j.getString("title"),j.getString("date"),j.getBoolean("annual"),j.getBoolean("meeting"),j.getString("endDate"),if(j.isNull("revision"))null else j.getLong("revision"),if(j.isNull("frozen"))null else j.getString("frozen"),j.optString("method","PUT"),j.optString("phase","EDIT"),j.optString("message"),j.optJSONObject("remote"))
 private suspend fun all(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p),id){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  removeLocalForm(data,pageAccess,p,key(p),id){editSequence++;if(state.value.id==id)state.value=EventForm()}
 }
 private suspend fun save(p:PageStamp,f:EventForm,publish:Boolean=true){checkPage(p);val forms=all(p);checkPage(p);forms.put(f.id,encode(f));check(data.writePageCache(p.scope,key(p),forms.toString(),current={pageAccess.current(p)}));if(publish&&pageAccess.current(p))state.value=f}
 suspend fun drafts(p:PageStamp):List<JSONObject>{checkPage(p);val forms=all(p);checkPage(p);return forms.keys().asSequence().map{forms.getJSONObject(it)}.filter{it.optString("phase") !in listOf("SAVED","DELETED")}.toList()}
 suspend fun load(p:PageStamp,id:String)=mutex.withLock {
  checkPage(p);val cached=all(p).optJSONObject(id)?.let(::decode);checkPage(p)
  if(cached==null&&newEditor==(p.scope.scopeNonce to id)&&state.value.id==id&&state.value.phase=="EDIT"&&state.value.revision==null){
   state.value=state.value.copy(leaving=false)
   return@withLock true
  }
  if(cached!=null&&cached.phase !in listOf("SAVED","DELETED")){state.value=cached.copy(phase=when(cached.phase){"SENDING","AUTH_REQUIRED"->if(cached.frozen!=null)"PENDING"else"EDIT";else->cached.phase},message="本机未完成的修改已保留；请核对后继续");return@withLock true}
  val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/events/$id",a.token);checkPage(p)
  if(r.status!=200){if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body));if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404->"NOT_FOUND";409,412->"CHANGED";else->"NETWORK_ERROR"});return@withLock false};val j=r.body;check(j.getString("id")==id)
  state.value=EventForm(id,j.optString("title").takeUnless{it=="null"}?:"",j.optString("date").takeUnless{it=="null"}?:"",j.optBoolean("annual"),if(j.has("meeting")&&!j.isNull("meeting"))j.optBoolean("meeting")else !j.optBoolean("annual")&&j.optString("title").contains("见面"),j.optString("endDate").takeUnless{it=="null"}?:"",j.getLong("revision"),phase=if(!j.isNull("deletedAt"))"REMOTE_DELETED"else"EDIT",message=if(j.isNull("title")||j.isNull("date")||j.isNull("annual"))"旧资料存在未记载字段，年度选项当前仅为表单默认值。请核对完整资料后明确保存，保存前不会补写远端。"else"",remote=j)
  true
 }
 suspend fun create(p:PageStamp):String=mutex.withLock {checkPage(p);val fresh=EventForm(id=UUID.randomUUID().toString());save(p,fresh);newEditor=p.scope.scopeNonce to fresh.id;fresh.id}
 /** Called synchronously from the UI before any coroutine launch, so IME never sees an old value. */
 fun editVisible(p:PageStamp,title:String?=null,date:String?=null,annual:Boolean?=null,meeting:Boolean?=null,endDate:String?=null):Long? {
  if(!pageAccess.current(p)||pageAccess.value.screen!=Screen.EVENT_EDITOR)return null
  val f=state.value;if(f.leaving||f.frozen!=null||f.phase in listOf("REMOTE_DELETED","DELETED","SAVED","SENDING"))return null;val isMeeting=meeting?:f.meeting
  state.value=f.copy(title=title?:f.title,date=date?:f.date,meeting=isMeeting,annual=if(isMeeting)false else annual?:f.annual,endDate=if(isMeeting)endDate?:f.endDate else "",phase="EDIT",message="正在暂存本机…",pending=true)
  return ++editSequence
 }
 suspend fun persistEdit(p:PageStamp,sequence:Long)=mutex.withLock {
  checkPage(p);if(sequence!=editSequence)return@withLock
  val shown=state.value;check(shown.frozen==null);EventFormRuntimeProbe.persist(p);checkPage(p)
  save(p,shown.copy(pending=false),publish=false)
  if(pageAccess.current(p)&&sequence==editSequence)state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")
 }
 /** Keep the old nonce valid until its last visible snapshot is durable, then navigation may leave. */
 suspend fun flushPending(p:PageStamp){
  checkPage(p);state.value=state.value.copy(leaving=true)
  try{mutex.withLock {
   checkPage(p);state.value=state.value.copy(leaving=true)
   if(state.value.pending){val latest=state.value;save(p,latest.copy(pending=false),publish=false);checkPage(p);state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")}
  }}catch(e:Exception){cancelLeaving(p);throw e}
 }
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p))state.value=state.value.copy(leaving=false)}
 fun valid(f:EventForm):Boolean=try{val start=LocalDate.parse(f.date);val end=f.endDate.trim();f.title.trim().length in 1..60&&(!f.meeting||!f.annual)&&(end.isEmpty()||(f.meeting&&!LocalDate.parse(end).isBefore(start)))}catch(_:Exception){false}
 suspend fun submit(p:PageStamp,delete:Boolean=false)=mutex.withLock {
  checkPage(p);var f=state.value;check(!f.pending){"VISIBLE_EVENT_FIELDS_NOT_PERSISTED"};check(f.phase !in listOf("CONFLICT","IDENTITY_CHANGED","REMOTE_DELETED","DELETED","AUTH_REQUIRED","FORBIDDEN","REVIEW_REQUIRED"))
  if(f.frozen==null){require(if(delete)f.revision!=null else valid(f));if(!delete)f=f.copy(endDate=f.endDate.trim());val payload=JSONObject().put("eventId",f.id);if(!delete)payload.put("title",f.title.trim()).put("date",f.date).put("annual",f.annual).put("meeting",f.meeting).put("endDate",f.endDate)
   val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload).toString()
   f=f.copy(frozen=envelope,method=if(delete)"DELETE"else"PUT",phase="PENDING");state.value=f.copy(pending=true);save(p,f)
  }
  checkPage(p);state.value=f.copy(phase="SENDING",message="正在同步…")
  var classified:EventForm?=null
  try{val a=data.pageSession(p.scope);val r=data.api.call(f.method,"/api/v2/events/${f.id}",a.token,f.frozen,draftSubmission=data.preparePrivateFormSubmission(p.scope,key(p),f.id));checkPage(p)
   when(r.status){
    200->{val result=r.body.getJSONObject("result");check(r.body.getInt("status")==200&&result.getString("kind")=="event"&&result.getString("id")==f.id&&result.getLong("revision")==((f.revision?:0)+1)){"EVENT_RECEIPT_MISMATCH"};save(p,f.copy(frozen=null,revision=result.getLong("revision"),phase=if(f.method=="DELETE")"DELETED"else"SAVED",message=if(f.method=="DELETE")"已删除共享事件"else"已同步到双方共享事件"))}
    409->{classified=f.copy(phase="IDENTITY_CHANGED",message="数据代次或身份已变化；原请求保留，不会改投");if(r.body.optString("code") in listOf("REVISION_CONFLICT","EVENT_DELETED")){classified=f.copy(phase="CONFLICT",remote=null,message="远端内容已变化，请核对完整远端版本");save(p,f.copy(phase="CONFLICT",remote=null,message="远端内容已变化。本机内容和原请求保留，请核对完整远端版本"));val remote=data.api.call("GET","/api/v2/events/${f.id}",a.token);checkPage(p);if(remote.status==200)save(p,f.copy(phase="CONFLICT",remote=remote.body,message="远端内容已变化。本机内容和原请求保留，请核对完整远端版本"))}else save(p,f.copy(phase="IDENTITY_CHANGED",remote=null,message="数据代次或身份已变化；原请求保留在原身份空间，不会改投"))}
    401->{classified=f.copy(phase="AUTH_REQUIRED",message="请重新登录，本机内容和原请求保留");save(p,classified!!);data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}
    403->{classified=f.copy(phase="FORBIDDEN",message="当前身份无权维护事件，本机内容保留");save(p,classified!!)}
    400,404,412->{classified=f.copy(phase="REVIEW_REQUIRED",message="服务未接受原请求，请核对；本机内容和原请求保留");save(p,classified!!)}
    else->save(p,f.copy(phase="PENDING",message="同步未确认；联网后重试同一操作"))
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p)){val protected=state.value.takeIf{it.phase in listOf("CONFLICT","AUTH_REQUIRED","FORBIDDEN","IDENTITY_CHANGED","REVIEW_REQUIRED")}?:classified;if(protected!=null)save(p,protected)else save(p,f.copy(phase="PENDING",message="同步未确认；本机保留原请求，可重试"))}}
 }
 /** Only a definitive rejection plus an absent receipt permits explicit editing of a new request. */
 suspend fun reopenRefused(p:PageStamp,displayedFrozen:String)=mutex.withLock {
  checkPage(p);val f=state.value;check(f.phase=="REVIEW_REQUIRED"&&f.frozen==displayedFrozen);val envelope=JSONObject(displayedFrozen)
  check(envelope.getString("deviceId")==p.scope.deviceId&&envelope.getString("datasetEpoch")==p.scope.datasetEpoch&&envelope.getJSONObject("payload").getString("eventId")==f.id)
  val a=data.pageSession(p.scope);val reply=data.api.call("GET","/api/v1/operations/${envelope.getString("operationId")}",a.token);checkPage(p)
  when {
   reply.status==404&&reply.body.optString("code")=="NOT_FOUND"->save(p,f.copy(frozen=null,method="PUT",phase="EDIT",message="已核对：原操作未提交。可以修改本机内容，再明确保存；版本与原数据空间保持。"))
   reply.status==401->{save(p,f.copy(phase="AUTH_REQUIRED",message="请重新登录。原请求保留，尚未解冻"));data.applyUnauthorized(CapturedResponse(p.scope,401,reply.body))}
   reply.status==403->save(p,f.copy(phase="FORBIDDEN",message="无权核对原操作；本机内容和原请求保留"))
   reply.status==409->save(p,f.copy(phase="IDENTITY_CHANGED",message="原操作身份或数据空间已变化；原请求保留，不会改投"))
   else->save(p,f.copy(message=if(reply.status==200)"原操作已有服务回执，不能直接解冻。请刷新共享事件核对；原请求保留。"else"暂时无法确认原操作未提交；原请求保留，请稍后再次核对。"))
  }
 }
 /** Re-fetch without rebasing until user has seen and explicitly approved this exact row. */
 suspend fun fetchConflict(p:PageStamp)=mutex.withLock {checkPage(p);val f=state.value;check(f.phase=="CONFLICT");val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/events/${f.id}",a.token);checkPage(p);check(r.status==200);save(p,f.copy(remote=r.body))}
 suspend fun review(p:PageStamp,displayed:JSONObject,asNew:Boolean=false):String?=mutex.withLock {
  checkPage(p);val f=state.value;check(f.phase in listOf("CONFLICT","REMOTE_DELETED")&&f.remote?.toString()==displayed.toString());val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/events/${f.id}",a.token);checkPage(p)
  if(r.status!=200||r.body.toString()!=displayed.toString()){if(r.status==200)save(p,f.copy(remote=r.body,message="远端再次变化，请重新查看完整版本"));error("EVENT_CHANGED_AGAIN")}
  val deleted=!displayed.isNull("deletedAt");check(deleted==asNew)
  if(asNew){save(p,f.copy(phase="DELETED",message="已另存本机新事件"));val next=f.copy(id=UUID.randomUUID().toString(),revision=null,frozen=null,method="PUT",phase="EDIT",remote=null,message="已另存新ID；请明确保存并同步");save(p,next);next.id}
  else {save(p,f.copy(revision=displayed.getLong("revision"),frozen=null,phase="EDIT",remote=null,message=if(f.method=="DELETE")"已核对。若仍要删除，请再次点击删除并确认"else"已核对。请再次点击保存并同步"));null}
 }
}
