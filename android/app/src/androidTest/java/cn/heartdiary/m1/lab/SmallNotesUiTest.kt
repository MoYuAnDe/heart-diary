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
class SmallNotesUiTest {
 private var observed:DiaryScreenModel?=null
 private fun login(s:androidx.test.core.app.ActivityScenario<MainActivity>,e:LabEngine,role:String="peng"){
  settleNoteKeyboard()
  FunctionalUi.login(s,e,role)
 }
 private fun ready(r:DiaryScreenModel,s:Screen){observed=r;try{D14UiFixture.waitUntil("notes page $s"){r.state.value.screen==s&&r.state.value.phase=="READY"}}catch(t:Throwable){C01Fixture.safe("notes-ready-failure.json",JSONObject().put("expected",s.name).put("screen",r.state.value.screen.name).put("phase",r.state.value.phase).put("notice",r.state.value.notice).put("feedback",D14UiFixture.find("page-feedback")?.text?.toString()));D14UiFixture.screenshot("notes-ready-failure");throw t}}
 private fun settleNoteKeyboard(){
  var quiet=0
  D14UiFixture.waitUntil("note keyboard actually hidden and settled"){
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
  if(id.startsWith("note-draft-")&&D14UiFixture.find(id)==null&&D14UiFixture.find("notes-drafts-summary")!=null&&D14UiFixture.visibleText("notes-drafts-summary").contains("展开")){D14UiFixture.click("notes-drafts-summary");D14UiFixture.waitUntil("original draft summary expanded before selecting"){D14UiFixture.visibleText("notes-drafts-summary").contains("收起")}}
  if(!id.startsWith("note-")&&id!="ours-notes"&&id!="notes-more"&&id!="notes-refresh"){settleNoteKeyboard();D14UiFixture.click(id);return}

  var bounds=Rect();var viewport=Rect();var attempts=0;var lastBounds=Rect();var stable=0
  try {
   if(id=="note-save")D14UiFixture.waitUntil("visible note fields durable before save"){observed?.notes?.state?.value?.pending==false}
   settleNoteKeyboard()
   // The chooser owns a separate scrollable modal; editor/list anchors are absent
   // there. Reveal its offscreen row through the existing accessibility scroller
   // before requiring stable physical bounds for the real touch below.
   if(id.startsWith("note-sticker-")){
    fun scrollChooser(n:AccessibilityNodeInfo?):Boolean{if(n==null)return false;if(n.isScrollable&&n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))return true;for(i in 0 until n.childCount)if(scrollChooser(n.getChild(i)))return true;return false}
    D14UiFixture.waitUntil("scroll ready sticker chooser forward to $id",seconds=90){val row=D14UiFixture.find(id);if(row!=null){row.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);true}else{scrollChooser(D14UiFixture.find("review-dialog"));false}}
   }
   D14UiFixture.waitUntil("note control physically in viewport and enabled: $id"){
    val n=D14UiFixture.find(id);n?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    val fresh=D14UiFixture.find(id);bounds=Rect();fresh?.getBoundsInScreen(bounds);viewport=safeBounds()
    val page=D14UiFixture.find("review-dialog")?:D14UiFixture.find("note-editor")?:D14UiFixture.find("notes-screen")?:D14UiFixture.find("ours-screen")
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
   if(id=="ours-notes"||id.startsWith("note-edit-")||id.startsWith("note-preview-full-")){assertTrue("visible notes control accepts standard click",D14UiFixture.find(id)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true);D14UiFixture.instrumentation.waitForIdleSync();return}
   val at=SystemClock.uptimeMillis();for((action,time)in listOf(MotionEvent.ACTION_DOWN to at,MotionEvent.ACTION_UP to at+70)){val note=MotionEvent.obtain(at,time,action,bounds.exactCenterX(),bounds.exactCenterY(),0).apply{source=InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(D14UiFixture.instrumentation.uiAutomation.injectInputEvent(note,true))}finally{note.recycle()}}
  }catch(t:Throwable){val f=observed?.notes?.state?.value;C01Fixture.safe("notes-click-failure-$id.json",JSONObject().put("target",id).put("phase",f?.phase).put("pending",f?.pending).put("leaving",f?.leaving).put("text",f?.text).put("businessDate",f?.businessDate).put("bounds",bounds.toShortString()).put("viewport",viewport.toShortString()).put("enabled",D14UiFixture.find(id)?.isEnabled).put("visible",D14UiFixture.find(id)?.isVisibleToUser));D14UiFixture.screenshot("notes-click-failure-$id");throw t}
 }

