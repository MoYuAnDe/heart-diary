package cn.heartdiary.m1.lab.auth

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Base64
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.sync.ApiReply
import cn.heartdiary.m1.lab.sync.DevicePairingRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant

class DevicePairingCode internal constructor(val value:String,val expiresAt:Long,private val datasetEpoch:String,private val authGeneration:String) {
 internal fun matches(claims:JSONObject)=datasetEpoch==claims.getString("datasetEpoch")&&authGeneration==claims.getString("authGeneration")
 override fun toString()="DevicePairingCode"
}

data class DeviceAccessState(val phase:String="IDLE",val busy:Boolean=false,val installationId:String="",val registrationNumber:String="",val role:String?=null,val bindingGeneration:Long=0,val lockResetGeneration:Long=0,val message:String="",val localAccess:Boolean=false,val pairing:DevicePairingCode?=null)

private val waitingStates=setOf("pending","unbound","revoked")
private fun displayHeader(value:String,max:Int)=value.filter{it in ' '..'~'}.trim().take(max).takeIf{it.isNotBlank()&&it!="unknown"}
private fun pairingRequest()=DevicePairingRequest(displayHeader(Build.MODEL,120),displayHeader(Build.VERSION.RELEASE,40),BuildConfig.VERSION_CODE.toString())

internal fun readDevicePairingCode(body:JSONObject,claims:JSONObject,now:Long):DevicePairingCode? {
 val code=(body.opt("pairingCode") as? String)?.takeIf{it.matches(Regex("[0-9]{8}"))}?:return null
 val expiry=(body.opt("pairingExpiresAt") as? String)?.let{runCatching{Instant.parse(it).toEpochMilli()}.getOrNull()}?:return null
 if(expiry<=now||expiry-now>900_000)return null
 return DevicePairingCode(code,expiry,claims.getString("datasetEpoch"),claims.getString("authGeneration"))
}

internal fun unsupportedRegistrationChallenge(status:Int,code:String)=status in listOf(404,426)||status==401&&code=="UNAUTHENTICATED"
internal fun sameDeviceBinding(a:JSONObject,b:JSONObject)=listOf("installationId","publicKeySha256","registrationNumber","state","role","deviceId").all{a.opt(it)==b.opt(it)}&&a.getLong("bindingGeneration")==b.getLong("bindingGeneration")
internal fun authorizedLockResetGrant(known:JSONObject,returned:JSONObject,consumed:Long)=known.optString("state")=="bound"&&sameDeviceBinding(known,returned)&&returned.opt("lockResetAuthorized")==true&&returned.getLong("lockResetGeneration")>consumed&&returned.getLong("lockResetGeneration")>=known.getLong("lockResetGeneration")

