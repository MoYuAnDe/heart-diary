package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

/** Actual App routes and controls only. No setContent, direct repository mutation or service calls. */
class NativeDate1030UiTest {
 private fun marker(kind:String)="1030 日期 UI 合成 $kind ${UUID.randomUUID().toString().take(8)}"
 private fun ready(r:DiaryScreenModel,screen:Screen){D14UiFixture.waitUntil("actual $screen ready",40){r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private fun nav(r:DiaryScreenModel,tag:String,screen:Screen){Polish30Ui.nav(r,tag,screen);ready(r,screen)}
 private fun ours(r:DiaryScreenModel){if(r.state.value.screen!=Screen.OURS){
  if(Polish30Ui.fresh("nav-ours")==null)Polish30Ui.tap("account-menu")
  nav(r,"nav-ours",Screen.OURS)
 }}
 private fun cancel(tag:String){Polish30Ui.tap(tag);assertNotNull(D14UiFixture.node("$tag-dialog"));Polish30Ui.tap("$tag-cancel");D14UiFixture.waitUntil("cancel closes selector"){Polish30Ui.fresh("$tag-dialog")==null}}
 private fun text(s:ActivityScenario<MainActivity>,tag:String,value:String){D14UiFixture.text(tag,value);FunctionalUi.hideIme(s)}

 /** Pick a real Material calendar day in a historical year, with no formatted date text input. */
 private fun pickDay(tag:String,year:Int=2000,day:Int=15):String {
  val month=YearMonth.now(ZoneId.of("Asia/Shanghai")).monthValue
  Polish30Ui.tap(tag);D14UiFixture.text("$tag-year",year.toString());Polish30Ui.tap("$tag-year-jump")
  D14UiFixture.waitUntil("historical year visible in actual calendar"){D14UiFixture.visibleText("$tag-calendar").contains(year.toString())}
  fun dayNode():AccessibilityNodeInfo? {val nodes=Polish27Ui.walk(D14UiFixture.instrumentation.uiAutomation.windows.filter{it.root?.packageName?.toString()==C01Fixture.context.packageName}.maxByOrNull{it.layer}?.root){n->val description=listOfNotNull(n.text?.toString(),n.contentDescription?.toString()).joinToString(" ");n.text?.toString()==day.toString()||(description.contains(year.toString())&&(Regex("\\b$day\\b").containsMatchIn(description)||description.contains("${day}日")))};return nodes.firstOrNull{it.isVisibleToUser}?:nodes.firstOrNull()}
  if(dayNode()==null){C01Fixture.safe("1030-day-node-diagnostic.json",JSONObject().put("nodes",org.json.JSONArray(Polish27Ui.walk(D14UiFixture.instrumentation.uiAutomation.rootInActiveWindow){true}.map{it.toString()})));D14UiFixture.screenshot("1030-day-node-diagnostic")}
  D14UiFixture.waitUntil("actual calendar day exists"){dayNode()!=null}
  dayNode()!!.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  D14UiFixture.waitUntil("actual calendar day is visible"){dayNode()?.isVisibleToUser==true}
  var node=dayNode();var clicked=false
  while(node!=null&&!clicked){clicked=node.performAction(AccessibilityNodeInfo.ACTION_CLICK);node=node.parent}
  assertTrue("ordinary calendar day click",clicked)
  Polish30Ui.tap("$tag-confirm")
  return "$year-${month.toString().padStart(2,'0')}-${day.toString().padStart(2,'0')}"
 }

 @Test fun eventsCreateSaveAndReenter():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);ours(r);nav(r,"ours-events",Screen.EVENTS);nav(r,"event-new",Screen.EVENT_EDITOR)
   val title=marker("见面");text(s,"event-title",title);Polish30Ui.tap("event-type-meeting")
   assertEquals("",r.events.state.value.date);cancel("event-date");assertEquals("",r.events.state.value.date)
   val selected=pickDay("event-date");D14UiFixture.waitUntil("selected start persisted locally"){r.events.state.value.date==selected&&!r.events.state.value.pending}
   cancel("event-end-date");assertEquals("",r.events.state.value.endDate)
   val end=pickDay("event-end-date");D14UiFixture.waitUntil("selected optional end persisted"){r.events.state.value.endDate==end&&!r.events.state.value.pending}
   Polish30Ui.tap("event-end-date");Polish30Ui.tap("event-end-date-clear");assertEquals(end,r.events.state.value.endDate);Polish30Ui.tap("event-end-date-cancel");assertEquals(end,r.events.state.value.endDate)
   Polish30Ui.tap("event-end-date");Polish30Ui.tap("event-end-date-clear");Polish30Ui.tap("event-end-date-confirm")
   D14UiFixture.waitUntil("explicit optional clear persisted"){r.events.state.value.endDate.isEmpty()&&!r.events.state.value.pending}
   assertTrue(r.events.valid(r.events.state.value));val id=r.events.state.value.id
   Polish30Ui.tap("event-save");D14UiFixture.waitUntil("actual shared event acknowledged",40){r.events.state.value.phase=="SAVED"}
   nav(r,"event-done",Screen.EVENTS);nav(r,"event-row-$id",Screen.EVENT_EDITOR)
   assertEquals(title,r.events.state.value.title);assertEquals(selected,r.events.state.value.date);assertEquals("",r.events.state.value.endDate)
   assertEquals("existing event contract keeps optional end as an empty string","",r.events.state.value.remote!!.getString("endDate"));cancel("event-date");assertEquals(selected,r.events.state.value.date)
   D14UiFixture.screenshot("1030-native-event-reentered")
   C01Fixture.safe("1030-native-event-result.json",JSONObject().put("id",id).put("title",title).put("date",selected).put("endDate","").put("actualSaveAndReentry",true))
  }
 }

 @Test fun albumPrecisionPickersCancelWithoutChangingDate():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);ours(r);nav(r,"ours-album",Screen.ALBUM)
   // Exercise all three precision selectors through the list's unapplied local filter.
   // Existing photo dates and their editable precision chips are never changed by this test.
   val originalFilter=r.state.value.filter
   for(precision in listOf("year","month","day")){
    Polish30Ui.tap("album-filter-$precision");val label=when(precision){"year"->"年份";"month"->"月份";else->"日期"};D14UiFixture.waitUntil("actual filter precision label has recomposed"){D14UiFixture.visibleText("album-filter-value").contains(label)};val before=D14UiFixture.visibleText("album-filter-value")
    cancel("album-filter-value");assertEquals(before,D14UiFixture.visibleText("album-filter-value"));assertEquals(originalFilter,r.state.value.filter)
   }
   val editable=r.state.value.rows.firstOrNull{it.optBoolean("canEdit")}
   assertNotNull("requires an existing editable synthetic album photo",editable)
   val id=editable!!.getString("id");nav(r,"album-photo-$id",Screen.ALBUM_DETAIL);nav(r,"album-edit",Screen.ALBUM_EDITOR)
   fun form()=r.album.state.value.forms.single{it.id==id}
   val original=form();val originalDate=original.date;val originalPrecision=original.precision
   assertNull("do not operate on an outstanding request",original.frozen)
   if(originalPrecision=="unknown"){assertEquals("",originalDate);assertNull(Polish30Ui.fresh("album-date-$id"))}
   else cancel("album-date-$id")
   assertEquals("existing photo date is untouched",originalDate,form().date)
   assertEquals("existing photo precision is untouched",originalPrecision,form().precision)
   assertEquals(original.phase,form().phase);assertEquals(original.frozen,form().frozen);assertEquals(original.remote?.toString(),form().remote?.toString())
   D14UiFixture.screenshot("1030-native-album-preserved")
   C01Fixture.safe("1030-native-album-result.json",JSONObject().put("id",id).put("date",originalDate).put("precision",originalPrecision).put("filterYearMonthDayCancel",true).put("existingPhotoUntouched",true).put("sharedSave",false))
  }
 }

 @Test fun monthlyMonthAndRangeCancelKeepValues():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);ours(r);nav(r,"ours-monthly",Screen.MONTHLY_MEMORIES)
   val before=D14UiFixture.visibleText("monthly-month-input");cancel("monthly-month-input");assertEquals(before,D14UiFixture.visibleText("monthly-month-input"))
   val local=r.state.value.panel!!.getJSONArray("drafts");val used=(0 until local.length()).map{local.getJSONObject(it).getString("month")}.toSet()
   val number=(2..12).firstOrNull{"1903-${it.toString().padStart(2,'0')}" !in used}?:error("NO_FREE_SYNTHETIC_MONTH")
   val month="1903-${number.toString().padStart(2,'0')}"
   Polish30Ui.tap("monthly-month-input");D14UiFixture.text("monthly-month-input-year","1903");Polish30Ui.tap("monthly-month-input-month-$number");Polish30Ui.tap("monthly-month-input-confirm")
   nav(r,"monthly-open",Screen.MONTHLY_MEMORY);assertEquals(month,r.state.value.id)
   assertNotEquals("do not reopen deleted-month protection", "deleted",r.state.value.entry!!.getString("status"))
   nav(r,"monthly-add-event",Screen.MONTHLY_EDITOR);val title=marker("范围本机原稿");text(s,"monthly-title",title)
   Polish30Ui.tap("monthly-precision-range");D14UiFixture.waitUntil("range stored locally"){r.monthly.state.value.precision=="range"&&!r.monthly.state.value.pending}
   val start=r.monthly.state.value.dateStart;val end=r.monthly.state.value.dateEnd
   cancel("monthly-date-start");cancel("monthly-date-end")
   assertEquals(start,r.monthly.state.value.dateStart);assertEquals(end,r.monthly.state.value.dateEnd);assertEquals("range",r.monthly.state.value.precision);assertNull(r.monthly.state.value.frozen)
   D14UiFixture.screenshot("1030-native-monthly-range-preserved")
   Polish30Ui.tap("monthly-keep-close");nav(r,"monthly-keep-close-confirm",Screen.MONTHLY_MEMORY)
   C01Fixture.safe("1030-native-monthly-result.json",JSONObject().put("month",month).put("title",title).put("monthAndRangeCancel",true).put("sharedSave",false).put("localOriginalKept",true))
  }
 }

 @Test fun adminWishNullableAndRelationshipCancel():Unit=runBlocking {
  D14UiFixture.launch().use{s->val e=LabEngine.get(C01Fixture.context)
   val r=if(e.state.value.accountKey=="admin")D14UiFixture.navigator(s)else Polish30Ui.login(s,"admin")
   D14UiFixture.waitUntil("actual admin role ready",40){e.state.value.accountKey=="admin"&&r.state.value.phase=="READY"};ours(r)
   nav(r,"edit-start",Screen.START_DATE);val original=r.couple.state.value
   cancel("relationship-date");assertEquals(original.date,r.couple.state.value.date);assertEquals(original.frozen,r.couple.state.value.frozen);assertEquals(original.phase,r.couple.state.value.phase)
   D14UiFixture.screenshot("1030-native-relationship-cancel");nav(r,"page-back",Screen.OURS);nav(r,"ours-wishes",Screen.WISHES);nav(r,"wish-new",Screen.WISH_EDITOR)
   val title=marker("愿望本机原稿");text(s,"wish-text",title);Polish30Ui.tap("wish-completed")
   D14UiFixture.waitUntil("admin completed choice stored"){r.wishes.state.value.done&&!r.wishes.state.value.pending};assertEquals("",r.wishes.state.value.doneDate)
   cancel("wish-done-date");assertEquals("",r.wishes.state.value.doneDate)
   val selected=pickDay("wish-done-date");D14UiFixture.waitUntil("admin maintenance date stored"){r.wishes.state.value.doneDate==selected&&!r.wishes.state.value.pending}
   Polish30Ui.tap("wish-done-date");Polish30Ui.tap("wish-done-date-clear");assertEquals(selected,r.wishes.state.value.doneDate);Polish30Ui.tap("wish-done-date-cancel");assertEquals(selected,r.wishes.state.value.doneDate)
   Polish30Ui.tap("wish-done-date");Polish30Ui.tap("wish-done-date-clear");Polish30Ui.tap("wish-done-date-confirm")
   D14UiFixture.waitUntil("explicit admin date clear stored"){r.wishes.state.value.doneDate.isEmpty()&&!r.wishes.state.value.pending};assertNull(r.wishes.state.value.frozen)
   D14UiFixture.screenshot("1030-native-wish-null-preserved")
   C01Fixture.safe("1030-native-admin-dates-result.json",JSONObject().put("wishId",r.wishes.state.value.id).put("title",title).put("relationshipCancel",true).put("wishClearConfirmed",true).put("sharedSave",false))
   nav(r,"page-back",Screen.WISHES)
  }
 }
}
