package cn.heartdiary.m1.lab
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File
import androidx.test.core.app.ActivityScenario
import android.content.Intent

@RunWith(AndroidJUnit4::class)
class DraftPersistenceTest {
 @Test fun prepareAuthenticatedAccount()=runBlocking {assertTrue(LabEngine.get(C01Fixture.context).login("peng",C01Fixture.password("peng")))}
 @Test fun stage1OfflineCheckpointAwaitHostKill()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.state.value.accountKey=="peng")
  val draft=e.createDraft("synthetic offline1");for(rev in 2L..7L)e.persistDraft(draft,"synthetic offline$rev",rev)
  val op=e.enqueueSnapshot(draft,7);e.persistDraft(draft,"synthetic offline8",8)
  var offline=false;try{e.sendSnapshot(op)}catch(_:java.io.IOException){offline=true};assertTrue("reverse must be removed by host",offline)
  val current=e.loadDraft(draft);val data=JSONObject().put("draftId",draft).put("operationId",op).put("localRevision",8).put("submitRevision",7).put("textSha256",C01Fixture.hash(current.text)).put("pid",Process.myPid()).put("pending",e.outbox(op).state=="PENDING")
  assertTrue(data.getBoolean("pending"));C01Fixture.safe("restart-private-checkpoint.json",data);C01Fixture.safe("restart-stage1-ready.json",data)
  C01Fixture.waitFor("never-created-before-kill")
 }
 @Test fun stage2RestoresSameDraftBeforeReconnectThenReauthAndRetry()=runBlocking {
  val activity=ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java))
  val saved=JSONObject(C01Fixture.file("restart-private-checkpoint.json").readText());val e=LabEngine.get(C01Fixture.context);val draft=saved.getString("draftId");val op=saved.getString("operationId");val current=e.loadDraft(draft)
  assertTrue(Process.myPid()!=saved.getInt("pid"));assertTrue(current.id==draft);assertEquals(8L,current.localRevision);assertTrue(C01Fixture.hash(current.text)==saved.getString("textSha256"));assertTrue(e.outbox(op).state=="PENDING");assertEquals(7L,e.outbox(op).submitRevision)
  C01Fixture.safe("restart-stage2-ready.json",JSONObject().put("pid",Process.myPid()).put("priorPid",saved.getInt("pid")).put("draftId",draft).put("operationId",op).put("restoredBeforeNetwork",true).put("sameTextHash",true))
  C01Fixture.waitFor("host-reconnected")
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertTrue(e.reconcile(op));assertTrue(e.outbox(op).operationId==op);assertTrue(e.outbox(op).state=="ACK");assertEquals(8L,e.loadDraft(draft).localRevision);assertEquals(7L,e.state.value.ackRevision)
  val remote=e.fetchEntry(draft);assertEquals(200,remote.status);assertTrue(C01Fixture.hash(remote.body.getString("text"))==C01Fixture.hash("synthetic offline7"))
  C01Fixture.safe("restart-result.json",JSONObject().put("pid",Process.myPid()).put("priorPid",saved.getInt("pid")).put("draftId",draft).put("operationId",op).put("localRevision",8).put("ackRevision",7).put("originalOperationRetried",true).put("reauthSameDevice",true))
  activity.close()
 }
}