/** Challenge proof only. Cached metadata never grants an identity or resets a lock. */
class DeviceAuthController(private val context:Context) {
 private val mutableState=MutableStateFlow(DeviceAccessState())
 val state:StateFlow<DeviceAccessState> get()=mutableState
 companion object {
  // Foreground proof and a background session renewal can revoke each other's bearer.
  private val mutex=Mutex()
  @Volatile private var instance:DeviceAuthController?=null
  internal fun get(context:Context)=instance?:synchronized(this){
   instance?:DeviceAuthController(context.applicationContext).also{instance=it}
  }
 }
 private val foregroundCheck=ForegroundIdentityCheck()
 private var automaticPairingRequestedFor:String?=null
 private val cache get()=AtomicFile(File(context.noBackupFilesDir,"device-binding-v1.json"))
 private class Unsupported:Exception()
 private class ProofFailure(val status:Int):Exception()
 private data class Proof(val metadata:JSONObject,val claims:JSONObject)
 private data class Record(val metadata:JSONObject,val datasetEpoch:String="",val authGeneration:String="",val usedResetGeneration:Long=0)
 private fun readRecord():Record? {
  val j=try{cache.openRead().use{input->val bytes=input.readBytes();check(bytes.size<=8192);JSONObject(bytes.toString(Charsets.UTF_8))}}catch(_:java.io.FileNotFoundException){return null}
  check(j.getInt("version")==1&&j.getLong("usedResetGeneration")>=0){"INVALID_DEVICE_BINDING_CACHE"}
  return Record(j.getJSONObject("metadata"),j.optString("datasetEpoch"),j.optString("authGeneration"),j.getLong("usedResetGeneration"))
 }
 private fun persist(record:Record){
  // The record contains public registration and binding facts. Pairing and session secrets stay in their own state.
  val j=JSONObject().put("version",1).put("metadata",record.metadata).put("datasetEpoch",record.datasetEpoch).put("authGeneration",record.authGeneration).put("usedResetGeneration",record.usedResetGeneration)
  val output=cache.startWrite();try{output.write(j.toString().toByteArray(Charsets.UTF_8));cache.finishWrite(output)}catch(e:Exception){cache.failWrite(output);throw e}
 }
 private fun metadata(body:JSONObject,i:InstallationIdentity):JSONObject {
  check(body.getString("installationId")==i.installationId&&body.getString("publicKeySha256")==i.publicKeySha256){"DEVICE_METADATA_MISMATCH"}
  check(body.getString("registrationNumber").matches(Regex("HD-[A-F0-9]{6}-[A-F0-9]{6}"))){"DEVICE_METADATA_MISMATCH"}
  val status=body.getString("state");val bound=status=="bound"
  check(status in listOf("pending","bound","unbound","revoked")&&body.getLong("bindingGeneration") in 0..9007199254740991L&&body.getLong("lockResetGeneration") in 0..9007199254740991L){"DEVICE_METADATA_MISMATCH"}
  check(if(bound)body.optString("role") in listOf("peng","ping")&&InstallationIdentity.id(body.getString("deviceId"))&&body.getLong("bindingGeneration")>0 else body.isNull("role")&&body.isNull("deviceId")){"DEVICE_METADATA_MISMATCH"}
  return JSONObject().put("installationId",i.installationId).put("publicKeySha256",i.publicKeySha256).put("registrationNumber",body.getString("registrationNumber")).put("state",status).put("role",if(bound)body.getString("role")else JSONObject.NULL).put("deviceId",if(bound)body.getString("deviceId")else JSONObject.NULL).put("bindingGeneration",body.getLong("bindingGeneration")).put("lockResetGeneration",body.getLong("lockResetGeneration"))
 }
 private fun view(j:JSONObject,phase:String=j.getString("state").uppercase(java.util.Locale.ROOT),message:String="",localAccess:Boolean=false,pairing:DevicePairingCode?=null)=DeviceAccessState(phase=phase,installationId=j.getString("installationId"),registrationNumber=j.getString("registrationNumber"),role=j.optString("role").takeIf{it in listOf("peng","ping")},bindingGeneration=j.getLong("bindingGeneration"),lockResetGeneration=j.getLong("lockResetGeneration"),message=message,localAccess=localAccess,pairing=pairing)
 private suspend fun prove(sessions:DeviceSessions,i:InstallationIdentity,purpose:String,binding:Long?=null,epoch:String?=null,auth:String?=null,refreshPairing:Boolean=false):Proof {
  val input=JSONObject().put("installationId",i.installationId).put("purpose",purpose)
  if(purpose=="register"){
   input.put("publicKey",i.publicKeyBase64)
   val name=listOf(android.os.Build.MANUFACTURER,android.os.Build.MODEL).filter{it.isNotBlank()&&it!="unknown"}.distinct().joinToString(" ").take(120)
   if(name.isNotBlank())input.put("deviceName",name)
  }
  val challenge=sessions.api.call("POST","/api/v2/device-auth/challenge",body=input.toString())
  // The legacy service authenticates unknown routes before routing them.
  if(purpose=="register"&&unsupportedRegistrationChallenge(challenge.status,challenge.body.optString("code")))throw Unsupported()
  if(challenge.status!=200)throw ProofFailure(challenge.status)
  val signature=i.signChallenge(challenge.body,purpose,binding,epoch,auth)
  val claims=JSONObject(String(Base64.decode(challenge.body.getString("payload"),Base64.NO_WRAP),Charsets.UTF_8))
  val complete=sessions.api.call("POST","/api/v2/device-auth/complete",
   body=JSONObject().put("challengeId",challenge.body.getString("challengeId")).put("signature",signature).toString(),
   pairing=if(refreshPairing)pairingRequest()else null)
  if(complete.status!=200)throw ProofFailure(complete.status)
  return Proof(complete.body,claims)
 }
 /** A headless retry may renew the existing binding. Any identity change needs the foreground flow. */
 internal suspend fun renewBoundSession(sessions:DeviceSessions,expected:RequestStamp):RequestStamp?=mutex.withLock {
  withContext(Dispatchers.IO){
   fun currentBinding()=sessions.stamp?.takeIf{
    it.accountKey==expected.accountKey&&it.deviceId==expected.deviceId&&it.datasetEpoch==expected.datasetEpoch
   }
   if(expected.accountKey !in listOf("peng","ping"))return@withContext null
   val current=currentBinding()?:return@withContext null
   if(current.scopeNonce!=expected.scopeNonce||current.sessionGeneration!=expected.sessionGeneration)return@withContext current
   val captured=sessions.captureDeviceAuthNonce()
   if(captured!=expected.scopeNonce)return@withContext null
   try{
    val record=readRecord()?:return@withContext null
    val installation=InstallationIdentity(context)
    val known=metadata(record.metadata,installation)
    if(known.getString("state")!="bound"||known.getString("role")!=expected.accountKey||
     known.getString("deviceId")!=expected.deviceId||record.datasetEpoch!=expected.datasetEpoch||
     sessions.currentDeviceInstallation(captured)!=installation.installationId)return@withContext null
    val renewal=prove(sessions,installation,"session",known.getLong("bindingGeneration"),record.datasetEpoch,record.authGeneration)
    val returned=metadata(renewal.metadata,installation)
    if(!sameDeviceBinding(known,returned)||renewal.metadata.getString("datasetEpoch")!=record.datasetEpoch||
     renewal.metadata.getString("authGeneration")!=record.authGeneration)return@withContext null
    withContext(NonCancellable){
     if(sessions.renewDeviceSession(expected,installation.installationId,renewal.metadata))currentBinding()else null
    }
   }catch(cancelled:CancellationException){throw cancelled}
   catch(failure:ProofFailure){
    if(failure.status>=500||failure.status==429)throw java.io.IOException("DEVICE_SESSION_RENEWAL_UNAVAILABLE",failure)
    null
   }catch(_:javax.net.ssl.SSLException){null}
   catch(unavailable:java.io.IOException){throw unavailable}
   catch(_:Exception){null}
  }
 }

