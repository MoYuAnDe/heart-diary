package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.InputDevice
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class StoryReadingUiTest {
 private fun settleCalendarKeyboard(){
  var quiet=0
  D14UiFixture.waitUntil("calendar keyboard really hidden"){
   D14UiFixture.find("hide-keyboard")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   var shown=false
   D14UiFixture.instrumentation.runOnMainSync{
    val a=androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
    if(a!=null){a.currentFocus?.clearFocus();a.window.insetsController?.hide(android.view.WindowInsets.Type.ime());shown=a.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true}
   }
   D14UiFixture.instrumentation.waitForIdleSync()
   val window=D14UiFixture.instrumentation.uiAutomation.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD}
   quiet=if(!shown&&!window)quiet+1 else 0;quiet>=3
  }
 }
 @Test fun calendarWriterDoesNotCoverDatesAndReturnKeepsSelection()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->FunctionalUi.login(s,e);val r=D14UiFixture.navigator(s);val label=UUID.randomUUID().toString().take(6);val ids=seed(e,label);refresh(r);query(label);D14UiFixture.waitUntil("calendar filter durable"){r.state.value.filter==label};settleCalendarKeyboard()
   if(r.state.value.reading.favoritesOnly)click("stories-favorites")
   month("2024-02");click("stories-calendar-mode");D14UiFixture.waitUntil("calendar mode"){r.state.value.reading.calendar};D14UiFixture.instrumentation.waitForIdleSync()
   val writer=Rect();D14UiFixture.node("new-draft").getBoundsInScreen(writer)
   val cells=JSONArray();var overlap=false
   for(i in 1..29){val n=D14UiFixture.find("calendar-2024-02-"+i.toString().padStart(2,'0'));val b=Rect();n?.getBoundsInScreen(b);if(n?.isVisibleToUser==true&&!b.isEmpty){val hit=Rect.intersects(writer,b);overlap=overlap||hit;cells.put(JSONObject().put("day",i).put("bounds",b.toShortString()).put("overlap",hit))}}
   C01Fixture.safe("reading-calendar-writer-bounds.json",JSONObject().put("writer",writer.toShortString()).put("cells",cells).put("overlap",overlap));D14UiFixture.screenshot("reading-11-calendar-write-area")
   assertTrue("actual calendar dates visible before any scrolling",cells.length()>0);assertFalse("write diary action must never cover a visible calendar date",overlap)
   day(r,"2024-02-08")
   val density=C01Fixture.context.resources.displayMetrics.density;val central=Rect();D14UiFixture.node("calendar-2024-02-08").getBoundsInScreen(central);assertTrue("date touch width remains 48dp",central.width()/density>=48f);assertTrue("date touch height remains 48dp",central.height()/density>=48f)
   day(r,"2024-02-29");D14UiFixture.waitUntil("same day multiple stories"){displayed(r).map{it.id}.toSet()==ids.slice(2..3).toSet()};D14UiFixture.screenshot("reading-12-same-day-multiple")
   click("entry-row-${ids[3]}");ready(r,Screen.DETAIL);assertEquals(ids[3],r.state.value.id);click("page-back");ready(r,Screen.STORIES);assertEquals("2024-02-29",r.state.value.reading.day);assertEquals("2024-02",r.state.value.reading.month);assertEquals(label,r.state.value.filter)
   click("calendar-next");D14UiFixture.waitUntil("month switches without moving write action over grid"){r.state.value.reading.month=="2024-03"};click("calendar-previous");D14UiFixture.waitUntil("month returns"){r.state.value.reading.month=="2024-02"};D14UiFixture.screenshot("reading-13-calendar-return")
  }
 }
 private fun ready(r:DiaryScreenModel,screen:Screen){D14UiFixture.waitUntil("reading page $screen"){r.state.value.screen==screen&&r.state.value.phase=="READY"}}
 private fun click(id:String)=D14UiFixture.click(id)
 private fun query(value:String){D14UiFixture.node("story-search");D14UiFixture.instrumentation.waitForIdleSync();D14UiFixture.text("story-filter",value)}
 private fun refresh(r:DiaryScreenModel){val before=r.state.value.stamp!!.nonce;click("stories-refresh");D14UiFixture.waitUntil("fresh actual story GET"){r.state.value.stamp?.nonce!=before&&r.state.value.phase=="READY"&&r.state.value.stamp?.let{r.current(it)}==true}}
 private fun observed(r:DiaryScreenModel,label:String){val p=r.state.value;C01Fixture.safe("reading-observed-$label.json",JSONObject().put("phase",p.phase).put("current",p.stamp?.let{r.current(it)}).put("selection",StoryReadingPolicy.encode(p.reading)).put("filter",p.filter).put("rows",p.rows.size).put("displayed",JSONArray(displayed(r).map{it.id})));D14UiFixture.screenshot("reading-observed-$label")}
 private fun month(value:String){
  click("stories-month");Thread.sleep(500);val label=if(value=="all")"全部月份"else value.replace("-","年")+"月"
  fun find(n:AccessibilityNodeInfo?,wanted:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo?{if(n==null)return null;if(wanted(n))return n;for(i in 0 until n.childCount)find(n.getChild(i),wanted)?.let{return it};return null}
  var item:AccessibilityNodeInfo?=null
  D14UiFixture.waitUntil("ordinary month menu $label"){
   val roots=D14UiFixture.instrumentation.uiAutomation.windows.sortedByDescending{it.layer}.mapNotNull{it.root}.filter{it.packageName?.toString()==C01Fixture.context.packageName}
   item=roots.firstNotNullOfOrNull{find(it){n->n.text?.toString()==label}}
   if(item!=null)true else{val menu=roots.firstOrNull{find(it){n->n.viewIdResourceName?.contains("month-")==true}!=null};if(menu!=null)find(menu){it.isScrollable}?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);false}
  }
  val n=item!!;n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);var at:AccessibilityNodeInfo?=n;var done=false;while(at!=null&&!done){done=at.performAction(AccessibilityNodeInfo.ACTION_CLICK);at=at.parent};assertTrue(done);Thread.sleep(350)
 }
 private fun day(r:DiaryScreenModel,date:String):Int{
  settleCalendarKeyboard()
  val id="calendar-$date";var bounds=Rect();var last=Rect();var stable=0;val density=C01Fixture.context.resources.displayMetrics.density
  D14UiFixture.waitUntil("date physically inside reading viewport $date"){
   var n=D14UiFixture.find(id)
   if(n==null){D14UiFixture.node(id).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(600);n=D14UiFixture.find(id)}
   val list=D14UiFixture.node("stories-list");val viewport=Rect();list.getBoundsInScreen(viewport);val bar=Rect();D14UiFixture.find("nav-stories")?.getBoundsInScreen(bar);if(!bar.isEmpty&&bar.top>viewport.top)viewport.bottom=minOf(viewport.bottom,bar.top);bounds=Rect();n?.getBoundsInScreen(bounds);val writeButton=Rect();D14UiFixture.find("new-draft")?.getBoundsInScreen(writeButton)
   if(n!=null&&n.isVisibleToUser&&bounds.width()/density>=48f&&bounds.height()/density>=48f&&viewport.contains(bounds)&&!writeButton.contains(bounds.centerX(),bounds.centerY())){stable=if(bounds==last)stable+1 else 1;last=Rect(bounds);stable>=2}
   else {stable=0;list.performAction(if(!bounds.isEmpty&&bounds.top<viewport.top)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(600);false}
  }
  val before=r.state.value.scroll;val t=SystemClock.uptimeMillis();for((action,time)in listOf(MotionEvent.ACTION_DOWN to t,MotionEvent.ACTION_UP to t+70)){val event=MotionEvent.obtain(t,time,action,bounds.exactCenterX(),bounds.exactCenterY(),0).apply{source=InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(D14UiFixture.instrumentation.uiAutomation.injectInputEvent(event,true))}finally{event.recycle()}}
  D14UiFixture.waitUntil("ordinary calendar tap selects $date"){r.state.value.reading.day==date};Thread.sleep(350);return before
 }
 private fun displayed(r:DiaryScreenModel)=StoryReadingPolicy.select(r.state.value.rows.map{ReadingRow(it.getString("id"),it.opt("date") as? String,it.optBoolean("favorite"),it.optString("text"))},r.state.value.reading,r.state.value.filter)
 private suspend fun seed(e:LabEngine,label:String):List<String>{
  val a=e.db.sessions().account("peng")!!;val ids=mutableListOf<String>()
  val cases=listOf(Triple("2023-12-31","一起跨年，记住这一刻",true),Triple("2024-01-01","新年的第一杯热茶",false),Triple("2024-02-29","四年一次的二月，散步看花",true),Triple("2024-02-29","同一天的另一篇：晚饭后看电影",false),Triple("2025-03-02","春天又到了，窗边的新叶",true))
  for((date,text,favorite)in cases){val id=UUID.randomUUID().toString();val wire=JSONObject().put("apiVersion",2).put("operationId",UUID.randomUUID().toString()).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",D13Fixture.fields("【阅读示例 $label】$text").put("date",date).put("favorite",favorite).put("memorial",false).put("mood",JSONObject.NULL).put("why","").put("entryId",id).put("photos",JSONArray()).put("expectedOrderRevision",0));assertEquals(200,e.api.call("PUT","/api/v2/entries/$id",e.sessions.token(a),wire.toString()).status);ids.add(id)}
  C01Fixture.safe("reading-$label-fixture.json",JSONObject().put("syntheticOnly",true).put("createdThroughActualApi",true).put("ids",JSONArray(ids)));return ids
 }
 @Test fun ordinaryMonthFavoritesCalendarAndReturn()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e);val r=D14UiFixture.navigator(s);val label=UUID.randomUUID().toString().take(6);val ids=seed(e,label);refresh(r);if(r.state.value.reading.favoritesOnly){click("stories-favorites");D14UiFixture.waitUntil("start with all stories"){!r.state.value.reading.favoritesOnly}};query(label);D14UiFixture.waitUntil("query persisted"){r.state.value.filter==label};Thread.sleep(400);FunctionalUi.hideIme(s)
   month("2024-02");observed(r,"month");D14UiFixture.waitUntil("both real leap-day stories"){displayed(r).map{it.id}.toSet()==ids.slice(2..3).toSet()};D14UiFixture.screenshot("reading-01-month")
   click("stories-favorites");D14UiFixture.waitUntil("favorite subset"){displayed(r).map{it.id}==listOf(ids[2])};D14UiFixture.screenshot("reading-02-favorites");click("stories-favorites")
   click("stories-calendar-mode");D14UiFixture.waitUntil("rapid mode switch preserves the just-cleared favorite filter"){r.state.value.reading.calendar&&!r.state.value.reading.favoritesOnly};day(r,"2024-02-28");D14UiFixture.waitUntil("real empty day"){displayed(r).isEmpty()&&r.state.value.reading.day=="2024-02-28"};assertNotNull(D14UiFixture.node("reading-empty"));D14UiFixture.screenshot("reading-03-empty-day")
   day(r,"2024-02-29");D14UiFixture.waitUntil("same day two entries"){displayed(r).size==2};D14UiFixture.screenshot("reading-04-leap-day")
   D14UiFixture.node("entry-row-${ids[3]}").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);Thread.sleep(600);val scroll=r.state.value.scroll;assertTrue("real reading list scrolled",scroll>0);val selection=r.state.value.reading;click("entry-row-${ids[3]}");ready(r,Screen.DETAIL);assertEquals(ids[3],r.state.value.id);click("page-back");ready(r,Screen.STORIES);D14UiFixture.waitUntil("scroll restored after detail"){kotlin.math.abs(r.state.value.scroll-scroll)<=2};assertEquals(selection,r.state.value.reading);assertEquals(label,r.state.value.filter)
   month("2023-12");day(r,"2023-12-31");assertEquals(listOf(ids[0]),displayed(r).map{it.id});click("calendar-next");D14UiFixture.waitUntil("cross-year January"){r.state.value.reading.month=="2024-01"};day(r,"2024-01-01");assertEquals(listOf(ids[1]),displayed(r).map{it.id});D14UiFixture.screenshot("reading-05-new-year")
   C01Fixture.safe("reading-calendar-result.json",JSONObject().put("ordinaryControls",true).put("months",3).put("sameDayMultiple",true).put("emptyDay",true).put("leapDay",true).put("crossYear",true).put("detailReturnSelection",true).put("restoredScroll",scroll))
  }
 }
 @Test fun editingDateFavoriteDeleteAndRestoreRefreshReading()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e);val r=D14UiFixture.navigator(s);val label=UUID.randomUUID().toString().take(6);val ids=seed(e,label);refresh(r);query(label);D14UiFixture.waitUntil("query persisted"){r.state.value.filter==label};Thread.sleep(400);FunctionalUi.hideIme(s);click("stories-list-mode");month("2024-02");if(r.state.value.reading.favoritesOnly)click("stories-favorites")
   click("entry-row-${ids[3]}");ready(r,Screen.DETAIL);click("detail-edit");ready(r,Screen.EDITOR);click("metadata-toggle");D14UiFixture.text("editor-date","2024-03-01");FunctionalUi.hideIme(s);click("editor-favorite");D14UiFixture.waitUntil("visible fields stored"){!r.state.value.formPending&&r.state.value.editor!!.fields.getBoolean("favorite")};click("submit");D14UiFixture.waitUntil("date/favorite acknowledged",30){r.state.value.editor?.operation?.state=="ACK"};click("page-back");ready(r,Screen.DETAIL);click("page-back");ready(r,Screen.STORIES);assertEquals(listOf(ids[2]),displayed(r).map{it.id});month("2024-03");click("stories-favorites");D14UiFixture.waitUntil("modified date in new month and favorite filter"){displayed(r).map{it.id}==listOf(ids[3])};D14UiFixture.screenshot("reading-06-date-favorite")
   click("entry-row-${ids[3]}");ready(r,Screen.DETAIL);click("entry-delete");click("change-confirm");ready(r,Screen.TRASH);click("nav-stories");ready(r,Screen.STORIES);query(label);D14UiFixture.waitUntil("query persisted"){r.state.value.filter==label};Thread.sleep(400);FunctionalUi.hideIme(s);D14UiFixture.waitUntil("deleted absent from reading"){displayed(r).isEmpty()};click("nav-trash");ready(r,Screen.TRASH);click("entry-row-${ids[3]}");ready(r,Screen.TRASH);click("restore-entry");click("change-confirm");ready(r,Screen.DETAIL);click("nav-stories");ready(r,Screen.STORIES);query(label);D14UiFixture.waitUntil("query persisted"){r.state.value.filter==label};Thread.sleep(400);FunctionalUi.hideIme(s);D14UiFixture.waitUntil("restored favorite back in month"){displayed(r).map{it.id}==listOf(ids[3])};click("stories-calendar-mode");day(r,"2024-03-01");D14UiFixture.screenshot("reading-07-restored")
   C01Fixture.safe("reading-mutations-result.json",JSONObject().put("ordinaryDateEdit",true).put("ordinaryFavoriteEdit",true).put("newMonthConsistent",true).put("ordinaryDeleteRestore",true).put("calendarConsistent",true).put("entryId",ids[3]))
  }
 }
 @Test fun unknownDateIsReadableAndNetworkFailureIsNotEmpty()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e);val r=D14UiFixture.navigator(s);month("all");if(r.state.value.reading.favoritesOnly)click("stories-favorites");if(D14UiFixture.find("story-filter")!=null){query("");FunctionalUi.hideIme(s)};click("stories-unknown");D14UiFixture.waitUntil("explicit unknown dates"){displayed(r).any{it.id=="reading-unknown-2bd811"}};D14UiFixture.screenshot("reading-08-unknown");click("entry-row-reading-unknown-2bd811");ready(r,Screen.DETAIL);click("page-back");ready(r,Screen.STORIES)
   C01Fixture.safe("reading-offline-request.json",JSONObject().put("ready",true));C01Fixture.waitFor("reading-offline-ready");click("stories-refresh");D14UiFixture.waitUntil("real read failure distinct from empty"){r.state.value.phase=="NETWORK_ERROR"};assertNull(D14UiFixture.find("reading-empty"));assertNotNull(D14UiFixture.find("page-error"));D14UiFixture.screenshot("reading-09-read-failed");C01Fixture.safe("reading-online-request.json",JSONObject().put("ready",true));C01Fixture.waitFor("reading-online-ready");FunctionalUi.textButton("重试读取");ready(r,Screen.STORIES);assertTrue(r.state.value.reading.unknownOnly);assertTrue(displayed(r).any{it.id=="reading-unknown-2bd811"});C01Fixture.safe("reading-failure-result.json",JSONObject().put("unknownDateKept",true).put("realTransportFailure",true).put("failureNotEmpty",true).put("retryPreservesSelection",true))
  }
 }
 @Test fun selectingCurrentModePreservesVisibleScroll()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e);val r=D14UiFixture.navigator(s);month("all");query("");Thread.sleep(400);FunctionalUi.hideIme(s);if(r.state.value.reading.favoritesOnly)click("stories-favorites");D14UiFixture.node("stories-list").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);D14UiFixture.waitUntil("list really scrolled"){r.state.value.scroll>0};Thread.sleep(400);val before=r.state.value.scroll;click("stories-list-mode");Thread.sleep(400);assertEquals("same-mode click must preserve the visible scroll record",before,r.state.value.scroll);C01Fixture.safe("reading-same-mode.json",JSONObject().put("preserved",true).put("scroll",before))
  }
 }

 @Test fun ordinaryReadingPresentation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e);var r=D14UiFixture.navigator(s)
   click("nav-home");ready(r,Screen.HOME);Thread.sleep(1500);D14UiFixture.screenshot("reading-home-compact")
   click("nav-stories");ready(r,Screen.STORIES);query("");Thread.sleep(400);FunctionalUi.hideIme(s);if(D14UiFixture.find("story-filter")!=null)click("story-search");month("2024-02");click("stories-list-mode");if(r.state.value.reading.favoritesOnly)click("stories-favorites");Thread.sleep(1500);D14UiFixture.screenshot("reading-month-presentation")
   click("stories-favorites");Thread.sleep(1500);assertTrue(displayed(r).all{it.favorite});D14UiFixture.screenshot("reading-favorites-presentation");click("stories-favorites");click("stories-calendar-mode");day(r,"2024-02-29");Thread.sleep(1500);D14UiFixture.screenshot("reading-calendar-presentation")
   val id=displayed(r).first().id;D14UiFixture.node("entry-row-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);Thread.sleep(1500);D14UiFixture.screenshot("reading-day-stories-presentation");click("entry-row-$id");ready(r,Screen.DETAIL);Thread.sleep(1500);D14UiFixture.screenshot("reading-detail-presentation");click("page-back");ready(r,Screen.STORIES);assertEquals("2024-02-29",r.state.value.reading.day)
   s.onActivity{it.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE};Thread.sleep(1300);r=D14UiFixture.navigator(s);ready(r,Screen.STORIES);assertEquals("2024-02-29",r.state.value.reading.day);D14UiFixture.screenshot("reading-landscape")
   s.onActivity{it.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT};Thread.sleep(1300);r=D14UiFixture.navigator(s);ready(r,Screen.STORIES);assertEquals("2024-02-29",r.state.value.reading.day);C01Fixture.safe("reading-presentation.json",JSONObject().put("actualUi",true).put("existingSyntheticData",true).put("noSaveOrSeed",true).put("rotationKeepsSelection",true))
  }
 }

 @Test fun choosingDayKeepsTheVisibleDateInPlace()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e);val r=D14UiFixture.navigator(s);query("");Thread.sleep(400);FunctionalUi.hideIme(s);month("all");month("2024-02");if(r.state.value.reading.favoritesOnly)click("stories-favorites");click("stories-calendar-mode");val before=day(r,"2024-02-29");assertTrue("the last week needed a real scroll",before>0);assertEquals("selecting a day must not jump away from the visible date",before,r.state.value.scroll);assertTrue(displayed(r).isNotEmpty());assertTrue(D14UiFixture.find("calendar-2024-02-29")?.isVisibleToUser==true);D14UiFixture.screenshot("reading-date-kept-visible");C01Fixture.safe("reading-visible-date.json",JSONObject().put("physicalTap",true).put("scrollBefore",before).put("scrollAfter",r.state.value.scroll).put("dateVisible",true).put("actualStories",displayed(r).size))
  }
 }

}
