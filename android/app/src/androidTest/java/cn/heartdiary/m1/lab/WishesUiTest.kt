package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import org.json.JSONObject
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage

/** Real rendered controls; repository access only observes state. */
class WishesUiTest {
 private var observed:DiaryScreenModel?=null
 private fun login(s:androidx.test.core.app.ActivityScenario<MainActivity>,e:LabEngine,role:String="peng"){
  settleWishKeyboard()
  FunctionalUi.login(s,e,role)
 }
 private fun ready(r:DiaryScreenModel,s:Screen){observed=r;try{D14UiFixture.waitUntil("wishes page $s"){r.state.value.screen==s&&r.state.value.phase=="READY"}}catch(t:Throwable){C01Fixture.safe("wishes-ready-failure.json",JSONObject().put("expected",s.name).put("screen",r.state.value.screen.name).put("phase",r.state.value.phase).put("notice",r.state.value.notice).put("feedback",D14UiFixture.find("page-feedback")?.text?.toString()));D14UiFixture.screenshot("wishes-ready-failure");throw t}}
 private fun settleWishKeyboard(){
  var quiet=0
  D14UiFixture.waitUntil("wish keyboard actually hidden and settled"){
   D14UiFixture.find("hide-keyboard")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   var visible=false
   D14UiFixture.instrumentation.runOnMainSync {
    val a=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
    if(a!=null){a.currentFocus?.clearFocus();a.window.insetsController?.hide(WindowInsets.Type.ime());visible=a.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true}
   }
   D14UiFixture.instrumentation.waitForIdleSync()
   val imeWindow=D14UiFixture.instrumentation.uiAutomation.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD}
   quiet=if(!visible&&!imeWindow)quiet+1 else 0;quiet>=3
  }
 }
 private fun safeBounds():Rect {var safe=Rect();D14UiFixture.instrumentation.runOnMainSync {
  val a=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
  if(a!=null){val b=a.windowManager.currentWindowMetrics.bounds;val i=a.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime());safe=Rect(b.left+i.left,b.top+i.top,b.right-i.right,b.bottom-i.bottom)}
 };if(observed?.state?.value?.screen==Screen.OURS){val bar=Rect();D14UiFixture.find("nav-stories")?.getBoundsInScreen(bar);if(!bar.isEmpty&&bar.top>safe.top)safe.bottom=minOf(safe.bottom,bar.top)};return safe}
 private fun click(id:String){
  if(!id.startsWith("wish-")&&id!="ours-wishes"){settleWishKeyboard();D14UiFixture.click(id);return}
  if(id.startsWith("wish-draft-")&&D14UiFixture.find(id)==null)click("wish-drafts-summary")
  var bounds=Rect();var viewport=Rect();var attempts=0;var lastBounds=Rect();var stable=0
  try {
   if(id=="wish-save")D14UiFixture.waitUntil("visible wish fields durable before save"){observed?.wishes?.state?.value?.pending==false}
   settleWishKeyboard()
   // The chooser owns a separate scrollable modal; editor/list anchors are absent
   // there. Reveal its offscreen row through the existing accessibility scroller
   // before requiring stable physical bounds for the real touch below.
   if(id.startsWith("wish-entry-")){
    fun scrollChooser(n:AccessibilityNodeInfo?):Boolean{if(n==null)return false;if(n.isScrollable&&n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))return true;for(i in 0 until n.childCount)if(scrollChooser(n.getChild(i)))return true;return false}
    D14UiFixture.waitUntil("scroll legal diary chooser forward to $id",seconds=90){val row=D14UiFixture.find(id);if(row!=null){row.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);true}else{scrollChooser(D14UiFixture.find("review-dialog"));false}}
   }
   D14UiFixture.waitUntil("wish control physically in viewport and enabled: $id"){
    val n=D14UiFixture.find(id);n?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    val fresh=D14UiFixture.find(id);bounds=Rect();fresh?.getBoundsInScreen(bounds);viewport=safeBounds()
    val page=D14UiFixture.find("review-dialog")?:D14UiFixture.find("wish-editor")?:D14UiFixture.find("wishes-screen")?:D14UiFixture.find("ours-screen")
    page?.let{val pageBounds=Rect();it.getBoundsInScreen(pageBounds);if(!pageBounds.isEmpty)viewport.intersect(pageBounds)}
    if(fresh!=null&&fresh.isEnabled&&fresh.isVisibleToUser&&!bounds.isEmpty&&!viewport.isEmpty&&viewport.contains(bounds)){stable=if(bounds==lastBounds)stable+1 else 1;lastBounds=Rect(bounds);stable>=2}
    else {
     stable=0
     val direction=if(!bounds.isEmpty&&bounds.top<viewport.top)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else if(!bounds.isEmpty&&bounds.bottom>viewport.bottom)AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else if((attempts++/12)%2==0)AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
     var ancestor=fresh?.parent;var scrolled=false;while(ancestor!=null&&!scrolled){if(ancestor.isScrollable)scrolled=ancestor.performAction(direction);ancestor=ancestor.parent}
     fun scroll(node:AccessibilityNodeInfo?):Boolean{if(node==null)return false;if(node.isScrollable&&node.performAction(direction))return true;for(i in 0 until node.childCount)if(scroll(node.getChild(i)))return true;return false}
     if(!scrolled)scroll(page);false
    }
   }
   if(id=="ours-wishes"){assertTrue("visible wishes entry accepts standard click",D14UiFixture.find(id)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true);D14UiFixture.instrumentation.waitForIdleSync();return}
   val at=SystemClock.uptimeMillis();for((action,time)in listOf(MotionEvent.ACTION_DOWN to at,MotionEvent.ACTION_UP to at+70)){val wish=MotionEvent.obtain(at,time,action,bounds.exactCenterX(),bounds.exactCenterY(),0).apply{source=InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(D14UiFixture.instrumentation.uiAutomation.injectInputEvent(wish,true))}finally{wish.recycle()}}
  }catch(t:Throwable){val f=observed?.wishes?.state?.value;C01Fixture.safe("wishes-click-failure-$id.json",JSONObject().put("target",id).put("phase",f?.phase).put("pending",f?.pending).put("leaving",f?.leaving).put("text",f?.text).put("done",f?.done).put("entryId",f?.entryId).put("bounds",bounds.toShortString()).put("viewport",viewport.toShortString()).put("enabled",D14UiFixture.find(id)?.isEnabled).put("visible",D14UiFixture.find(id)?.isVisibleToUser));D14UiFixture.screenshot("wishes-click-failure-$id");throw t}
 }

 private fun open(r:DiaryScreenModel,id:String?=null){click("nav-stories");ready(r,Screen.STORIES);click("nav-ours");ready(r,Screen.OURS);click("ours-wishes");ready(r,Screen.WISHES);if(id!=null){click("wish-row-$id");ready(r,Screen.WISH_EDITOR)}}
 private fun saved(r:DiaryScreenModel){D14UiFixture.waitUntil("wish saved"){r.wishes.state.value.phase=="SAVED"}}
 private fun reopen(r:DiaryScreenModel,id:String){click("page-back");ready(r,Screen.WISHES);click("wish-row-$id");ready(r,Screen.WISH_EDITOR)}
 private fun managedNavigator(s:androidx.test.core.app.ActivityScenario<MainActivity>,e:LabEngine):DiaryScreenModel {
  fun navigatorDrawn():Boolean {var ready=false;s.onActivity{ready=it.navigator?.state?.value?.stamp!=null};return ready}
  D14UiFixture.waitUntil("synthetic device PIN or actual diary navigator",60){Home1037Ui.fresh("app-lock-pin")?.isEnabled==true||navigatorDrawn()}
  if(Home1037Ui.fresh("app-lock-pin")?.isEnabled==true){
   D14UiFixture.text("app-lock-pin","162738") // Disposable emulator fixture only.
   if(Home1037Ui.fresh("app-lock-unlock")!=null)D14UiFixture.click("app-lock-unlock") // The old baseline needed confirmation.
  }
  D14UiFixture.waitUntil("bound test account, after unlock",60){Home1037Ui.fresh("app-lock-gate")==null&&navigatorDrawn()&&e.state.value.accountKey in listOf("peng","ping")}
  return D14UiFixture.navigator(s)
 }
 private fun fromCurrentPageToOurs(r:DiaryScreenModel){
  repeat(12){
   val page=r.state.value
   if(page.screen==Screen.OURS){ready(r,Screen.OURS);return}
   if(page.screen in listOf(Screen.HOME,Screen.STORIES)){Home1037Ui.tap("nav-ours");ready(r,Screen.OURS);return}
   Home1037Ui.tap("page-back")
   D14UiFixture.waitUntil("previous page ready"){r.state.value.stamp?.nonce!=page.stamp?.nonce&&r.state.value.phase=="READY"}
  }
  fail("unable to return to our navigation from the retained page")
 }

 /** The same controls capture 1039 and verify 1040 against an already bound, synthetic device. */
 @Test fun managedWishCreateAndEdit1040()=runBlocking {
  val before=androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("wishBefore")=="true"
  val e=LabEngine.get(C01Fixture.context,false)
  D14UiFixture.launch().use{s->
   val r=managedNavigator(s,e)
   fromCurrentPageToOurs(r)
   Home1037Ui.tap("ours-wishes");ready(r,Screen.WISHES)
   click("wish-new");ready(r,Screen.WISH_EDITOR)
   val label=if(before)"before"else"after"
   val sample="一起去看海 "+UUID.randomUUID().toString().take(6)
   D14UiFixture.text("wish-text",sample);settleWishKeyboard()
   D14UiFixture.screenshot("1040-wish-new-$label")
   if(before)assertNotNull("1039 repeats completion and link state above editable controls",D14UiFixture.find("wish-business-state"))
   else assertNull("editor should not repeat completion and link state",D14UiFixture.find("wish-business-state"))
   click("wish-completed")
   D14UiFixture.waitUntil("wish completion durable"){r.wishes.state.value.done&&!r.wishes.state.value.pending}
   click("wish-pick-entry")
   D14UiFixture.waitUntil("readable synthetic diary available"){r.wishes.entries.value.isNotEmpty()}
   val entry=r.wishes.entries.value.first().getString("id")
   click("wish-entry-$entry")
   click("wish-save");saved(r)
   val id=r.wishes.state.value.id
   if(before){D14UiFixture.waitUntil("1039 retains the disabled save and another return after success"){D14UiFixture.find("wish-save")?.isEnabled==false&&D14UiFixture.find("wish-done")!=null};D14UiFixture.screenshot("1040-wish-saved-before")}
   else{D14UiFixture.waitUntil("save no longer repeats as a disabled button"){D14UiFixture.find("wish-save")==null};assertNull(D14UiFixture.find("wish-done"));D14UiFixture.screenshot("1040-wish-saved-after")}
   Home1037Ui.tap("page-back");ready(r,Screen.WISHES)
   click("wish-row-$id");ready(r,Screen.WISH_EDITOR)
   assertEquals(sample,r.wishes.state.value.text);val saved=r.wishes.state.value.remote!!
   assertEquals(id,saved.getString("id"));assertEquals(e.state.value.accountKey,saved.getString("addedBy"));assertFalse(saved.isNull("done"));assertEquals(entry,saved.getString("entry"))
   D14UiFixture.screenshot("1040-wish-edit-$label")
   if(!before){
    assertNull(D14UiFixture.find("wish-business-state"));assertNotNull(D14UiFixture.find("wish-save"))
    D14UiFixture.text("wish-text",sample+"，记得带相机");click("wish-save");saved(r)
    Home1037Ui.tap("page-back");ready(r,Screen.WISHES);click("wish-row-$id");ready(r,Screen.WISH_EDITOR)
    val updated=r.wishes.state.value.remote!!
    assertEquals(id,updated.getString("id"));assertEquals(saved.getString("addedBy"),updated.getString("addedBy"))
    assertEquals(saved.opt("done"),updated.opt("done"));assertEquals(saved.opt("entry"),updated.opt("entry"))
    assertTrue(r.wishes.state.value.text.endsWith("，记得带相机"))
   }
   Home1037Ui.tap("page-back");ready(r,Screen.WISHES);Home1037Ui.tap("page-back");ready(r,Screen.OURS)
  }
 }

 /** One uninterrupted recording journey. All changes and navigation use real controls. */
 @Test fun ordinaryWishJourney()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);open(r);click("wish-new");ready(r,Screen.WISH_EDITOR)
   D14UiFixture.text("wish-text","一起看海 "+UUID.randomUUID().toString().take(6));click("wish-save");saved(r);val id=r.wishes.state.value.id;D14UiFixture.screenshot("wishes-01-created");reopen(r,id)
   click("wish-completed");click("wish-save");saved(r);reopen(r,id);assertEquals("peng",r.wishes.state.value.remote!!.getString("completedByRole"));D14UiFixture.screenshot("wishes-02-completed")
   click("wish-pick-entry");D14UiFixture.waitUntil("readable diary choices"){r.wishes.entries.value.isNotEmpty()};val entry=r.wishes.entries.value.first();click("wish-entry-${entry.getString("id")}");click("wish-save");saved(r);reopen(r,id);D14UiFixture.screenshot("wishes-03-linked")
   click("wish-open-entry");ready(r,Screen.DETAIL);assertEquals(entry.getString("id"),r.state.value.id);D14UiFixture.screenshot("wishes-04-diary");click("page-back");ready(r,Screen.WISH_EDITOR);assertEquals(id,r.wishes.state.value.id);D14UiFixture.screenshot("wishes-05-returned")
  }
 }

 @Test fun twoRolesCompletionAndConflictRequireReview()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val text="两人共同完成 "+UUID.randomUUID().toString().take(6)
  D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);click("wish-new");ready(r,Screen.WISH_EDITOR);D14UiFixture.text("wish-text",text);click("wish-save");saved(r);val id=r.wishes.state.value.id;reopen(r,id);assertEquals("peng",r.wishes.state.value.remote!!.getString("addedBy"));D14UiFixture.text("wish-text","$text 鹏本机");settleWishKeyboard()
   login(s,e,"ping");r=D14UiFixture.navigator(s);open(r,id);click("wish-completed");click("wish-save");saved(r);reopen(r,id);val completedAt=r.wishes.state.value.remote!!.getString("completedAt");assertEquals("ping",r.wishes.state.value.remote!!.getString("completedByRole"));D14UiFixture.screenshot("wishes-06-ping-completion")
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r,id);assertTrue(r.wishes.state.value.text.endsWith("鹏本机"));click("wish-save");D14UiFixture.waitUntil("CAS conflict"){r.wishes.state.value.phase=="CONFLICT"};assertNotNull(r.wishes.state.value.frozen);click("wish-review");D14UiFixture.screenshot("wishes-07-full-conflict-review");click("wish-review-confirm");D14UiFixture.waitUntil("review only unlocks"){r.wishes.state.value.phase=="EDIT"};assertNull(r.wishes.state.value.frozen)
   // Local full form still says incomplete: explicitly choose completion before second save.
   click("wish-completed");click("wish-save");saved(r);reopen(r,id);assertEquals("ping",r.wishes.state.value.remote!!.getString("completedByRole"));assertEquals(completedAt,r.wishes.state.value.remote!!.getString("completedAt"));assertEquals("peng",r.wishes.state.value.remote!!.getString("addedBy"))
   click("wish-completed");click("wish-save");saved(r);reopen(r,id);assertTrue(r.wishes.state.value.remote!!.isNull("completedByRole"));click("wish-completed");click("wish-save");saved(r);reopen(r,id);assertEquals("peng",r.wishes.state.value.remote!!.getString("completedByRole"));D14UiFixture.screenshot("wishes-08-recompleted-by-peng")
   D14UiFixture.text("wish-text","$text 编辑后");click("wish-save");saved(r);reopen(r,id);assertTrue(r.wishes.state.value.text.endsWith("编辑后"));click("wish-delete");click("wish-delete-confirm");D14UiFixture.waitUntil("wish delete acknowledged"){r.wishes.state.value.phase=="DELETED"};click("page-back");ready(r,Screen.WISHES);assertFalse(r.state.value.rows.any{it.optString("id")==id})
  }
 }
 /** Host uses the six-hex chain in request/received markers; drops only first committed response. */
 @Test fun lostResponseRetriesOriginalRequestAfterRestart()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val chain=UUID.randomUUID().toString().take(6)
  D14UiFixture.launch().use{s->login(s,e);var r=D14UiFixture.navigator(s);open(r);click("wish-new");ready(r,Screen.WISH_EDITOR);D14UiFixture.text("wish-text","原操作重试 "+chain);settleWishKeyboard();D14UiFixture.waitUntil("wish input durable"){!r.wishes.state.value.pending}
   C01Fixture.safe("wishes-loss-request.json",JSONObject().put("chain",chain).put("wishId",r.wishes.state.value.id));C01Fixture.waitFor("wishes-loss-ready");click("wish-save");D14UiFixture.waitUntil("lost response kept original request"){r.wishes.state.value.phase=="PENDING"&&r.wishes.state.value.frozen!=null&&!r.wishes.state.value.pending&&r.wishes.state.value.message.contains("未确认")};val frozen=r.wishes.state.value.frozen!!;val operationId=JSONObject(frozen).getString("operationId");C01Fixture.safe("wishes-loss-received.json",JSONObject().put("chain",chain).put("wishId",r.wishes.state.value.id).put("operationId",operationId));D14UiFixture.screenshot("wishes-09-unconfirmed-original");C01Fixture.waitFor("wishes-loss-online-ready");s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.WISH_EDITOR);assertEquals(frozen,r.wishes.state.value.frozen);click("wish-save");saved(r);assertEquals(1L,r.wishes.state.value.revision);D14UiFixture.screenshot("wishes-10-original-retry-ack");C01Fixture.safe("wishes-loss-result.json",JSONObject().put("operationId",operationId).put("fixedBodyAfterRestart",true).put("revision",r.wishes.state.value.revision))
  }
 }
 @Test fun pendingInputFlushesBeforeBackAndRecreate()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val first=AtomicBoolean(true)
  D14UiFixture.launch().use{s->login(s,e);var r=D14UiFixture.navigator(s);open(r);click("wish-new");ready(r,Screen.WISH_EDITOR);val id=r.wishes.state.value.id;val p=r.state.value.stamp!!;WishFormRuntimeProbe.beforePersist={if(first.compareAndSet(true,false)){entered.complete(Unit);release.await()}}
   try{D14UiFixture.text("wish-text","快速输入第一段");D14UiFixture.waitUntil("persist paused"){entered.isCompleted};D14UiFixture.text("wish-text","快速输入完整末段 "+id.take(6));val expected=r.wishes.state.value.text;assertTrue(r.wishes.state.value.pending);settleWishKeyboard();click("page-back");D14UiFixture.waitUntil("flush blocks departure"){r.wishes.state.value.leaving};assertEquals(p.nonce,r.state.value.stamp!!.nonce);assertTrue(r.current(p));release.complete(Unit);ready(r,Screen.WISHES);click("wish-draft-$id");ready(r,Screen.WISH_EDITOR);assertEquals(expected,r.wishes.state.value.text);s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.WISH_EDITOR);assertEquals(expected,r.wishes.state.value.text);assertNull(r.wishes.state.value.frozen);D14UiFixture.screenshot("wishes-11-pending-input-restored")
   }finally{release.complete(Unit);WishFormRuntimeProbe.beforePersist=null}
  }
 }
 private fun createDiary(r:DiaryScreenModel,text:String):String {
  click("nav-stories");ready(r,Screen.STORIES);click("new-draft");ready(r,Screen.EDITOR);D14UiFixture.text("editor-text",text);settleWishKeyboard();D14UiFixture.waitUntil("diary visible input durable"){!r.state.value.formPending};click("submit");D14UiFixture.waitUntil("diary acknowledged"){r.state.value.editor?.operation?.state=="ACK"};return r.state.value.id!!
 }
 private fun link(r:DiaryScreenModel,entryId:String){click("wish-pick-entry");D14UiFixture.waitUntil("entry readable in chooser"){r.wishes.entries.value.any{it.optString("id")==entryId}};click("wish-entry-$entryId");click("wish-save");saved(r);val id=r.wishes.state.value.id;reopen(r,id)}
 @Test fun diaryDeleteUnlinksAndRestoreDoesNotOverwriteLaterLink()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val chain=UUID.randomUUID().toString().take(6)
  D14UiFixture.launch().use{s->login(s,e);var r=D14UiFixture.navigator(s);val a=createDiary(r,"愿望关联日记甲 $chain");val b=createDiary(r,"愿望关联日记乙 $chain");open(r);click("wish-new");ready(r,Screen.WISH_EDITOR);D14UiFixture.text("wish-text","关联生命周期 $chain");click("wish-save");saved(r);val id=r.wishes.state.value.id;reopen(r,id);link(r,a);click("wish-open-entry");ready(r,Screen.DETAIL);assertEquals(a,r.state.value.id);click("entry-delete");click("change-confirm");ready(r,Screen.TRASH)
   open(r,id);assertEquals("",r.wishes.state.value.entryId);D14UiFixture.screenshot("wishes-12-diary-delete-unlinked");login(s,e,"ping");r=D14UiFixture.navigator(s);open(r,id);link(r,b);assertEquals(b,r.wishes.state.value.entryId)
   login(s,e,"peng");r=D14UiFixture.navigator(s);click("nav-trash");ready(r,Screen.TRASH);click("entry-row-$a");ready(r,Screen.TRASH);click("restore-entry");click("change-confirm");ready(r,Screen.DETAIL);assertEquals(a,r.state.value.id);open(r,id);assertEquals(b,r.wishes.state.value.entryId);click("wish-open-entry");ready(r,Screen.DETAIL);assertEquals(b,r.state.value.id);click("page-back");ready(r,Screen.WISH_EDITOR);D14UiFixture.screenshot("wishes-13-restore-keeps-new-link");click("wish-unlink");click("wish-save");saved(r);reopen(r,id);assertEquals("",r.wishes.state.value.entryId)
  }
 }
}
