package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.CapturedResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject

internal fun accountSecurityApiPathAllowed(path:String)=path.matches(Regex("/api/v2/account-security/(?:devices[?]role=(?:peng|ping|admin)|password|reset-password|revoke-device|revoke-others)"))
internal fun ownPasswordRouteAvailable(role:String)=role=="admin"||BuildConfig.LEGACY_FIXTURE_LOGIN

data class SecurityDevice(val deviceId:String,val name:String?,val registeredAt:String?,val loginAt:String?,val lastActiveAt:String?,val activeSessionCount:Int,val status:String,val current:Boolean)
data class SecurityState(val targetRole:String?=null,val phase:String="IDLE",val devices:List<SecurityDevice> = emptyList(),val currentDeviceId:String?=null,val message:String="",val errors:Map<String,String> = emptyMap(),val busy:Boolean=false,val ownPasswordAvailable:Boolean=false)

/** Debug-only ordering of a real HTTP reply; never supplies or changes a response. */
internal object AccountSecurityRuntimeProbe {
 @Volatile var afterReply:(suspend(PageStamp,String,Int)->Unit)?=null
 suspend fun reply(p:PageStamp,action:String,status:Int){if(cn.heartdiary.m1.lab.BuildConfig.DEBUG)afterReply?.invoke(p,action,status)}
}

