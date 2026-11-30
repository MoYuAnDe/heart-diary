package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.data.OutboxRow
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Same fixed historical-receipt fixture as the approved D10 test, consumed through the real client. */
@RunWith(AndroidJUnit4::class) class D13KnownReceiptTest {
 @Test fun originalContractOneReceiptReconcilesWithoutNewLegacyWrite()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val text="synthetic known legacy receipt";val id=e.createEntryDraft(D13Fixture.fields(text));val a=e.db.sessions().account("peng")!!
  val v2=JSONObject().put("apiVersion",2).put("operationId",UUID.randomUUID().toString()).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",D13Fixture.fields(text).put("entryId",id).put("photos",JSONArray()).put("expectedOrderRevision",0));val created=e.api.call("PUT","/api/v2/entries/$id",e.sessions.token(a),v2.toString());assertEquals(created.body.toString(),200,created.status);val before=e.fetchEntry(id).body.toString()
  val op=UUID.randomUUID().toString();val wire=JSONObject().put("operationId",op).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",JSONObject().put("entryId",id).put("date","2026-10-23").put("text",text)).toString();val args=InstrumentationRegistry.getArguments();val request=JSONObject().put("runId",checkNotNull(args.getString("runId"))).put("invocationId",checkNotNull(args.getString("invocationId"))).put("wire",wire);val marker=C01Fixture.file("d13-legacy-receipt-input.json");check(!marker.exists());marker.writeText(request.toString());C01Fixture.waitFor("d13-legacy-receipt-ready")
  val row=OutboxRow(op,"peng",id,a.deviceId,a.datasetEpoch,null,1,e.protection.encrypt("peng",a.wrappedKey,"snapshot|$op|1",wire));e.db.outbox().insert(row);val reply=e.sendSnapshot(op);assertEquals(reply.body.toString(),200,reply.status);assertTrue(e.applyAck(reply));assertEquals(row.snapshotCipher,e.db.outbox().get("peng",op)!!.snapshotCipher);assertEquals(before,e.fetchEntry(id).body.toString());assertEquals(1L,e.fetchEntry(id).body.getLong("revision"));C01Fixture.safe("d13-known-legacy-receipt.json",JSONObject().put("entryId",id).put("operationId",op).put("requestWireSha256",C01Fixture.hash(wire)).put("sameImmutableSnapshot",true).put("actualReceiptGet",true).put("noNewV1Write",true).put("entryUnchanged",true))
 }
}
