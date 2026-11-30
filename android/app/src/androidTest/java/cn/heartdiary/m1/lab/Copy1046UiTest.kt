package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.openNotification
import android.graphics.Rect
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

/** Run only on the disposable Android 15 AVD, with the network disconnected. */
class Copy1046UiTest {
 private val context get()=C01Fixture.context
 private val draftText="1046 合成升级草稿"
 private val id="1046-synthetic-${UUID.randomUUID()}"
 private fun installedVersion()=context.packageManager.getPackageInfo(context.packageName,0).longVersionCode

 private suspend fun engine():LabEngine {
  val e=LabEngine.get(context,false)
  if(e.state.value.accountKey==null){
   val installation=InstallationIdentity(context).installationId
   val body=JSONObject().put("role","peng").put("state","bound").put("installationId",installation)
    .put("bindingGeneration",1).put("deviceId","device1046").put("sessionId","session1046")
    .put("datasetEpoch","epoch1046").put("authGeneration","auth1046").put("sessionGeneration",1)
    .put("token","a".repeat(64))
   assertTrue(e.acceptDeviceSession(e.captureDeviceAuthNonce(),installation,body))
  }
  assertEquals("device1046",e.state.value.stamp?.deviceId)
  return e
 }

 @Test fun seedUpgradeDraftOn1045()=runBlocking {
  assertEquals(1045L,installedVersion())
  val e=engine();val draft=e.createDraft(draftText);val row=checkNotNull(e.db.drafts().get("peng",draft))
  C01Fixture.safe("1046-upgrade-draft.json",JSONObject().put("id",draft).put("revision",row.localRevision)
   .put("installation",InstallationIdentity(context).installationId))
 }

 @Test fun keepsDraftAndInstallationAfterUpgrade()=runBlocking {
  assertEquals(1046L,installedVersion())
  val before=JSONObject(C01Fixture.file("1046-upgrade-draft.json").readText())
  val e=LabEngine.get(context,false)
  assertEquals("device1046",e.state.value.stamp?.deviceId)
  assertEquals(before.getString("installation"),InstallationIdentity(context).installationId)
  val draft=e.loadDraft(before.getString("id"))
  assertEquals(draftText,draft.text)
  assertEquals(before.getLong("revision"),draft.localRevision)
 }

 @Test fun detailFavoriteStaysInHeaderAndOfflineRetryKeepsTheOriginalRequest()=runBlocking {
  val e=engine();val ref=AtomicReference<DiaryScreenModel?>()
  D14UiFixture.launch().use { scene ->
   scene.onActivity { a -> a.setContent { DiaryTheme { Surface(Modifier.fillMaxSize().safeDrawingPadding()) { AppNavigator(e,{ref.set(it)}) } } } }
   D14UiFixture.waitUntil("synthetic navigator started"){ref.get()?.state?.value?.let{it.stamp!=null&&it.phase!="LOADING"}==true}
   val r=checkNotNull(ref.get())
   r.go(checkNotNull(r.state.value.stamp),Screen.DETAIL,id)
   val p=checkNotNull(r.state.value.stamp)
   val entry=JSONObject().put("id",id).put("owner_role","peng").put("apiVersion",2)
    .put("text","合成日记，检验标题栏收藏。").put("date","2026-11-10").put("revision",1)
    .put("orderRevision",1).put("favorite",false).put("photos",JSONArray())
   r.state.value=r.state.value.copy(screen=Screen.DETAIL,id=id,phase="READY",entry=entry,notice="")
   D14UiFixture.instrumentation.waitForIdleSync()
   D14UiFixture.screenshot("1046-detail-before-check")
   D14UiFixture.node("detail-body")
   fun bounds(tag:String)=Rect().also{D14UiFixture.node(tag).getBoundsInScreen(it)}
   val star=bounds("detail-favorite");val back=bounds("page-back")
   assertEquals("favorite button belongs in the header, even before scrolling",back.centerY(),star.centerY())
   assertTrue("favorite button belongs to the right of the header",star.centerX()>context.resources.displayMetrics.widthPixels/2&&star.left>back.right)
   fun state()=D14UiFixture.find("detail-favorite")?.stateDescription?.toString()
   D14UiFixture.waitUntil("empty star announces unselected"){state()=="未收藏"}
   assertNull("the star has no visible text label",D14UiFixture.node("detail-favorite").text)
   D14UiFixture.screenshot("1046-favorite-outline")
   r.state.value=r.state.value.copy(entry=JSONObject(entry.toString()).put("favorite",true))
   D14UiFixture.waitUntil("filled star announces selected"){state()=="已收藏"}
   D14UiFixture.screenshot("1046-favorite-filled")
   D14UiFixture.click("detail-favorite")
   D14UiFixture.waitUntil("failed delivery is offered as retry, not success"){state()=="暂时无法确认操作结果"}
   assertNull("no favorite confirmation dialog",D14UiFixture.find("change-confirm"))
   val original=r.pendingChanges(p).single()
   assertFalse(JSONObject(original.envelope).getJSONObject("payload").getBoolean("favorite"))
   assertTrue("failed response keeps last known star state",r.state.value.entry!!.getBoolean("favorite"))
   D14UiFixture.click("detail-favorite")
   D14UiFixture.waitUntil("retry finished"){!r.state.value.busy&&state()=="暂时无法确认操作结果"}
   assertEquals(original.envelope,r.pendingChanges(p).single().envelope)
   assertTrue(r.state.value.entry!!.getBoolean("favorite"))
  }
 }

 @Test fun retiredMonthlyRouteAndNotificationStillExplainTheirState()=runBlocking {
  val e=engine();val ref=AtomicReference<DiaryScreenModel?>()
  D14UiFixture.launch().use { scene ->
   scene.onActivity { a -> a.setContent { DiaryTheme { Surface(Modifier.fillMaxSize().safeDrawingPadding()) { AppNavigator(e,{ref.set(it)}) } } } }
   D14UiFixture.waitUntil("synthetic navigator started"){ref.get()?.state?.value?.let{it.stamp!=null&&it.phase!="LOADING"}==true}
   val r=checkNotNull(ref.get())
   r.go(checkNotNull(r.state.value.stamp),Screen.MONTHLY_EDITOR,"2026-10")
   D14UiFixture.waitUntil("retired route shows the replacement page"){D14UiFixture.find("monthly-editor")==null&&r.state.value.notice=="月度回忆已移除"}
   fun visible(text:String):Boolean {
    fun contains(n:AccessibilityNodeInfo):Boolean {
     if(n.isVisibleToUser&&n.text?.toString()?.contains(text)==true)return true
     return (0 until n.childCount).any{i->n.getChild(i)?.let(::contains)==true}
    }
    val automation=D14UiFixture.instrumentation.uiAutomation
    automation.clearCache()
    return automation.rootInActiveWindow?.let(::contains)==true
   }
   D14UiFixture.screenshot("1046-monthly-retired")
   D14UiFixture.waitUntil("visible retired route has a return path"){
    visible("历史资料仍保留。")&&visible("前往我们的")&&D14UiFixture.find("page-back")?.isVisibleToUser==true
   }
   val p=checkNotNull(r.state.value.stamp)
   val notification=JSONObject().put("id","1046-retired-monthly-notification").put("entityType","monthly_memory")
   r.openNotification(p,notification)
   D14UiFixture.waitUntil("retired notification opens an explanation"){
    r.notifications.removedMonthly.value&&visible("原有资料仍保留")
   }
   D14UiFixture.screenshot("1046-monthly-notification")
   assertEquals(p,r.state.value.stamp)
   assertFalse(notification.has("readAt"))
  }
 }
}
