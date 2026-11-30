package cn.heartdiary.m1.lab

import androidx.lifecycle.Lifecycle
import cn.heartdiary.m1.lab.auth.AppLockMethod
import cn.heartdiary.m1.lab.auth.AppLockStore
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real controls and HTTPS-equivalent auth routes on a dedicated synthetic backend. */
class DeviceFlow1039UiTest {
 private fun click(tag:String){if(tag in setOf("logout","ours-app-lock"))Home1037Ui.tap(tag) else D14UiFixture.click(tag)}
 private fun exists(tag:String)=D14UiFixture.find(tag)!=null
 private fun waitFor(tag:String)=D14UiFixture.node(tag)
 private fun frame(name:String)=D14UiFixture.screenshot("1039-$name")
 private fun frame1040(name:String)=D14UiFixture.screenshot("1040-$name")
 private fun ready(tag:String){
  D14UiFixture.waitUntil("enabled control $tag",40){
   D14UiFixture.instrumentation.uiAutomation.clearCache()
   D14UiFixture.find(tag)?.isEnabled==true
  }
 }
 @Test fun ordinaryDeviceIsBoundByAdminThenUnlocks()=runBlocking {
  assertFalse(BuildConfig.LEGACY_FIXTURE_LOGIN)
  val ctx=C01Fixture.context
  D14UiFixture.launch().use { scene ->
   val e=LabEngine.get(ctx,false)
   if(e.state.value.accountKey=="admin"){
    val page=D14UiFixture.navigator(scene)
    D14UiFixture.waitUntil("restored administrator page ready",30){
     page.state.value.phase=="READY"&&!page.state.value.busy&&page.state.value.stamp!=null
    }
    Home1037Ui.returnToTabs(page)
    if(page.state.value.screen!=Screen.OURS)Home1037Ui.nav(page,"nav-ours",Screen.OURS)
    click("logout")
   }
   waitFor("device-registration-number")
   val i=InstallationIdentity(ctx)
   val code=D14UiFixture.visibleText("device-registration-number")
   assertTrue(code.matches(Regex("HD-[A-F0-9]{6}-[A-F0-9]{6}")))
   assertEquals("等待管理员绑定",D14UiFixture.visibleText("device-access-title"))
   assertEquals("请让管理员核对设备编号并绑定身份。",D14UiFixture.visibleText("device-access-status"))
   assertNull(e.state.value.accountKey)
   assertFalse(exists("role-peng"));assertFalse(exists("password"));assertFalse(exists("nav-home"))
   frame("device-waiting")
   ready("device-access-admin");click("device-access-admin")
   assertEquals("管理员登录",D14UiFixture.visibleText("login-kind"))
   assertFalse(exists("role-peng"));assertFalse(exists("app-lock-pin"));frame("admin-login")
   D14UiFixture.text("password",C01Fixture.password("admin"));click("login")
   if(e.state.value.accountKey!="admin"){
    D14UiFixture.waitUntil("administrator confirmation or active admin",20){exists("device-confirm")||e.state.value.accountKey=="admin"}
    if(exists("device-confirm")){
     click("device-confirm")
     if(D14UiFixture.find("login")?.isEnabled!=true)D14UiFixture.text("password",C01Fixture.password("admin"))
     click("login")
    }
   }
   D14UiFixture.waitUntil("authenticated administrator",40){e.state.value.accountKey=="admin"}
   val admin=D14UiFixture.navigator(scene)
   if(admin.state.value.screen!=Screen.OURS)Home1037Ui.nav(admin,"nav-ours",Screen.OURS)
   Home1037Ui.nav(admin,"ours-account-admin",Screen.ACCOUNT_ADMIN)
   click("device-bindings-open")
   val bind="binding-${i.installationId}-peng"
   waitFor(bind);frame("admin-bind")
   click(bind)
   assertEquals("确认绑定",D14UiFixture.visibleText("binding-admin-submit").trim());frame("admin-bind-confirm")
   D14UiFixture.text("binding-admin-password",C01Fixture.password("admin"))
   click("binding-admin-submit")
   D14UiFixture.waitUntil("server confirmed bind",40){
    val n=D14UiFixture.find("binding-state-${i.installationId}")
    n?.text?.contains("成员一")==true
   }
   click("binding-admin-close")
   Home1037Ui.nav(admin,"page-back",Screen.OURS)
   click("logout")
   // The same installation automatically enters as the server-assigned member.
   D14UiFixture.waitUntil("ordinary device automatically entered",40){e.state.value.accountKey=="peng"}
   waitFor("app-lock-settings")
   assertFalse(exists("nav-home"));assertEquals("设置应用锁",D14UiFixture.visibleText("app-lock-settings-title"));frame("lock-setup")
   click("app-lock-skip");waitFor("nav-home")
   val first=e.state.value.stamp!!
   val member=D14UiFixture.navigator(scene)
   if(member.state.value.screen!=Screen.OURS)Home1037Ui.nav(member,"nav-ours",Screen.OURS)
   click("ours-app-lock")
   val pin="162738" // disposable emulator-only lock, never a user credential
   Home1037Ui.tap("app-lock-delay-immediate")
   D14UiFixture.text("app-lock-setup-pin",pin)
   D14UiFixture.text("app-lock-confirm-pin",pin);click("app-lock-enable")
   D14UiFixture.waitUntil("lock settings close",30){!exists("app-lock-settings")&&exists("nav-home")}
   click("ours-app-lock")
   waitFor("app-lock-pin")
   assertFalse(exists("app-lock-disable"));assertFalse(exists("nav-home"))
   assertEquals("验证当前应用锁",D14UiFixture.visibleText("app-lock-title"))
   assertEquals("输入第六位数字后会自动验证。",D14UiFixture.visibleText("app-lock-pin-instruction"));frame("lock-verify-current")
   assertFalse(exists("app-lock-unlock"));D14UiFixture.text("app-lock-pin",pin)
   waitFor("app-lock-disable");assertEquals("修改应用锁",D14UiFixture.visibleText("app-lock-settings-title"));click("app-lock-settings-back")
   scene.recreate()
   waitFor("app-lock-pin");assertFalse(exists("nav-home"));assertEquals("解锁心动日记",D14UiFixture.visibleText("app-lock-title"));frame("lock-return")
   assertFalse(exists("app-lock-unlock"));D14UiFixture.text("app-lock-pin",pin);waitFor("nav-home")
   assertEquals(i.installationId,InstallationIdentity(ctx).installationId)
   assertEquals("peng",e.state.value.accountKey)
   assertEquals(first.deviceId,e.state.value.stamp!!.deviceId)
   assertEquals(first.sessionGeneration,e.state.value.stamp!!.sessionGeneration)
   frame("device-auto-return")
  }
 }

