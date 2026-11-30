package cn.heartdiary.m1.lab

import android.graphics.Rect
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.ui.AppNavigator
import cn.heartdiary.m1.lab.ui.DiaryTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

/** Runs on the isolated AVD with a synthetic account. */
class Navigation1049UiTest {
 @Test fun compactTabsKeepLabelsForAccessibilityAndSwitchDestinations()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context,false)
  if(engine.state.value.accountKey==null) {
   val id=InstallationIdentity(C01Fixture.context).installationId
   val session=JSONObject().put("role","peng").put("state","bound").put("installationId",id)
    .put("bindingGeneration",1).put("deviceId","tabs1049").put("sessionId","tabs-session")
    .put("datasetEpoch","tabs-epoch").put("authGeneration","tabs-auth").put("sessionGeneration",1)
    .put("token","c".repeat(64))
   assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(),id,session))
  }
  val current=AtomicReference<DiaryScreenModel?>()
  D14UiFixture.launch().use { scene ->
   scene.onActivity { a -> a.setContent { DiaryTheme { Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
    AppNavigator(engine,{current.set(it)})
   } } } }
   D14UiFixture.waitUntil("app navigation is mounted"){current.get()?.state?.value?.let{it.stamp!=null&&it.phase!="LOADING"}==true}
   val navigator=checkNotNull(current.get())
   navigator.state.value.let{if(it.screen!=Screen.HOME)navigator.go(checkNotNull(it.stamp),Screen.HOME,push=false)}
   D14UiFixture.waitUntil("actual home tab is visible and selected"){D14UiFixture.find("nav-home")?.isSelected==true}
   val tabs=listOf(Triple("nav-home","首页",Screen.HOME),Triple("nav-stories","故事",Screen.STORIES),Triple("nav-ours","我们的",Screen.OURS))
   val density=C01Fixture.context.resources.displayMetrics.density
   for ((id,label,target) in tabs) {
    val node=D14UiFixture.node(id)
    val bounds=Rect().also(node::getBoundsInScreen)
    assertEquals("accessible tab name: $node",label,node.contentDescription?.toString())
    assertNull("icon tab has no visible text",node.text)
    assertTrue("tab keeps a 48dp target",bounds.height()>=48*density-1)
    assertTrue("icon-only tab closes the old label gap",bounds.height()<=64*density+1)
    if(!node.isSelected){assertTrue("an unselected tab is actionable",node.isClickable);D14UiFixture.click(id)}
    D14UiFixture.waitUntil("$label is current and selected"){
     current.get()?.state?.value?.screen==target&&D14UiFixture.find(id)?.isSelected==true
    }
   }
   D14UiFixture.click("nav-home")
   D14UiFixture.waitUntil("home selected again"){D14UiFixture.find("nav-home")?.isSelected==true}
  }
 }
}