 internal fun canRecheckSilently(stamp:RequestStamp?):Boolean {
  val access=state.value
  return stamp!=null&&access.phase=="BOUND"&&access.localAccess&&access.role==stamp.accountKey&&
   foregroundCheck.recent(stamp,SystemClock.elapsedRealtime())
 }

 internal suspend fun recheckSilently(sessions:DeviceSessions,expected:RequestStamp)=mutex.withLock {
  if(!canRecheckSilently(expected)||!isCurrent(sessions,expected))return@withLock
  withContext(Dispatchers.IO){
   val before=mutableState.value
   val result=foregroundCheck.recheck(expected,read={
    val token=sessions.currentDeviceToken(expected.scopeNonce,before.installationId)
    if(token==null)ApiReply(401,JSONObject())
    else sessions.api.call("GET","/api/v2/device-auth/session",token)
   },current={isCurrent(sessions,expected)},reject={rejectSession(sessions,expected)})
   when(result){
    ForegroundIdentityResult.CONFIRMED->foregroundCheck.confirm(expected,SystemClock.elapsedRealtime())
    ForegroundIdentityResult.OFFLINE->mutableState.value=before.copy(phase="OFFLINE",
     message="仍可查看这台设备上的记录。请稍后重新检查绑定状态。")
    ForegroundIdentityResult.REJECTED,ForegroundIdentityResult.STALE->Unit
   }
  }
 }