 private fun open(r:DiaryScreenModel,id:String?=null,draft:Boolean=false){
  fun tab(tag:String,target:Screen){
   if(r.state.value.screen==target&&r.state.value.phase=="READY")return
   val before=r.state.value.stamp?.nonce;click(tag)
   D14UiFixture.waitUntil("ordinary tab $target completed before next navigation"){r.state.value.stamp?.nonce!=before&&r.state.value.screen==target&&r.state.value.phase=="READY"};ready(r,target)
  }
  tab("nav-stories",Screen.STORIES);tab("nav-ours",Screen.OURS);click("ours-notes");ready(r,Screen.NOTES);if(id!=null){click("note-${if(draft)"draft"else"edit"}-$id");ready(r,Screen.NOTE_EDITOR)}
 }
 private fun saved(r:DiaryScreenModel){D14UiFixture.waitUntil("note acknowledged and returned to its history"){r.notes.state.value.phase=="SAVED"&&r.state.value.screen==Screen.NOTES&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private fun reopen(r:DiaryScreenModel,id:String){ready(r,Screen.NOTES);click("note-edit-$id");ready(r,Screen.NOTE_EDITOR)}
 private fun readPublished(r:DiaryScreenModel,id:String):JSONObject {
  open(r)
  D14UiFixture.waitUntil("history row ready for explicit reading"){!r.state.value.busy&&r.state.value.rows.any{it.optString("id")==id}}
  val row=r.state.value.rows.single{it.optString("id")==id}
  assertFalse("reading the history body is not an edit action",D14UiFixture.find("note-row-$id")?.isClickable==true)
  if(row.opt("contentTruncated")!=false){click("note-preview-full-$id");ready(r,Screen.NOTE_EDITOR);assertEquals("read",r.state.value.filter);return checkNotNull(r.notes.state.value.remote)}
  val body="note-body-$id"
  D14UiFixture.waitUntil("published note body visible in history"){D14UiFixture.find(body)?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.find(body)?.isVisibleToUser==true}
  if(D14UiFixture.find("note-expand-$id")!=null)click("note-expand-$id")
  return row
 }
 private fun closeReading(r:DiaryScreenModel){if(r.state.value.screen==Screen.NOTE_EDITOR)click("note-editor-sheet-close");ready(r,Screen.NOTES)}
 private fun write(r:DiaryScreenModel,text:String,withSticker:Boolean=false):String {
  click("note-new");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text",text)
  if(withSticker){val a=r.state.value.catalogs!!.getJSONArray("stickers");val choice=(0 until a.length()).map{a.getJSONObject(it)}.first{it.optInt("enabled")==1&&it.optString("state")=="ready"};click("note-pick-sticker");click("note-sticker-${choice.getString("id")}");D14UiFixture.waitUntil("actual selected sticker bitmap visible"){D14UiFixture.find("thumbnail-ready-${choice.getString("asset_id")}")!=null};assertEquals(choice.getString("id"),r.notes.state.value.stickerId)}
  click("note-save");saved(r);return r.notes.state.value.id
 }
 @Test fun ordinaryNoteJourney()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);val original="今天也想与你分享一点小事，今晚一起散步吧。";val edited="今天也想与你分享一点小事，晚饭后一起散步吧。";val id=write(r,original,withSticker=true);val sticker=r.notes.state.value.stickerId;D14UiFixture.screenshot("notes-01-peng-sent")
   login(s,e,"ping");r=D14UiFixture.navigator(s);val published=readPublished(r,id);assertEquals(original,published.getString("content"));assertEquals(sticker,published.optString("stickerId"));assertNull(D14UiFixture.find("note-text"));assertNull(D14UiFixture.find("note-delete"));D14UiFixture.screenshot("notes-02-ping-read")
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r,id);D14UiFixture.text("note-text",edited);click("note-save");saved(r);ready(r,Screen.NOTES);assertTrue(r.state.value.rows.any{it.optString("id")==id});D14UiFixture.screenshot("notes-03-peng-history")
   login(s,e,"ping");r=D14UiFixture.navigator(s);open(r);assertTrue(r.state.value.rows.any{it.optString("id")==id&&it.optString("content")==edited});D14UiFixture.screenshot("notes-04-ping-history")
  }
 }
 @Test fun noteReadingAndDraftSummaryAreClear()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);val raw="  写给你的完整原文\n保留末行空白  ";val id=write(r,raw,withSticker=true)
   login(s,e,"ping");r=D14UiFixture.navigator(s);val published=readPublished(r,id);assertEquals(raw,published.getString("content"));settleNoteKeyboard();Thread.sleep(1200);D14UiFixture.screenshot("notes-22-reading-stable");assertNull("read-only note has no disabled input",D14UiFixture.find("note-text"));assertEquals(raw,D14UiFixture.visibleText(if(r.state.value.screen==Screen.NOTE_EDITOR)"note-full-text"else"note-body-$id"))
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text","原稿仍留在本机，不自动发送");settleNoteKeyboard();D14UiFixture.waitUntil("new draft persisted"){!r.notes.state.value.pending};val draft=r.notes.state.value;click("note-editor-sheet-close");ready(r,Screen.NOTES);val before=r.state.value.panel!!.getJSONArray("drafts");assertTrue(before.length()>0);D14UiFixture.screenshot("notes-23-history-collapsed");assertNotNull(D14UiFixture.find("notes-drafts-summary"));assertNull("draft rows collapsed",D14UiFixture.find("note-draft-${draft.id}"));assertTrue(D14UiFixture.visibleText("notes-drafts-summary").contains(before.length().toString()));click("note-draft-${draft.id}");ready(r,Screen.NOTE_EDITOR);assertEquals(draft.text,r.notes.state.value.text);assertNull(r.notes.state.value.frozen);assertNull(r.notes.state.value.revision)
  }
 }
 @Test fun noteConflictReviewUsesCapturedBusinessFields()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);val id=write(r,"原已同步内容");reopen(r,id);val local="  本机修改保留完整空白\n原稿  ";D14UiFixture.text("note-text",local);settleNoteKeyboard()
   login(s,e,"admin");r=D14UiFixture.navigator(s);open(r,id);D14UiFixture.text("note-text","管理员后来维护的已同步内容");click("note-save");saved(r)
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r,id);assertEquals(local,r.notes.state.value.text);click("note-save");D14UiFixture.waitUntil("conflict retains original"){r.notes.state.value.phase=="CONFLICT"};click("note-review");D14UiFixture.waitUntil("actual review dialog"){D14UiFixture.find("review-dialog")!=null};Thread.sleep(500);D14UiFixture.screenshot("notes-24-conflict-stable-early");Thread.sleep(2200);D14UiFixture.screenshot("notes-25-conflict-stable");val shown=r.notes.state.value.remote!!.toString();assertNotNull("business review replaces raw JSON",D14UiFixture.find("note-review-synced"));assertNotNull(D14UiFixture.find("note-review-local"));assertFalse(D14UiFixture.visibleText("review-dialog").contains("\"createdAt\""));assertTrue(D14UiFixture.visibleText("note-review-synced").contains(JSONObject(shown).getString("content")));assertTrue(D14UiFixture.visibleText("note-review-synced").contains(JSONObject(shown).getString("date")));assertTrue(D14UiFixture.visibleText("note-review-local").contains(local));click("note-review-confirm");D14UiFixture.waitUntil("review confirmation unlocks only"){r.notes.state.value.phase=="EDIT"};assertEquals(local,r.notes.state.value.text);assertEquals(JSONObject(shown).getLong("revision"),r.notes.state.value.revision);assertNull(r.notes.state.value.frozen)
  }
 }
 @Test fun twoRolePermissionsAdminConflictAndDeletionRetainOriginal()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);val id=write(r,"权限与核对 b01102");reopen(r,id);assertNull(D14UiFixture.find("note-delete"));val initial=r.notes.state.value.remote!!;D14UiFixture.text("note-text","成员一本机完整原稿 b01102");settleNoteKeyboard()
   login(s,e,"ping");r=D14UiFixture.navigator(s);readPublished(r,id);assertNull(D14UiFixture.find("note-text"));assertNull(D14UiFixture.find("note-delete"));assertNull(D14UiFixture.find("note-edit-$id"));closeReading(r);val bid=write(r,"成员二也可另写一张 b01102");assertNotEquals(id,bid)
   login(s,e,"admin");r=D14UiFixture.navigator(s);open(r);assertNull(D14UiFixture.find("note-new"));click("note-edit-$id");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text","管理员维护 b01102");click("note-save");saved(r);reopen(r,id);for(k in listOf("role","date","createdAt","sequence"))assertEquals(initial.opt(k),r.notes.state.value.remote!!.opt(k));D14UiFixture.screenshot("notes-05-admin-maintained")
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r,id);assertEquals("成员一本机完整原稿 b01102",r.notes.state.value.text);click("note-save");D14UiFixture.waitUntil("note conflict"){r.notes.state.value.phase=="CONFLICT"};val frozen=r.notes.state.value.frozen;assertNotNull(frozen);click("note-review");D14UiFixture.screenshot("notes-06-full-conflict");click("note-review-confirm");D14UiFixture.waitUntil("review unlocks only"){r.notes.state.value.phase=="EDIT"};assertNull(r.notes.state.value.frozen);click("note-save");saved(r);reopen(r,id);D14UiFixture.text("note-text","被删除后也保留的本机原稿 b01102");settleNoteKeyboard()
   login(s,e,"admin");r=D14UiFixture.navigator(s);open(r,id);click("note-delete");click("note-delete-confirm");D14UiFixture.waitUntil("admin delete acknowledged and returned to history"){r.notes.state.value.phase=="DELETED"&&r.state.value.screen==Screen.NOTES&&r.state.value.phase=="READY"&&!r.state.value.busy};ready(r,Screen.NOTES);assertFalse(r.state.value.rows.any{it.optString("id")==id});D14UiFixture.screenshot("notes-07-admin-deleted")
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r,id,draft=true);click("note-save");D14UiFixture.waitUntil("deleted conflict retained"){r.notes.state.value.phase=="CONFLICT"&&r.notes.state.value.remote?.isNull("deletedAt")==false};assertEquals("被删除后也保留的本机原稿 b01102",r.notes.state.value.text);click("note-review");D14UiFixture.screenshot("notes-08-deleted-review");click("note-review-confirm");D14UiFixture.waitUntil("explicit copy is new local draft"){r.notes.state.value.id!=id&&r.notes.state.value.phase=="EDIT"};assertNull(r.notes.state.value.revision);assertNull(r.notes.state.value.frozen);click("note-save");saved(r)
  }
 }
 @Test fun adminHistoricalMaintenanceKeepsIdentity()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"admin");val r=D14UiFixture.navigator(s);open(r);val old=r.state.value.rows.firstOrNull{it.optString("date")!=r.notes.today.value&&it.optBoolean("canEdit")}?:throw AssertionError("private fixture must include an editable historical note");val id=old.getString("id");click("note-edit-$id");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text",r.notes.state.value.text+" 历史维护 b01103");click("note-save");saved(r);reopen(r,id);for(k in listOf("role","date","createdAt","sequence"))assertEquals(old.opt(k),r.notes.state.value.remote!!.opt(k));D14UiFixture.screenshot("notes-09-historical-maintenance")}
 }
 @Test fun lostResponseRetriesOriginalRequestAfterRestart()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val chain="b01104";D14UiFixture.launch().use{s->login(s,e);var r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text","原操作重试 $chain");settleNoteKeyboard();D14UiFixture.waitUntil("input durable"){!r.notes.state.value.pending}
   C01Fixture.safe("notes-loss-request.json",JSONObject().put("chain",chain).put("noteId",r.notes.state.value.id));C01Fixture.waitFor("notes-loss-ready");click("note-save");D14UiFixture.waitUntil("lost response retained original"){val f=r.notes.state.value;f.phase=="PENDING"&&f.frozen!=null&&!f.pending&&f.message.contains("未确认")};val frozen=r.notes.state.value.frozen!!;val operationId=JSONObject(frozen).getString("operationId");C01Fixture.safe("notes-loss-received.json",JSONObject().put("chain",chain).put("noteId",r.notes.state.value.id).put("operationId",operationId));D14UiFixture.screenshot("notes-10-original-unconfirmed");C01Fixture.waitFor("notes-loss-online-ready");s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.NOTE_EDITOR);assertEquals(frozen,r.notes.state.value.frozen);click("note-save");saved(r);assertEquals(1L,r.notes.state.value.revision);C01Fixture.safe("notes-loss-result.json",JSONObject().put("chain",chain).put("operationId",operationId).put("fixedBodyAfterRestart",true).put("revision",r.notes.state.value.revision));D14UiFixture.screenshot("notes-11-original-ack")
  }
 }
 @Test fun crossDayRetainsOriginalAndRequiresExplicitNewDraft()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val chain="b01105";D14UiFixture.launch().use{s->login(s,e);var r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text","跨日保留原文 $chain");settleNoteKeyboard();D14UiFixture.waitUntil("old draft durable"){!r.notes.state.value.pending};val original=r.notes.state.value;C01Fixture.safe("notes-day-request.json",JSONObject().put("chain",chain).put("draftDate",original.businessDate).put("noteId",original.id));C01Fixture.waitFor("notes-day-advanced");click("note-save");D14UiFixture.waitUntil("day changed retains old request"){r.notes.state.value.phase=="DAY_CHANGED"};assertEquals(original.text,r.notes.state.value.text);assertEquals(original.businessDate,r.notes.state.value.businessDate);val frozen=r.notes.state.value.frozen;assertNotNull(frozen);D14UiFixture.screenshot("notes-12-old-context-retained");click("note-write-today");D14UiFixture.waitUntil("explicitly chosen new draft finished opening"){r.state.value.screen==Screen.NOTE_EDITOR&&r.state.value.phase=="READY"&&r.notes.state.value.id!=original.id};assertNotEquals(original.id,r.notes.state.value.id);assertNotEquals(original.businessDate,r.notes.state.value.businessDate);assertNull(r.notes.state.value.frozen);assertEquals("",r.notes.state.value.text);click("note-editor-sheet-close");ready(r,Screen.NOTES);click("note-draft-${original.id}");ready(r,Screen.NOTE_EDITOR);assertEquals(original.text,r.notes.state.value.text);assertEquals(frozen,r.notes.state.value.frozen);C01Fixture.safe("notes-day-result.json",JSONObject().put("chain",chain).put("oldId",original.id).put("oldDate",original.businessDate).put("retained",true).put("explicitNewDraftOnly",true))
  }
 }
 @Test fun pendingInputFlushesBeforeBackAndRecreate()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val first=AtomicBoolean(true);D14UiFixture.launch().use{s->login(s,e);var r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR);val id=r.notes.state.value.id;val p=r.state.value.stamp!!;NoteFormRuntimeProbe.beforePersist={if(first.compareAndSet(true,false)){entered.complete(Unit);release.await()}}
   try{D14UiFixture.text("note-text","快速输入第一段");D14UiFixture.waitUntil("persistence paused"){entered.isCompleted};D14UiFixture.text("note-text","  快速输入完整末段 b01106  ");val expected=r.notes.state.value.text;assertTrue(r.notes.state.value.pending);settleNoteKeyboard();click("page-back");D14UiFixture.waitUntil("flush blocks leaving"){r.notes.state.value.leaving};assertEquals(p.nonce,r.state.value.stamp!!.nonce);release.complete(Unit);ready(r,Screen.NOTES);click("note-draft-$id");ready(r,Screen.NOTE_EDITOR);assertEquals(expected,r.notes.state.value.text);s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.NOTE_EDITOR);assertEquals(expected,r.notes.state.value.text);assertNull(r.notes.state.value.frozen)}finally{release.complete(Unit);NoteFormRuntimeProbe.beforePersist=null}
  }
 }
 @Test fun graphemeLimitAndRawWhitespaceSurviveExplicitSend()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR)
   val over="中".repeat(5001);D14UiFixture.text("note-text",over);settleNoteKeyboard();D14UiFixture.waitUntil("5001 input retained durable"){!r.notes.state.value.pending};assertEquals(over,r.notes.state.value.text);assertFalse(D14UiFixture.find("note-save")!!.isEnabled)
   val allowed="中".repeat(5000);D14UiFixture.text("note-text",allowed);click("note-save");saved(r);val id=r.notes.state.value.id;reopen(r,id);assertEquals(allowed,r.notes.state.value.text)
   val composed="e\u0301".repeat(5000);D14UiFixture.text("note-text",composed);click("note-save");saved(r);reopen(r,id);assertEquals(composed,r.notes.state.value.text)
   val raw="  b01107 原文与换行\n\n保留  ";D14UiFixture.text("note-text",raw);click("note-save");saved(r);reopen(r,id);assertEquals(raw,r.notes.state.value.text);D14UiFixture.screenshot("notes-13-raw-whitespace")
  }
 }
 @Test fun logoutAndOtherRoleCannotConsumeOriginalLocalDraft()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text","仅原账号保留的未发送原稿 b01108");settleNoteKeyboard();val id=r.notes.state.value.id;val expected=r.notes.state.value.text
   login(s,e,"ping");r=D14UiFixture.navigator(s);open(r);assertFalse(r.state.value.panel!!.getJSONArray("drafts").let{a->(0 until a.length()).any{a.getJSONObject(it).optString("id")==id}});assertFalse(r.state.value.rows.any{it.optString("id")==id})
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r,id,draft=true);assertEquals(expected,r.notes.state.value.text);assertNull(r.notes.state.value.frozen);assertNull(r.notes.state.value.revision);D14UiFixture.screenshot("notes-14-original-account-draft")
  }
 }

 @Test fun acknowledgedFormRetiresWhileUnsentOriginalRemains()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e);val r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text","未发送原稿必须保留 b01109");settleNoteKeyboard();D14UiFixture.waitUntil("other original durable"){!r.notes.state.value.pending};val original=r.notes.state.value;click("note-editor-sheet-close");ready(r,Screen.NOTES)
   val sent=write(r,"明确发送后不在原稿缓存堆积 b01109");assertEquals("SAVED",r.notes.state.value.phase);val p=r.state.value.stamp!!;val raw=e.readPageCache(p.scope,"notes-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}");val forms=JSONObject(checkNotNull(raw));assertFalse("ACKed form retired from encrypted PageCache map",forms.has(sent));assertTrue("unfinished other form retained",forms.has(original.id));val retained=forms.getJSONObject(original.id);assertEquals(original.text,retained.getString("text"));assertEquals(original.businessDate,retained.getString("businessDate"));assertEquals("EDIT",retained.getString("phase"));assertTrue(retained.isNull("frozen"));D14UiFixture.screenshot("notes-15-ack-retired-original-retained")
  }
 }

 @Test fun forcedSessionExpiryRetainsOriginalRequest()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text","身份失效仍保留原请求 b01117");settleNoteKeyboard();D14UiFixture.waitUntil("auth draft durable"){!r.notes.state.value.pending};val original=r.notes.state.value;val scope=r.state.value.stamp!!.scope
   C01Fixture.safe("notes-auth-request.json",JSONObject().put("noteId",original.id).put("deviceId",scope.deviceId));C01Fixture.waitFor("notes-auth-expired");click("note-save")
   D14UiFixture.waitUntil("401 invalidates only current session and preserves note request"){e.state.value.accountKey==null&&r.notes.state.value.phase=="AUTH_REQUIRED"&&r.notes.state.value.frozen!=null};val frozen=r.notes.state.value.frozen!!;val envelope=JSONObject(frozen);val operationId=envelope.getString("operationId");assertEquals(scope.deviceId,envelope.getString("deviceId"));assertEquals(scope.datasetEpoch,envelope.getString("datasetEpoch"));assertEquals(original.id,envelope.getJSONObject("payload").getString("noteId"));assertEquals(original.text,envelope.getJSONObject("payload").getString("content"));assertEquals(original.businessDate,envelope.getJSONObject("payload").getString("businessDate"));D14UiFixture.screenshot("notes-16-expired-original-retained")
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(r,original.id,draft=true);assertEquals("peng",r.state.value.stamp!!.scope.accountKey);assertEquals(original.id,r.notes.state.value.id);assertEquals(original.text,r.notes.state.value.text);assertEquals(original.businessDate,r.notes.state.value.businessDate);assertEquals(frozen,r.notes.state.value.frozen);assertEquals(operationId,JSONObject(r.notes.state.value.frozen!!).getString("operationId"));assertNull(r.notes.state.value.revision);click("note-save");saved(r);assertEquals(1L,r.notes.state.value.revision);C01Fixture.safe("notes-auth-result.json",JSONObject().put("noteId",original.id).put("operationId",operationId).put("originalBodyRetained",true).put("revision",r.notes.state.value.revision));D14UiFixture.screenshot("notes-17-explicit-retry-after-login")
  }
 }
 private fun coldChain(){assertEquals("Both cold-process phases require the same stable C01 marker prefix","b01118",androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("chainId"))}
 @Test fun coldProcessSeedDraft()=runBlocking {
  coldChain();val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->login(s,e,"peng");val r=D14UiFixture.navigator(s);open(r);click("note-new");ready(r,Screen.NOTE_EDITOR);D14UiFixture.text("note-text","  冷进程仍保留原日期与原文 b01118\n末行  ");settleNoteKeyboard();D14UiFixture.waitUntil("cold seed input durable"){!r.notes.state.value.pending};val original=r.notes.state.value;assertNull(original.frozen);assertNull(original.revision);click("note-editor-sheet-close");ready(r,Screen.NOTES);C01Fixture.safe("notes-cold-seed.json",JSONObject().put("id",original.id).put("text",original.text).put("date",original.businessDate));D14UiFixture.screenshot("notes-18-cold-seed-durable")}
 }
 @Test fun coldProcessRestoresDraft()=runBlocking {
  coldChain();val original=JSONObject(C01Fixture.file("notes-cold-seed.json").readText());val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->login(s,e,"peng");val r=D14UiFixture.navigator(s);open(r,original.getString("id"),draft=true);val restored=r.notes.state.value;assertEquals(original.getString("id"),restored.id);assertEquals(original.getString("text"),restored.text);assertEquals(original.getString("date"),restored.businessDate);assertEquals("peng",r.state.value.stamp!!.scope.accountKey);assertNull(restored.frozen);assertNull(restored.revision);assertFalse(r.notes.state.value.pending);C01Fixture.safe("notes-cold-result.json",JSONObject().put("id",restored.id).put("text",restored.text).put("date",restored.businessDate).put("restoredUnsent",true));D14UiFixture.screenshot("notes-19-cold-restored-original")}
 }

 @Test fun historyPagingKeepsServiceOrderAndOpensCompleteOriginal()=runBlocking {
  val fixture=JSONObject(C01Fixture.file("notes-history-fixture.json").readText());val expected=fixture.getJSONArray("ids").let{a->(0 until a.length()).map{a.getString(it)}};assertTrue("host must seed more than twenty actual service notes",expected.size>20);val fullId=fixture.getString("fullId");val fullText=fixture.getString("fullText");assertEquals(5000,fullText.codePointCount(0,fullText.length))
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");val r=D14UiFixture.navigator(s);open(r);click("notes-refresh");D14UiFixture.waitUntil("first history page loaded"){!r.state.value.busy&&r.state.value.rows.size==20}
   fun ids()=r.state.value.rows.map{it.getString("id")}
   assertEquals(expected.take(20),ids());assertTrue(r.state.value.panel!!.optString("nextCursor").isNotBlank())
   while(fullId !in ids()){val count=r.state.value.rows.size;assertTrue("full original must be reachable through service cursors",r.state.value.panel!!.optString("nextCursor").let{it.isNotBlank()&&it!="null"});click("notes-more");D14UiFixture.waitUntil("more history appended without duplicate IDs"){!r.state.value.busy&&r.state.value.rows.size>count};assertEquals(expected.take(r.state.value.rows.size),ids());assertEquals(ids().distinct(),ids())}
   val selected=r.state.value.rows.single{it.getString("id")==fullId};assertTrue(selected.getBoolean("contentTruncated"));assertTrue(selected.getString("content").length<fullText.length);val retainedIds=ids();val retainedCursor=r.state.value.panel!!.opt("nextCursor");click("note-preview-full-$fullId");ready(r,Screen.NOTE_EDITOR);assertEquals("read",r.state.value.filter);assertNull(D14UiFixture.find("note-text"));assertNull(D14UiFixture.find("note-save"));assertEquals(fullText,r.notes.state.value.text);assertEquals(fullText,r.notes.state.value.remote!!.getString("content"));assertFalse(r.notes.state.value.pending);D14UiFixture.screenshot("notes-20-full-paged-original");click("page-back");ready(r,Screen.NOTES);assertEquals(retainedIds,ids());assertEquals(retainedCursor,r.state.value.panel!!.opt("nextCursor"));assertEquals(selected.getString("content"),r.state.value.rows.single{it.getString("id")==fullId}.getString("content"));D14UiFixture.screenshot("notes-21-paged-history-return");C01Fixture.safe("notes-history-result.json",JSONObject().put("fullId",fullId).put("loadedCount",ids().size).put("serviceOrderRetained",true).put("detailFullLength",fullText.length).put("backRetainedPages",true))
  }
 }

}
