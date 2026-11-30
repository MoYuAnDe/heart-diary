package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class) class D13LegacyReviewTest {
 @Test fun managedPhotoSetCannotLoseOriginalsInLegacyReview()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val id=D13Fixture.copyNine(e,"synthetic managed review boundary");val before=e.db.drafts().get("peng",id);val photos=D13Fixture.rows(e);val review=e.reviewOldDraft(e.state.value.stamp!!);assertEquals(photos.map{it.attachmentId},review.originals.map{it.attachmentId});assertEquals(9,review.originals.size);assertNull(e.confirmOldDraft(review,false));assertEquals(before,e.db.drafts().get("peng",id));assertEquals(photos,D13Fixture.rows(e))
 }
 @Test fun unresolvedContractOneCannotBeResubmittedAfterEdit()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val id=e.createEntryDraft(D13Fixture.fields("synthetic unresolved contract1"));val a=e.db.sessions().account("peng")!!;val op=UUID.randomUUID().toString();val wire=JSONObject().put("operationId",op).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",JSONObject().put("entryId",id).put("date","2026-10-23").put("text","synthetic unresolved contract1"));e.db.outbox().insert(OutboxRow(op,"peng",id,a.deviceId,a.datasetEpoch,null,1,e.protection.encrypt("peng",a.wrappedKey,"snapshot|$op|1",wire.toString())));assertEquals(409,e.sendSnapshot(op).status);val old=e.db.outbox().get("peng",op)!!;assertTrue(e.persistEntryFields(e.state.value.stamp!!,JSONObject().put("text","synthetic edited unresolved")));var rejected=false;try{e.freezeSubmission(e.state.value.stamp!!)}catch(x:IllegalStateException){rejected=x.message=="LEGACY_RECEIPT_REVIEW_REQUIRED"};assertTrue("editing cannot bypass unresolved old-contract receipt review",rejected);assertEquals(old,e.db.outbox().get("peng",op));assertEquals(404,e.fetchEntry(id).status)
 }
 @Test fun explicitLegacyReviewPreservesFieldsOriginalAndOldQueue()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));e.createEntryDraft(D13Fixture.fields("synthetic source original"));D13Fixture.control("grant:m2-8-jpg");assertTrue(e.media.pick(KnownImageProvider.uri("m2-8-jpg"),e.state.value.stamp!!));val local=checkNotNull(e.media.photo(e.state.value.stamp!!)).local;val a=e.db.sessions().account("peng")!!
  val id=UUID.randomUUID().toString();val content=D13Fixture.fields("synthetic legacy full fields").put("photo",JSONObject().put("local",e.originals.encode(local)).put("verified",false));val cipher=e.protection.encrypt("peng",a.wrappedKey,"draft|$id|1",content.toString());val old=DraftRow("peng",id,cipher,1,null,System.currentTimeMillis(),sourceDeviceId="synthetic-old-device",sourceEpoch=a.datasetEpoch)
  e.db.drafts().insert(old);assertTrue(e.selectDraftStamped(e.state.value.stamp!!,id));val op=UUID.randomUUID().toString();val wire=JSONObject().put("operationId",op).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",JSONObject().put("entryId",id).put("date","2026-10-23").put("text","synthetic legacy full fields"));e.db.outbox().insert(OutboxRow(op,"peng",id,a.deviceId,a.datasetEpoch,null,1,e.protection.encrypt("peng",a.wrappedKey,"snapshot|$op|1",wire.toString())))
  assertEquals(409,e.sendSnapshot(op).status);val oldQueue=e.db.outbox().get("peng",op)!!;assertEquals("REVIEW_REQUIRED",oldQueue.state);val review=e.reviewOldDraft(e.state.value.stamp!!);val next=e.confirmOldDraft(review,true)!!;assertNotEquals(id,next)
  val newOp=e.freezeSubmission(e.state.value.stamp!!);assertNotEquals(op,newOp);assertEquals(2,e.db.outbox().get("peng",newOp)!!.contractVersion);assertTrue(e.reconcile(newOp));val remote=e.fetchEntry(next);assertEquals(200,remote.status);assertEquals("synthetic reason",remote.body.getString("why"));assertEquals("12:34",remote.body.getString("time"));assertTrue(remote.body.getBoolean("favorite"));assertEquals(1,remote.body.getJSONArray("photos").length());val nextLocal=checkNotNull(e.media.photo(e.state.value.stamp!!)).local;assertNotEquals(local.assetId,nextLocal.assetId);assertEquals(local.sha256,nextLocal.sha256);assertEquals(local.bytes,nextLocal.bytes);assertEquals(old,e.db.drafts().get("peng",id));assertEquals(oldQueue,e.db.outbox().get("peng",op));assertEquals(local.cipherSha256,e.originals.hash(local.cipherFile));C01Fixture.safe("d13-legacy-review.json",JSONObject().put("oldOperationId",op).put("newOperationId",newOp).put("oldQueueUnchanged",true).put("fieldsPreserved",true).put("H0",local.sha256).put("Hnew",nextLocal.sha256).put("bytes",local.bytes).put("explicitConfirmation",true))
 }
}