 @Test fun timelineAndQuestionsOnBoundDevices()=runBlocking {
  val ctx=C01Fixture.context
  val fixture=org.json.JSONObject(java.io.File(ctx.filesDir,"timeline-1038-fixture.json").readText())
  D14UiFixture.launch().use{scene->
   val e=LabEngine.get(ctx,false)
   val pin="162738"
   waitFor("app-lock-pin")
   assertFalse(exists("nav-home"));assertFalse(exists("password"))
   assertFalse(exists("app-lock-unlock"));D14UiFixture.text("app-lock-pin",pin)
   waitFor("nav-home")
   assertEquals("peng",e.state.value.accountKey)
   val installation=InstallationIdentity(ctx).installationId
   var repo=D14UiFixture.navigator(scene)
   fun nav(tag:String,screen:Screen)=Home1037Ui.nav(repo,tag,screen)
   if(repo.state.value.screen!=Screen.STORIES)nav("nav-stories",Screen.STORIES)
   val day=fixture.getString("date")
   if(repo.state.value.reading.timelineDay!=day)click("story-today")
   repo.go(repo.state.value.stamp!!,Screen.STORIES,filter="old hidden query",scroll=500,
    reading=cn.heartdiary.m1.lab.data.StoryReading(favoritesOnly=true,unknownOnly=true,timelineDay=day),searchOpen=true)
   waitFor("story-notes-toggle")
   assertEquals(day,repo.state.value.reading.timelineDay);assertEquals("",repo.state.value.filter)
   assertFalse(exists("story-search"));assertFalse(exists("stories-filters"))
   assertFalse(exists("story-note-"+fixture.getString("secondNote")));frame("story-day")
   click("story-notes-toggle")
   val second="story-note-"+fixture.getString("secondNote")
   waitFor(second);frame("story-expanded")
   nav(second,Screen.NOTE_EDITOR);nav("page-back",Screen.STORIES)
   waitFor(second)
   assertEquals(day,repo.state.value.reading.timelineDay)
   click("story-prev-day");waitFor("story-today");click("story-today");waitFor("story-notes-toggle")
   nav("nav-ours",Screen.OURS);nav("ours-questions",Screen.QUESTIONS)
   assertEquals("双方待回答",D14UiFixture.visibleText("question-peer-locked"))
   val questionId=repo.questions.view.value.day!!.getString("id")
   frame("question-neither-answered")
   fun answer(text:String,expectLostResponse:Boolean=false){
    D14UiFixture.text("question-text",text);Home1037Ui.hideIme(scene);click("question-save")
    if(expectLostResponse){
     D14UiFixture.waitUntil("isolated HTTP failure retains original frozen answer",40){repo.questions.state.value.phase=="PENDING"&&repo.questions.state.value.frozen!=null}
     assertEquals(text,repo.questions.state.value.text)
     waitFor("question-status");assertFalse(exists("question-answer-0"));frame("question-save-pending")
     click("question-save")
    }
    D14UiFixture.waitUntil("server confirmed question answer",40){repo.questions.state.value.phase=="SAVED"&&repo.questions.view.value.phase=="READY"}
   }
   val pengAnswer="想一起散步，看看傍晚的云。"
   val healthyFixture=androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("healthyQuestionFixture")=="true"
   answer(pengAnswer,expectLostResponse=!healthyFixture)
   assertEquals("我已回答 · 等TA回答",D14UiFixture.visibleText("question-answer-status"))
   assertFalse(exists("question-status"));frame("question-waiting")
   click("question-edit-again");waitFor("question-text");assertFalse(exists("question-answer-0"))
   D14UiFixture.text("question-text","只用于验证取消的修改");Home1037Ui.hideIme(scene)
   click("question-edit-cancel")
   assertEquals(pengAnswer,D14UiFixture.visibleText("question-answer-0"))

   nav("page-back",Screen.OURS);click("logout")
   D14UiFixture.text("password",C01Fixture.password("admin"));click("login")
   D14UiFixture.waitUntil("explicit administrator signed in",40){e.state.value.accountKey=="admin"}
   repo=D14UiFixture.navigator(scene)
   if(repo.state.value.screen!=Screen.ACCOUNT_ADMIN){
    if(repo.state.value.screen!=Screen.OURS)nav("nav-ours",Screen.OURS)
    nav("ours-account-admin",Screen.ACCOUNT_ADMIN)
   }
   click("device-bindings-open")
   click("binding-${installation}-ping")
   D14UiFixture.text("binding-admin-password",C01Fixture.password("admin"));click("binding-admin-submit")
   D14UiFixture.waitUntil("server confirmed changed binding",40){D14UiFixture.find("binding-state-${installation}")?.text?.contains("成员二")==true}
   click("binding-admin-close");nav("page-back",Screen.OURS);click("logout")
   D14UiFixture.waitUntil("same installation now authorized as ping",40){e.state.value.accountKey=="ping"}
   repo=D14UiFixture.navigator(scene)
   if(repo.state.value.screen!=Screen.OURS)nav("nav-ours",Screen.OURS)
   nav("ours-questions",Screen.QUESTIONS)
   assertEquals(questionId,repo.questions.view.value.day!!.getString("id"))
   assertEquals("TA 已回答，回答后可查看",D14UiFixture.visibleText("question-peer-locked"))
   assertFalse(repo.questions.view.value.day!!.getJSONObject("answers").has("0"))
   assertFalse(exists("question-answer-0"));frame("question-peer-ready")
   answer("我们可以一起带上相机。")
   assertEquals(pengAnswer,D14UiFixture.visibleText("question-answer-0"))
   assertFalse(exists("question-status"));frame("question-both-answered")
  }
 }

