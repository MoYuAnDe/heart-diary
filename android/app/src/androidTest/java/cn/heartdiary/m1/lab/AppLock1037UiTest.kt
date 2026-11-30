package cn.heartdiary.m1.lab

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.InputDevice
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.auth.*
import cn.heartdiary.m1.lab.ui.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** Real motion used both against the isolated lock host and the bound app's lock. */
internal fun drawNativeAppLockPattern(vararg path:Int,cancel:Boolean=false,beforeRelease:()->Unit={}){
 Home1037Ui.reveal("app-lock-pattern")
 val centers=path.map{node->Rect().also{Home1037Ui.reveal("app-lock-pattern-node-$node").getBoundsInScreen(it)}}
 val instrumentation=D14UiFixture.instrumentation;val started=SystemClock.uptimeMillis()
 fun send(action:Int,x:Float,y:Float){val event=MotionEvent.obtain(started,SystemClock.uptimeMillis(),action,x,y,0).apply{source=InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue("native pattern touch event accepted",instrumentation.uiAutomation.injectInputEvent(event,true))}finally{event.recycle()}}
 send(MotionEvent.ACTION_DOWN,centers.first().exactCenterX(),centers.first().exactCenterY())
 var previous=centers.first()
 for(next in centers.drop(1)){
  for(step in 1..12){val progress=step/12f;send(MotionEvent.ACTION_MOVE,previous.exactCenterX()+(next.exactCenterX()-previous.exactCenterX())*progress,previous.exactCenterY()+(next.exactCenterY()-previous.exactCenterY())*progress);SystemClock.sleep(16)}
  previous=next
 }
 try{beforeRelease()}catch(e:Throwable){send(MotionEvent.ACTION_CANCEL,previous.exactCenterX(),previous.exactCenterY());throw e}
 send(if(cancel)MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,previous.exactCenterX(),previous.exactCenterY());instrumentation.waitForIdleSync()
}

/**
 * Native production lock components in an explicitly labelled isolated host.
 * This is component evidence, not a device binding/admin authorization integration test.
 * Only a new uniquely scoped policy is created; the installation's real lock/account data is untouched.
 */
