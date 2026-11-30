package cn.heartdiary.m1.lab
import android.content.Intent
import android.graphics.Rect
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.media.MediaCoordinator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File
@RunWith(AndroidJUnit4::class) class PhotoUiFlowTest {
 private val automation get()=InstrumentationRegistry.getInstrumentation().uiAutomation
 private fun find(n:AccessibilityNodeInfo?,predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo?{if(n==null)return null;if(predicate(n))return n;for(i in 0 until n.childCount){find(n.getChild(i),predicate)?.let{return it}};return null}
 private fun waitFor(test:()->Boolean){val end=System.nanoTime()+15_000_000_000;while(!test()){assertTrue("PHOTO_UI_CONDITION_TIMEOUT",System.nanoTime()<end);Thread.sleep(50)}}
 private fun click(tag:String){waitFor{find(automation.rootInActiveWindow){it.viewIdResourceName==tag}!=null};assertTrue(checkNotNull(find(automation.rootInActiveWindow){it.viewIdResourceName==tag}).performAction(AccessibilityNodeInfo.ACTION_CLICK))}
 @Test fun actualPickerUploadSubmitAutomaticOriginalAndTouchZoom()=runBlocking {
  NativePickerTest().actualAppOpenDocumentJpegAndPngPrivateCopies();val e=LabEngine.get(C01Fixture.context);val m=e.media;val draft=checkNotNull(e.state.value.draftId);val local=checkNotNull(m.photo(checkNotNull(e.state.value.stamp)))
  ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java)).use{
   click("upload-image");waitFor{runBlocking{m.photo(checkNotNull(e.state.value.stamp))?.verified==true}};click("submit");waitFor{e.state.value.ackRevision>=e.state.value.localRevision};click("view-image")
   waitFor{find(automation.rootInActiveWindow){it.text?.toString()=="原件已校验，点击图片放大真实细节"}!=null};val view=checkNotNull(find(automation.rootInActiveWindow){it.contentDescription?.toString()=="原件，点击放大细节"});val rect=Rect();view.getBoundsInScreen(rect);val now=SystemClock.uptimeMillis();val down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,rect.exactCenterX(),rect.exactCenterY(),0);val up=MotionEvent.obtain(now,now+50,MotionEvent.ACTION_UP,rect.exactCenterX(),rect.exactCenterY(),0);try{assertTrue(automation.injectInputEvent(down,true));assertTrue(automation.injectInputEvent(up,true))}finally{down.recycle();up.recycle()}
   waitFor{find(automation.rootInActiveWindow){it.text?.toString()=="正在绘制原件细节"}!=null};InstrumentationRegistry.getInstrumentation().waitForIdleSync();Thread.sleep(200);val screen=checkNotNull(automation.takeScreenshot());File(C01Fixture.context.filesDir,"synthetic-c02-viewer.png").outputStream().use{screen.compress(Bitmap.CompressFormat.PNG,100,it)};screen.recycle()
   C01Fixture.safe("photo-ui-flow.json",JSONObject().put("draftId",draft).put("assetId",local.local.assetId).put("actualNativePicker",true).put("actualUiUpload",true).put("actualUiEntryAck",true).put("automaticOriginalFetch",true).put("actualTouchZoom",true).put("actualPhase","正在绘制原件细节").put("bounds",rect.toShortString()).put("noNasOrBackupClaim",true))
  }
 }
}
