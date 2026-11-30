package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import android.graphics.*
import android.widget.FrameLayout
import org.json.JSONObject
import java.io.File
@RunWith(AndroidJUnit4::class) class CachePersistenceTest {
 private fun cacheFiles()=File(C01Fixture.context.noBackupFilesDir,"media/cache/peng").walkTopDown().filter{it.isFile&&it.name=="original.enc"}.toList()
 @Test fun stage1RepeatedOpenAndZoomAwaitHostKill()=runBlocking {
  OriginalPickerTest().grantAfterInstrumentationStarts();val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic cache restart");val m=e.media;assertTrue(m.pick(KnownImageProvider.uri("png"),checkNotNull(e.state.value.stamp)));val stamp=checkNotNull(e.state.value.stamp);val p=m.upload(stamp);val before=cacheFiles().size;var first:MediaCandidate?=null
  repeat(4){val candidate=m.fetch(stamp,p,"original");assertTrue(m.publish(candidate));if(first==null)first=candidate else assertEquals(first!!.local.localId,candidate.local.localId);val decoded=OriginalDecoder(m).decode(candidate,Rect(1900,1400,2156,1656));decoded.bitmap.recycle()};assertEquals(before+1,cacheFiles().size)
  C01Fixture.safe("cache-restart-stage1-ready.json",JSONObject().put("pid",android.os.Process.myPid()).put("draftId",stamp.entityId).put("assetId",p.local.assetId).put("cacheLocalId",first!!.local.localId).put("cacheCipherSha256",first!!.local.cipherSha256).put("draftCipherSha256",p.local.cipherSha256).put("cacheFileCount",cacheFiles().size).put("cacheObjectBytes",first!!.local.cipherBytes).put("repeatedOpenAndZoom",4));C01Fixture.waitFor("never-release-cache-stage1");fail("host must terminate actual first process")
 }
 @Test fun stage2OfflineReopenAndTrueRegionZoomUsesSameCache()=runBlocking {
  val before=JSONObject(C01Fixture.file("cache-restart-stage1-ready.json").readText());val e=LabEngine.get(C01Fixture.context);val m=e.media;val stamp=checkNotNull(e.state.value.stamp);assertNotEquals(before.getInt("pid"),android.os.Process.myPid());assertEquals(before.getString("draftId"),stamp.entityId);val p=checkNotNull(m.photo(stamp));var offline=false;try{e.fetchEntry(checkNotNull(stamp.entityId))}catch(_:java.io.IOException){offline=true};assertTrue(offline)
  val c=m.fetch(stamp,p,"original");assertTrue(m.publish(c));assertEquals(before.getString("cacheLocalId"),c.local.localId);assertEquals(before.getString("cacheCipherSha256"),e.originals.hash(c.local.cipherFile));assertEquals(before.getString("draftCipherSha256"),e.originals.hash(p.local.cipherFile));assertEquals(before.getInt("cacheFileCount"),cacheFiles().size);assertEquals(before.getLong("cacheObjectBytes"),c.local.cipherBytes)
  val decoded=OriginalDecoder(m).decode(c,Rect(1900,1400,2156,1656));val pos=IntArray(2);ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java)).use{scenario->var viewer:OriginalViewer?=null;scenario.onActivity{a->val root=FrameLayout(a);viewer=OriginalViewer(a){e.isCurrentMedia(it)};root.addView(viewer,FrameLayout.LayoutParams(512,512).apply{topMargin=128});a.setContentView(root);assertTrue(viewer!!.bind(decoded))};InstrumentationRegistry.getInstrumentation().waitForIdleSync();Thread.sleep(150);scenario.onActivity{viewer!!.getLocationOnScreen(pos);assertEquals("original",viewer!!.lastDrawnVariant)};val full=checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot());val actual=Bitmap.createBitmap(full,pos[0],pos[1],512,512);full.recycle();val ref=BitmapFactory.decodeFile(File(C01Fixture.context.filesDir,"roi-reference.png").path);val pixels=IntArray(512*512);val expected=IntArray(pixels.size);actual.getPixels(pixels,0,512,0,0,512,512);ref.getPixels(expected,0,512,0,0,512,512);assertArrayEquals("offline actual region pixels must equal independent H0 reference",expected,pixels);C01Fixture.file("cache-offline-zoom.png").outputStream().use{actual.compress(Bitmap.CompressFormat.PNG,100,it)};actual.recycle();ref.recycle()}
  C01Fixture.safe("cache-restart-stage2-ready.json",JSONObject().put("priorPid",before.getInt("pid")).put("pid",android.os.Process.myPid()).put("draftId",stamp.entityId).put("cacheLocalId",c.local.localId).put("Hdownload",c.local.sha256).put("bytes",c.local.bytes).put("cacheFileCount",cacheFiles().size).put("sameObjectAfterRestart",true).put("reopenedWithoutNetwork",true).put("actualOfflineZoomRoiMatchesReference",true).put("uniqueDraftCipherUnchanged",true));C01Fixture.waitFor("host-cache-reconnected")
 }
}
