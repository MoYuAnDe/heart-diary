package cn.heartdiary.m1.lab

import android.content.Context
import android.content.ContextWrapper
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import cn.heartdiary.m1.lab.auth.DeviceAuthController
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.data.AccountRow
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.ScopeRow
import cn.heartdiary.m1.lab.sync.ApiReply
import cn.heartdiary.m1.lab.sync.DeviceAuthRuntimeProbe
import cn.heartdiary.m1.lab.ui.PageNavigation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import java.security.KeyFactory
import java.security.KeyStore
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Controlled component coverage, not real HTTP or a UI demonstration. The real
 * controller, Room engine, installation Keystore signer and JCA verifier run;
 * only the two device-proof transport replies are supplied by this fixture.
 */
class DeviceController1037Test {
 private class Fixture:AutoCloseable {
  private val base=ApplicationProvider.getApplicationContext<Context>()
  private val suffix=UUID.randomUUID().toString().replace("-","")
  private val databaseName="device-controller-1037-$suffix.db"
  val folder=File(base.cacheDir,"device-controller-1037-$suffix").apply{check(mkdirs())}
  val context=object:ContextWrapper(base){
   override fun getApplicationContext():Context=this
   override fun getPackageName()=base.packageName+".controller1037"+suffix
   override fun getNoBackupFilesDir():File=folder
   override fun getDatabasePath(name:String):File {
    require(name=="heart-diary-lab.db"){"DEDICATED_CONTROLLER_DATABASE_ONLY"}
    return base.getDatabasePath(databaseName)
   }
  }
  val identity=InstallationIdentity(context)
  val engine=LabEngine::class.java.getDeclaredConstructor(Context::class.java).apply{isAccessible=true}.newInstance(context)
  val controller=DeviceAuthController(context)
  val record get()=File(folder,"device-binding-v1.json")
  override fun close(){
   engine.originals.closeReadHandles();engine.db.close()
   // Remove only this test's fresh DB, folder and uniquely named installation
   // key. Existing account wrap keys, the main DB and app identity stay intact.
   base.deleteDatabase(databaseName)
   val alias="heartdiary-installation-v1-${context.packageName}"
   KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias)}
   check(folder.canonicalPath.startsWith(base.cacheDir.canonicalPath+File.separator))
   folder.deleteRecursively()
  }
 }
 private data class Binding(val state:String="pending",val role:String?=null,val generation:Long=0,val deviceId:String?=null,val epoch:String="controller-epoch",val auth:String="controller-auth")
 private data class Challenge(val bytes:ByteArray,val binding:Binding,val purpose:String)
 private class ControlledProofs(private val identity:InstallationIdentity){
  val binding=AtomicReference(Binding())
  val purposes=CopyOnWriteArrayList<String>()
  val verified=AtomicInteger()
  val sessions=AtomicInteger()
  @Volatile var unsupported=false
  @Volatile var beforeCompletion:(suspend(String)->Unit)?=null
  private val challenges=ConcurrentHashMap<String,Challenge>()
  private val publicKey=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(identity.publicKeyBase64,Base64.NO_WRAP)))
  fun metadata(b:Binding=binding.get()):JSONObject=JSONObject()
   .put("installationId",identity.installationId).put("publicKeySha256",identity.publicKeySha256)
   .put("registrationNumber","HD-103700-ABCDEF").put("state",b.state)
   .put("role",b.role?:JSONObject.NULL).put("deviceId",b.deviceId?:JSONObject.NULL)
   .put("bindingGeneration",b.generation).put("lockResetGeneration",0)
  fun sessionEnvelope(b:Binding=binding.get()):JSONObject {
   check(b.state=="bound");val number=sessions.incrementAndGet()
   return metadata(b).put("token",if(number%2==0)"b".repeat(64)else"a".repeat(64))
    .put("sessionId",UUID.randomUUID().toString()).put("sessionGeneration",number)
    .put("datasetEpoch",b.epoch).put("authGeneration",b.auth)
  }
  suspend fun reply(method:String,path:String,body:String?):ApiReply? {
   assertEquals("POST",method)
   val input=JSONObject(checkNotNull(body))
   return when(path){
    "/api/v2/device-auth/challenge"->{
     if(unsupported)return ApiReply(426,JSONObject().put("code","SCHEMA_UPGRADE_REQUIRED"))
     assertEquals(identity.installationId,input.getString("installationId"))
     val purpose=input.getString("purpose");assertTrue(purpose in listOf("register","session"));purposes.add(purpose)
     if(purpose=="register")assertEquals(identity.publicKeyBase64,input.getString("publicKey"))else assertFalse(input.has("publicKey"))
     val b=binding.get();val id=UUID.randomUUID().toString();val expiry=System.currentTimeMillis()+60000
     val claims=JSONObject().put("domain","heartdiary-device-v1").put("challengeId",id).put("purpose",purpose)
      .put("installationId",identity.installationId).put("publicKeySha256",identity.publicKeySha256).put("nonce","c".repeat(64))
      .put("datasetEpoch",b.epoch).put("authGeneration",b.auth).put("bindingGeneration",b.generation).put("expiresAt",expiry)
     val bytes=claims.toString().toByteArray(Charsets.UTF_8);challenges[id]=Challenge(bytes,b,purpose)
     ApiReply(200,JSONObject().put("challengeId",id).put("payload",Base64.encodeToString(bytes,Base64.NO_WRAP)).put("expiresAt",expiry))
    }
    "/api/v2/device-auth/complete"->{
     val challenge=checkNotNull(challenges.remove(input.getString("challengeId"))){"UNKNOWN_OR_REPLAYED_CONTROLLED_CHALLENGE"}
     val signature=Base64.decode(input.getString("signature"),Base64.NO_WRAP)
     assertTrue("actual installation private key signs the exact challenge bytes",Signature.getInstance("SHA256withECDSA").run{initVerify(publicKey);update(challenge.bytes);verify(signature)})
     verified.incrementAndGet();beforeCompletion?.invoke(challenge.purpose)
     ApiReply(200,if(challenge.purpose=="session"&&challenge.binding.state=="bound")sessionEnvelope(challenge.binding)else metadata(challenge.binding))
    }
    else->throw AssertionError("Device-only transport must not receive business calls")
   }
  }
 }
 private suspend fun controlled(block:suspend(Fixture,ControlledProofs)->Unit){
  assertTrue("transport seam is debug-only",BuildConfig.DEBUG)
  check(DeviceAuthRuntimeProbe.reply==null){"ANOTHER_CONTROLLED_TRANSPORT_IS_ACTIVE"}
  val fixture=Fixture();val transport=ControlledProofs(fixture.identity)
  DeviceAuthRuntimeProbe.reply=transport::reply
  try{block(fixture,transport)}finally{DeviceAuthRuntimeProbe.reply=null;fixture.close()}
 }
 private suspend fun legacy(f:Fixture):AccountRow {
  val body=JSONObject().put("deviceId","legacy-isolated-device").put("deviceCredential","d".repeat(64))
   .put("datasetEpoch","legacy-epoch").put("authGeneration","legacy-auth").put("sessionGeneration",4).put("token","e".repeat(64))
  val row=f.engine.sessions.accept("peng",body);f.engine.db.sessions().put(row)
  f.engine.db.sessions().scope(ScopeRow(accountKey="peng",nonce=UUID.randomUUID().toString()))
  f.engine.captureDeviceAuthNonce()
  return row
 }
 private fun bound(role:String="peng",generation:Long=1)=Binding("bound",role,generation,UUID.randomUUID().toString())

 @Test fun backgroundRenewalUsesSameBindingAndStopsAtRoleOrDatasetChange()=runBlocking {controlled{f,s->
  val binding=bound()
  s.binding.set(binding)
  f.controller.refresh(f.engine.deviceSessions)
  val expired=checkNotNull(f.engine.state.value.stamp)
  val headless=DeviceAuthController(f.context)
  val renewed=checkNotNull(headless.renewBoundSession(f.engine.deviceSessions,expired))
  assertEquals(expired.accountKey,renewed.accountKey)
  assertEquals(expired.deviceId,renewed.deviceId)
  assertEquals(expired.datasetEpoch,renewed.datasetEpoch)
  assertEquals(expired.sessionGeneration+1,renewed.sessionGeneration)
  assertEquals(listOf("register","session","session"),s.purposes.toList())
  assertEquals(renewed.sessionGeneration,headless.renewBoundSession(f.engine.deviceSessions,expired)?.sessionGeneration)
  assertEquals(2,s.sessions.get())
  for(changed in listOf(binding.copy(role="ping",generation=2),binding.copy(epoch="different-dataset"))){
   s.binding.set(changed)
   assertNull(headless.renewBoundSession(f.engine.deviceSessions,renewed))
   assertEquals(renewed.scopeNonce,f.engine.state.value.stamp?.scopeNonce)
   assertEquals(2,s.sessions.get())
  }
 }}

 @Test fun bearerRenewalPreservesTheWorkingDraftAndExistingSignOutAction():Unit=runBlocking {controlled{f,s->
  s.binding.set(bound())
  f.controller.refresh(f.engine.deviceSessions)
  val draft=f.engine.createDraft("")
  val page=MutableStateFlow(DiaryPage())
  val navigation=PageNavigation(f.engine,page,{}, {}, {})
  navigation.start(checkNotNull(f.engine.state.value.stamp),restoreDestination=false)
  navigation.go(checkNotNull(page.value.stamp),Screen.EDITOR,draft,prepareTransition=false)
  val editor=checkNotNull(page.value.stamp)
  val expired=checkNotNull(f.engine.state.value.stamp)
  val selection=f.engine.beginPhotoSelection(expired)
  val renewed=checkNotNull(f.controller.renewBoundSession(f.engine.deviceSessions,expired))
  assertEquals(expired.scopeNonce,renewed.scopeNonce)
  assertEquals(expired.sessionGeneration+1,renewed.sessionGeneration)
  assertEquals(draft,f.engine.state.value.draftId)
  assertEquals(selection,f.engine.pendingPhotoSelection(renewed)?.getString("selectionId"))
  assertFalse(f.engine.isCurrentOperation(expired))
  navigation.adoptRenewedSession(renewed)
  assertEquals(Screen.EDITOR,page.value.screen)
  assertEquals(editor.nonce,page.value.stamp?.nonce)
  assertTrue(navigation.current(checkNotNull(page.value.stamp)))
  f.engine.logout(expired)
  assertNull(f.engine.state.value.stamp)
 }}

 @Test fun signedPendingInvalidatesLegacyOrdinaryScopeButPreservesDraftAndContentKey():Unit=runBlocking {controlled{f,s->
  val prior=legacy(f);val id=f.engine.createDraft("isolated unsent legacy original")
  val draft=checkNotNull(f.engine.db.drafts().get("peng",id));val stamp=checkNotNull(f.engine.state.value.stamp)
  f.controller.refresh(f.engine.deviceSessions)
  assertEquals(listOf("register"),s.purposes.toList());assertEquals(1,s.verified.get());assertEquals(0,s.sessions.get())
  assertNull(f.engine.state.value.accountKey);assertFalse(f.engine.isCurrentMedia(stamp))
  val retained=checkNotNull(f.engine.db.sessions().account("peng"));assertFalse(retained.authorized);assertEquals(prior.wrappedKey,retained.wrappedKey)
  assertEquals(draft,f.engine.db.drafts().get("peng",id));assertEquals("PENDING",f.controller.state.value.phase);assertFalse(f.controller.state.value.localAccess)
  assertEquals("pending",JSONObject(f.record.readText()).getJSONObject("metadata").getString("state"))
 }}

 @Test fun unchangedBoundForegroundProofPreservesExactSessionStampAndPendingMediaSelection():Unit=runBlocking {controlled{f,s->
  s.binding.set(bound());f.controller.refresh(f.engine.deviceSessions)
  val id=f.engine.createDraft("isolated visible editor content");val stamp=checkNotNull(f.engine.state.value.stamp)
  val selection=f.engine.beginPhotoSelection(stamp);val marker=f.engine.pendingPhotoSelection(stamp).toString()
  val account=checkNotNull(f.engine.db.sessions().account("peng"));val draft=checkNotNull(f.engine.db.drafts().get("peng",id))
  // Challenge and proof are controlled above. Foreground validation also
  // makes a real authenticated GET, so supply exactly that reply on this guest.
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val body=JSONObject().put("role",stamp.accountKey).put("deviceId",stamp.deviceId)
   .put("sessionGeneration",stamp.sessionGeneration).toString().toByteArray(Charsets.UTF_8)
  ServerSocket(47831,1,InetAddress.getByName("127.0.0.1")).use{server->
   server.soTimeout=5000
   val served=FutureTask{
    server.accept().use{client->
     client.soTimeout=5000
     val request=client.getInputStream().bufferedReader(Charsets.US_ASCII)
     check(request.readLine()?.startsWith("GET /api/v2/device-auth/session HTTP/")==true)
     var authorized=false
     while(true){
      val line=checkNotNull(request.readLine())
      if(line.isEmpty())break
      if(line.startsWith("Authorization: Bearer ",ignoreCase=true))authorized=true
     }
     check(authorized)
     val response=client.getOutputStream()
     val header=listOf("HTTP/1.1 200 OK","Content-Type: application/json","Content-Length: "+body.size,
      "Connection: close","","").joinToString("\r\n")
     response.write(header.toByteArray(Charsets.US_ASCII))
     response.write(body)
     response.flush()
    }
    true
   }
   thread(isDaemon=true,name="arch05-device-session-fixture"){served.run()}
   f.controller.refresh(f.engine.deviceSessions)
   assertTrue(served.get(5,TimeUnit.SECONDS))
  }
  assertEquals(listOf("register","session","register"),s.purposes.toList());assertEquals(3,s.verified.get());assertEquals("foreground status must not issue another token",1,s.sessions.get())
  assertEquals("no request, nonce, media or session generation rotation",stamp,f.engine.state.value.stamp)
  assertEquals(account,f.engine.db.sessions().account("peng"));assertEquals(draft,f.engine.db.drafts().get("peng",id));assertTrue(f.engine.isCurrentMedia(stamp))
  assertEquals(marker,f.engine.pendingPhotoSelection(stamp).toString());assertEquals(selection,f.engine.pendingPhotoSelection(stamp)!!.getString("selectionId"))
  assertEquals("BOUND",f.controller.state.value.phase);assertTrue(f.controller.state.value.localAccess)
 }}

 @Test fun changedBindingObtainsFreshSessionAndFencesOldRoleWithoutErasingItsDraft():Unit=runBlocking {controlled{f,s->
  s.binding.set(bound());f.controller.refresh(f.engine.deviceSessions);val id=f.engine.createDraft("isolated peng unsent content")
  val stamp=checkNotNull(f.engine.state.value.stamp);val account=checkNotNull(f.engine.db.sessions().account("peng"));val draft=checkNotNull(f.engine.db.drafts().get("peng",id))
  s.binding.set(bound("ping",2));f.controller.refresh(f.engine.deviceSessions)
  assertEquals(listOf("register","session","register","session"),s.purposes.toList());assertEquals(4,s.verified.get());assertEquals(2,s.sessions.get())
  assertEquals("ping",f.engine.state.value.accountKey);assertNotEquals(stamp.scopeNonce,f.engine.state.value.stamp!!.scopeNonce);assertFalse(f.engine.isCurrentMedia(stamp))
  val retained=checkNotNull(f.engine.db.sessions().account("peng"));assertFalse(retained.authorized);assertEquals(account.wrappedKey,retained.wrappedKey);assertEquals(draft,f.engine.db.drafts().get("peng",id))
  assertEquals("ping",JSONObject(f.record.readText()).getJSONObject("metadata").getString("role"));assertTrue(f.controller.state.value.localAccess)
 }}

 @Test fun unsupportedServiceAfterDurableBindingCannotDowngradeToLegacyAccess():Unit=runBlocking {controlled{f,s->
  s.binding.set(bound());f.controller.refresh(f.engine.deviceSessions);val id=f.engine.createDraft("isolated durable-binding draft")
  val original=f.record.readText();val account=checkNotNull(f.engine.db.sessions().account("peng"));val draft=checkNotNull(f.engine.db.drafts().get("peng",id))
  s.unsupported=true;f.controller.refresh(f.engine.deviceSessions)
  assertEquals("ERROR",f.controller.state.value.phase);assertFalse(f.controller.state.value.localAccess);assertNull(f.engine.state.value.accountKey)
  assertFalse(f.engine.db.sessions().account("peng")!!.authorized);assertEquals(account.wrappedKey,f.engine.db.sessions().account("peng")!!.wrappedKey)
  assertEquals(original,f.record.readText());assertEquals(draft,f.engine.db.drafts().get("peng",id));assertEquals(1,s.sessions.get())
 }}

 @Test fun lateSignedPendingResponseCannotOverwriteLaterAuthenticatedScope():Unit=runBlocking {controlled{f,s->coroutineScope{
  legacy(f);val id=f.engine.createDraft("isolated legacy draft during delayed proof")
  val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  s.beforeCompletion={entered.complete(Unit);release.await()}
  val pending=async(Dispatchers.Default){f.controller.refresh(f.engine.deviceSessions)}
  try{
   withTimeout(10000){entered.await()}
   val captured=f.engine.captureDeviceAuthNonce();val later=bound("ping",2)
   assertTrue(f.engine.acceptDeviceSession(captured,f.identity.installationId,s.sessionEnvelope(later)))
   val stamp=checkNotNull(f.engine.state.value.stamp);val ping=checkNotNull(f.engine.db.sessions().account("ping"))
   release.complete(Unit);withTimeout(10000){pending.await()}
   assertEquals(1,s.verified.get());assertEquals("ping",f.engine.state.value.accountKey);assertEquals(stamp,f.engine.state.value.stamp);assertEquals(ping,f.engine.db.sessions().account("ping"))
   assertNotNull(f.engine.db.drafts().get("peng",id));assertFalse("late pending facts are not persisted",f.record.exists())
   assertEquals("STALE",f.controller.state.value.phase);assertFalse(f.controller.state.value.busy);assertFalse(f.controller.state.value.localAccess)
  }finally{release.complete(Unit);withTimeout(10000){pending.await()}}
 }}}
}