 /** Run on the isolated AVD already bound by ordinaryDeviceIsBoundByAdminThenUnlocks. */
 @Test fun nativePhotoPickerCancelReturnsToSameLockedDiary()=runBlocking {
  val ctx=C01Fixture.context
  val pin="162738" // synthetic isolated fixture only
  val lock=AppLockStore(ctx)
  lock.refresh()
  if(lock.state.value.method==null)assertTrue(lock.configure(AppLockMethod.PIN,pin.toCharArray()))
  D14UiFixture.launch().use{scene->
   val engine=LabEngine.get(ctx,false)
   waitFor("app-lock-pin");D14UiFixture.text("app-lock-pin",pin);waitFor("nav-home")
   assertEquals("peng",engine.state.value.accountKey)
   val repo=D14UiFixture.navigator(scene)
   if(repo.state.value.screen!=Screen.HOME)Home1037Ui.nav(repo,"nav-home",Screen.HOME)
   Home1037Ui.nav(repo,"home-write",Screen.EDITOR)
   val draftId=repo.state.value.id!!;val originalStamp=engine.state.value.stamp!!
   val marker="1040 · 系统选图取消后保留的合成文字"
   D14UiFixture.text("editor-text",marker)
   D14UiFixture.waitUntil("isolated diary input is durable",40){!repo.state.value.formPending&&repo.state.value.editor?.fields?.optString("text")==marker}
   Home1037Ui.hideIme(scene)
   val stopped=java.util.concurrent.atomic.AtomicBoolean()
   val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP)stopped.set(true)}
   scene.onActivity{it.lifecycle.addObserver(observer)}
   Home1037Ui.tap("choose-image")
   val automation=D14UiFixture.instrumentation.uiAutomation
   D14UiFixture.waitUntil("actual Android DocumentsUI opened",25){automation.rootInActiveWindow?.packageName?.toString()?.endsWith(".documentsui")==true}
   android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input keyevent KEYCODE_BACK")).use{it.readBytes()}
   D14UiFixture.waitUntil("actual picker returns to the private gate or foreground editor",40){
    Home1037Ui.fresh("app-lock-pin")!=null||Home1037Ui.fresh("editor-text")?.isVisibleToUser==true
   }
   if(stopped.get()||Home1037Ui.fresh("app-lock-pin")!=null){
    waitFor("app-lock-pin");assertFalse(exists("editor-text"));frame1040("photo-picker-return-gated")
    D14UiFixture.text("app-lock-pin",pin)
   }
   waitFor("editor-text");scene.onActivity{it.lifecycle.removeObserver(observer)}
   val resumed=D14UiFixture.navigator(scene)
   try{
    D14UiFixture.waitUntil("same diary text and cleared selection are visible after unlock",45){
     val s=resumed.state.value;s.screen==Screen.EDITOR&&s.id==draftId&&s.editor?.let{!it.pendingSelection&&it.fields.optString("text")==marker}==true
    }
   }finally{
    val shown=resumed.state.value
    val actual=runCatching{engine.pendingPhotoSelection(checkNotNull(engine.state.value.stamp))}
    C01Fixture.safe("arch05-native-picker.json",JSONObject().put("hostStopped",stopped.get())
     .put("sameNavigator",resumed===repo).put("sameDraft",shown.id==draftId)
     .put("sameText",shown.editor?.fields?.optString("text")==marker)
     .put("pagePending",shown.editor?.pendingSelection).put("roomReadable",actual.isSuccess)
     .put("roomPending",actual.getOrNull()!=null))
   }
   assertEquals(originalStamp.accountKey,engine.state.value.accountKey)
   assertEquals(originalStamp.deviceId,engine.state.value.stamp!!.deviceId)
   assertFalse(exists("password"));assertTrue(D14UiFixture.visibleText("editor-text").contains(marker));frame1040("photo-picker-return-editor")
  }
 }

 /** Run last on a bound isolated AVD with the test PIN; changes only that AVD's lock policy. */
 @Test fun boundDeviceAutomaticallyUnlocksWithPinAndReleasedPattern()=runBlocking {
  val ctx=C01Fixture.context
  D14UiFixture.launch().use{scene->
   val engine=LabEngine.get(ctx,false);val pin="162738" // synthetic isolated fixture only
   waitFor("app-lock-pin");assertFalse(exists("app-lock-unlock"));assertFalse(exists("nav-home"));frame1040("native-pin-auto-gate")
   D14UiFixture.text("app-lock-pin",pin)
   val repo=D14UiFixture.navigator(scene)
   D14UiFixture.waitUntil("bound diary visible after sixth digit",30){!exists("app-lock-gate")}
   val stamp=engine.state.value.stamp!!;val identity=InstallationIdentity(ctx).installationId
   assertTrue(stamp.accountKey in listOf("peng","ping"));assertFalse(exists("password"));frame1040("native-pin-auto-entered")
   repeat(5){
    if(repo.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){
     val nonce=repo.state.value.stamp?.nonce;Home1037Ui.tap("page-back")
     D14UiFixture.waitUntil("returned toward main navigation",30){repo.state.value.stamp?.nonce!=nonce&&repo.state.value.phase=="READY"}
    }
   }
   if(repo.state.value.screen!=Screen.OURS)Home1037Ui.nav(repo,"nav-ours",Screen.OURS)
   click("ours-app-lock");waitFor("app-lock-pin");D14UiFixture.text("app-lock-pin",pin);waitFor("app-lock-disable")
   Home1037Ui.tap("app-lock-method-pattern");waitFor("app-lock-pattern")
   drawNativeAppLockPattern(0,2,5);Home1037Ui.tap("app-lock-enable")
   D14UiFixture.waitUntil("actual app requires a separate pattern confirmation",15){D14UiFixture.visibleText("app-lock-pattern-step").contains("再次")}
   drawNativeAppLockPattern(0,2,5);Home1037Ui.tap("app-lock-enable");waitFor("nav-home")
   scene.moveToState(Lifecycle.State.CREATED);scene.moveToState(Lifecycle.State.RESUMED)
   waitFor("app-lock-pattern");assertFalse(exists("app-lock-unlock"));assertFalse(exists("nav-home"));frame1040("native-pattern-auto-gate")
   drawNativeAppLockPattern(0,2,5,beforeRelease={assertFalse("private navigation is still hidden during the trace",exists("nav-home"))})
   waitFor("nav-home");assertFalse(exists("password"));assertEquals(stamp.accountKey,engine.state.value.accountKey)
   assertEquals(stamp.deviceId,engine.state.value.stamp!!.deviceId);assertEquals(identity,InstallationIdentity(ctx).installationId)
   frame1040("native-pattern-auto-entered")
  }
 }
}
