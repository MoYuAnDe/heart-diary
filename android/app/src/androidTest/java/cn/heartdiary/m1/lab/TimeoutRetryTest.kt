package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.net.SocketTimeoutException
@RunWith(AndroidJUnit4::class)
class TimeoutRetryTest {
 @Test fun committedResponseTimeoutReconcilesOriginalOperationOnlyOnce()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val draft=e.createDraft("synthetic committed timeout");val op=e.enqueueSnapshot(draft,1)
  C01Fixture.safe("timeout-ready.json",JSONObject().put("draftId",draft).put("operationId",op));C01Fixture.waitFor("host-timeout-armed")
  var timedOut=false;try{e.sendSnapshot(op)}catch(_:SocketTimeoutException){timedOut=true};assertTrue("real HTTP read must time out after server commit",timedOut)
  assertTrue(e.outbox(op).operationId==op);assertTrue(e.outbox(op).state=="PENDING")
  C01Fixture.safe("timeout-observed.json",JSONObject().put("operationId",op).put("pending",true).put("readTimedOut",true));C01Fixture.waitFor("host-timeout-released")
  assertTrue(e.reconcile(op));assertTrue(e.reconcile(op));assertTrue(e.outbox(op).operationId==op);assertEquals(1L,e.loadDraft(draft).remoteRevision)
  C01Fixture.safe("timeout-result.json",JSONObject().put("operationId",op).put("draftId",draft).put("originalOperationId",true).put("remoteRevision",1).put("receiptRetries",2))
 }
}