 private fun isCurrent(sessions:DeviceSessions,expected:RequestStamp)=sessions.stamp?.let{
  it.scopeNonce==expected.scopeNonce&&it.sessionGeneration==expected.sessionGeneration
 }==true

 private suspend fun rejectSession(sessions:DeviceSessions,expected:RequestStamp) {
  if(isCurrent(sessions,expected)&&sessions.rejectDeviceSession(expected)){
   mutableState.value=mutableState.value.copy(phase="ERROR",busy=false,localAccess=false,pairing=null,
    message="设备会话已失效，请重新检查绑定状态。")
   AppLockStore.get(context).lock()
  }
 }

 internal suspend fun rejectMessageSession(sessions:DeviceSessions,expected:RequestStamp)=mutex.withLock {
  rejectSession(sessions,expected)
 }

 /** Headless callers must already hold the locally accepted session for the durable binding. */
 internal suspend fun hasBoundSession(sessions:DeviceSessions,expected:RequestStamp):Boolean=mutex.withLock {
  withContext(Dispatchers.IO){
   val record=readRecord()?:return@withContext false
   val known=record.metadata
   expected.accountKey in listOf("peng","ping")&&isCurrent(sessions,expected)&&
    known.optString("state")=="bound"&&known.optString("role")==expected.accountKey&&
    known.optString("deviceId")==expected.deviceId&&record.datasetEpoch==expected.datasetEpoch&&
    sessions.currentDeviceInstallation(expected.scopeNonce)==known.getString("installationId")
  }
 }

