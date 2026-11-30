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

/** All business mutations below use actual rendered controls. Repository access is observation only. */
class EventsUiTest {
 private var observed:DiaryScreenModel?=null
 private fun login(s:androidx.test.core.app.ActivityScenario<MainActivity>,e:LabEngine,role:String="peng"){
  settleEventKeyboard()
  FunctionalUi.login(s,e,role)
 }
 private fun ready(r:DiaryScreenModel,s:Screen){observed=r;D14UiFixture.waitUntil("events page $s"){r.state.value.screen==s&&r.state.value.phase=="READY"}}
 private fun settleEventKeyboard(){
  var quiet=0
  D14UiFixture.waitUntil("event keyboard actually hidden and settled"){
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
 };return safe}
 private fun click(id:String){
  if(!id.startsWith("event-")){D14UiFixture.click(id);return}
  if(id.startsWith("event-draft-")&&D14UiFixture.find(id)==null)click("event-drafts-summary")
  var bounds=Rect();var viewport=Rect();var attempts=0;var lastBounds=Rect();var stable=0
  try {
   if(id=="event-save")D14UiFixture.waitUntil("visible event fields durable before save"){observed?.events?.state?.value?.pending==false}
   settleEventKeyboard()
   D14UiFixture.waitUntil("event control physically in viewport and enabled: $id"){
    val n=D14UiFixture.find(id);n?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    val fresh=D14UiFixture.find(id);bounds=Rect();fresh?.getBoundsInScreen(bounds);viewport=safeBounds()
    val page=D14UiFixture.find("event-editor")?:D14UiFixture.find("events-screen")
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
   val at=SystemClock.uptimeMillis();for((action,time)in listOf(MotionEvent.ACTION_DOWN to at,MotionEvent.ACTION_UP to at+70)){val event=MotionEvent.obtain(at,time,action,bounds.exactCenterX(),bounds.exactCenterY(),0).apply{source=InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(D14UiFixture.instrumentation.uiAutomation.injectInputEvent(event,true))}finally{event.recycle()}}
   if(id=="event-type-meeting")D14UiFixture.waitUntil("meeting type selected by the actual control"){observed?.events?.state?.value?.meeting==true}
   if(id=="event-type-anniversary")D14UiFixture.waitUntil("anniversary type selected by the actual control"){observed?.events?.state?.value?.meeting==false}
  }catch(t:Throwable){val f=observed?.events?.state?.value;C01Fixture.safe("events-click-failure-$id.json",JSONObject().put("target",id).put("phase",f?.phase).put("pending",f?.pending).put("leaving",f?.leaving).put("title",f?.title).put("date",f?.date).put("endDate",f?.endDate).put("bounds",bounds.toShortString()).put("viewport",viewport.toShortString()).put("enabled",D14UiFixture.find(id)?.isEnabled).put("visible",D14UiFixture.find(id)?.isVisibleToUser));D14UiFixture.screenshot("events-click-failure-$id");throw t}
 }
 private fun inputEvidence(r:DiaryScreenModel,label:String){val f=r.events.state.value;C01Fixture.safe("events-input-$label.json",JSONObject().put("title",f.title).put("date",f.date).put("meeting",f.meeting).put("endDate",f.endDate).put("pending",f.pending).put("visibleTitle",D14UiFixture.find("event-title")?.text?.toString()))}
 @Test fun pendingInputFlushesBeforeBackInvalidatesPage()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val first=AtomicBoolean(true)
  D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);click("event-new");ready(r,Screen.EVENT_EDITOR);val p=r.state.value.stamp!!;val id=r.events.state.value.id;val title="返回前保留 "+UUID.randomUUID().toString().take(6)
   EventFormRuntimeProbe.beforePersist={if(first.compareAndSet(true,false)){entered.complete(Unit);release.await()}}
   try{D14UiFixture.text("event-title",title);D14UiFixture.waitUntil("first persist blocked"){entered.isCompleted};D14UiFixture.text("event-date","2028-12-30");FunctionalUi.hideIme(s);click("page-back");D14UiFixture.waitUntil("departure waiting for durable current identity snapshot"){r.events.state.value.leaving};assertEquals(Screen.EVENT_EDITOR,r.state.value.screen);assertEquals(p.nonce,r.state.value.stamp!!.nonce);assertTrue(r.current(p));assertTrue(r.events.state.value.pending);release.complete(Unit);ready(r,Screen.EVENTS);click("event-draft-$id");ready(r,Screen.EVENT_EDITOR);assertEquals(title,r.events.state.value.title);assertEquals("2028-12-30",r.events.state.value.date);assertFalse(r.events.state.value.pending);D14UiFixture.screenshot("events-17-pending-back-restored")
   }finally{release.complete(Unit);EventFormRuntimeProbe.beforePersist=null}
  }
 }
 @Test fun rapidInputAndTypeChangesDoNotRevertWhilePersistenceIsBlocked()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val first=AtomicBoolean(true)
  D14UiFixture.launch().use{s->login(s,e);var r=D14UiFixture.navigator(s);click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);click("event-new");ready(r,Screen.EVENT_EDITOR);val title="快输保留标题 "+UUID.randomUUID().toString().take(6)
   EventFormRuntimeProbe.beforePersist={if(first.compareAndSet(true,false)){entered.complete(Unit);release.await()}}
   try{D14UiFixture.text("event-title",title);D14UiFixture.waitUntil("real title callback reached blocked persistence"){entered.isCompleted};D14UiFixture.text("event-date","2028-12-30");FunctionalUi.hideIme(s);click("event-type-meeting");D14UiFixture.text("event-end-date","2029-01-02");FunctionalUi.hideIme(s);inputEvidence(r,"blocked-before-type-switch");assertEquals(title,r.events.state.value.title);assertEquals("2028-12-30",r.events.state.value.date);assertEquals("2029-01-02",r.events.state.value.endDate);assertTrue(r.events.state.value.pending);assertFalse(D14UiFixture.node("event-save").isEnabled)
    click("event-type-anniversary");assertEquals(title,r.events.state.value.title);assertEquals("",r.events.state.value.endDate);click("event-type-meeting");D14UiFixture.text("event-end-date","2029-01-02");FunctionalUi.hideIme(s);inputEvidence(r,"blocked-after-type-switch");assertEquals(title,D14UiFixture.node("event-title").text?.toString());release.complete(Unit);D14UiFixture.waitUntil("latest visible full form persisted"){!r.events.state.value.pending};assertEquals(title,r.events.state.value.title);s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.EVENT_EDITOR);assertEquals(title,r.events.state.value.title);assertEquals("2028-12-30",r.events.state.value.date);assertEquals("2029-01-02",r.events.state.value.endDate);click("event-save");D14UiFixture.waitUntil("latest persisted form acknowledged"){r.events.state.value.phase=="SAVED"};D14UiFixture.screenshot("events-16-fast-input-preserved")
   }finally{release.complete(Unit);EventFormRuntimeProbe.beforePersist=null}
  }
 }
 @Test fun presentExistingEventsAndHome()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);click("nav-home");ready(r,Screen.HOME);D14UiFixture.screenshot("events-20-home");click("home-events");ready(r,Screen.EVENTS);D14UiFixture.screenshot("events-21-list");click("page-back");ready(r,Screen.HOME)}
 }
 @Test fun optionalEndDateWhitespaceIsClearedAndInvalidDateCannotSave()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);click("event-new");ready(r,Screen.EVENT_EDITOR);D14UiFixture.text("event-title","空白结束日示例 "+UUID.randomUUID().toString().take(6));D14UiFixture.text("event-date","2028-12-30");FunctionalUi.hideIme(s);click("event-type-meeting");D14UiFixture.text("event-end-date","2028-02-30");FunctionalUi.hideIme(s);D14UiFixture.waitUntil("invalid end date stored"){r.events.state.value.endDate=="2028-02-30"};assertFalse(D14UiFixture.node("event-save").isEnabled);D14UiFixture.text("event-end-date","   ");FunctionalUi.hideIme(s);D14UiFixture.waitUntil("whitespace end date stored"){r.events.state.value.endDate=="   "&&!r.events.state.value.pending};assertTrue(D14UiFixture.node("event-save").isEnabled);click("event-save");D14UiFixture.waitUntil("whitespace normalized and accepted"){r.events.state.value.phase=="SAVED"};val id=r.events.state.value.id;assertEquals("",r.events.state.value.endDate);click("event-done");ready(r,Screen.EVENTS);click("event-row-$id");ready(r,Screen.EVENT_EDITOR);assertEquals("",r.events.state.value.endDate);D14UiFixture.screenshot("events-13-whitespace-end-cleared")}
 }
 /** Host rejects first PUT with 400 before committing, then restores transport at the markers. */
 @Test fun rejectedRequestCanBeExplicitlyReviewedAndEdited()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);click("event-new");ready(r,Screen.EVENT_EDITOR);D14UiFixture.text("event-title","拒绝后核对示例 "+UUID.randomUUID().toString().take(6));D14UiFixture.text("event-date","2028-03-01");FunctionalUi.hideIme(s);C01Fixture.safe("events-rejected-request.json",JSONObject().put("eventId",r.events.state.value.id));C01Fixture.waitFor("events-rejected-ready");click("event-save");D14UiFixture.waitUntil("definitive rejection kept frozen"){r.events.state.value.phase=="REVIEW_REQUIRED"};val frozen=r.events.state.value.frozen!!;C01Fixture.safe("events-rejected-observed.json",JSONObject().put("operationId",JSONObject(frozen).getString("operationId")));C01Fixture.waitFor("events-rejected-online-ready");click("event-rejected-review");assertEquals(frozen,r.events.state.value.frozen);D14UiFixture.screenshot("events-14-rejected-review");click("event-rejected-confirm");D14UiFixture.waitUntil("explicit review and absent receipt unlock editing"){r.events.state.value.phase=="EDIT"&&r.events.state.value.frozen==null};D14UiFixture.text("event-title","已核对后重新保存 "+UUID.randomUUID().toString().take(6));FunctionalUi.hideIme(s);click("event-save");D14UiFixture.waitUntil("new explicit request saved"){r.events.state.value.phase=="SAVED"};D14UiFixture.screenshot("events-15-rejected-edited-saved")}
 }
 @Test fun legacyMissingFieldsAreVisibleWithoutImplicitSave()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);click("event-row-event-synthetic");ready(r,Screen.EVENT_EDITOR);assertNotNull(D14UiFixture.node("event-legacy-warning"));assertEquals("",r.events.state.value.title);assertTrue(r.events.state.value.remote!!.isNull("annual"));assertNull(r.events.state.value.frozen);D14UiFixture.screenshot("events-12-legacy-review-required")}
 }
 @Test fun ordinaryCreateEditDeleteAndHome()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s)
   click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);click("event-new");ready(r,Screen.EVENT_EDITOR)
   val title="见面示例 "+UUID.randomUUID().toString().take(6)
   D14UiFixture.text("event-title",title);D14UiFixture.text("event-date","2028-12-30");inputEvidence(r,"crud-after-date");assertEquals(title,r.events.state.value.title);FunctionalUi.hideIme(s);click("event-type-meeting");assertEquals(title,r.events.state.value.title);D14UiFixture.text("event-end-date","2029-01-02");FunctionalUi.hideIme(s);D14UiFixture.waitUntil("all visible event fields persisted"){!r.events.state.value.pending};inputEvidence(r,"crud-before-save");assertEquals(title,r.events.state.value.title);assertEquals(title,D14UiFixture.node("event-title").text?.toString())
   D14UiFixture.screenshot("events-01-create");click("event-save");D14UiFixture.waitUntil("event saved"){r.events.state.value.phase=="SAVED"};val id=r.events.state.value.id
   click("event-done");ready(r,Screen.EVENTS);click("event-row-$id");ready(r,Screen.EVENT_EDITOR);assertEquals(title,r.events.state.value.title)
   D14UiFixture.text("event-title","$title 修改");FunctionalUi.hideIme(s);click("event-save");D14UiFixture.waitUntil("edited event saved"){r.events.state.value.phase=="SAVED"};click("event-done");ready(r,Screen.EVENTS)
   click("page-back");ready(r,Screen.OURS);click("nav-home");ready(r,Screen.HOME);assertNotNull(D14UiFixture.node("home-special-dates"));D14UiFixture.screenshot("events-02-home")
   click("home-events");ready(r,Screen.EVENTS);click("event-row-$id");ready(r,Screen.EVENT_EDITOR);click("event-delete");click("event-delete-confirm");D14UiFixture.waitUntil("delete acknowledged"){r.events.state.value.phase=="DELETED"};D14UiFixture.screenshot("events-03-deleted");click("event-done");ready(r,Screen.EVENTS);assertFalse(r.state.value.rows.any{it.optString("id")==id})
  }
 }
 @Test fun draftSurvivesActivityRestart()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val title="本机暂存 "+UUID.randomUUID().toString().take(6);var id=""
  D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);click("event-new");ready(r,Screen.EVENT_EDITOR);id=r.events.state.value.id;D14UiFixture.text("event-title",title);D14UiFixture.text("event-date","2028-02-29");FunctionalUi.hideIme(s);D14UiFixture.waitUntil("draft encrypted"){r.events.state.value.title==title&&r.events.state.value.date=="2028-02-29"};D14UiFixture.screenshot("events-04-draft");s.recreate();val restored=D14UiFixture.navigator(s);ready(restored,Screen.EVENT_EDITOR);assertEquals(id,restored.events.state.value.id);assertEquals(title,restored.events.state.value.title);assertNull(restored.events.state.value.frozen);D14UiFixture.screenshot("events-05-restored-draft");C01Fixture.safe("events-cold-draft.json",JSONObject().put("id",id).put("title",title).put("date","2028-02-29"))}
 }
 /** Run separately after host force-stop, following draftSurvivesActivityRestart. No login changes. */
 @Test fun coldProcessRestoresEncryptedDraft()=runBlocking {
  val expected=JSONObject(C01Fixture.file("events-cold-draft.json").readText())
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);ready(r,Screen.EVENT_EDITOR);assertEquals(expected.getString("id"),r.events.state.value.id);assertEquals(expected.getString("title"),r.events.state.value.title);assertEquals(expected.getString("date"),r.events.state.value.date);assertNull(r.events.state.value.frozen);D14UiFixture.screenshot("events-11-cold-draft");C01Fixture.safe("events-cold-result.json",JSONObject().put("restoredAfterForceStop",true).put("id",r.events.state.value.id))}
 }
 @Test fun sharedConflictAndRemoteDeletionRequireExplicitReview()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val title="共同纪念 "+UUID.randomUUID().toString().take(6)
  D14UiFixture.launch().use{s->
   fun open(r:DiaryScreenModel,id:String?=null){click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);if(id!=null){click("event-row-$id");ready(r,Screen.EVENT_EDITOR)}}
   login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);click("event-new");ready(r,Screen.EVENT_EDITOR);D14UiFixture.text("event-title",title);D14UiFixture.text("event-date","2028-02-29");FunctionalUi.hideIme(s);click("event-annual");click("event-save");D14UiFixture.waitUntil("created shared anniversary"){r.events.state.value.phase=="SAVED"};val id=r.events.state.value.id;click("event-done");ready(r,Screen.EVENTS);click("event-row-$id");ready(r,Screen.EVENT_EDITOR);D14UiFixture.text("event-title","$title 鹏本机");FunctionalUi.hideIme(s);D14UiFixture.waitUntil("peng draft persisted"){r.events.state.value.title.endsWith("鹏本机")}
   login(s,e,"ping");r=D14UiFixture.navigator(s);open(r,id);D14UiFixture.text("event-title","$title 平已同步");FunctionalUi.hideIme(s);click("event-save");D14UiFixture.waitUntil("ping edited"){r.events.state.value.phase=="SAVED"}
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r,id);assertTrue(r.events.state.value.title.endsWith("鹏本机"));click("event-save");D14UiFixture.waitUntil("shared conflict visible"){r.events.state.value.phase=="CONFLICT"};val frozen=r.events.state.value.frozen;assertNotNull(frozen);click("event-review");assertNotNull(D14UiFixture.node("event-review-confirm"));D14UiFixture.screenshot("events-06-conflict-full-remote");click("event-review-confirm");D14UiFixture.waitUntil("review only unlocks"){r.events.state.value.phase=="EDIT"};assertNull(r.events.state.value.frozen);assertEquals(2L,r.events.state.value.revision);click("event-save");D14UiFixture.waitUntil("explicit second save"){r.events.state.value.phase=="SAVED"};click("event-done");ready(r,Screen.EVENTS);click("event-row-$id");ready(r,Screen.EVENT_EDITOR);D14UiFixture.text("event-title","$title 删除后保留本机");FunctionalUi.hideIme(s)
   login(s,e,"ping");r=D14UiFixture.navigator(s);open(r,id);click("event-delete");click("event-delete-confirm");D14UiFixture.waitUntil("other partner deleted"){r.events.state.value.phase=="DELETED"}
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r);click("event-draft-$id");ready(r,Screen.EVENT_EDITOR);click("event-save");D14UiFixture.waitUntil("remote deletion conflict"){r.events.state.value.phase=="CONFLICT"};click("event-review");D14UiFixture.screenshot("events-07-remote-deleted-review");click("event-review-confirm");D14UiFixture.waitUntil("new local ID after explicit review"){r.state.value.screen==Screen.EVENT_EDITOR&&r.state.value.phase=="READY"&&r.events.state.value.id!=id};assertNull(r.events.state.value.revision);assertNull(r.events.state.value.frozen);click("event-save");D14UiFixture.waitUntil("new event saved"){r.events.state.value.phase=="SAVED"};assertNotEquals(id,r.events.state.value.id);D14UiFixture.screenshot("events-08-saved-new-id")
  }
 }
 /** Host must drop only the first response after a committed PUT, then restore transport at markers. */
 @Test fun lostResponseRetriesFrozenBodyAfterRestart()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->login(s,e);var r=D14UiFixture.navigator(s);click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS);click("event-new");ready(r,Screen.EVENT_EDITOR);D14UiFixture.text("event-title","响应丢失示例 "+UUID.randomUUID().toString().take(6));D14UiFixture.text("event-date","2028-03-01");FunctionalUi.hideIme(s)
   C01Fixture.safe("events-loss-request.json",JSONObject().put("eventId",r.events.state.value.id).put("ready",true));C01Fixture.waitFor("events-loss-ready");click("event-save");D14UiFixture.waitUntil("response actually timed out after sending"){r.events.state.value.phase=="PENDING"&&r.events.state.value.message.contains("未确认")&&!r.events.state.value.pending};val frozen=r.events.state.value.frozen!!;val op=JSONObject(frozen).getString("operationId");D14UiFixture.screenshot("events-09-pending-original")
   C01Fixture.safe("events-loss-received.json",JSONObject().put("eventId",r.events.state.value.id).put("operationId",op));C01Fixture.waitFor("events-loss-online-ready");s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.EVENT_EDITOR);assertEquals(frozen,r.events.state.value.frozen);click("event-save");D14UiFixture.waitUntil("same committed operation replayed"){r.events.state.value.phase=="SAVED"};assertEquals(1L,r.events.state.value.revision);D14UiFixture.screenshot("events-10-original-retry-ack")
   C01Fixture.safe("events-retry-result.json",JSONObject().put("operationId",op).put("fixedBodyAfterRestart",true).put("revision",r.events.state.value.revision))
  }
 }

 @Test fun localUiCleanupShowsCompactHomeAndCollapsedDrafts()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);click("nav-ours");ready(r,Screen.OURS);click("ours-events");ready(r,Screen.EVENTS)
   // Reuse actual, already-saved local examples. This test checks the changed
   // rendering; event CRUD remains the accepted 1009 business path.
   val ongoing=r.state.value.rows.first{it.getJSONObject("display").optString("phase")=="ongoing"}.getString("id")
   val review=r.state.value.rows.first{it.getJSONObject("display").optString("phase")=="review"}.getString("id")
   assertNotNull(D14UiFixture.node("event-drafts-summary"));assertNull(D14UiFixture.find("event-drafts-list"));D14UiFixture.screenshot("events-22-collapsed-drafts")
   fun text(n:AccessibilityNodeInfo):String=(listOfNotNull(n.text?.toString())+(0 until n.childCount).mapNotNull{n.getChild(it)?.let(::text)}).joinToString(" ")
   for((id,phase)in listOf(ongoing to "ongoing",review to "review")){
    val row=r.state.value.rows.single{it.getString("id")==id}
    val tag="event-row-$id";D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    D14UiFixture.instrumentation.waitForIdleSync()
    val shown=text(D14UiFixture.node(tag));C01Fixture.safe("events-local-ui-$phase.json",JSONObject().put("row",row).put("visibleText",shown));D14UiFixture.screenshot("events-23-$phase-clean")
    assertEquals("stored event phase",phase,row.getJSONObject("display").getString("phase"))
    assertFalse("no zero countdown: $shown",shown.contains("0天"));assertFalse("no target date label: $shown",shown.contains("目标"));assertFalse("no next date label: $shown",shown.contains("下次日期"));assertTrue("start date is visible: $shown",shown.contains(row.getString("date")));assertTrue("end date is visible: $shown",shown.contains(row.getString("endDate")))
   }
   click("page-back");ready(r,Screen.OURS);click("nav-home");ready(r,Screen.HOME);assertNotNull(D14UiFixture.node("home-special-dates"));D14UiFixture.screenshot("events-24-home-compact")
  }
 }
}
