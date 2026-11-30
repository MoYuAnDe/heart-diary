package cn.heartdiary.m1.lab.data

import android.net.Uri
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID

data class CoupleForm(val target:String="",val name:String="",val date:String="",val revision:Long?=null,val avatar:String?=null,val local:LocalOriginal?=null,val frozen:String?=null,val uploadId:String?=null,val verified:Boolean=false,val phase:String="EDIT",val message:String="",val remote:JSONObject?=null,val pending:Boolean=false,val leaving:Boolean=false,val publishedName:String="",val publishedAvatar:String?=null,val savePart:String="all")

internal object CoupleFormRuntimeProbe {
 @Volatile var afterCommit:(suspend (PageStamp)->Unit)?=null
 suspend fun committed(p:PageStamp){if(BuildConfig.DEBUG)afterCommit?.invoke(p)}
}

/** Account/epoch/device-scoped encrypted forms. Only an explicit Save freezes a command.
 * This queue is deliberately separate from diary commands and never replays across identities. */
class CoupleRepository internal constructor(private val data:PageData,private val mediaFiles:MediaFiles,private val pageAccess:PageAccess) {
 val state=MutableStateFlow(CoupleForm())
 private val mutations=Mutex()
 private var editSequence=0L
 private fun key(p:PageStamp,target:String)="couple-form|${p.scope.datasetEpoch}|${p.scope.deviceId}|$target"
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p,id),id,"SINGLE"){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutations.withLock {
  checkPage(p)
  removeLocalForm(data,pageAccess,p,key(p,id),id,"SINGLE"){if(state.value.target==id)state.value=CoupleForm()}
 }
 private fun store(p:PageStamp)=mediaFiles.originals{pageAccess.current(p)}
 private fun originalStamp(p:PageStamp)=p.scope.copy(entityId="profile-${state.value.target}",draftRevision=1)
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.PROFILE,Screen.START_DATE)){"STALE_PROFILE_PAGE"}}
 private fun encode(p:PageStamp,f:CoupleForm)=JSONObject().put("target",f.target).put("name",f.name).put("date",f.date).put("revision",f.revision?:JSONObject.NULL).put("avatar",f.avatar?:JSONObject.NULL).put("local",f.local?.let{store(p).encode(it)}?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL).put("uploadId",f.uploadId?:JSONObject.NULL).put("verified",f.verified).put("phase",f.phase).put("publishedName",f.publishedName).put("publishedAvatar",f.publishedAvatar?:JSONObject.NULL).put("savePart",f.savePart)
 private fun acknowledged(f:CoupleForm,revision:Long,message:String):CoupleForm {
  if(f.target=="start")return f.copy(revision=revision,frozen=null,phase="SAVED",message=message,savePart="all")
  val sent=JSONObject(checkNotNull(f.frozen)).getJSONObject("payload")
  val name=sent.getString("name");val avatar=sent.optString("avatarAssetId").takeUnless{it.isBlank()||it=="null"}
  val unsubmitted=f.name.trim()!=name||f.avatar!=avatar
  return f.copy(revision=revision,frozen=null,phase=if(unsubmitted)"EDIT"else"SAVED",message=message,
   publishedName=name,publishedAvatar=avatar,savePart="all")
 }
 private suspend fun save(p:PageStamp,f:CoupleForm,publish:Boolean=true){checkPage(p);check(data.writePageCache(p.scope,key(p,f.target),encode(p,f).toString(),current={pageAccess.current(p)}));CoupleFormRuntimeProbe.committed(p);if(publish&&pageAccess.current(p))state.value=f}
 suspend fun load(p:PageStamp,target:String,remote:JSONObject){checkPage(p);val cached=data.readPageCache(p.scope,key(p,target))?.let{JSONObject(it)};checkPage(p)
  val fresh=CoupleForm(target,name=remote.optString("name","").takeUnless{it=="null"}?:"",date=remote.optString("date",""),revision=if(remote.isNull("revision"))null else remote.getLong("revision"),avatar=remote.optString("avatarAssetId").takeUnless{it.isBlank()||it=="null"},publishedName=remote.optString("name","").takeUnless{it=="null"}?:"",publishedAvatar=remote.optString("avatarAssetId").takeUnless{it.isBlank()||it=="null"})
  state.value=if(cached==null||cached.optString("phase")=="SAVED")fresh else CoupleForm(target,cached.getString("name"),cached.getString("date"),if(cached.isNull("revision"))null else cached.getLong("revision"),cached.optString("avatar").takeUnless{it.isBlank()||it=="null"},cached.optJSONObject("local")?.let{store(p).decode(it)},cached.optString("frozen").takeUnless{it.isBlank()||it=="null"},cached.optString("uploadId").takeUnless{it.isBlank()||it=="null"},cached.optBoolean("verified"),if(cached.optString("phase") in listOf("CONFLICT","FORBIDDEN","REVIEW_REQUIRED"))cached.getString("phase")else if(cached.isNull("frozen"))"EDIT"else"PENDING",message="本机未完成的修改已保留",remote=remote,publishedName=cached.optString("publishedName",fresh.publishedName),publishedAvatar=if(cached.has("publishedAvatar"))cached.optString("publishedAvatar").takeUnless{it.isBlank()||it=="null"}else fresh.publishedAvatar,savePart=cached.optString("savePart","all"))
 }
 /** Publish before launching IO so delayed commits cannot replace the latest IME value. */
 fun editVisible(p:PageStamp,name:String?=null,date:String?=null):Long? {
  if(!pageAccess.current(p)||pageAccess.value.screen !in listOf(Screen.PROFILE,Screen.START_DATE))return null
  val f=state.value;if(f.leaving||f.frozen!=null||f.phase=="SENDING")return null
  state.value=f.copy(name=name?:f.name,date=date?:f.date,phase="EDIT",message="正在暂存本机…",pending=true)
  return ++editSequence
 }
 suspend fun persistEdit(p:PageStamp,sequence:Long)=mutations.withLock {
  checkPage(p);if(sequence!=editSequence)return@withLock
  val shown=state.value;check(shown.frozen==null)
  try{save(p,shown.copy(pending=false),publish=false)
   if(pageAccess.current(p)&&sequence==editSequence)state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")
  }catch(e:Exception){if(pageAccess.current(p)&&sequence==editSequence)state.value=state.value.copy(message="尚未保存到本机，输入仍保留，请重试。" );throw e}
 }
 suspend fun edit(p:PageStamp,name:String?=null,date:String?=null){checkPage(p);persistEdit(p,checkNotNull(editVisible(p,name,date)){"PROFILE_NOT_EDITABLE"})}
 /** Navigation keeps this page's identity valid until the last visible edit is durable. */
 suspend fun flushPending(p:PageStamp){
  checkPage(p);state.value=state.value.copy(leaving=true)
  if(!state.value.pending)return
  try{mutations.withLock {
   checkPage(p)
   if(state.value.pending){val latest=state.value;save(p,latest.copy(pending=false),publish=false);checkPage(p);state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")}
  }}catch(e:Exception){cancelLeaving(p);if(pageAccess.current(p))state.value=state.value.copy(message="尚未保存到本机，输入仍保留，请重试。" );throw e}
 }
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p))state.value=state.value.copy(leaving=false)}
 private fun original(p:PageStamp,f:CoupleForm,shown:String):String {
  check(f.phase=="REVIEW_REQUIRED"&&f.frozen==shown){"ORIGINAL_OPERATION_CHANGED"};val op=originalOperation(p,shown,f.revision);val payload=JSONObject(shown).getJSONObject("payload")
  check(if(f.target=="start")payload.getString("date")==f.date else f.target in listOf("peng","ping")&&payload.getString("name")==coupleSubmissionPayload(f,f.savePart).getString("name")&&payload.opt("avatarAssetId")==coupleSubmissionPayload(f,f.savePart).opt("avatarAssetId")){"PROFILE_ORIGINAL_BINDING_CHANGED"};return op
 }
 suspend fun reopenRefused(p:PageStamp,displayedFrozen:String){
  val op=mutations.withLock{checkPage(p);original(p,state.value,displayedFrozen)}
  try{val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v1/operations/$op",a.token);applyOriginalReceipt(p,displayedFrozen,r.status,r.body)}
  catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))applyOriginalReceipt(p,displayedFrozen,0,JSONObject())}
 }
 internal suspend fun applyOriginalReceipt(p:PageStamp,shown:String,status:Int,body:JSONObject):Unit=mutations.withLock {
  checkPage(p);val f=state.value;original(p,f,shown)
  when(originalReceiptDecision(status,body,if(f.target=="start")"relationship"else"profile",if(f.target=="start")"couple-lab"else f.target,(f.revision?:0)+1)){
   "ACK"->save(p,acknowledged(f,body.getJSONObject("result").getLong("revision"),"已核对原操作保存成功"))
   "ABSENT"->save(p,f.copy(frozen=null,phase="EDIT",message="已核对原操作没有回执；本机资料和原件保留，可以继续修改或删除本机暂存"))
   else->{save(p,f.copy(message="暂时无法确认原操作结果；本机资料和原请求保留，请再次核对"));if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body))}
  };Unit
 }
 suspend fun choose(p:PageStamp,uri:Uri)=mutations.withLock{checkPage(p);val f=state.value;check(!f.pending&&!f.leaving&&f.target in listOf("peng","ping")&&f.frozen==null)
  state.value=f.copy(leaving=true)
  try{
   val a=data.pageSession(p.scope);checkPage(p);val originals=store(p);var copied:LocalOriginal?=null
   try{copied=withContext(Dispatchers.IO){originals.copyPickedOriginal(uri,a.account,originalStamp(p))};checkPage(p);withContext(NonCancellable){save(p,f.copy(local=copied,avatar=copied!!.assetId,uploadId=null,verified=false,phase="EDIT",message="头像原件已暂存本机，尚未同步"));copied=null}}finally{copied?.let{originals.discardUnpublished(it)}}
  }finally{cancelLeaving(p)}
 }
 suspend fun submit(p:PageStamp,part:String="all")=mutations.withLock{checkPage(p);var f=state.value
  require(part in setOf("all","name","avatar")){"INVALID_PROFILE_SAVE_PART"}
  if(f.frozen==null)f=f.copy(savePart=if(f.target=="start")"all"else part)
  check((!f.pending||f.frozen!=null)&&!f.leaving){"VISIBLE_PROFILE_FIELDS_NOT_PERSISTED"}
  require(if(f.target=="start")try{java.time.LocalDate.parse(f.date);true}catch(_:Exception){false}else coupleSubmissionPayload(f,f.savePart).getString("name").length in 1..12){"INVALID_PROFILE_FIELDS"}
  if(f.phase=="CONFLICT")return@withLock
  val needsFreeze=f.frozen==null||f.pending
  if(f.frozen==null){val payload=coupleSubmissionPayload(f,f.savePart);val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload);f=f.copy(frozen=envelope.toString(),phase="PENDING")}
  if(needsFreeze){
   // editVisible runs outside this mutex: publish the immutable request before IO.
   // A failed local freeze retries this same request and cannot reach the network.
   state.value=f.copy(pending=true,phase="SENDING",message="正在保存本机请求…")
   try{f=f.copy(pending=false);save(p,f)}
   catch(e:Exception){if(pageAccess.current(p))state.value=f.copy(pending=true,phase="PENDING",message="尚未保存本机请求，输入和原请求仍保留，请重试保存。");throw e}
  }
  checkPage(p);state.value=f.copy(phase="SENDING",message="正在同步…")
  try{val a=data.pageSession(p.scope);val http=mediaFiles.http;val identity=JSONObject().put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch)
   if(f.savePart!="name"&&f.local!=null&&!f.verified){val local=f.local!!;run{val begun=http.json("/api/v1/uploads",a.token,JSONObject(identity.toString()).put("assetId",local.assetId).put("sha256",local.sha256).put("bytes",local.bytes).put("mime",local.mime));checkPage(p);check(begun.getString("assetId")==local.assetId);check(f.uploadId==null||f.uploadId==begun.getString("uploadId"));f=f.copy(uploadId=begun.getString("uploadId"),verified=begun.optString("state")=="verified");save(p,f)}
    if(!f.verified){withContext(Dispatchers.IO){store(p).openVerified(a.account,local,originalStamp(p)).use{read->http.put(f.uploadId!!,a.token,p.scope,read.file){check(pageAccess.current(p)){"STALE_PROFILE_PAGE"}}}};checkPage(p);http.json("/api/v1/uploads/${f.uploadId}/complete",a.token,identity);checkPage(p);f=f.copy(verified=true);save(p,f)}
   }
   val path=if(f.target=="start")"/api/v2/start"else"/api/v2/profiles/${f.target}";val reply=data.api.call("PUT",path,a.token,f.frozen,draftSubmission=data.preparePrivateFormSubmission(p.scope,key(p,f.target),f.target));checkPage(p)
   when(reply.status){200->{save(p,acknowledged(f,reply.body.getJSONObject("result").getLong("revision"),when(f.savePart){"name"->"昵称已保存";"avatar"->"头像已更新";else->"已同步到当前服务"}))};409->{val latest=data.api.call("GET","/api/v2/couple",a.token);checkPage(p);save(p,f.copy(phase="CONFLICT",remote=null,message="已同步内容或身份已变化，请重新核对"));if(latest.status==200&&reply.body.optString("code")=="REVISION_CONFLICT")state.value=state.value.copy(remote=selected(latest.body,f.target))};401->{save(p,f.copy(phase="AUTH_REQUIRED",message="请重新登录，本机修改保留"));data.applyUnauthorized(CapturedResponse(p.scope,401,reply.body))};403->save(p,f.copy(phase="FORBIDDEN",message="当前账号无权修改，本机内容保留"));else->save(p,f.copy(phase="PENDING",message="同步未确认；本机修改保留，联网后重试同一操作"))}
  }catch(e:CancellationException){throw e}catch(e:MediaHttpException){if(pageAccess.current(p)){
   when(e.status){
    401->{save(p,f.copy(phase="AUTH_REQUIRED",message="头像上传的登录状态已失效，请重新登录；本机原件和原操作保留"));data.applyUnauthorized(CapturedResponse(p.scope,401,JSONObject().put("code","MEDIA_AUTH_REQUIRED")))}
    403->save(p,f.copy(phase="FORBIDDEN",message="当前身份无权上传，请核对账号与设备；本机原件保留"))
    409->save(p,f.copy(phase="CONFLICT",remote=null,message="上传状态或数据代次已变化，请核对；本机原件和原操作保留"))
    400,404->save(p,f.copy(phase="REVIEW_REQUIRED",message="头像上传需要人工核对，本机原件和原操作保留"))
    else->save(p,f.copy(phase="PENDING",message="服务或网络暂不可用；本机修改保留，可重试同一操作"))
   }
  }}catch(_:Exception){if(pageAccess.current(p))save(p,f.copy(phase="PENDING",message="同步未确认；本机修改保留，联网后重试同一操作"))}
 }
 /** The UI displays this exact revision before confirmation; it is never adopted silently. */
 suspend fun review(p:PageStamp,displayed:JSONObject)=mutations.withLock{checkPage(p);val f=state.value;check(f.phase=="CONFLICT"&&f.remote?.toString()==displayed.toString());val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/couple",a.token);checkPage(p);check(r.status==200&&selected(r.body,f.target).toString()==displayed.toString()){"PROFILE_CHANGED_AGAIN"};save(p,f.copy(revision=if(displayed.isNull("revision"))null else displayed.getLong("revision"),frozen=null,phase="EDIT",remote=null,publishedName=displayed.optString("name",f.publishedName),publishedAvatar=displayed.optString("avatarAssetId").takeUnless{it.isBlank()||it=="null"},message="已按刚才显示的版本重新核对；请再次点击保存并同步"))}
 companion object {fun selected(couple:JSONObject,target:String):JSONObject=if(target=="start")couple.getJSONObject("start")else couple.getJSONArray("profiles").let{a->(0 until a.length()).map{a.getJSONObject(it)}.single{it.getString("role")==target}}}
}
