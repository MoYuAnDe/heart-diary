package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.ui.AppNavigator
import cn.heartdiary.m1.lab.ui.DiaryTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Synthetic display state on the disposable Android emulator; no real diary is edited. */
class DetailActions1047UiTest {
 @Test fun ownerToolbarIsOrderedAndPartnerHasNoEditWhileCommentsStayInline()=runBlocking {
  val context=C01Fixture.context
  val engine=LabEngine.get(context,false)
  if(engine.state.value.accountKey==null){
   val install=InstallationIdentity(context).installationId
   val body=JSONObject().put("role","peng").put("state","bound").put("installationId",install)
    .put("bindingGeneration",1).put("deviceId","device1047").put("sessionId","session1047")
    .put("datasetEpoch","epoch1047").put("authGeneration","auth1047").put("sessionGeneration",1)
    .put("token","f".repeat(64))
   assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(),install,body))
  }
  assertEquals("peng",engine.state.value.accountKey)
  val observed=AtomicReference<DiaryScreenModel?>()
  D14UiFixture.launch().use { scene ->
   scene.onActivity { a -> a.setContent { DiaryTheme { Surface(Modifier.fillMaxSize().safeDrawingPadding()) { AppNavigator(engine,{observed.set(it)}) } } } }
   D14UiFixture.waitUntil("synthetic navigator started"){observed.get()?.state?.value?.let{it.stamp!=null&&it.phase!="LOADING"}==true}
   val repo=checkNotNull(observed.get())
   val id="1047-detail-"+UUID.randomUUID()
   repo.go(checkNotNull(repo.state.value.stamp),Screen.DETAIL,id)
   val p=checkNotNull(repo.state.value.stamp)
   val entry=JSONObject().put("id",id).put("owner_role","peng").put("apiVersion",2)
    .put("text","1047 合成日记，用于核对详情操作栏。").put("date","2026-11-10").put("revision",1)
    .put("orderRevision",1).put("favorite",false).put("photos",JSONArray())
   repo.state.value=repo.state.value.copy(screen=Screen.DETAIL,id=id,phase="READY",entry=entry,notice="")
   D14UiFixture.instrumentation.waitForIdleSync()
   fun bounds(tag:String)=Rect().also{D14UiFixture.node(tag).getBoundsInScreen(it)}
   val back=bounds("page-back")
   val edit=bounds("detail-edit")
   val star=bounds("detail-favorite")
   val more=bounds("detail-actions")
   assertEquals("all actions must share the toolbar baseline",listOf(back.centerY(),back.centerY(),back.centerY()),listOf(edit.centerY(),star.centerY(),more.centerY()))
   assertTrue("edit, favorite and more must have disjoint touch targets in order",edit.right<=star.left&&star.right<=more.left)
   assertTrue("edit remains accessible without a visible label",D14UiFixture.visibleText("detail-edit").contains("编辑"))
   assertTrue("the icon menu remains accessible",D14UiFixture.visibleText("detail-actions").contains("操作"))
   assertNull(D14UiFixture.find("detail-comments"))
   D14UiFixture.screenshot("1047-detail-owner")
   D14UiFixture.click("detail-actions")
   D14UiFixture.waitUntil("existing owner menu actions are visible"){visible("entry-history")&&visible("entry-refresh")&&visible("entry-delete")}
   D14UiFixture.screenshot("1047-detail-actions")
   D14UiFixture.instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
   D14UiFixture.waitUntil("closing the sheet keeps the same diary"){!visible("entry-history")&&visible("detail-actions")}
   assertEquals(p,repo.state.value.stamp)
   assertTrue(D14UiFixture.node("detail-comment-text").isEnabled)
   assertNotNull(D14UiFixture.node("detail-comments-section"))
   repo.state.value=repo.state.value.copy(entry=JSONObject(entry.toString()).put("owner_role","ping"))
   D14UiFixture.waitUntil("a partner diary hides edit, but keeps favorite and more"){
    !visible("detail-edit")&&visible("detail-favorite")&&visible("detail-actions")
   }
   D14UiFixture.screenshot("1047-detail-partner")
   D14UiFixture.click("detail-actions")
   D14UiFixture.waitUntil("partner can still open the existing action menu"){visible("entry-history")&&visible("entry-refresh")}
   assertFalse(visible("entry-edit"))
   assertFalse(visible("entry-delete"))
  }
 }

 private fun visible(tag:String):Boolean {
  val ui=D14UiFixture.instrumentation.uiAutomation
  ui.clearCache()
  fun walk(node:AccessibilityNodeInfo):Boolean =
   (node.isVisibleToUser&&node.viewIdResourceName?.substringAfterLast('/')==tag)||
    (0 until node.childCount).any{node.getChild(it)?.let(::walk)==true}
  return ui.rootInActiveWindow?.let(::walk)==true
 }
}