 internal suspend fun refresh(sessions:DeviceSessions,refreshPairing:Boolean=false)=mutex.withLock {withContext(Dispatchers.IO){
  val captured=sessions.captureDeviceAuthNonce();val currentInstallation=sessions.currentDeviceInstallation(captured)
  if(sessions.accountKey=="admin")return@withContext
  val before=mutableState.value
  var record:Record?=null
  var confirmed:JSONObject?=null
  try{
   record=readRecord();val i=InstallationIdentity(context)
   if(currentInstallation!=null&&currentInstallation!=i.installationId){sessions.lockDeviceSession(captured,currentInstallation);error("INSTALLATION_ID_MISMATCH")}
   confirmed=record?.let{metadata(it.metadata,i)}
   val priorPairing=before.pairing?.takeIf{before.installationId==i.installationId}
   mutableState.value=DeviceAccessState(phase="CHECKING",busy=true,installationId=i.installationId,registrationNumber=record?.metadata?.optString("registrationNumber").orEmpty(),message="正在确认设备身份…",pairing=priorPairing)
   // Once registration is durable, checking a waiting device only needs a
   // session proof. An administrator may have changed its binding meanwhile.
   // A foreground status proof must not rotate an unchanged active session while
   // a document-picker result or visible input is still completing in that scope.
   val statusOnly=confirmed?.optString("state")=="bound"&&currentInstallation==i.installationId&&
    sessions.accountKey==confirmed?.optString("role")&&sessions.stamp?.deviceId==confirmed?.optString("deviceId")
   val discoveryPurpose=if(record==null||statusOnly)"register"else"session"
   val requestPairing=record==null||confirmed?.optString("state") in waitingStates&&
    (refreshPairing||automaticPairingRequestedFor!=i.installationId)
   val registration=prove(sessions,i,discoveryPurpose,refreshPairing=requestPairing);val registered=metadata(registration.metadata,i)
   check(registered.getLong("bindingGeneration")==registration.claims.getLong("bindingGeneration")){"DEVICE_SESSION_BINDING_MISMATCH"}
   record?.metadata?.let{old->check(old.getString("registrationNumber")==registered.getString("registrationNumber")&&registered.getLong("bindingGeneration")>=old.getLong("bindingGeneration")){"DEVICE_BINDING_ROLLED_BACK"}}
   if(registered.getString("state")!="bound"){
    // A late response cannot lock an account entered through a later action.
    if(sessions.captureDeviceAuthNonce()!=captured){mutableState.value=mutableState.value.copy(phase="STALE",busy=false,message="身份状态有变化，请重新检查绑定状态。",pairing=null);return@withContext}
    persist(Record(registered,usedResetGeneration=record?.usedResetGeneration?:0));sessions.lockDeviceSession(captured,i.installationId,includeLegacy=true)
    val now=System.currentTimeMillis()
    val pairing=if(requestPairing){
     automaticPairingRequestedFor=i.installationId
     readDevicePairingCode(registration.metadata,registration.claims,now)
    }else priorPairing?.takeIf{before.bindingGeneration==registered.getLong("bindingGeneration")&&it.matches(registration.claims)}
    mutableState.value=view(registered,message=when(registered.getString("state")){"revoked"->"设备授权已撤销，请联系管理员";"unbound"->"设备已解绑，等待管理员重新绑定";else->"等待管理员绑定这台设备"},pairing=pairing)
    return@withContext
   }
   if(statusOnly&&record!=null&&sameDeviceBinding(record.metadata,registered)&&record.datasetEpoch==registration.claims.getString("datasetEpoch")&&record.authGeneration==registration.claims.getString("authGeneration")){
    val token=sessions.currentDeviceToken(captured,i.installationId)
    val stamp=sessions.stamp
    if(token!=null&&stamp?.scopeNonce==captured){
     val status=sessions.api.call("GET","/api/v2/device-auth/session",token)
     if(status.status==200){
      check(status.body.getString("role")==stamp.accountKey&&status.body.getString("deviceId")==stamp.deviceId&&status.body.getLong("sessionGeneration")==stamp.sessionGeneration){"DEVICE_SESSION_BINDING_MISMATCH"}
      if(sessions.captureDeviceAuthNonce()!=captured){mutableState.value=mutableState.value.copy(phase="STALE",busy=false,message="身份状态有变化，请重新检查绑定状态。",pairing=null);return@withContext}
      persist(Record(registered,record.datasetEpoch,record.authGeneration,record.usedResetGeneration))
      foregroundCheck.confirm(stamp,SystemClock.elapsedRealtime())
      mutableState.value=view(registered,message="已确认本设备身份",localAccess=true)
      return@withContext
     }
     // An expired/revoked bearer alone is not proof that the installation
     // was revoked. Renew only after a fresh installation-key challenge.
     if(status.status!=401)throw ProofFailure(status.status)
    }
   }
   val session=if(discoveryPurpose=="session")registration else prove(sessions,i,"session",registered.getLong("bindingGeneration"),registration.claims.getString("datasetEpoch"),registration.claims.getString("authGeneration"))
   val bound=metadata(session.metadata,i)
   check(sameDeviceBinding(registered,bound)&&session.metadata.getString("datasetEpoch")==session.claims.getString("datasetEpoch")&&session.metadata.getString("authGeneration")==session.claims.getString("authGeneration")){"DEVICE_SESSION_BINDING_MISMATCH"}
   val accepted=withContext(NonCancellable){
    val committed=sessions.acceptDeviceSession(captured,i.installationId,session.metadata)
    if(committed){
     persist(Record(bound,session.claims.getString("datasetEpoch"),session.claims.getString("authGeneration"),record?.usedResetGeneration?:0))
     sessions.stamp?.let{foregroundCheck.confirm(it,SystemClock.elapsedRealtime())}
     mutableState.value=view(bound,message="已确认本设备身份",localAccess=true)
    }
    committed
   }
   if(!accepted){
    mutableState.value=mutableState.value.copy(phase="STALE",busy=false,message="身份状态有变化，请重新检查绑定状态。",pairing=null)
    return@withContext
   }
  }catch(e:CancellationException){if(mutableState.value.phase=="CHECKING")mutableState.value=before.copy(busy=false);throw e}catch(_:Unsupported){
   if(record==null)mutableState.value=mutableState.value.copy(phase="UNSUPPORTED",busy=false,message="当前服务尚未启用设备绑定，请联系管理员",localAccess=false,pairing=null)
   else{
    if(currentInstallation!=null)sessions.lockDeviceSession(captured,currentInstallation)
    mutableState.value=mutableState.value.copy(phase="ERROR",busy=false,message="请联系管理员核对这台设备的绑定状态。",localAccess=false,pairing=null)
   }
  }catch(_:MissingInstallationKey){
   if(currentInstallation!=null)sessions.lockDeviceSession(captured,currentInstallation)
   mutableState.value=DeviceAccessState(phase="KEY_LOST",registrationNumber=record?.metadata?.optString("registrationNumber").orEmpty(),message="重新登记后，请让管理员核对新的设备编号并绑定。")
  }catch(e:Exception){
   val unavailable=e is java.io.IOException&&e !is javax.net.ssl.SSLException||e is ProofFailure&&(e.status>=500||e.status==429)
   if(currentInstallation!=null&&!unavailable)sessions.lockDeviceSession(captured,currentInstallation)
   val cached=confirmed
   val offline=unavailable&&currentInstallation==cached?.optString("installationId")&&cached?.optString("state")=="bound"&&sessions.accountKey==cached.optString("role")&&sessions.stamp?.deviceId==cached.optString("deviceId")
   val pairing=before.pairing?.takeIf{unavailable&&cached!=null&&cached.optString("state") in waitingStates&&cached.optString("installationId")==before.installationId&&cached.optLong("bindingGeneration")==before.bindingGeneration}
   mutableState.value=if(cached!=null)view(cached,phase=if(offline)"OFFLINE"else"ERROR",message=if(offline)"仍可查看这台设备上的记录。请稍后重新检查绑定状态。"else"请重新检查绑定状态，或联系管理员。",localAccess=offline,pairing=pairing)else mutableState.value.copy(phase="ERROR",busy=false,message="请重新检查绑定状态，或联系管理员。",localAccess=false,pairing=null)
  }
 }}

