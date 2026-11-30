package cn.heartdiary.m1.lab

import androidx.work.WorkManager
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class FunctionalProcessTest {
 @Test fun prepareNineConfirmedOfflineAndUnconfirmedControl()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val id=D13Fixture.copyNine(e,"synthetic durable nine photo background delivery")
  val media=e.media;for(row in D13Fixture.rows(e).take(3))media.uploadAttachment(e.state.value.stamp!!,row.attachmentId)
  val originals=D13Fixture.identities(e);val account=e.db.sessions().account("peng")!!;for(i in 0 until 9){D13Fixture.control("revoke:"+D13Fixture.document(i));var denied=false;try{C01Fixture.context.contentResolver.openInputStream(KnownImageProvider.uri(D13Fixture.document(i)))?.use{it.read()}}catch(_:Exception){denied=true};assertTrue("actual URI must be lost after private copy",denied)}
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("page ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.EDITOR,id)
   C01Fixture.safe("offline-request.json",JSONObject().put("entryId",id));C01Fixture.waitFor("offline-ready")
   var offline=false;try{e.fetchEntry(id)}catch(_:java.io.IOException){offline=true};assertTrue("real offline prerequisite",offline)
   D14PhysicalInput.tap(s,"submit");D14UiFixture.waitUntil("offline confirmed nine snapshot",30){runBlocking{e.db.outbox().pending("peng",id)!=null}&&!r.state.value.busy};D14UiFixture.screenshot("nine-waiting-background")
  }
  val op=e.db.outbox().pending("peng",id)!!;assertTrue(WorkManager.getInstance(C01Fixture.context).getWorkInfosForUniqueWork("operation-"+op.operationId).get().isNotEmpty())
  val unconfirmed=e.createEntryDraft(D13Fixture.fields("synthetic unconfirmed control must stay local"))
  assertNull(e.db.outbox().pending("peng",unconfirmed))
  C01Fixture.safe("functional-process-seed.json",JSONObject().put("entryId",id).put("unconfirmedEntryId",unconfirmed).put("operationId",op.operationId).put("snapshotHash",C01Fixture.hash(op.snapshotCipher)).put("wrappedKeyHash",C01Fixture.hash(account.wrappedKey)).put("deviceId",account.deviceId).put("datasetEpoch",account.datasetEpoch).put("localRevision",op.submitRevision).put("originals",originals))
 }
 @Test fun automaticRetryAfterActualProcessRestartUsesOriginalSnapshotAndUploadIds()=runBlocking {
  val seed=JSONObject(C01Fixture.file("functional-process-seed.json").readText());val e=LabEngine.get(C01Fixture.context);val id=seed.getString("entryId");val operation=seed.getString("operationId")
  val account=e.db.sessions().account("peng")!!;assertEquals(seed.getString("wrappedKeyHash"),C01Fixture.hash(account.wrappedKey));assertEquals(seed.getString("deviceId"),account.deviceId);assertEquals(seed.getString("datasetEpoch"),account.datasetEpoch)
  val row=e.db.outbox().get("peng",operation)!!;assertEquals(seed.getString("snapshotHash"),C01Fixture.hash(row.snapshotCipher));assertEquals(seed.getLong("localRevision"),row.submitRevision)
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("restart reads retained Room draft"){r.state.value.phase=="READY"};D14UiFixture.click("nav-drafts");D14UiFixture.waitUntil("retained drafts page ready"){r.state.value.screen==Screen.DRAFTS&&r.state.value.phase=="READY"};D14PhysicalInput.tap(s,"entry-row-$id")
   // No retry button or engine reconciliation: WorkManager must deliver on its own after reconnection.
   C01Fixture.safe("network-restore-request.json",JSONObject().put("operationId",operation));C01Fixture.waitFor("network-restored")
   D14UiFixture.waitUntil("automatic persistent worker acknowledgement",100){runBlocking{e.db.outbox().get("peng",operation)?.state=="ACK"}}
   D14UiFixture.waitUntil("ordinary editor displays actual acknowledgement",20){r.state.value.editor?.operation?.state=="ACK"};D14UiFixture.screenshot("nine-auto-ack-after-restart")
  }
  val after=e.db.outbox().get("peng",operation)!!;assertEquals(seed.getString("snapshotHash"),C01Fixture.hash(after.snapshotCipher));assertTrue(e.selectDraftStamped(e.state.value.stamp!!,id))
  val refs=D13Fixture.rows(e);val chains=JSONArray();val before=seed.getJSONArray("originals")
  assertEquals(9,refs.size)
  for(i in 0 until 9){val old=before.getJSONObject(i);val r=refs[i];val metadata=D13Fixture.meta(e,r);val local=e.originals.decode(metadata.getJSONObject("local"));assertEquals(old.getString("attachmentId"),r.attachmentId);assertEquals(old.getString("assetId"),r.assetId);assertEquals(old.getString("cipherSha256"),local.cipherSha256);assertEquals(local.cipherSha256,e.originals.hash(local.cipherFile));if(i<3)assertEquals(old.getString("uploadId"),metadata.getString("uploadId"));assertTrue(metadata.getBoolean("verified"));val remote=D13Fixture.serverIdentity(e,local);chains.put(JSONObject(old.toString()).put("uploadIdAfter",metadata.getString("uploadId")).put("Hserver",remote.getString("Hserver")).put("Hdownload",remote.getString("Hdownload")).put("actualDownloadBytes",remote.getLong("actualResponseBytes")))}
  val token=e.sessions.token(account);val remote=e.api.call("GET","/api/v2/entries/$id",token);assertEquals(200,remote.status);assertEquals(1L,remote.body.getLong("revision"));assertEquals(9,remote.body.getJSONArray("photos").length());assertEquals(404,e.api.call("GET","/api/v2/entries/"+seed.getString("unconfirmedEntryId"),token).status);assertNull(e.db.outbox().pending("peng",seed.getString("unconfirmedEntryId")))
  assertTrue(e.reconcile(operation));assertEquals(1L,e.api.call("GET","/api/v2/entries/$id",token).body.getLong("revision"))
  C01Fixture.safe("functional-process-restored.json",JSONObject().put("operationId",operation).put("entryId",id).put("sameSnapshot",true).put("samePrivateOriginals",true).put("originalUploadIdsRetained",true).put("autoRetryNoManualSubmit",true).put("unconfirmedNotSent",true).put("sameOperationNoDuplicate",true).put("chains",chains))
 }
}
