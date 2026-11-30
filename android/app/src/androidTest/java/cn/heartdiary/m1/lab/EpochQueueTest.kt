package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import androidx.work.WorkInfo
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
@RunWith(AndroidJUnit4::class)
class EpochQueueTest {
 private fun input()=JSONObject(File(C01Fixture.context.filesDir,"c03-review-input.json").readText())
 @Test fun cancelAndReauthenticationNeverRebindsOldQueue()=runBlocking {
  val x=input();val e=LabEngine.get(C01Fixture.context);val id=x.getString("selectedDraftId");val opId=x.getString("heldOperationId");val a=checkNotNull(e.db.sessions().account("peng"));val old=checkNotNull(e.db.outbox().get("peng",opId));val draft=checkNotNull(e.db.drafts().get("peng",id));assertNotEquals(old.datasetEpoch,a.datasetEpoch);assertEquals("PENDING",old.state)
  assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),id));val review=e.reviewOldDraft(checkNotNull(e.state.value.stamp));assertNotEquals(a.datasetEpoch,checkNotNull(review.original).datasetEpoch);val before=e.db.drafts().ids("peng");assertNull(e.confirmOldDraft(review,false));assertEquals(before,e.db.drafts().ids("peng"));assertEquals(old,e.db.outbox().get("peng",opId));assertEquals(draft,e.db.drafts().get("peng",id))
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertEquals(old,e.db.outbox().get("peng",opId));assertEquals(a.wrappedKey,e.db.sessions().account("peng")!!.wrappedKey)
  val work=e.enqueueWorker(opId);val wm=WorkManager.getInstance(C01Fixture.context);var state:WorkInfo.State?=null;val deadline=System.nanoTime()+8_000_000_000;while(System.nanoTime()<deadline){state=wm.getWorkInfoById(work).get()?.state;if(state?.isFinished==true)break;delay(100)};assertEquals("a permanently stale operation must stop without automatic retry or rebind",WorkInfo.State.FAILED,state)
  C01Fixture.safe("epoch-review-before-restart.json",JSONObject().put("sourceDraftId",id).put("oldOperationId",opId).put("oldSnapshotCipherHash",C01Fixture.hash(old.snapshotCipher)).put("sourceDraftCipherHash",C01Fixture.hash(draft.contentCipher)).put("wrappedKeyHash",C01Fixture.hash(a.wrappedKey)).put("oldEpoch",old.datasetEpoch).put("newEpoch",a.datasetEpoch).put("cancelChangedNothing",true).put("oldWorkerState",state.toString()).put("reauthDidNotRebind",true))
 }
 @Test fun afterProcessRestartOnlyExplicitConfirmationCreatesNewProtectedOriginalAndOperation()=runBlocking {
  val x=input();val expected=JSONObject(File(C01Fixture.context.filesDir,"epoch-review-before-restart.json").readText());val e=LabEngine.get(C01Fixture.context);val oldOp=x.getString("heldOperationId");val id=x.getString("selectedDraftId");val queue=checkNotNull(e.db.outbox().get("peng",oldOp));assertEquals("PENDING",queue.state);assertEquals(expected.getString("oldSnapshotCipherHash"),C01Fixture.hash(queue.snapshotCipher));assertEquals(expected.getString("wrappedKeyHash"),C01Fixture.hash(e.db.sessions().account("peng")!!.wrappedKey));assertEquals(expected.getString("sourceDraftCipherHash"),C01Fixture.hash(e.db.drafts().get("peng",id)!!.contentCipher))
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),id));val review=e.reviewOldDraft(checkNotNull(e.state.value.stamp));val original=checkNotNull(review.original);val originalCipher=original.cipherSha256
  val replacement=checkNotNull(e.confirmOldDraft(review,true));assertNotEquals(id,replacement);assertEquals(replacement,e.confirmOldDraft(review,true));assertEquals("PENDING",e.db.outbox().get("peng",oldOp)!!.state);assertEquals(queue,e.db.outbox().get("peng",oldOp));assertEquals(originalCipher,e.originals.hash(original.cipherFile))
  assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),replacement));val stamp=checkNotNull(e.state.value.stamp);val m=e.media;val next=checkNotNull(m.photo(stamp));assertEquals(original.sha256,next.local.sha256);assertEquals(original.bytes,next.local.bytes);assertNotEquals(original.localId,next.local.localId);assertNotEquals(original.datasetEpoch,next.local.datasetEpoch);assertNotEquals(originalCipher,next.local.cipherSha256)
  m.upload(stamp);val op=e.enqueueSnapshot(replacement,e.state.value.localRevision,checkNotNull(e.state.value.stamp));assertNotEquals(oldOp,op);assertEquals(op,e.enqueueSnapshot(replacement,e.state.value.localRevision,checkNotNull(e.state.value.stamp)));assertTrue(e.reconcile(op));assertEquals(queue,e.db.outbox().get("peng",oldOp))
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),id));val again=e.reviewOldDraft(checkNotNull(e.state.value.stamp));assertEquals(replacement,e.confirmOldDraft(again,true));assertEquals(op,e.db.outbox().forRevision("peng",replacement,1)!!.operationId)
  C01Fixture.safe("epoch-review-confirmed.json",JSONObject().put("sourceDraftId",id).put("newDraftId",replacement).put("oldOperationId",oldOp).put("newOperationId",op).put("oldEpoch",original.datasetEpoch).put("newEpoch",next.local.datasetEpoch).put("H0",original.sha256).put("Hrewrapped",next.local.sha256).put("bytes",next.local.bytes).put("oldCipherSha256",originalCipher).put("newCipherSha256",next.local.cipherSha256).put("oldUniqueCipherRetained",true).put("sameKey",true).put("explicitConfirmation",true).put("repeatConfirmationStable",true).put("realUploadAndSave",true))
 }
}
