package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class LocalActionFenceTest {
 @Test fun corruptTokenCannotPreventLocalLogout()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val draft=e.createDraft("synthetic logout retained draft");val op=e.enqueueSnapshot(draft,1);val stamp=checkNotNull(e.state.value.stamp)
  val before=checkNotNull(e.db.drafts().get("peng",draft));val snapshot=checkNotNull(e.db.outbox().get("peng",op))
  e.db.openHelper.writableDatabase.execSQL("UPDATE accounts SET tokenCipher='tampered' WHERE accountKey='peng'")
  var failed=false;try{e.logout(stamp)}catch(_:Exception){failed=true}
  assertFalse("token failure must not prevent local logout",failed)
  assertNull(e.db.sessions().scope()?.accountKey);assertTrue(e.db.sessions().scope()?.nonce!=stamp.scopeNonce)
  assertFalse(checkNotNull(e.db.sessions().account("peng")).authorized);assertNull(e.state.value.accountKey);assertTrue(e.state.value.text.isEmpty())
  assertFalse(e.persistDraftStamped(stamp,"synthetic stale edit",2))
  assertEquals(before,e.db.drafts().get("peng",draft));assertEquals(snapshot,e.db.outbox().get("peng",op))
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertEquals(before.contentCipher,e.db.drafts().get("peng",draft)?.contentCipher);assertTrue(e.reconcile(op))
  C01Fixture.safe("logout-fence-evidence.json",JSONObject().put("draftId",draft).put("operationId",op).put("tokenTamperLocalLogout",true).put("oldStampRejected",true).put("cipherAndSnapshotPreserved",true).put("originalOperationRetry",true))
 }
 @Test fun suspendedOldSubmitCannotAcquireFreshAScope()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val draft=e.createDraft("synthetic suspended submit");val stamp=checkNotNull(e.state.value.stamp);val release=CompletableDeferred<Unit>()
  val pending=async(start=CoroutineStart.UNDISPATCHED){release.await();try{e.enqueueSnapshot(draft,1,stamp)}catch(_:IllegalStateException){null}}
  assertTrue(e.login("ping",C01Fixture.password("ping")));assertTrue(e.login("peng",C01Fixture.password("peng")))
  assertTrue(e.state.value.stamp?.scopeNonce!=stamp.scopeNonce);release.complete(Unit)
  assertNull("old UI submit must be rejected inside transactional authorization",pending.await())
  assertNull(e.db.outbox().forRevision("peng",draft,1))
  val op=e.enqueueSnapshot(draft,1,checkNotNull(e.state.value.stamp));assertTrue(e.reconcile(op))
  assertTrue(e.login("ping",C01Fixture.password("ping")));assertTrue(e.login("peng",C01Fixture.password("peng")));assertTrue(e.reconcile(op));assertEquals(op,e.outbox(op).operationId)
  C01Fixture.safe("submit-fence-evidence.json",JSONObject().put("draftId",draft).put("operationId",op).put("suspendedABARejected",true).put("noStaleOutbox",true).put("freshSubmitAccepted",true).put("originalOperationRetry",true))
 }
}