 internal suspend fun replaceMissingKey(sessions:DeviceSessions){
  val archived=mutex.withLock{withContext(Dispatchers.IO){
   if(mutableState.value.phase!="KEY_LOST"||sessions.accountKey!=null)return@withContext false
   try{InstallationIdentity.archiveMissingKey(context);true}
   catch(e:CancellationException){throw e}
   catch(_:Exception){mutableState.value=mutableState.value.copy(message="暂时无法重新登记，请联系管理员。");false}
  }}
  if(archived)refresh(sessions)
 }

 /** Only the one-use, administrator-authorized lock-reset proof can reset a local lock. */
 internal suspend fun recoverAppLock(sessions:DeviceSessions):Boolean=mutex.withLock {withContext(Dispatchers.IO){
  try{
   val captured=sessions.captureDeviceAuthNonce();val i=InstallationIdentity(context);val record=readRecord()?:return@withContext false
   val known=metadata(record.metadata,i)
   if(known.getString("state")!="bound")return@withContext false
   val active=sessions.accountKey
   if(active!="admin"&&(sessions.currentDeviceInstallation(captured)!=i.installationId||active!=known.getString("role")||sessions.stamp?.deviceId!=known.getString("deviceId")))return@withContext false
   val proof=prove(sessions,i,"lock-reset",known.getLong("bindingGeneration"),record.datasetEpoch,record.authGeneration);val returned=metadata(proof.metadata,i)
   if(!authorizedLockResetGrant(known,proof.metadata,record.usedResetGeneration))return@withContext false
   if(sessions.captureDeviceAuthNonce()!=captured)return@withContext false
   persist(Record(returned,record.datasetEpoch,record.authGeneration,returned.getLong("lockResetGeneration")))
   true
  }catch(e:CancellationException){throw e}catch(_:Exception){false}
 }}
}
