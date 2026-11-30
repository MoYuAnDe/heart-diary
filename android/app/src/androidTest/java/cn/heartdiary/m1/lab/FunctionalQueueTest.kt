package cn.heartdiary.m1.lab

import androidx.work.WorkManager
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class FunctionalQueueTest {
 @Test fun onlyAnExplicitlyFrozenSubmissionSchedulesPersistentWork()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  val id=e.createEntryDraft(D13Fixture.fields("synthetic unsent stays local"))
  assertNull(e.db.outbox().pending("peng",id))
  val operation=e.freezeSubmission(e.state.value.stamp!!)
  val work=WorkManager.getInstance(C01Fixture.context).getWorkInfosForUniqueWork("operation-$operation").get()
  assertTrue("EXPLICIT_SUBMISSION_HAS_NO_DURABLE_WORK",work.isNotEmpty())
  C01Fixture.safe("functional-confirmation-scheduling.json",JSONObject().put("entryId",id).put("operationId",operation).put("onlyConfirmed",true))
 }
 @Test fun realRevisionConflictPausesTheFrozenOperationWithoutOverwritingRemote()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  val id=e.createEntryDraft(D13Fixture.fields("【示例】下午去喝了咖啡。"));val first=e.freezeSubmission(e.state.value.stamp!!);assertTrue(e.reconcile(first))
  assertTrue(e.persistEntryFields(e.state.value.stamp!!,D13Fixture.fields("【示例】咖啡喝完以后，又沿着海边走了很久。想把这点小事记下来。")))
  D14UiFixture.launch().use { scenario ->
   val r=D14UiFixture.navigator(scenario);D14UiFixture.waitUntil("page"){r.state.value.phase=="READY"}
   r.go(r.state.value.stamp!!,Screen.EDITOR,id)
   val a=e.db.sessions().account("peng")!!;val token=e.sessions.token(a);val current=e.api.call("GET","/api/v2/entries/$id",token).body
   val payload=D13Fixture.fields("【示例】下午去喝了咖啡，回来的路上买了一束花。").put("entryId",id).put("photos",current.getJSONArray("photos")).put("expectedOrderRevision",current.getLong("orderRevision"))
   val wire=JSONObject().put("apiVersion",2).put("operationId",UUID.randomUUID()).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",current.getLong("revision")).put("payload",payload)
   assertEquals(200,e.api.call("PUT","/api/v2/entries/$id",token,wire.toString()).status)
   D14UiFixture.click("submit");D14UiFixture.waitUntil("real conflict response applied",30){!r.state.value.busy&&runBlocking{e.db.outbox().forRevision("peng",id,2)?.state=="CONFLICT"}}
   val op=e.db.outbox().forRevision("peng",id,2)!!;assertEquals("CONFLICT",op.state)
   assertEquals("【示例】下午去喝了咖啡，回来的路上买了一束花。",e.api.call("GET","/api/v2/entries/$id",token).body.getString("text"))
   // Ordinary later reopening must not keep the editor locked after explicit conflict approval.
   r.go(r.state.value.stamp!!,Screen.DRAFTS);r.go(r.state.value.stamp!!,Screen.EDITOR,id);D14UiFixture.waitUntil("reopened conflicting editor"){r.state.value.screen==Screen.EDITOR&&r.state.value.phase=="READY"}
   val snapshot=op.snapshotCipher;D14UiFixture.click("resolve-conflict");D14UiFixture.node("conflict-review")
   D14UiFixture.screenshot("conflict-side-by-side");D14UiFixture.click("conflict-cancel")
   assertEquals(snapshot,e.db.outbox().get("peng",op.operationId)!!.snapshotCipher)
   D14UiFixture.click("resolve-conflict");D14UiFixture.click("conflict-confirm")
   D14UiFixture.waitUntil("explicit reviewed new version acknowledged",45){r.state.value.editor?.operation?.let{it.operationId!=op.operationId&&it.state=="ACK"}==true}
   assertTrue("REVIEWED_EDITOR_MUST_BECOME_EDITABLE",r.state.value.editor!!.sourceCurrent)
   D14UiFixture.waitUntil("successful new confirmation must close review",10){D14UiFixture.find("conflict-review")==null&&!r.state.value.busy}
   assertEquals(3L,e.api.call("GET","/api/v2/entries/$id",token).body.getLong("revision"))
   assertEquals("【示例】咖啡喝完以后，又沿着海边走了很久。想把这点小事记下来。",e.api.call("GET","/api/v2/entries/$id",token).body.getString("text"))
   assertEquals(snapshot,e.db.outbox().get("peng",op.operationId)!!.snapshotCipher)
   C01Fixture.safe("functional-conflict.json",JSONObject().put("entryId",id).put("oldOperationId",op.operationId).put("remoteNotAutoOverwritten",true).put("cancelPreservesSnapshot",true).put("freshExplicitConfirmation",true))
  }
 }
 @Test fun authenticationFailureStopsAutomaticReplayAndRetainsOriginalSnapshot()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  val id=e.createEntryDraft(D13Fixture.fields("synthetic auth paused"));e.invalidateRemoteSessionForTest(C01Fixture.password("peng"))
  val op=e.freezeSubmission(e.state.value.stamp!!);val frozen=e.db.outbox().get("peng",op)!!.snapshotCipher
  if(e.state.value.accountKey!=null)try{e.reconcile(op)}catch(_:IllegalStateException){}
  assertEquals("AUTH_REQUIRED",e.db.outbox().get("peng",op)!!.state);assertNull(e.state.value.accountKey)
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertEquals("AUTH_REQUIRED",e.db.outbox().get("peng",op)!!.state)
  assertEquals(frozen,e.db.outbox().get("peng",op)!!.snapshotCipher)
  C01Fixture.safe("functional-auth-paused.json",JSONObject().put("entryId",id).put("operationId",op).put("sameSnapshot",true).put("noAutomaticReauthReplay",true))
 }
 @Test fun olderPausedOperationCanRetryWithoutSubmittingNewerDraft()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  val id=e.createEntryDraft(D13Fixture.fields("synthetic previously confirmed snapshot"));val op=e.enqueueSnapshot(id,1)
  // Fixed Room-state fixture; real HTTP 401 production and lock behavior are tested separately.
  e.db.outbox().pause("peng",op,"AUTH_REQUIRED")
  assertTrue(e.persistEntryFields(e.state.value.stamp!!,D13Fixture.fields("synthetic newer unconfirmed draft")))
  val frozen=e.db.outbox().get("peng",op)!!.snapshotCipher
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.EDITOR,id)
   assertEquals("OLDER_PAUSED_OPERATION_MUST_REMAIN_VISIBLE",op,r.state.value.editor?.operation?.operationId)
   D14UiFixture.click("retry-previous-operation")
   D14UiFixture.waitUntil("original snapshot resumed",40){runBlocking{e.db.outbox().get("peng",op)?.state=="ACK"}}
   assertEquals(frozen,e.db.outbox().get("peng",op)!!.snapshotCipher);assertNull(e.db.outbox().forRevision("peng",id,2))
   val a=e.db.sessions().account("peng")!!;assertEquals("synthetic previously confirmed snapshot",e.api.call("GET","/api/v2/entries/$id",e.sessions.token(a)).body.getString("text"))
   assertEquals("synthetic newer unconfirmed draft",e.loadDraft(id).text);assertEquals(2L,e.loadDraft(id).localRevision);assertEquals(1L,e.state.value.ackRevision)
   C01Fixture.safe("functional-older-pause.json",JSONObject().put("entryId",id).put("operationId",op).put("sameFrozenSnapshot",true).put("newDraftNotSubmitted",true).put("originalOperationExplicitRetry",true))
  }
 }
 @Test fun explicitPhotoRemovalRetiresThePausedSnapshotButKeepsItsOriginal()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  val id=e.createEntryDraft(D13Fixture.fields("synthetic remove after paused submission"));D13Fixture.control("grant:m2-0")
  val media=e.media;assertTrue(media.pick(KnownImageProvider.uri("m2-0"),e.state.value.stamp!!));val attachment=D13Fixture.rows(e).single();media.uploadAttachment(e.state.value.stamp!!,attachment.attachmentId)
  val local=e.originals.decode(D13Fixture.meta(e,attachment).getJSONObject("local"));val op=e.enqueueSnapshot(id,e.state.value.localRevision);val old=e.db.outbox().get("peng",op)!!
  e.db.outbox().pause("peng",op,"AUTH_REQUIRED")
  e.removeDraftAttachment(e.state.value.stamp!!,attachment.attachmentId)
  assertEquals("EXPLICIT_REMOVAL_MUST_NOT_TRAP_PAUSED_SUBMISSION","SUPERSEDED",e.db.outbox().get("peng",op)!!.state)
  assertEquals(old.snapshotCipher,e.db.outbox().get("peng",op)!!.snapshotCipher);assertEquals(local.cipherSha256,e.originals.hash(local.cipherFile))
  val next=e.freezeSubmission(e.state.value.stamp!!);assertNotEquals(op,next);assertTrue(e.reconcile(next))
  val a=e.db.sessions().account("peng")!!;assertEquals(0,e.api.call("GET","/api/v2/entries/$id",e.sessions.token(a)).body.getJSONArray("photos").length())
  C01Fixture.safe("functional-remove-paused.json",JSONObject().put("entryId",id).put("oldOperationId",op).put("newExplicitOperationId",next).put("originalAndSnapshotRetained",true).put("removedPhotoNotReplayed",true))
 }
}
