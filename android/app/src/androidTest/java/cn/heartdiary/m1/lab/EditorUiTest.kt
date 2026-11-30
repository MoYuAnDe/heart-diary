package cn.heartdiary.m1.lab
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.util.UUID
@RunWith(AndroidJUnit4::class)
class EditorUiTest {
 private val automation get()=InstrumentationRegistry.getInstrumentation().uiAutomation
 private fun tagged(node:AccessibilityNodeInfo?,tag:String):AccessibilityNodeInfo? {
  if(node==null)return null;if(node.viewIdResourceName==tag)return node
  for(i in 0 until node.childCount){val found=tagged(node.getChild(i),tag);if(found!=null)return found};return null
 }
 private fun waitFor(condition:()->Boolean){val until=System.nanoTime()+5_000_000_000;while(!condition()){check(System.nanoTime()<until){"UI_CONDITION_TIMEOUT"};Thread.sleep(50)}}
 private fun node(tag:String):AccessibilityNodeInfo {waitFor{tagged(automation.rootInActiveWindow,tag)!=null};return checkNotNull(tagged(automation.rootInActiveWindow,tag))}
 private fun click(tag:String){assertTrue("UI click must be supported",node(tag).performAction(AccessibilityNodeInfo.ACTION_CLICK))}
 private fun type(tag:String,value:String){val args=Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)};assertTrue("UI editor action must be supported",node(tag).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args))}
 private fun screenshot(name:String){val bitmap=checkNotNull(automation.takeScreenshot());File(C01Fixture.context.filesDir,name).outputStream().use{assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))};bitmap.recycle()}
 private fun contains(node:android.view.accessibility.AccessibilityNodeInfo?,text:String):Boolean {
  if(node==null)return false;if(node.text?.toString()?.contains(text)==true||node.contentDescription?.toString()?.contains(text)==true)return true
  for(i in 0 until node.childCount)if(contains(node.getChild(i),text))return true;return false
 }
 @Test fun nativeLoginAndEditorShowOnlyConfirmedSaveState()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.logout()
  ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java)).use{
   waitFor{contains(automation.rootInActiveWindow,"登录")};screenshot("synthetic-login.png")
   type("password",C01Fixture.password("peng"));click("login");waitFor{e.state.value.accountKey=="peng"}
   val prior=e.state.value.draftId;click("new-draft");waitFor{e.state.value.draftId!=null&&e.state.value.draftId!=prior};val draft=checkNotNull(e.state.value.draftId)
   val text="synthetic UI typed "+UUID.randomUUID();type("editor-text",text);waitFor{e.state.value.draftId==draft&&e.state.value.text==text&&e.state.value.localRevision>=2}
   waitFor{contains(automation.rootInActiveWindow,"已暂存本机")};screenshot("synthetic-local.png")
   assertFalse(contains(automation.rootInActiveWindow,"已备份"));assertFalse(contains(automation.rootInActiveWindow,"已保存到 NAS"))
   click("submit");waitFor{e.state.value.ackRevision==e.state.value.localRevision&&e.state.value.draftId==draft}
   try{waitFor{contains(automation.rootInActiveWindow,"已保存到实验服务端")}}
   catch(error:Exception){C01Fixture.safe("ui-state-debug.json",JSONObject().put("localRevision",e.state.value.localRevision).put("ackRevision",e.state.value.ackRevision).put("modelMessage",e.state.value.message).put("saveNodePresent",tagged(automation.rootInActiveWindow,"save-state")!=null));throw error}
   screenshot("synthetic-server.png")
   C01Fixture.safe("ui-flow-evidence.json",JSONObject().put("draftId",draft).put("localRevision",e.state.value.localRevision).put("ackRevision",e.state.value.ackRevision).put("actualUiPasswordLogin",true).put("actualUiEditing",true).put("actualUiSubmission",true))
  }
 }
}
