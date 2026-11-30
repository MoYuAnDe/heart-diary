package cn.heartdiary.m1.lab
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class CallbackIsolationTest {
 @Test fun actualDeviceRevocationRejectsNextWriteAndAllHeldOldResultsAfterReauthentication()=runBlocking {
  OriginalPickerTest().grantAfterInstrumentationStarts();val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val id=e.createDraft("synthetic C03 revoke original");val m=e.media;val h0="15be0a698df04bc468d7cf4710f5b63e901d024afb0481e920199be39daa4abc";assertTrue(m.pick(KnownImageProvider.uri("png"),checkNotNull(e.state.value.stamp),h0));var s=checkNotNull(e.state.value.stamp);val photo=m.upload(s);assertTrue(e.reconcile(e.enqueueSnapshot(id,e.state.value.localRevision,s)))
  e.persistDraft(id,"synthetic late revoke ACK",e.state.value.localRevision+1);s=checkNotNull(e.state.value.stamp);val op=e.enqueueSnapshot(id,e.state.value.localRevision,s);val ack=e.sendSnapshot(op);assertEquals(200,ack.status);val oldQueue=checkNotNull(e.db.outbox().get("peng",op));val old=checkNotNull(e.db.sessions().account("peng"));val original=m.fetch(s,photo,"original",forceNetwork=true);assertTrue(m.publish(original));val decoded=OriginalDecoder(m).decode(original,Rect(1900,1400,2156,1656));val lateDownload=m.fetch(s,photo,"original",forceNetwork=true)
  val revoke=e.api.call("POST","/api/v1/devices/${old.deviceId}/revoke",e.sessions.token(old),"{}");assertEquals(200,revoke.status)
  val nextWrite=e.api.call("PUT","/api/v1/entries/$id",e.sessions.token(old),e.protection.decrypt("peng",old.wrappedKey,"snapshot|$op|${oldQueue.submitRevision}",oldQueue.snapshotCipher));assertEquals("unknown-to-client remote revocation must reject the next actual PUT",401,nextWrite.status)
  val unauthorized=e.fetchEntry(id);assertEquals(401,unauthorized.status);assertTrue(e.applyUnauthorized(unauthorized));assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val now=checkNotNull(e.db.sessions().account("peng"));assertEquals(old.datasetEpoch,now.datasetEpoch);assertNotEquals(old.deviceId,now.deviceId);assertEquals(old.wrappedKey,now.wrappedKey);assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),id));val before=e.db.drafts().get("peng",id)
  assertFalse(e.applyAck(ack));assertFalse(m.publish(lateDownload));assertFalse(e.applyUnauthorized(unauthorized));InstrumentationRegistry.getInstrumentation().runOnMainSync{val view=OriginalViewer(C01Fixture.context){e.isCurrentMedia(it)};assertFalse(view.bind(decoded));assertNull(view.lastDrawnVariant)};assertEquals(before,e.db.drafts().get("peng",id));assertEquals(oldQueue,e.db.outbox().get("peng",op));assertEquals(photo.local.cipherSha256,e.originals.hash(photo.local.cipherFile));e.originals.openLocalReview(now,photo.local,checkNotNull(e.state.value.stamp)).use{assertEquals(h0,e.originals.hash(it.file))};var oldSendRejected=false;try{e.sendSnapshot(op)}catch(x:IllegalStateException){oldSendRejected=x.message=="OPERATION_SCOPE_CHANGED"};assertTrue(oldSendRejected)
  C01Fixture.safe("c03-late-after-revoke.json",JSONObject().put("actualRevoke",revoke.status).put("nextActualPut",nextWrite.status).put("oldDeviceId",old.deviceId).put("newDeviceId",now.deviceId).put("epochUnchanged",now.datasetEpoch).put("oldOperationId",op).put("oldAckRejected",true).put("oldDownloadRejected",true).put("oldDecodeRejected",true).put("old401Rejected",true).put("oldQueueUnchanged",true).put("oldQueueSubmitRejected",oldSendRejected).put("localOriginalRetained",true).put("H0",h0).put("bytes",photo.local.bytes))
 }
}
