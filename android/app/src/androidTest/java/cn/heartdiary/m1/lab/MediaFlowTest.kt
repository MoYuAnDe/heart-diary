package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.json.JSONArray
@RunWith(AndroidJUnit4::class)
class MediaFlowTest {
 @Before fun grants(){OriginalPickerTest().grantAfterInstrumentationStarts()}
 private val png="15be0a698df04bc468d7cf4710f5b63e901d024afb0481e920199be39daa4abc";private val jpg="ead56cd776c3ed940840cab13e42a6a83359de6ebf1d2b817104571952413f6d"
 @Test fun jpegAndPngRealUploadAssociationPreviewAndOriginal()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val m=e.media;val rows=JSONArray()
  for((id,h0)in listOf("jpg" to jpg,"png" to png)){
   val draft=e.createDraft("synthetic C02 $id");assertTrue(m.pick(KnownImageProvider.uri(id),checkNotNull(e.state.value.stamp),h0));var stamp=checkNotNull(e.state.value.stamp);val chosen=checkNotNull(m.photo(stamp));assertEquals(h0,chosen.local.sha256);var measuredLocal="";var measuredLocalBytes=0L;e.originals.openVerified(checkNotNull(e.db.sessions().account("peng")),chosen.local,stamp).use{measuredLocal=e.originals.hash(it.file);measuredLocalBytes=it.file.length()};assertEquals(h0,measuredLocal);assertEquals(chosen.local.bytes,measuredLocalBytes)
   e.persistDraft(draft,"synthetic edit preserves photo",e.state.value.localRevision+1);stamp=checkNotNull(e.state.value.stamp);assertEquals(chosen.local.localId,m.photo(stamp)?.local?.localId)
   val verified=m.upload(stamp);assertTrue(verified.verified);assertNotNull(verified.uploadId);val retried=m.upload(stamp);assertEquals(verified.uploadId,retried.uploadId);assertEquals(verified.local.assetId,retried.local.assetId)
   val op=e.enqueueSnapshot(draft,e.state.value.localRevision,checkNotNull(e.state.value.stamp));assertTrue(e.reconcile(op));val entry=e.fetchEntry(draft);assertEquals(200,entry.status);assertEquals(verified.local.assetId,entry.body.getString("assetId"))
   stamp=checkNotNull(e.state.value.stamp);val preview=m.fetch(stamp,verified,"preview");assertTrue(m.publish(preview));assertEquals("image/png",preview.local.mime);assertNotEquals(h0,preview.local.sha256)
   val original=m.fetch(stamp,verified,"original");assertTrue(m.publish(original));var downloaded="";var bytes=0L;m.open(original).use{downloaded=OriginalStore(C01Fixture.context,e.protection){true}.hash(it.file);bytes=it.file.length()};assertEquals(h0,downloaded);assertEquals(verified.local.bytes,bytes);assertNotEquals(original.local.sha256,original.local.cipherSha256)
   rows.put(JSONObject().put("documentId",id).put("draftId",draft).put("operationId",op).put("assetId",verified.local.assetId).put("uploadId",verified.uploadId).put("Huri",chosen.local.sha256).put("Hlocal",measuredLocal).put("localBytes",measuredLocalBytes).put("Hdownload",downloaded).put("bytes",bytes).put("previewHash",preview.local.sha256).put("cipherSha256",original.local.cipherSha256).put("cipherBytes",original.local.cipherBytes))
  };C01Fixture.safe("media-hash-chain-client.json",JSONObject().put("images",rows))
 }
 @Test fun downloadedWrongHashNeverBecomesReady()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic wrong download");val m=e.media;assertTrue(m.pick(KnownImageProvider.uri("png"),checkNotNull(e.state.value.stamp),png));val stamp=checkNotNull(e.state.value.stamp);val p=m.upload(stamp);val op=e.enqueueSnapshot(checkNotNull(stamp.entityId),e.state.value.localRevision,stamp);assertTrue(e.reconcile(op));var rejected=false
  try{m.fetch(checkNotNull(e.state.value.stamp),p,"original","0".repeat(64))}catch(error:IllegalStateException){rejected=error.message=="SOURCE_IDENTITY_MISMATCH"};assertTrue("actual download hash mismatch must fail before cache publication",rejected)
  C01Fixture.safe("download-wrong-hash.json",JSONObject().put("rejected",rejected).put("assetId",p.local.assetId))
 }
 @Test fun realCompletedDownloadCannotPublishAfterAccountABA()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic delayed image");val m=e.media;assertTrue(m.pick(KnownImageProvider.uri("png"),checkNotNull(e.state.value.stamp),png));val stamp=checkNotNull(e.state.value.stamp);val p=m.upload(stamp);assertTrue(e.reconcile(e.enqueueSnapshot(checkNotNull(stamp.entityId),e.state.value.localRevision,stamp)));val downloaded=m.fetch(checkNotNull(e.state.value.stamp),p,"original")
  assertTrue(e.login("ping",C01Fixture.password("ping")));val b=e.createDraft("synthetic B unaffected");assertFalse(m.publish(downloaded));assertEquals(b,e.state.value.draftId);assertTrue(e.login("peng",C01Fixture.password("peng")));assertFalse(m.publish(downloaded));var openRejected=false;try{m.open(downloaded).close()}catch(_:IllegalStateException){openRejected=true};assertTrue(openRejected)
  C01Fixture.safe("download-aba.json",JSONObject().put("completedBytes",downloaded.local.bytes).put("accountBUnchanged",true).put("latePublicationRejectedTwice",true).put("oldReadRejected",true))
 }
}
