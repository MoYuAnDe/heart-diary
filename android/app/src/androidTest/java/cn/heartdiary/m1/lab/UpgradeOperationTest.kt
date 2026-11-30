package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.media.MediaCoordinator
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
@RunWith(AndroidJUnit4::class)
class UpgradeOperationTest {
 @Test fun originalPendingOperationActuallyReconcilesAfterApkOnlyUpgrade()=runBlocking {
  val expected=JSONObject(File(C01Fixture.context.filesDir,"c03-upgrade-expected.json").readText());val c=expected.getJSONObject("checkpoint");val engine=LabEngine.get(C01Fixture.context)
  val op=c.getString("operationId");val draft=c.getString("draftId");val before=checkNotNull(engine.db.outbox().get("peng",op))
  assertTrue("same bound device reauthentication without changing epoch",engine.login("peng",C01Fixture.password("peng")))
  val account=checkNotNull(engine.db.sessions().account("peng"))
  assertEquals(expected.getString("oldEpoch"),account.datasetEpoch);assertTrue(before.state in listOf("PENDING","ACK"))
  assertTrue("original operation must reconcile through the actual unchanged-epoch API",engine.reconcile(op))
  assertTrue(engine.selectDraftStamped(checkNotNull(engine.state.value.stamp),draft));val row=checkNotNull(engine.db.outbox().get("peng",op));val current=checkNotNull(engine.db.drafts().get("peng",draft))
  assertEquals("ACK",row.state);assertEquals(before.snapshotCipher,row.snapshotCipher);assertEquals(before.operationId,row.operationId);assertEquals(before.datasetEpoch,row.datasetEpoch)
  assertEquals("schema2 must persist the real acknowledged local revision",before.submitRevision,current.lastAckRevision)
  val photo=checkNotNull(engine.media.photo(checkNotNull(engine.state.value.stamp)));engine.originals.openVerified(account,photo.local,checkNotNull(engine.state.value.stamp)).use{assertEquals(c.getString("Hlocal"),engine.originals.hash(it.file))}
  assertTrue("same operation retry must remain idempotent",engine.reconcile(op));assertEquals(row.ackRemoteRevision,engine.db.outbox().get("peng",op)!!.ackRemoteRevision)
  C01Fixture.safe("upgrade-original-operation.json",JSONObject().put("operationId",op).put("sameOperationId",true).put("actualHttp",true).put("oldEpochUnchanged",account.datasetEpoch).put("state",row.state).put("snapshotCipherHash",C01Fixture.hash(row.snapshotCipher)).put("lastAckRevision",current.lastAckRevision).put("Hlocal",photo.local.sha256).put("bytes",photo.local.bytes).put("originalDecrypted",true).put("retryIdempotent",true))
 }
}