/** Security commands exist only during this explicit call. No PageCache, outbox, receipt, or retry. */
class AccountSecurityRepository internal constructor(private val data:SecurityData,private val pageAccess:PageAccess) {
 val state=MutableStateFlow(SecurityState())
 private val mutation=Mutex()
 private var sequence=0L
 private fun active(p:PageStamp)=pageAccess.current(p)&&pageAccess.value.screen in screens
 private fun checkPage(p:PageStamp){check(active(p)){"STALE_PAGE_SCOPE"}}
 private suspend fun ownPasswordAvailable(p:PageStamp)=ownPasswordRouteAvailable(p.scope.accountKey)&&
  (p.scope.accountKey=="admin"||data.currentDeviceInstallation(p.scope.scopeNonce)==null)
 fun clear(){sequence++;state.value=SecurityState()}
 fun clearErrors(){state.value=state.value.copy(errors=emptyMap())}
 suspend fun load(p:PageStamp){
  checkPage(p);clear()
  if(pageAccess.value.screen==Screen.ACCOUNT_ADMIN&&p.scope.accountKey!="admin"){pageAccess.value=pageAccess.value.copy(phase="FORBIDDEN");return}
  val target=if(pageAccess.value.screen==Screen.ACCOUNT_DEVICES)pageAccess.value.id?:p.scope.accountKey else if(pageAccess.value.screen==Screen.ACCOUNT_ADMIN)null else p.scope.accountKey
  if(target!=null)check(target in roles&&(target==p.scope.accountKey||p.scope.accountKey=="admin"&&target in listOf("peng","ping")))
  val ownPassword=ownPasswordAvailable(p);checkPage(p)
  state.value=SecurityState(targetRole=target,phase="READY",ownPasswordAvailable=ownPassword);pageAccess.value=pageAccess.value.copy(phase="READY")
  if(pageAccess.value.screen==Screen.ACCOUNT_DEVICES)refresh(p)
 }
 suspend fun selectTarget(p:PageStamp,role:String){
  checkPage(p);check(p.scope.accountKey=="admin"&&pageAccess.value.screen==Screen.ACCOUNT_ADMIN&&role in listOf("peng","ping"));if(state.value.busy)return
  sequence++;state.value=SecurityState(targetRole=role,phase="READY")
 }
 suspend fun refresh(p:PageStamp,preserve:Boolean=false){
  checkPage(p);if(state.value.busy)return;val target=checkNotNull(state.value.targetRole);val ticket=++sequence
  fun current()=active(p)&&ticket==sequence&&state.value.targetRole==target
  state.value=state.value.copy(phase="LOADING",devices=if(preserve)state.value.devices else emptyList(),currentDeviceId=if(preserve)state.value.currentDeviceId else null,message="")
  try{
   val session=data.pageSession(p.scope);if(!current())return
   val r=data.api.call("GET","/api/v2/account-security/devices?role=$target",session.token)
   AccountSecurityRuntimeProbe.reply(p,"devices",r.status)
   if(!current())return
   if(r.status==401){unauthorized(p,r.body);return}
   if(r.status!=200){state.value=state.value.copy(phase=if(r.status==403)"FORBIDDEN"else"ERROR",message=if(r.status==403)"无法查看这个账号的设备。权限不足。"else"设备列表加载失败，请重试。");return}
   check(r.body.getString("targetRole")==target)
   val own=target==p.scope.accountKey
   val currentId=r.body.nullableString("currentDeviceId")
   check(if(own)currentId==p.scope.deviceId else currentId==null)
   val rows=r.body.getJSONArray("devices");val seen=mutableSetOf<String>()
   val devices=(0 until rows.length()).map{i->val row=rows.getJSONObject(i);val id=row.getString("deviceId");check(id.matches(Regex("[A-Za-z0-9_-]{1,80}"))&&seen.add(id));val status=row.getString("status");check(status in listOf("active","expired","signed_out"));val count=row.getInt("activeSessionCount");check(count>=0);val isCurrent=row.getBoolean("current");check(isCurrent==(own&&id==currentId));SecurityDevice(id,row.nullableString("name"),row.nullableString("registeredAt"),row.nullableString("loginAt"),row.nullableString("lastActiveAt"),count,status,isCurrent)}
   if(current())state.value=state.value.copy(phase="READY",devices=devices,currentDeviceId=currentId)
  }catch(e:CancellationException){throw e}catch(_:Exception){if(current())state.value=state.value.copy(phase="ERROR",message="设备列表加载失败，请重试。")}
 }
 private suspend fun unauthorized(p:PageStamp,body:JSONObject){
  if(!active(p))return
  state.value=SecurityState(phase="AUTH_REQUIRED")
  data.applyUnauthorized(CapturedResponse(p.scope,401,body),current={active(p)})
 }
 suspend fun changePassword(p:PageStamp,currentPassword:String,newPassword:String,confirmPassword:String)=password(p,false,currentPassword,newPassword,confirmPassword)
 suspend fun resetPassword(p:PageStamp,adminPassword:String,newPassword:String,confirmPassword:String)=password(p,true,adminPassword,newPassword,confirmPassword)
 private suspend fun password(p:PageStamp,reset:Boolean,proof:String,newPassword:String,confirmPassword:String){
  checkPage(p);if(state.value.busy||state.value.phase=="UNCERTAIN")return
  val target=if(reset)checkNotNull(state.value.targetRole)else p.scope.accountKey
  check(if(reset)p.scope.accountKey=="admin"&&target in listOf("peng","ping")&&pageAccess.value.screen==Screen.ACCOUNT_ADMIN else pageAccess.value.screen==Screen.PASSWORD_CHANGE&&ownPasswordAvailable(p))
  checkPage(p)
  val errors=buildMap{if(proof.isEmpty())put(if(reset)"adminPassword"else"currentPassword",if(reset)"请输入管理员登录密码"else"请输入当前登录密码");if(newPassword.length !in 8..256)put("newPassword","新密码需为 8–256 个字符");if(newPassword!=confirmPassword)put("confirmPassword","两次输入的新密码不一致")}
  if(errors.isNotEmpty()){state.value=state.value.copy(errors=errors,message="请检查标记的密码输入");return}
  val body=JSONObject().put(if(reset)"adminPassword"else"currentPassword",proof).put("newPassword",newPassword).put("confirmPassword",confirmPassword)
  if(reset)body.put("targetRole",target)
  post(p,if(reset)"reset-password"else"password",body,target,password=true)
 }
 suspend fun revokeDevice(p:PageStamp,deviceId:String){
  checkPage(p);val s=state.value;val target=checkNotNull(s.targetRole);check(s.phase=="READY"&&s.devices.any{it.deviceId==deviceId})
  post(p,"revoke-device",JSONObject().put("targetRole",target).put("deviceId",deviceId),target)
 }
 suspend fun revokeOthers(p:PageStamp,keepDeviceId:String){
  checkPage(p);val s=state.value;val target=checkNotNull(s.targetRole);check(s.phase=="READY"&&s.devices.any{it.deviceId==keepDeviceId});check(target!=p.scope.accountKey||keepDeviceId==s.currentDeviceId&&s.devices.any{it.current&&it.deviceId==keepDeviceId})
  post(p,"revoke-others",JSONObject().put("targetRole",target).put("keepDeviceId",keepDeviceId),target)
 }
 private suspend fun post(p:PageStamp,action:String,body:JSONObject,target:String,password:Boolean=false){
  checkPage(p);if(state.value.busy||state.value.phase=="UNCERTAIN"||!mutation.tryLock())return
  val ticket=++sequence
  fun current()=active(p)&&ticket==sequence&&state.value.targetRole==target
  state.value=state.value.copy(phase="SENDING",busy=true,errors=emptyMap(),message="正在提交，请稍候…")
  var sent=false
  try{
   val session=data.pageSession(p.scope);if(!current())return
   data.noteSecurityRequest(p.scope,target,password)
   if(!current()){data.resolveSecurityRequest(p.scope);return}
   sent=true
   val r=data.api.call("POST","/api/v2/account-security/$action",session.token,body.toString())
   AccountSecurityRuntimeProbe.reply(p,action,r.status)
   if(!current())return
   if(r.status==401){unauthorized(p,r.body);return}
   if(r.status!=200){
    if(r.status>=500||r.status in listOf(408,425)){uncertain(action);return}
    data.resolveSecurityRequest(p.scope)
    if(!current())return
    val code=r.body.optString("code");val field=when(code){"CURRENT_PASSWORD_INVALID"->"currentPassword";"ADMIN_PASSWORD_INVALID"->"adminPassword";"INVALID_NEW_PASSWORD","PASSWORD_REUSED"->"newPassword";"PASSWORD_MISMATCH"->"confirmPassword";else->null}
    val message=when(code){"LOGIN_THROTTLED"->"密码核对次数较多，请稍后重试";"CURRENT_PASSWORD_INVALID"->"当前登录密码不正确，请重新输入";"ADMIN_PASSWORD_INVALID"->"管理员登录密码不正确，请重新输入";"INVALID_NEW_PASSWORD"->"新密码需为 8–256 个字符";"PASSWORD_REUSED"->"新密码不能与现有账号密码相同，请换一个";"PASSWORD_MISMATCH"->"两次输入的新密码不一致";"FORBIDDEN"->"无权操作这个账号";"DEVICE_NOT_FOUND"->"设备记录有变化，请重新加载列表核对";else->"操作未完成，请核对后再试"}
    state.value=state.value.copy(phase=if(r.status==403&&field==null)"FORBIDDEN"else if(password)"EDIT"else"ERROR",busy=false,message=message,errors=if(field!=null)mapOf(field to message)else emptyMap());return
   }
   check(r.body.getString("targetRole")==target)
   if(password){check(r.body.getBoolean(if(action=="password")"changed"else"reset"));check(r.body.getBoolean("reauthenticationRequired")== (action=="password"))}else check(r.body.getBoolean("revoked"))
   val signedOut=action=="password"||!password&&r.body.getBoolean("currentSessionRevoked")
   data.resolveSecurityRequest(p.scope)
   if(!current())return
   state.value=state.value.copy(phase="SUCCESS",busy=false,message=if(password)if(action=="password")"密码已修改，请用新密码重新登录"else"${securityRoleName(target)}的密码已重置，原有登录已失效"else"所选设备已退出登录")
   if(signedOut){data.applyUnauthorized(CapturedResponse(p.scope,401,JSONObject()),if(password)"密码已修改，请用新密码重新登录。本机草稿、照片和待处理内容保留。"else"当前设备已退出登录。请正常登录，本机内容保留。",current={active(p)});return}
   if(!password){val message=state.value.message;refresh(p);if(active(p)&&state.value.targetRole==target)state.value=state.value.copy(message=message)}
  }catch(e:CancellationException){if(sent&&current())uncertain(action);throw e}catch(_:Exception){if(current())if(sent)uncertain(action)else state.value=state.value.copy(phase="ERROR",busy=false,message="操作尚未提交，请重新打开页面后再试。")}
  finally{body.remove("currentPassword");body.remove("adminPassword");body.remove("newPassword");body.remove("confirmPassword");mutation.unlock()}
 }
 private fun uncertain(action:String){
  val message=when(action){
   "password"->"暂时无法确认密码是否修改。请勿重复提交，可用新密码重新登录核对。"
   "reset-password"->"暂时无法确认目标账号的密码是否重置。请勿重复提交。"
   else->"暂时无法确认是否已退出登录。请先重新登录并查看设备列表。"
  }
  state.value=state.value.copy(phase="UNCERTAIN",busy=false,errors=emptyMap(),message=message)
 }
 suspend fun loginToCheck(p:PageStamp){checkPage(p);check(state.value.phase=="UNCERTAIN");data.applyUnauthorized(CapturedResponse(p.scope,401,JSONObject()),current={active(p)})}
 companion object {val roles=listOf("peng","ping","admin");val screens=listOf(Screen.ACCOUNT_SECURITY,Screen.PASSWORD_CHANGE,Screen.ACCOUNT_ADMIN,Screen.ACCOUNT_DEVICES)}
}
private fun JSONObject.nullableString(key:String)=if(!has(key)||isNull(key))null else getString(key).takeIf{it.isNotBlank()}
fun securityRoleName(role:String,profileName:String?=null)=MemberNames.displayName(role,profileName,"账号")
