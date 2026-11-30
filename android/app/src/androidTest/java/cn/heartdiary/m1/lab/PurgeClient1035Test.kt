package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.sync.ApiReply
import cn.heartdiary.m1.lab.sync.allowedLabApiPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Local command/cache and real delivery-gate tests. No network, service, login or shared DB. */
class PurgeClient1035Test {
 private class Fixture:AutoCloseable {
  private val base=ApplicationProvider.getApplicationContext<Context>()
  private val name="purge-client1035-${UUID.randomUUID()}.db"
  val context=object:ContextWrapper(base){override fun getApplicationContext():Context=this;override fun getDatabasePath(name:String)=base.getDatabasePath(this@Fixture.name)}
  val e=LabEngine::class.java.getDeclaredConstructor(Context::class.java).apply{isAccessible=true}.newInstance(context)
  suspend fun seed(){for(role in listOf("peng","ping"))e.db.sessions().put(AccountRow(role,e.protection.create(role),"purge1035-device","","",1,"purge1035-epoch","purge1035-auth",true));e.db.sessions().scope(ScopeRow(accountKey="peng",nonce="purge1035-scope"))}
  suspend fun page(screen:Screen):Pair<DiaryScreenModel,PageStamp>{e.createDraft("purge1035 local anchor");val r=DiaryScreenModel(e);val p=PageStamp(e.pageBoundary(e.state.value.stamp!!));setFixturePageNonce(r,p.nonce);r.state.value=DiaryPage(stamp=p,screen=screen,phase="READY");return r to p}
  override fun close(){e.db.close();base.deleteDatabase(name)}
 }
 private fun wire(p:PageStamp)=JSONObject().put("operationId","purge1035-frozen-operation").put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",8).put("payload",JSONObject().put("entryId","purge1035-entry").put("confirm","这个操作无法撤销。")).toString()
 private fun key(p:PageStamp)="ui-command|${p.scope.datasetEpoch}|${p.scope.deviceId}|purge1035-frozen-operation"
 private fun command(envelope:String,path:String="/api/v1/entries/purge1035-entry/purge")=JSONObject().put("method","POST").put("path",path).put("envelope",envelope).toString()

 @Test fun entryPurgeRouteIsAcceptedWithoutBroadeningUnknownEntryRoutes(){
  assertTrue(allowedLabApiPath("POST","/api/v1/entries/purge1035-entry/purge"))
  assertTrue(allowedLabApiPath("POST","/api/v1/entries/purge1035-entry/restore"))
  assertFalse(allowedLabApiPath("POST","/api/v1/entries/purge1035-entry/purge-all"))
  assertFalse(allowedLabApiPath("POST","/api/v1/entries/purge1035-entry/purge?all=true"))
  assertFalse(allowedLabApiPath("POST","/api/v1/entries/../purge"))
  assertTrue(allowedLabApiPath("PATCH","/api/v2/entries/purge1035-entry/favorite"))
  assertFalse(allowedLabApiPath("GET","/api/v2/entries/purge1035-entry/favorite"))
 }

 @Test fun receiptLookupSuspendedAcrossPageChangeCannotSendPurge()=runBlocking {
  val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();var current=true
  val writes=mutableListOf<String>()
  val delivery=async {runCatching{deliverConfirmedPageChange(current={current},receipt={entered.complete(Unit);release.await();ApiReply(404,JSONObject().put("code","NOT_FOUND"))},send={writes+="purge1035-entry";ApiReply(200,JSONObject())})}}
  entered.await();current=false;release.complete(Unit)
  assertTrue(delivery.await().isFailure);assertTrue("an obsolete page must have no write side effect",writes.isEmpty())
 }

