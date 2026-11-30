package cn.heartdiary.m1.lab
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class B1NineDraftTest {
 @Test fun nineOriginalsRemainAuthoritativelyOrdered()=runBlocking {
  val fixtures=JSONObject(File(C01Fixture.context.filesDir,"b1-nine-manifest.json").readText()).getJSONArray("images");assertEquals(9,fixtures.length())
  val engine=LabEngine.get(C01Fixture.context);val oldKey=engine.db.sessions().account("peng")?.wrappedKey
  assertTrue(engine.registerDevice("peng",C01Fixture.password("peng")));if(oldKey!=null)assertEquals(oldKey,engine.db.sessions().account("peng")!!.wrappedKey)
  val draft=engine.createDraft("synthetic nine immutable originals");val media=engine.media;val uriHashes=mutableListOf<String>()
  for(i in 0 until 9){
   val id=if(i==8)"m2-8-jpg" else "m2-$i";val shell=InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("am start -W -n ${BuildConfig.APPLICATION_ID}.test/cn.heartdiary.m1.lab.KnownImageControlActivity --es op grant:$id");ParcelFileDescriptor.AutoCloseInputStream(shell).use{it.readBytes()}
   val bytes=checkNotNull(C01Fixture.context.contentResolver.openInputStream(KnownImageProvider.uri(id))).use{it.readBytes()};val h=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)};uriHashes.add(h);assertEquals(fixtures.getJSONObject(i).getString("H0"),h);assertEquals(fixtures.getJSONObject(i).getLong("bytes"),bytes.size.toLong())
   assertTrue(media.pick(KnownImageProvider.uri(id),checkNotNull(engine.state.value.stamp),h))
  }
  val rows=engine.db.attachments().ordered("peng",draft)
  assertEquals("nine original copies require nine authoritative ordered draft attachments",9,rows.size)
  assertEquals(9,rows.map{it.attachmentId}.toSet().size);assertEquals(9,rows.map{it.assetId}.toSet().size)
  val a=checkNotNull(engine.db.sessions().account("peng"));val stamp=checkNotNull(engine.state.value.stamp);val hashes=JSONArray()
  rows.forEachIndexed{i,row->assertEquals(i,row.sortOrder);assertNotEquals(row.attachmentId,row.assetId);val metadata=JSONObject(engine.protection.decrypt("peng",a.wrappedKey,"attachment|${row.attachmentId}|$draft|${row.assetId}",row.metadataCipher));val local=engine.originals.decode(metadata.getJSONObject("local"));assertEquals(row.assetId,local.assetId);assertFalse(metadata.getBoolean("verified"));engine.originals.openVerified(a,local,stamp).use{read->val Hlocal=engine.originals.hash(read.file);assertEquals(fixtures.getJSONObject(i).getString("H0"),Hlocal);assertEquals(fixtures.getJSONObject(i).getLong("bytes"),read.file.length());assertNotEquals(local.sha256,local.cipherSha256);hashes.put(JSONObject().put("attachmentId",row.attachmentId).put("assetId",row.assetId).put("sortOrder",i).put("H0",fixtures.getJSONObject(i).getString("H0")).put("Huri",uriHashes[i]).put("Hlocal",Hlocal).put("cipherSha256",local.cipherSha256).put("bytes",local.bytes).put("mime",local.mime))}}
  var blocked=false;try{engine.enqueueSnapshot(draft,engine.state.value.localRevision,stamp)}catch(e:IllegalStateException){blocked=e.message=="PHOTO_UPLOAD_NOT_VERIFIED"};assertTrue("unverified group must not create a partial outbox snapshot",blocked)
  C01Fixture.safe("b1-nine-private-draft.json",JSONObject().put("draftId",draft).put("images",hashes).put("unverifiedGroupRejected",blocked).put("originalKeyRetained",true))
 }
}
