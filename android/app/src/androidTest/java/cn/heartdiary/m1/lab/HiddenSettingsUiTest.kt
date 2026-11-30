package cn.heartdiary.m1.lab

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.location.LocationSharingService
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.ui.DiaryTheme
import cn.heartdiary.m1.lab.ui.PageNavigation
import cn.heartdiary.m1.lab.ui.SitesProfilePage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Runs on an isolated emulator with a synthetic account. */
class HiddenSettingsUiTest {
 @Test fun oldAccountRoutesCannotOpenOrReturnFromTheStack()=runBlocking {
  val context=C01Fixture.context
  val engine=LabEngine.get(context,false)
  val id=InstallationIdentity(context).installationId
  val session=JSONObject().put("role","peng").put("state","bound").put("installationId",id)
   .put("bindingGeneration",1).put("deviceId","settings-${UUID.randomUUID()}").put("sessionId","settings-session")
   .put("datasetEpoch","settings-epoch").put("authGeneration","settings-auth").put("sessionGeneration",1)
   .put("token","c".repeat(64))
  assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(),id,session))
  val retired=listOf(Screen.ACCOUNT_SECURITY,Screen.PASSWORD_CHANGE,Screen.ACCOUNT_DEVICES)
  fun target(screen:Screen)=JSONObject().put("screen",screen.name)
  for(screen in retired){
   val scope=checkNotNull(engine.state.value.stamp)
   val saved=target(screen).put("stack",JSONArray((listOf(Screen.OURS)+retired).map(::target)))
   assertTrue(engine.writePageCache(scope,"ui-nav|${scope.datasetEpoch}|${scope.deviceId}",saved.toString()))
   val page=MutableStateFlow(DiaryPage())
   val nav=PageNavigation(engine,page,flush={},beforeSwitch={},enter={})
   try{
    nav.start(scope)
    assertEquals(Screen.HOME,page.value.screen)
    val home=checkNotNull(page.value.stamp)
    val error=runCatching{nav.go(home,screen)}.exceptionOrNull()
    assertTrue(error is IllegalStateException)
    assertEquals("WEB_ADMIN_REQUIRED",error?.message)
    nav.back(home)
    assertEquals(Screen.OURS,page.value.screen)
   }finally{nav.close()}
  }
 }

 @Test fun appSettingsKeepsMessageAndLockSettingsWithoutDuplicateLocationEntry():Unit=runBlocking {
  val engine=LabEngine.get(C01Fixture.context,false)
  val repo=DiaryScreenModel(engine)
  val stamp=PageStamp(RequestStamp("peng","settings-test",1,"settings-scope","settings-epoch"))
  val couple=JSONObject().put("profiles",JSONArray())
  val messagesOpened=AtomicBoolean(false)
  try{
   D14UiFixture.launch().use{scene->
    scene.onActivity{activity->activity.setContent{DiaryTheme{
     Surface(Modifier.fillMaxSize().safeDrawingPadding().semantics{testTagsAsResourceId=true}){
      SitesProfilePage(repo,stamp,DiaryPage(stamp=stamp,screen=Screen.PROFILE,panel=couple),act={},onLogout={},
       onAppLockSettings={},onMessagePermission={messagesOpened.set(true)})
     }
    }}}
    D14UiFixture.click("profile-app-settings")
    assertNull(D14UiFixture.find("ours-location"))
    D14UiFixture.click("ours-system-messages")
    D14UiFixture.waitUntil("Message notification settings opens"){messagesOpened.get()}
    D14UiFixture.click("profile-app-settings")
    D14UiFixture.node("ours-app-lock")
    assertNull(D14UiFixture.find("ours-account-security"))
   }
  }finally{repo.close()}
 }

 @Test fun locationServiceIsRegisteredButDisabled(){
  val context=C01Fixture.context
  val pm=context.packageManager
  assertNull(pm.resolveService(Intent(context,LocationSharingService::class.java),0))
  val service=pm.getServiceInfo(ComponentName(context,LocationSharingService::class.java),PackageManager.MATCH_DISABLED_COMPONENTS)
  assertFalse(service.enabled)
  assertFalse(service.exported)
  val permissions=pm.getPackageInfo(context.packageName,PackageManager.GET_PERMISSIONS)
   .requestedPermissions.orEmpty().toSet()
  assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in permissions)
  assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in permissions)
  assertTrue(Manifest.permission.FOREGROUND_SERVICE_LOCATION in permissions)
  assertFalse(Manifest.permission.ACCESS_BACKGROUND_LOCATION in permissions)
 }
}