 @Test fun onlyExplicitAbsentReceiptMaySendOriginalCommand()=runBlocking {
  for(code in listOf("ROUTE_NOT_FOUND","UNKNOWN","")){
   val writes=mutableListOf<String>();val absent=ApiReply(404,JSONObject().put("code",code))
   val result=deliverConfirmedPageChange(current={true},receipt={absent},send={writes+="changed";ApiReply(200,JSONObject())})
   assertSame(absent,result);assertTrue(writes.isEmpty())
  }
  for(status in listOf(401,409,503)){
   var writes=0;val unresolved=ApiReply(status,JSONObject())
   assertSame(unresolved,deliverConfirmedPageChange(current={true},receipt={unresolved},send={writes++;ApiReply(200,JSONObject())}))
   assertEquals(0,writes)
  }
  var writes=0;val accepted=ApiReply(200,JSONObject().put("status",200))
  val result=deliverConfirmedPageChange(current={true},receipt={ApiReply(404,JSONObject().put("code","NOT_FOUND"))},send={writes++;accepted})
  assertSame(accepted,result);assertEquals(1,writes)
 }

 @Test fun acknowledgedOriginalReceiptIsReturnedWithoutWriting()=runBlocking {
  val receipt=ApiReply(200,JSONObject().put("status",200).put("result",JSONObject().put("id","purge1035-entry").put("revision",9).put("deleted",true).put("purged",true)))
  var writes=0
  assertSame(receipt,deliverConfirmedPageChange(current={true},receipt={receipt},send={writes++;ApiReply(503,JSONObject())}))
  assertEquals(0,writes)
 }

 @Test fun pendingPurgeRetainsExactFrozenRequestAndIsIsolatedByAccount()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.TRASH)
  val envelope=wire(p);f.e.writePageCache(p.scope,key(p),command(envelope),immutable=true)
  val original=r.pendingChanges(p,false).single()
  assertEquals(envelope,original.envelope);assertEquals("POST",original.method);assertEquals("/api/v1/entries/purge1035-entry/purge",original.path)
  assertEquals(envelope,r.pendingChanges(p,false).single().envelope)
  f.e.db.sessions().scope(ScopeRow(accountKey="ping",nonce="purge1035-ping-scope"));val(other,next)=f.page(Screen.TRASH)
  assertTrue(other.pendingChanges(next,false).isEmpty())
  assertTrue(runCatching{other.executeChange(next,original)}.isFailure)
  assertNull(f.e.readPageCache(next.scope,"ui-command-state|purge1035-frozen-operation"))
 }}

 @Test fun pendingPurgeRejectsPayloadPathAndDeviceSubstitution()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.TRASH)
  val envelope=wire(p)
  f.e.writePageCache(p.scope,key(p),command(envelope,"/api/v1/entries/purge1035-other/purge"))
  assertTrue(runCatching{r.pendingChanges(p,false)}.isFailure)
  val wrongDevice=JSONObject(envelope).put("deviceId","purge1035-another-device").toString()
  f.e.writePageCache(p.scope,key(p),command(wrongDevice))
  assertTrue(runCatching{r.pendingChanges(p,false)}.isFailure)
  assertEquals(wrongDevice,JSONObject(f.e.readPageCache(p.scope,key(p))!!).getString("envelope"))
 }}

 @Test fun foregroundMoodResumeKeepsFrozenPurgeAndDoesNotAcknowledgeOrSubmit()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.MOODS)
  val envelope=wire(p);val retained=command(envelope);f.e.writePageCache(p.scope,key(p),retained,immutable=true)
  val original=MoodForm("2026-11-03","peng","happy",frozen="purge1035-frozen-mood",phase="PENDING")
  r.moods.state.value=original;r.moods.view.value=MoodView("READY","2026-11-03","2026-11-04")
  // The fabricated account cannot decrypt a token, so resume performs no HTTP request.
  r.resume(p)
  assertEquals(original,r.moods.state.value)
  assertEquals(retained,f.e.readPageCache(p.scope,key(p)))
  assertNull(f.e.readPageCache(p.scope,"ui-command-state|purge1035-frozen-operation"))
  assertEquals(envelope,r.pendingChanges(p,false).single().envelope)
 }}
}