class AppLock1037UiTest {
 private class Fixture {
  private val base=C01Fixture.context
  private val directory=File(base.cacheDir,"app-lock-ui-1037-${UUID.randomUUID()}").apply{check(mkdirs())}
  val context=object:ContextWrapper(base){override fun getApplicationContext():Context=this;override fun getNoBackupFilesDir():File=directory}
  val store=AppLockStore(context)
 }
 private fun render(s:ActivityScenario<MainActivity>,fixture:Fixture,withGrace:Boolean=false){
  s.onActivity{activity->activity.setContent{
   val lock by fixture.store.state.collectAsState();var settings by remember{mutableStateOf(false)}
   DisposableEffect(activity,fixture.store){
    val observer=LifecycleEventObserver{_,event->
     if(event==Lifecycle.Event.ON_STOP){
      if(withGrace)fixture.store.leaveForeground() else fixture.store.lock()
     }else if(withGrace&&event==Lifecycle.Event.ON_START)fixture.store.enterForeground()
    }
    activity.lifecycle.addObserver(observer);onDispose{activity.lifecycle.removeObserver(observer)}
   }
   DiaryTheme{Dialog(onDismissRequest={},properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=false,dismissOnClickOutside=false)){
   Surface(Modifier.fillMaxSize(),color=DiaryCanvas){Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().semantics{testTagsAsResourceId=true}.testTag("app-lock-component-dialog")){
    Text("应用锁组件隔离演示 · 未验证设备绑定",modifier=Modifier.fillMaxWidth().padding(12.dp).testTag("app-lock-component-label"),style=MaterialTheme.typography.labelMedium,color=DiarySecondary)
    Box(Modifier.weight(1f).fillMaxWidth()){
     when{
      settings->AppLockSettings(fixture.store,onDone={settings=false})
      !lock.allowsContent->AppLockGate(fixture.store,onAdminRecovery={false},onUnlocked={})
      else->Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
       Text("组件已解锁（此处不含私人日记）",modifier=Modifier.testTag("app-lock-component-open"),style=MaterialTheme.typography.titleLarge)
       Button(onClick={settings=true},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("app-lock-component-settings")){Text("设置应用锁")}
      }
     }
    }
   }}}}
  }}
  D14UiFixture.waitUntil("1037 isolated lock host clearly labelled",30){Home1037Ui.fresh("app-lock-component-label")!=null&&Home1037Ui.fresh("app-lock-settings")!=null}
 }
 private fun phase(f:Fixture,expected:AppLockPhase){D14UiFixture.waitUntil("1037 actual isolated lock phase $expected",45){f.store.state.value.phase==expected&&!f.store.state.value.working}}
 private fun background(s:ActivityScenario<MainActivity>,f:Fixture){
  Home1037Ui.hideIme(s);s.moveToState(Lifecycle.State.CREATED)
  assertEquals("real host ON_STOP locks the isolated policy",AppLockPhase.LOCKED,f.store.state.value.phase)
  s.moveToState(Lifecycle.State.RESUMED)
  D14UiFixture.waitUntil("1037 opaque lock component after actual stop/resume",30){Home1037Ui.fresh("app-lock-gate")!=null}
  assertNull("the host's unlocked placeholder is removed",Home1037Ui.fresh("app-lock-component-open"))
 }
 private fun report(name:String,details:JSONObject){
  C01Fixture.safe("1037-component-lock-$name.json",details.put("componentOnly",true).put("deviceBindingIntegrationVerified",false).put("adminResetIntegrationVerified",false).put("existingPolicyChanged",false).put("actualNativeComponents",true).put("fontScale",C01Fixture.context.resources.configuration.fontScale))
 }

 @Test fun autoLockDelayCanBeSelectedAndSurvivesAWarmReturn():Unit=runBlocking {
  val fixture=Fixture()
  D14UiFixture.launch().use{s->
   render(s,fixture,withGrace=true);phase(fixture,AppLockPhase.FIRST_SETUP)
   assertEquals("立即",D14UiFixture.visibleText("app-lock-delay-immediate").trim())
   assertEquals("1 分钟",D14UiFixture.visibleText("app-lock-delay-one_minute").trim())
   assertEquals("5 分钟",D14UiFixture.visibleText("app-lock-delay-five_minutes").trim())
   assertEquals("15 分钟",D14UiFixture.visibleText("app-lock-delay-fifteen_minutes").trim())
   assertEquals(AppLockDelay.FIVE_MINUTES,fixture.store.state.value.autoLockDelay)
   Home1037Ui.shot("component-lock-auto-lock-default","app-lock-settings")
   Home1037Ui.tap("app-lock-delay-one_minute")
   Home1037Ui.shot("component-lock-auto-lock-one-minute","app-lock-delay-one_minute")
   D14UiFixture.text("app-lock-setup-pin","581946");D14UiFixture.text("app-lock-confirm-pin","581946")
   Home1037Ui.hideIme(s);Home1037Ui.tap("app-lock-enable");phase(fixture,AppLockPhase.UNLOCKED)
   s.moveToState(Lifecycle.State.CREATED);s.moveToState(Lifecycle.State.RESUMED)
   phase(fixture,AppLockPhase.UNLOCKED)
   assertEquals(AppLockDelay.ONE_MINUTE,fixture.store.state.value.autoLockDelay)
   Home1037Ui.shot("component-lock-auto-lock-warm-return","app-lock-component-open")
   val cold=AppLockStore(fixture.context)
   cold.refresh()
   assertEquals(AppLockPhase.LOCKED,cold.state.value.phase)
   assertEquals(AppLockDelay.ONE_MINUTE,cold.state.value.autoLockDelay)
  }
 }

 @Test fun optionalSkipLaterPinSetupAndActualBackgroundGate():Unit=runBlocking {
  Home1037Ui.prepare();val fixture=Fixture()
  D14UiFixture.launch().use{s->
   render(s,fixture);phase(fixture,AppLockPhase.FIRST_SETUP)
   Home1037Ui.shot("component-lock-optional-setup","app-lock-settings")
   Home1037Ui.tap("app-lock-skip");phase(fixture,AppLockPhase.SKIPPED)
   D14UiFixture.waitUntil("isolated skipped lock exposes only empty host",30){Home1037Ui.fresh("app-lock-component-open")!=null}
   Home1037Ui.tap("app-lock-component-settings")
   D14UiFixture.waitUntil("later native lock settings",30){Home1037Ui.fresh("app-lock-setup-pin")!=null}
   assertNull("skip is offered only during initial setup",Home1037Ui.fresh("app-lock-skip"))
   D14UiFixture.text("app-lock-setup-pin","581946");D14UiFixture.text("app-lock-confirm-pin","581946");Home1037Ui.hideIme(s)
   assertTrue("native setup input stays masked",Home1037Ui.reveal("app-lock-setup-pin").isPassword)
   Home1037Ui.shot("component-lock-pin-confirmation","app-lock-setup-pin")
   Home1037Ui.tap("app-lock-enable");phase(fixture,AppLockPhase.UNLOCKED)
   D14UiFixture.waitUntil("enabled lock returns to empty isolated host",30){Home1037Ui.fresh("app-lock-component-open")!=null}
   background(s,fixture)
   Home1037Ui.shot("component-lock-pin-background","app-lock-gate")
   assertNull(Home1037Ui.fresh("role-peng"));assertNull(Home1037Ui.fresh("password"))
   assertNull("PIN has no extra unlock button",Home1037Ui.fresh("app-lock-unlock"))
   D14UiFixture.text("app-lock-pin","00000");D14UiFixture.instrumentation.waitForIdleSync();SystemClock.sleep(300)
   assertEquals("the first five digits do not attempt verification",0,fixture.store.state.value.failures)
   assertFalse(fixture.store.state.value.working)
   D14UiFixture.text("app-lock-pin","000000")
   D14UiFixture.waitUntil("the sixth digit automatically verifies the incorrect PIN once",45){fixture.store.state.value.failures==1&&!fixture.store.state.value.working}
   D14UiFixture.waitUntil("wrong PIN is cleared and the field can be edited again",15){
    val input=Home1037Ui.fresh("app-lock-pin");input?.isEnabled==true&&input.text?.toString().let{it.isNullOrEmpty()||it=="六位数字密码"}
   }
   assertFalse(fixture.store.state.value.allowsContent)
   Home1037Ui.shot("component-lock-pin-error","app-lock-gate")
   assertEquals("recomposition does not resubmit the completed PIN",1,fixture.store.state.value.failures)
   D14UiFixture.text("app-lock-pin","581946");phase(fixture,AppLockPhase.UNLOCKED)
   assertEquals(0,fixture.store.state.value.failures)
   report("pin",JSONObject().put("optionalSkip",true).put("enabledLater",true).put("repeatedConfirmation",true).put("actualStopResume",true).put("noAttemptWithFiveDigits",true).put("sixthDigitAutomaticallyVerified",true).put("wrongPinClearedAndRejectedOnce",true).put("correctPinAccepted",true).put("accountPasswordUsed",false))
  }
 }

 @Test fun nativeThreeByThreeDragRequiresRepeatedPatternAndLocksOnBackground():Unit=runBlocking {
  Home1037Ui.prepare();val fixture=Fixture()
  D14UiFixture.launch().use{s->
   render(s,fixture);phase(fixture,AppLockPhase.FIRST_SETUP)
   Home1037Ui.tap("app-lock-method-pattern")
   D14UiFixture.waitUntil("native touch pattern pad",30){Home1037Ui.fresh("app-lock-pattern")!=null}
   drawNativeAppLockPattern(0,2,5)
   D14UiFixture.waitUntil("drag crossing point one supplies four canonical nodes",15){Home1037Ui.fresh("app-lock-enable")?.isEnabled==true}
   Home1037Ui.shot("component-lock-pattern-first-drag","app-lock-pattern")
   Home1037Ui.tap("app-lock-enable")
   D14UiFixture.waitUntil("pattern requires independent confirmation",15){D14UiFixture.visibleText("app-lock-pattern-step").contains("再次")}
   drawNativeAppLockPattern(0,2,4);Home1037Ui.tap("app-lock-enable")
   assertEquals("mismatch never enables a lock",AppLockPhase.FIRST_SETUP,fixture.store.state.value.phase)
   D14UiFixture.waitUntil("native confirmation mismatch shown",15){Home1037Ui.fresh("app-lock-setup-error")!=null}
   Home1037Ui.shot("component-lock-pattern-confirmation-error","app-lock-pattern-step")
   drawNativeAppLockPattern(0,2,5);Home1037Ui.tap("app-lock-enable");phase(fixture,AppLockPhase.UNLOCKED)
   D14UiFixture.waitUntil("pattern setup returns to empty host",30){Home1037Ui.fresh("app-lock-component-open")!=null}
   background(s,fixture);Home1037Ui.shot("component-lock-pattern-background","app-lock-gate")
   assertNull("pattern has no extra unlock button",Home1037Ui.fresh("app-lock-unlock"))
   drawNativeAppLockPattern(0,2,5,cancel=true)
   SystemClock.sleep(350)
   assertEquals("cancelled correct trace does not verify",0,fixture.store.state.value.failures)
   assertFalse(fixture.store.state.value.allowsContent)
   drawNativeAppLockPattern(0,2,4,beforeRelease={
    SystemClock.sleep(350)
    assertEquals("reaching four nodes before release does not verify",0,fixture.store.state.value.failures)
    assertFalse(fixture.store.state.value.working)
   })
   D14UiFixture.waitUntil("wrong native drag rejected once immediately after release",45){fixture.store.state.value.failures==1&&!fixture.store.state.value.working}
   D14UiFixture.waitUntil("wrong native drag clears the visible path",15){(0..8).all{Home1037Ui.fresh("app-lock-pattern-node-$it")?.isSelected==false}}
   assertFalse(fixture.store.state.value.allowsContent)
   Home1037Ui.shot("component-lock-pattern-error","app-lock-pattern")
   assertEquals("recomposition does not resubmit the released trace",1,fixture.store.state.value.failures)
   drawNativeAppLockPattern(0,2,5);phase(fixture,AppLockPhase.UNLOCKED)
   report("pattern",JSONObject().put("realTouchDrag",true).put("androidMidpointIncluded",true).put("confirmationMismatchRejected",true).put("actualStopResume",true).put("cancelledDragNeverVerified",true).put("onlyVerifiedAfterRelease",true).put("wrongPatternClearedAndRejectedOnce",true).put("correctPatternAccepted",true).put("accountSelectionUsed",false))
  }
 }
}
