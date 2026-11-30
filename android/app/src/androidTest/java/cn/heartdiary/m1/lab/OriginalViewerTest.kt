package cn.heartdiary.m1.lab
import android.content.Intent
import android.graphics.*
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import java.io.File
@RunWith(AndroidJUnit4::class) class OriginalViewerTest {
 @Test fun actualScreenRoiRequiresOriginalDrawingAfterSuccessfulDownload()=runBlocking {
  OriginalPickerTest().grantAfterInstrumentationStarts();val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic ROI");val m=e.media;assertTrue(m.pick(KnownImageProvider.uri("png"),checkNotNull(e.state.value.stamp),"15be0a698df04bc468d7cf4710f5b63e901d024afb0481e920199be39daa4abc"));val stamp=checkNotNull(e.state.value.stamp);val p=m.upload(stamp);assertTrue(e.reconcile(e.enqueueSnapshot(checkNotNull(stamp.entityId),e.state.value.localRevision,stamp)))
  val original=m.fetch(stamp,p,"original");assertTrue(m.publish(original));val preview=m.fetch(stamp,p,"preview");assertTrue(m.publish(preview));val force=InstrumentationRegistry.getArguments().getString("forcePreview")=="true"
  val decoded=OriginalDecoder(m).decode(if(force)preview else original,if(force)Rect(593,437,674,518)else Rect(1900,1400,2156,1656));val positions=IntArray(2);var drawn=""
  ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java)).use{scenario->
   var viewer:OriginalViewer?=null;scenario.onActivity{activity->val root=FrameLayout(activity);val v=OriginalViewer(activity){e.isCurrentMedia(it)};viewer=v;root.addView(v,FrameLayout.LayoutParams(512,512).apply{topMargin=128});activity.setContentView(root);assertTrue(v.bind(decoded))};InstrumentationRegistry.getInstrumentation().waitForIdleSync();Thread.sleep(250);scenario.onActivity{viewer!!.getLocationOnScreen(positions);drawn=viewer!!.lastDrawnVariant?:"none"}
   val screen=checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot());val actual=Bitmap.createBitmap(screen,positions[0],positions[1],512,512);screen.recycle();val name=if(force)"roi-preview-negative"else"roi-original-positive";File(C01Fixture.context.filesDir,"$name.png").outputStream().use{actual.compress(Bitmap.CompressFormat.PNG,100,it)}
   val reference=BitmapFactory.decodeFile(File(C01Fixture.context.filesDir,"roi-reference.png").path);assertEquals(512,reference.width);val a=IntArray(512*512);val b=IntArray(a.size);actual.getPixels(a,0,512,0,0,512,512);reference.getPixels(b,0,512,0,0,512,512);var squares=0.0;for(i in a.indices)for(shift in listOf(0,8,16)){val delta=((a[i] shr shift)and 255)-((b[i] shr shift)and 255);squares+=delta.toDouble()*delta};val rmse=kotlin.math.sqrt(squares/(a.size*3));actual.recycle();reference.recycle()
   C01Fixture.safe("$name.json",JSONObject().put("Hdownload",original.local.sha256).put("downloadBytes",original.local.bytes).put("decoderInputHash",decoded.inputSha256).put("region",decoded.region.toShortString()).put("sample",decoded.sample).put("lastDrawnVariant",drawn).put("forcePreview",force).put("screenX",positions[0]).put("screenY",positions[1]).put("screenRoi",512).put("rgbRmse",rmse).put("predeclaredThreshold",4))
   assertTrue("actual screenshot ROI differs from independent original reference: RMSE=$rmse",rmse<=4.0)
  }
 }
 @Test fun completedDecodeCannotBindAfterAccountABA()=runBlocking {
  OriginalPickerTest().grantAfterInstrumentationStarts();val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic decode ABA");val m=e.media;assertTrue(m.pick(KnownImageProvider.uri("png"),checkNotNull(e.state.value.stamp)));val stamp=checkNotNull(e.state.value.stamp);val p=m.upload(stamp);val c=m.fetch(stamp,p,"original");assertTrue(m.publish(c));val decoded=OriginalDecoder(m).decode(c,Rect(1900,1400,2156,1656));assertTrue(e.login("ping",C01Fixture.password("ping")));assertTrue(e.login("peng",C01Fixture.password("peng")))
  InstrumentationRegistry.getInstrumentation().runOnMainSync{val v=OriginalViewer(C01Fixture.context){e.isCurrentMedia(it)};assertFalse(v.bind(decoded));assertNull(v.lastDrawnVariant)};C01Fixture.safe("decode-aba.json",JSONObject().put("actualDecodedBytesHash",decoded.inputSha256).put("staleBitmapRejected",true))
 }
}
