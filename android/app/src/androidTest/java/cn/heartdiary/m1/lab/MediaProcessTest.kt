package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.media.*
import android.os.Process
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import java.io.File
@RunWith(AndroidJUnit4::class) class MediaProcessTest {
 private val jpg="ead56cd776c3ed940840cab13e42a6a83359de6ebf1d2b817104571952413f6d"
 private fun parts()=File(C01Fixture.context.noBackupFilesDir,"media").walkTopDown().filter{it.isFile&&it.name.endsWith(".part")}.toList()
 @Test fun stage1PartialCopyAwaitActualHostKill()=runBlocking {
  OriginalPickerTest().grantAfterInstrumentationStarts();val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val draft=e.createDraft("synthetic interrupted original copy");val stamp=checkNotNull(e.state.value.stamp);val m=e.media
  m.pick(KnownImageProvider.uri("slow-jpg"),stamp,jpg){count->if(count>=32768){assertNull(runBlocking{m.photo(stamp)});val p=parts();assertTrue(p.isNotEmpty());C01Fixture.safe("copy-kill-ready.json",JSONObject().put("pid",Process.myPid()).put("draftId",draft).put("textHash",C01Fixture.hash(e.state.value.text)).put("copiedBytes",count).put("encryptedPartialBytes",p.sumOf{it.length()}).put("photoPublished",false));C01Fixture.waitFor("never-release-copy")}}
  fail("host must terminate before copy completes")
 }
 @Test fun stage2RestoreInterruptedCopyThenUploadAwaitActualHostKill()=runBlocking {
  val before=JSONObject(C01Fixture.file("copy-kill-ready.json").readText());val e=LabEngine.get(C01Fixture.context);val m=e.media;assertNotEquals(before.getInt("pid"),Process.myPid());assertEquals(before.getString("draftId"),e.state.value.draftId);assertEquals(before.getString("textHash"),C01Fixture.hash(e.state.value.text));assertNull(m.photo(checkNotNull(e.state.value.stamp)));assertTrue("restart cleans only incomplete temporary files",parts().isEmpty())
  C01Fixture.safe("copy-restart-result.json",JSONObject().put("priorPid",before.getInt("pid")).put("pid",Process.myPid()).put("draftId",e.state.value.draftId).put("sameText",true).put("incompleteNotPublished",true).put("partialFilesAfterRestart",parts().size))
  OriginalPickerTest().grantAfterInstrumentationStarts();assertTrue(e.login("peng",C01Fixture.password("peng")));assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),before.getString("draftId")));assertTrue(m.pick(KnownImageProvider.uri("jpg"),checkNotNull(e.state.value.stamp),jpg));val stamp=checkNotNull(e.state.value.stamp);val photo=checkNotNull(m.photo(stamp));val account=checkNotNull(e.db.sessions().account("peng"));var hlocal="";e.originals.openVerified(account,photo.local,stamp).use{hlocal=e.originals.hash(it.file)};assertEquals(jpg,hlocal)
  checkNotNull(C01Fixture.context.contentResolver.acquireContentProviderClient(KnownImageProvider.uri("jpg"))).use{it.call("m1-control","revoke:jpg",null)};var revoked=false;try{C01Fixture.context.contentResolver.openInputStream(KnownImageProvider.uri("jpg"))?.close()}catch(_:SecurityException){revoked=true};assertTrue(revoked)
  m.upload(stamp){sent->if(sent>=32768){val stored=runBlocking{checkNotNull(m.photo(stamp))};assertNotNull(stored.uploadId);C01Fixture.safe("upload-kill-ready.json",JSONObject().put("pid",Process.myPid()).put("draftId",stamp.entityId).put("textHash",C01Fixture.hash(e.state.value.text)).put("local",e.originals.encode(stored.local)).put("uploadId",stored.uploadId).put("sentBytes",sent).put("Hlocal",hlocal).put("uriRevoked",revoked).put("verified",stored.verified));C01Fixture.waitFor("never-release-upload")}}
  fail("host must interrupt real upload")
 }
 @Test fun stage3OfflinePrivateOriginalRestoreThenSameUploadAndOperation()=runBlocking {
  val before=JSONObject(C01Fixture.file("upload-kill-ready.json").readText());val e=LabEngine.get(C01Fixture.context);val m=e.media;assertNotEquals(before.getInt("pid"),Process.myPid());assertEquals(before.getString("draftId"),e.state.value.draftId);assertEquals(before.getString("textHash"),C01Fixture.hash(e.state.value.text));var stamp=checkNotNull(e.state.value.stamp);val photo=checkNotNull(m.photo(stamp));val old=before.getJSONObject("local");assertEquals(old.getString("localId"),photo.local.localId);assertEquals(old.getString("cipherSha256"),photo.local.cipherSha256);assertEquals(old.getString("assetId"),photo.local.assetId);assertEquals(before.getString("uploadId"),photo.uploadId);assertFalse(photo.verified)
  val a=checkNotNull(e.db.sessions().account("peng"));var hlocal="";e.originals.openVerified(a,photo.local,stamp).use{assertEquals(2477260L,it.file.length());hlocal=e.originals.hash(it.file)};assertEquals(jpg,hlocal);var uriLost=false;try{C01Fixture.context.contentResolver.openInputStream(KnownImageProvider.uri("jpg"))?.close()}catch(_:SecurityException){uriLost=true};assertTrue(uriLost)
  var offline=false;try{e.fetchEntry(checkNotNull(stamp.entityId))}catch(_:java.io.IOException){offline=true};assertTrue("before reconnect real loopback API must be unavailable",offline)
  C01Fixture.safe("original-restart-ready.json",JSONObject().put("priorPid",before.getInt("pid")).put("pid",Process.myPid()).put("draftId",stamp.entityId).put("localId",photo.local.localId).put("assetId",photo.local.assetId).put("uploadId",photo.uploadId).put("Hlocal",hlocal).put("bytes",photo.local.bytes).put("cipherSha256",photo.local.cipherSha256).put("restoredBeforeNetwork",offline).put("uriUnavailable",uriLost));C01Fixture.waitFor("host-media-reconnected")
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertTrue(e.selectDraftStamped(checkNotNull(e.state.value.stamp),before.getString("draftId")));stamp=checkNotNull(e.state.value.stamp);val verified=m.upload(stamp);assertTrue(verified.verified);assertEquals(photo.uploadId,verified.uploadId);assertEquals(photo.local.assetId,verified.local.assetId)
  val operation=e.enqueueSnapshot(checkNotNull(stamp.entityId),e.state.value.localRevision,checkNotNull(e.state.value.stamp));assertTrue(e.reconcile(operation));assertTrue(e.reconcile(operation));val downloaded=m.fetch(checkNotNull(e.state.value.stamp),verified,"original");assertTrue(m.publish(downloaded));var hd="";m.open(downloaded).use{hd=e.originals.hash(it.file)};assertEquals(jpg,hd)
  C01Fixture.safe("original-process-result.json",JSONObject().put("pid",Process.myPid()).put("draftId",stamp.entityId).put("localId",photo.local.localId).put("assetId",verified.local.assetId).put("uploadId",verified.uploadId).put("operationId",operation).put("Hlocal",hlocal).put("Hdownload",hd).put("bytes",verified.local.bytes).put("sameUploadId",true).put("originalOperationRetried",true).put("uriUnavailableBeforeRetry",uriLost))
 }
 @Test fun actualBackendRejectsOversizeIntentBeforeContentTransfer()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic upload limit");val stamp=checkNotNull(e.state.value.stamp);val s=e.mediaSession(stamp);var status=0
  try{MediaHttp().json("/api/v1/uploads",s.token,JSONObject().put("deviceId",stamp.deviceId).put("datasetEpoch",stamp.datasetEpoch).put("assetId",java.util.UUID.randomUUID().toString()).put("sha256",jpg).put("bytes",16777217).put("mime","image/jpeg"))}catch(error:MediaHttpException){status=error.status};assertEquals(413,status);C01Fixture.safe("backend-image-limit.json",JSONObject().put("bytes",16777217).put("actualBackendHttpStatus",status).put("notTransportFixture",true))
 }
}
