package cn.heartdiary.m1.lab
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class RecoveryUiTest {
 private val automation get()=InstrumentationRegistry.getInstrumentation().uiAutomation
 private fun find(n:AccessibilityNodeInfo?,tag:String):AccessibilityNodeInfo? {if(n==null)return null;if(n.viewIdResourceName==tag)return n;for(i in 0 until n.childCount)find(n.getChild(i),tag)?.let{return it};return null}
 private fun waitFor(test:()->Boolean){val end=System.nanoTime()+12_000_000_000;while(!test()){assertTrue("RECOVERY_UI_TIMEOUT",System.nanoTime()<end);Thread.sleep(50)}}
 private fun click(tag:String){waitFor{find(automation.rootInActiveWindow,tag)?.let{it.isEnabled&&it.isClickable}==true};assertTrue("actual UI click: $tag",find(automation.rootInActiveWindow,tag)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))}
 @Test fun actualUiHistoryDeleteRestoreAndExplicitNewDeviceLogin()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val b=e.createDraft("synthetic UI unrelated B");assertTrue(e.reconcile(e.enqueueSnapshot(b,1,checkNotNull(e.state.value.stamp))));val beforeB=e.fetchEntry(b).body.toString()
  val a=e.createDraft("synthetic UI history original");assertTrue(e.reconcile(e.enqueueSnapshot(a,1,checkNotNull(e.state.value.stamp))));e.persistDraft(a,"synthetic UI history modified",2);assertTrue(e.reconcile(e.enqueueSnapshot(a,2,checkNotNull(e.state.value.stamp))))
  ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java)).use{
   click("recovery");click("history-first");waitFor{runBlocking{e.fetchEntry(a).body.optString("text")=="synthetic UI history original"}};assertEquals(beforeB,e.fetchEntry(b).body.toString())
   click("delete-entry");waitFor{runBlocking{e.fetchEntry(a).status==404}};click("restore-entry");waitFor{runBlocking{e.fetchEntry(a).status==200}};assertEquals(beforeB,e.fetchEntry(b).body.toString())
   val screen=checkNotNull(automation.takeScreenshot());C01Fixture.file("synthetic-c03-recovery.png").outputStream().use{screen.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};screen.recycle();click("recovery-close");click("logout")
   click("register-device");val field=checkNotNull(find(automation.rootInActiveWindow,"password"));assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,C01Fixture.password("peng"))}));val old=e.db.sessions().account("peng")!!;click("login");waitFor{e.state.value.accountKey=="peng"};val next=e.db.sessions().account("peng")!!;assertNotEquals(old.deviceId,next.deviceId);assertEquals(old.wrappedKey,next.wrappedKey)
   C01Fixture.safe("c03-recovery-ui.json",JSONObject().put("draftId",a).put("unrelatedDraftId",b).put("BUnchanged",true).put("realHistoryRestore",true).put("realDeleteRestore",true).put("explicitUiDeviceRegistration",true).put("keyRetained",true))
  }
 }
}
