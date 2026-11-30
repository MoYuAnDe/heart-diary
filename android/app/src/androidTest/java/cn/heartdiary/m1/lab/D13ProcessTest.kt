package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class) class D13ProcessTest {
 private fun seed()=JSONObject(C01Fixture.file("d13-process-seed-private.json").readText())
 private suspend fun checkSame(e:LabEngine):JSONObject {val j=seed();assertEquals("peng",e.state.value.accountKey);assertTrue(e.selectDraftStamped(e.state.value.stamp!!,j.getString("draftId")));val op=e.db.outbox().get("peng",j.getString("operationId"))!!;assertEquals(j.getString("snapshotCipher"),op.snapshotCipher);assertEquals(j.getLong("revision"),e.state.value.localRevision);assertEquals(j.getJSONArray("identities").toString(),D13Fixture.identities(e).toString());return j}
 @Test fun persistOfflineBeforeKill()=runBlocking {val e=LabEngine.get(C01Fixture.context);val j=checkSame(e);var offline=false;try{e.sendSnapshot(j.getString("operationId"))}catch(_:IOException){offline=true};assertTrue("real removed adb reverse must prevent HTTP",offline);e.originals.clearCache("peng");checkSame(e);C01Fixture.safe("d13-process-before.json",JSONObject().put("operationId",j.getString("operationId")).put("identities",j.getJSONArray("identities")).put("offlineHttpFailed",true).put("cacheClearPreservedDraftOriginals",true))}
 @Test fun sameDraftAfterRestartOffline()=runBlocking {val e=LabEngine.get(C01Fixture.context);val j=checkSame(e);var offline=false;try{e.sendSnapshot(j.getString("operationId"))}catch(_:IOException){offline=true};assertTrue(offline);C01Fixture.safe("d13-process-after.json",JSONObject().put("operationId",j.getString("operationId")).put("identities",j.getJSONArray("identities")).put("sameDraftNotRecreated",true).put("offline",true))}
 @Test fun retryOriginalOperation()=runBlocking {val e=LabEngine.get(C01Fixture.context);val j=checkSame(e);val op=j.getString("operationId");val before=e.db.outbox().get("peng",op)!!;assertTrue(e.reconcile(op));val response=e.fetchEntry(j.getString("draftId"));assertEquals(200,response.status);val photos=response.body.getJSONArray("photos");assertEquals(9,photos.length());assertEquals(before.snapshotCipher,e.db.outbox().get("peng",op)!!.snapshotCipher);val after=D13Fixture.identities(e);val m=e.media;val chains=JSONArray();for(i in 0 until 9){val f=j.getJSONArray("identities").getJSONObject(i);val current=after.getJSONObject(i);assertEquals(f.getString("uploadId"),current.getString("uploadId"));assertEquals(f.getString("attachmentId"),photos.getJSONObject(i).getString("attachmentId"));val row=D13Fixture.rows(e)[i];val local=e.originals.decode(D13Fixture.meta(e,row).getJSONObject("local"));val server=D13Fixture.serverIdentity(e,local);val candidate=m.fetch(e.state.value.stamp!!,PhotoDraft(local,current.getString("uploadId"),true),"original",forceNetwork=true);assertTrue(m.publish(candidate));m.open(candidate).use{read->val hash=e.originals.hash(read.file);assertEquals(f.getString("Hlocal"),hash);assertEquals(f.getLong("bytes"),read.file.length());chains.put(JSONObject(f.toString()).put("Hserver",server.getString("Hserver")).put("Hdownload",hash).put("serverBytes",server.getLong("serverBytes")).put("actualResponseBytes",server.getLong("actualResponseBytes")))}};C01Fixture.safe("d13-retry.json",JSONObject().put("operationId",op).put("sameImmutableSnapshot",true).put("originalUploadIdsRetained",true).put("chains",chains).put("roiNotTested",true))}
}
