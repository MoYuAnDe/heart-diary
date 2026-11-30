package cn.heartdiary.m1.lab.auth
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject
class SessionStore(private val db:LabDatabase,private val protection:ContentProtection){
 fun installation(a:AccountRow):String?=runCatching{
  protection.decrypt(a.accountKey,a.wrappedKey,"credential|${a.deviceId}",a.credentialCipher)
   .takeIf{it.startsWith("device-proof-only|")}?.substringAfter('|')?.takeIf{InstallationIdentity.uuid(it)}
 }.getOrNull()
 suspend fun loginInput(role:String,password:String,newDevice:Boolean=false):JSONObject {
  require(role in listOf("peng","ping","admin"));require(password.length<=256)
  val deviceName=listOf(android.os.Build.MANUFACTURER,android.os.Build.MODEL).filter{it.isNotBlank()&&it!="unknown"}.distinct().joinToString(" ").take(120)
  val input=JSONObject().put("role",role).put("password",password);if(deviceName.isNotBlank())input.put("deviceName",deviceName);val old=db.sessions().account(role)
  if(old!=null&&!newDevice){input.put("deviceId",old.deviceId).put("deviceCredential",protection.decrypt(role,old.wrappedKey,"credential|${old.deviceId}",old.credentialCipher))}
  return input
 }
 private fun tokenAad(a:AccountRow)="token|${a.deviceId}|${a.sessionGeneration}|${a.datasetEpoch}|${a.authGeneration}"
 fun token(a:AccountRow)=protection.decrypt(a.accountKey,a.wrappedKey,tokenAad(a),a.tokenCipher)
 /** Server proof completion supplies the role; no caller-selected role or shared secret. */
 suspend fun acceptDevice(body:JSONObject):AccountRow {
  val role=body.getString("role");check(role in listOf("peng","ping")&&body.getString("state")=="bound"){"DEVICE_NOT_BOUND"}
  fun id(key:String)=body.getString(key).also{check(InstallationIdentity.id(it)){"INVALID_DEVICE_SESSION"}}
  val installation=body.getString("installationId");check(InstallationIdentity.uuid(installation)&&body.getLong("bindingGeneration")>0){"INVALID_DEVICE_SESSION"}
  val device=id("deviceId");id("sessionId");val epoch=id("datasetEpoch");val auth=id("authGeneration");val generation=body.getLong("sessionGeneration");val token=body.getString("token")
  check(generation>0&&token.matches(Regex("[a-f0-9]{64}"))){"INVALID_DEVICE_SESSION"}
  val old=db.sessions().account(role)
  check(old==null||old.deviceId!=device||old.datasetEpoch!=epoch||old.authGeneration!=auth||generation>old.sessionGeneration){"STALE_DEVICE_SESSION"}
  val wrapped=old?.wrappedKey?:protection.create(role)
  // The legacy non-null column holds an explicit non-credential marker. No
  // password or reusable device secret is created for installation proof auth.
  val row=AccountRow(role,wrapped,device,protection.encrypt(role,wrapped,"credential|$device","device-proof-only|$installation"),"",generation,epoch,auth,true)
  return row.copy(tokenCipher=protection.encrypt(role,wrapped,tokenAad(row),token))
 }
 suspend fun accept(role:String,body:JSONObject,newDevice:Boolean=false):AccountRow {
  fun id(key:String)=body.getString(key).also{check(it.matches(Regex("[A-Za-z0-9_-]{1,80}"))){"INVALID_HANDSHAKE"}}
  val device=id("deviceId");val epoch=id("datasetEpoch");val generation=body.getLong("sessionGeneration");val auth=id("authGeneration");val token=body.getString("token")
  check(generation>0&&token.matches(Regex("[a-f0-9]{64}"))){"INVALID_HANDSHAKE"}
  val old=db.sessions().account(role);check(old==null||if(newDevice)old.deviceId!=device&&body.has("deviceCredential") else old.deviceId==device){"DEVICE_BINDING_CHANGED"}
  val wrapped=old?.wrappedKey?:protection.create(role)
  val credential=if(body.has("deviceCredential"))body.getString("deviceCredential") else checkNotNull(old).let{protection.decrypt(role,it.wrappedKey,"credential|$device",it.credentialCipher)}
  check(credential.matches(Regex("[a-f0-9]{64}"))){"INVALID_HANDSHAKE"}
  if(old!=null&&!newDevice)check(credential==protection.decrypt(role,old.wrappedKey,"credential|$device",old.credentialCipher)){"DEVICE_CREDENTIAL_CHANGED"}
  val row=AccountRow(role,wrapped,device,protection.encrypt(role,wrapped,"credential|$device",credential),"",generation,epoch,auth,true)
  return row.copy(tokenCipher=protection.encrypt(role,wrapped,tokenAad(row),token))
 }
}
