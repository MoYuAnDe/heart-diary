package cn.heartdiary.m1.lab
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.media.MediaCoordinator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.json.JSONArray
@RunWith(AndroidJUnit4::class) class NativePickerTest {
 private var phase="initial"
 private fun tree(n:AccessibilityNodeInfo?,depth:Int=0):JSONObject {val j=JSONObject();if(n==null||depth>25)return j;j.put("package",n.packageName).put("id",n.viewIdResourceName).put("text",n.text).put("description",n.contentDescription);val children=JSONArray();for(i in 0 until minOf(n.childCount,100))children.put(tree(n.getChild(i),depth+1));return j.put("children",children)}
 private val automation get()=InstrumentationRegistry.getInstrumentation().uiAutomation
 private fun find(n:AccessibilityNodeInfo?,predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo?{if(n==null)return null;if(predicate(n))return n;for(i in 0 until n.childCount){val f=find(n.getChild(i),predicate);if(f!=null)return f};return null}
 private fun waitNode(predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo {val end=System.nanoTime()+10_000_000_000;while(System.nanoTime()<end){find(automation.rootInActiveWindow,predicate)?.let{return it};Thread.sleep(50)};C01Fixture.safe("picker-ui-timeout.json",JSONObject().put("phase",phase).put("tree",tree(automation.rootInActiveWindow)));throw AssertionError("PICKER_UI_NODE_MISSING_$phase")}
 private fun click(node:AccessibilityNodeInfo){
  if(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return
  var n:AccessibilityNodeInfo?=node.parent;while(n!=null&&!n.isClickable)n=n.parent;if(n!=null&&n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return
  assertEquals("touch fallback only for actual DocumentsUI row", "com.android.documentsui",node.packageName.toString());val rect=android.graphics.Rect();node.getBoundsInScreen(rect);assertFalse("actual selected row must have screen bounds",rect.isEmpty);val now=android.os.SystemClock.uptimeMillis();val down=android.view.MotionEvent.obtain(now,now,android.view.MotionEvent.ACTION_DOWN,rect.exactCenterX(),rect.exactCenterY(),0);val up=android.view.MotionEvent.obtain(now,now+50,android.view.MotionEvent.ACTION_UP,rect.exactCenterX(),rect.exactCenterY(),0);try{assertTrue(automation.injectInputEvent(down,true));assertTrue(automation.injectInputEvent(up,true))}finally{down.recycle();up.recycle()};C01Fixture.safe("native-picker-touch.json",JSONObject().put("phase",phase).put("selectedDescription",node.contentDescription).put("bounds",rect.toShortString()).put("actualDocumentsUiTouch",true))
 }
 @Test fun actualAppOpenDocumentJpegAndPngPrivateCopies()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val rows=JSONArray();val m=e.media
  ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java)).use{
   for((id,h0) in listOf("jpg" to "ead56cd776c3ed940840cab13e42a6a83359de6ebf1d2b817104571952413f6d","png" to "15be0a698df04bc468d7cf4710f5b63e901d024afb0481e920199be39daa4abc")){
    val selected=e.createDraft("synthetic native picker $id");val nonce=checkNotNull(e.state.value.stamp).scopeNonce;phase="editor-current-$id";waitNode{it.viewIdResourceName=="editor-text"&&it.text?.toString()?.contains("synthetic native picker $id")==true};click(waitNode{it.viewIdResourceName=="choose-image"})
    val end=System.nanoTime()+3_000_000_000;while(automation.rootInActiveWindow?.packageName?.toString()==C01Fixture.context.packageName&&System.nanoTime()<end)Thread.sleep(50)
    fun named(n:AccessibilityNodeInfo)=n.text?.toString()=="known-grid.$id"||n.contentDescription?.toString()?.startsWith("known-grid.$id,")==true
    if(find(automation.rootInActiveWindow,::named)==null){phase="drawer-$id";click(waitNode{it.contentDescription?.toString()?.contains("Show roots",true)==true||it.contentDescription?.toString()?.contains("显示根",true)==true});phase="root-$id";click(waitNode{it.text?.toString()=="M1 synthetic"})}
    phase="file-$id";click(waitNode(::named))
    suspend fun currentPhoto():cn.heartdiary.m1.lab.media.PhotoDraft? {val s=checkNotNull(e.state.value.stamp);assertEquals("peng",s.accountKey);assertEquals(selected,s.entityId);assertEquals(nonce,s.scopeNonce);return try{m.photo(s)}catch(error:IllegalStateException){if(error.message!="STALE_MEDIA_SCOPE")throw error;null}}
    val deadline=System.nanoTime()+10_000_000_000;var p=currentPhoto();while(p==null&&System.nanoTime()<deadline){Thread.sleep(50);p=currentPhoto()};assertNotNull("real picker result must produce persisted private original",p);assertEquals(h0,p!!.local.sha256);assertEquals(KnownImageProvider.AUTHORITY,p.local.authority);assertFalse("production chooser cannot prefill synthetic H0",p.local.sourceVerified)
    val a=checkNotNull(e.db.sessions().account("peng"));var actual="";e.originals.openVerified(a,p.local,checkNotNull(e.state.value.stamp)).use{actual=e.originals.hash(it.file)};assertEquals(h0,actual);rows.put(JSONObject().put("documentId",id).put("authority",p.local.authority).put("Huri",p.local.sha256).put("Hlocal",actual).put("bytes",p.local.bytes).put("actualAppOpenDocument",true))
   }
  };C01Fixture.safe("native-picker-evidence.json",JSONObject().put("images",rows))
 }
}
