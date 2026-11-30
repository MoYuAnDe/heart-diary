package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class RecoveryReceiptTest {
 @Test fun ordinarySubmitCannotRebindAnUnqueuedOldDraftRevision()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val id=e.createDraft("synthetic pre-recovery rev1");val first=e.enqueueSnapshot(id,1,checkNotNull(e.state.value.stamp));assertTrue(e.reconcile(first));e.persistDraft(id,"synthetic unqueued rev2",2)
  val before=checkNotNull(e.db.drafts().get("peng",id));val receipt=checkNotNull(e.db.outbox().get("peng",first));assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),id))
  var rejected=false;try{e.enqueueSnapshot(id,2,checkNotNull(e.state.value.stamp))}catch(x:IllegalStateException){rejected=x.message=="DRAFT_REVIEW_REQUIRED"};assertTrue("ordinary submit must require explicit review of an old-authority draft",rejected)
  assertEquals(before.contentCipher,e.db.drafts().get("peng",id)!!.contentCipher);assertEquals(receipt,e.db.outbox().get("peng",first));assertNull(e.db.outbox().forRevision("peng",id,2))
  C01Fixture.safe("c03-unqueued-draft-review.json",JSONObject().put("draftId",id).put("revision",2).put("normalSubmitRejected",true).put("oldReceiptAndContentRetained",true).put("noNewOperation",true))
 }
 @Test fun authorityReplacementInvalidatesSavedClaimsWithoutChangingContentOrOldReceipts()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val id=e.createDraft("synthetic acknowledged before authority replacement");val op=e.enqueueSnapshot(id,1,checkNotNull(e.state.value.stamp));assertTrue(e.reconcile(op));assertEquals(1L,e.state.value.ackRevision)
  val row=checkNotNull(e.db.drafts().get("peng",id));val receipt=checkNotNull(e.db.outbox().get("peng",op));val account=checkNotNull(e.db.sessions().account("peng"))
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),id));assertEquals("same authority ordinary reauthentication retains real receipt",1L,e.state.value.ackRevision)
  assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),id))
  assertEquals("new authority must not inherit the old server saved claim",0L,e.state.value.ackRevision);assertEquals("已暂存本机",e.state.value.message)
  assertEquals(row.contentCipher,e.db.drafts().get("peng",id)!!.contentCipher);assertEquals(receipt,e.db.outbox().get("peng",op));assertEquals(account.wrappedKey,e.db.sessions().account("peng")!!.wrappedKey)
  C01Fixture.safe("c03-authority-saved-claim.json",JSONObject().put("draftId",id).put("operationId",op).put("sameAuthorityReceiptRetained",true).put("replacedAuthorityClaimInvalidated",true).put("oldReceiptAndCipherRetained",true))
 }
 @Test fun realHistoryChangeAndOlderAckCannotClaimCurrentLocalTextSaved()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val id=e.createDraft("synthetic receipt original");assertTrue(e.reconcile(e.enqueueSnapshot(id,1,checkNotNull(e.state.value.stamp))));e.persistDraft(id,"synthetic receipt newer local",2);val op=e.enqueueSnapshot(id,2,checkNotNull(e.state.value.stamp));val held=e.sendSnapshot(op);assertEquals(200,held.status)
  val stamp=checkNotNull(e.state.value.stamp);val view=e.readRecovery(stamp);val historyId=view.history.getJSONObject(0).getString("historyId");val command=e.prepareRemoteChange(stamp,view,false,historyId);assertTrue(e.executeRemoteChange(command));assertEquals("synthetic receipt original",e.fetchEntry(id).body.getString("text"));assertEquals("synthetic receipt newer local",e.state.value.text);assertEquals("remote recovery must clear current-local saved claim",0L,e.state.value.ackRevision)
  assertTrue(e.applyAck(held));assertEquals("late genuine prior ACK remains audit-only after a later remote recovery",0L,e.state.value.ackRevision);assertEquals(3L,e.db.drafts().get("peng",id)!!.remoteRevision);assertEquals("ACK",e.db.outbox().get("peng",op)!!.state)
  // An operation allocated before selection changes cannot mutate another selection's UI.
  val before=e.db.drafts().get("peng",id);val pending=e.prepareRemoteChange(checkNotNull(e.state.value.stamp),e.readRecovery(checkNotNull(e.state.value.stamp)),true);val other=e.createDraft("synthetic other selection");var rejected=false;try{e.executeRemoteChange(pending)}catch(_:IllegalStateException){rejected=true};assertTrue(rejected);assertEquals(other,e.state.value.draftId);assertEquals(before,e.db.drafts().get("peng",id));assertEquals(200,e.fetchEntry(id).status)
  C01Fixture.safe("c03-recovery-receipt.json",JSONObject().put("draftId",id).put("oldOperationId",op).put("oldReceiptAuditRetained",true).put("oldAckDidNotClaimRestoredRemoteText",true).put("lateRecoveryCommandRejected",true))
 }
}
