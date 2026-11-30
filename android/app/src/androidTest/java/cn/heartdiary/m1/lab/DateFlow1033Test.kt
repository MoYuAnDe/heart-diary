package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.ui.ChoiceDateField
import cn.heartdiary.m1.lab.ui.DiaryTheme
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Real shared component; no account, repository or stored record is changed. */
class DateFlow1033Test {
 private class Probe(initial:String) {
  val value=AtomicReference(initial)
  val changes=AtomicInteger(0)
 }
 private fun render(s:ActivityScenario<MainActivity>,p:Probe,tag:String,precision:String="day",nullable:Boolean=false) {
  s.onActivity{activity->activity.setContent{
   val value=remember(tag){mutableStateOf(p.value.get())}
   DiaryTheme{Surface{Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).semantics{testTagsAsResourceId=true}){
    ChoiceDateField(value.value,{p.value.set(it);p.changes.incrementAndGet();value.value=it},"测试日期",tag,precision=precision,nullable=nullable)
   }}}
  }}
  D14UiFixture.waitUntil("shared date field rendered"){D14UiFixture.find(tag)!=null}
 }
 private val dialogWindows=mutableMapOf<String,Int>()
 private fun click(tag:String){
  try{
   Polish30Ui.tap(tag)
   D14UiFixture.instrumentation.waitForIdleSync();D14UiFixture.instrumentation.uiAutomation.clearCache()
   val closing=when{tag.endsWith("-cancel")->tag.removeSuffix("-cancel");tag.endsWith("-confirm")->tag.removeSuffix("-confirm");else->null}
   if(closing!=null){
    var absent=0
    D14UiFixture.waitUntil("final date action dismisses the actual dialog window",25){
     D14UiFixture.instrumentation.waitForIdleSync();D14UiFixture.instrumentation.uiAutomation.clearCache()
     absent=if(D14UiFixture.find("$closing-dialog")==null)absent+1 else 0;absent>=3
    }
    dialogWindows.remove(closing)
   }
  }catch(t:Throwable){runCatching{D14UiFixture.screenshot("1033-date-click-$tag-${System.nanoTime()}")};throw t}
 }
 private fun year(tag:String,century:Int,decade:Int,year:Int) {
  click("$tag-pick-year");click("$tag-year-ranges");click("$tag-century-$century");click("$tag-decade-$decade");click("$tag-year-$year")
 }
 private fun stage(tag:String,name:String) {
  try{
   var stable=0;var previous:Pair<Int,Rect>?=null
   D14UiFixture.waitUntil("actual date dialog and $name stage drawn and stable",25){
    D14UiFixture.instrumentation.waitForIdleSync();D14UiFixture.instrumentation.uiAutomation.clearCache()
    val dialog=D14UiFixture.find("$tag-dialog");val target=D14UiFixture.find("$tag-stage-$name")
    val bounds=Rect();target?.getBoundsInScreen(bounds)
    val sample=dialog?.windowId?.let{it to bounds}
    stable=if(dialog?.isVisibleToUser==true&&target?.isVisibleToUser==true&&!bounds.isEmpty&&sample==previous)stable+1 else 0
    previous=sample;stable>=3
   }
   D14UiFixture.instrumentation.uiAutomation.clearCache()
   val dialog=D14UiFixture.find("$tag-dialog")
   assertNotNull("same date panel remains open",dialog)
   assertNotNull("expected local $name stage",D14UiFixture.find("$tag-stage-$name"))
   val window=dialogWindows.getOrPut(tag){dialog!!.windowId}
   assertEquals("local navigation keeps the same dialog window",window,dialog!!.windowId)
   assertNull("year selection must not stack a second dialog",D14UiFixture.find("$tag-year-dialog"))
  }catch(t:Throwable){runCatching{D14UiFixture.screenshot("1033-date-stage-$tag-$name-${System.nanoTime()}")};throw t}
 }
 private fun back(){D14UiFixture.instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);D14UiFixture.instrumentation.waitForIdleSync()}

 // Catches the old retained-day confirmation when browsing from leap year into a non-leap year.
 @Test fun leapYearChangeRequiresAnExplicitValidDayBeforeOneFinalCallback() {
  D14UiFixture.launch().use{s->val p=Probe("2028-02-29");val tag="flow-leap";render(s,p,tag)
   click(tag);year(tag,2001,2021,2027)
   assertFalse("browsing a year cannot confirm the old leap day",D14UiFixture.node("$tag-confirm").isEnabled)
   stage(tag,"month");assertEquals("2028-02-29",p.value.get());assertEquals(0,p.changes.get())
   click("$tag-month-2");stage(tag,"day")
   assertNull("non-leap February has no selectable day 29",D14UiFixture.find("$tag-day-29"))
   assertFalse(D14UiFixture.node("$tag-confirm").isEnabled)
   click("$tag-day-28");assertEquals(0,p.changes.get());click("$tag-confirm")
   assertEquals("2027-02-28",p.value.get());assertEquals(1,p.changes.get())
  }
 }

 // Catches silent 31 -> 30 truncation and checks the displayed month used for the actual day grid.
 @Test fun monthEndChangeDoesNotClampOrCommitUntilDayIsPicked() {
  D14UiFixture.launch().use{s->val p=Probe("2024-01-31");val tag="flow-month-end";render(s,p,tag)
   click(tag);stage(tag,"day");assertTrue(D14UiFixture.visibleText("$tag-calendar").contains("2024年1月"))
   click("$tag-next-month");stage(tag,"day")
   assertFalse(D14UiFixture.node("$tag-confirm").isEnabled)
   assertNull(D14UiFixture.find("$tag-day-31"));assertEquals("2024-01-31",p.value.get())
   click("$tag-day-29");click("$tag-confirm")
   assertEquals("2024-02-29",p.value.get());assertEquals(1,p.changes.get())
  }
 }

 // Catches intermediate callbacks and dismiss-all behavior for nested system/panel Back.
 @Test fun localBackAndCancelKeepTheOriginalValueAndDoNotWrite() {
  D14UiFixture.launch().use{s->val p=Probe("2000-02-29");val tag="flow-back";render(s,p,tag)
   click(tag);year(tag,1901,1971,1978);stage(tag,"month")
   click("$tag-month-7");stage(tag,"day");click("$tag-day-15")
   back();stage(tag,"month");click("$tag-back");stage(tag,"year")
   assertEquals("2000-02-29",p.value.get());assertEquals(0,p.changes.get())
   click("$tag-cancel");assertNull(D14UiFixture.find("$tag-dialog"))
   click(tag);stage(tag,"day");click("$tag-confirm")
   assertEquals("2000-02-29",p.value.get());assertEquals(1,p.changes.get())
  }
 }

 // Catches partial precision inventing a day or committing before the final confirmation.
 @Test fun partialPrecisionsSupportBoundaryYearsAndOnlyConfirmTheirOwnPrecision() {
  D14UiFixture.launch().use{s->
   val y=Probe("");val yt="flow-year";render(s,y,yt,precision="year");click(yt)
   year(yt,1,1,1);stage(yt,"year");assertEquals(0,y.changes.get());click("$yt-confirm")
   assertEquals("0001",y.value.get());assertEquals(1,y.changes.get())
   val m=Probe("");val mt="flow-month";render(s,m,mt,precision="month");click(mt)
   year(mt,9901,9991,9999);stage(mt,"month")
   assertFalse("month precision still requires an explicit month",D14UiFixture.node("$mt-confirm").isEnabled)
   click("$mt-month-12");assertEquals(0,m.changes.get());click("$mt-confirm")
   assertEquals("9999-12",m.value.get());assertEquals(1,m.changes.get())
  }
 }

 // Catches date shifts caused by using device midnight in place of the date-only UTC contract.
 @Test fun existingDatesRoundTripAcrossTimeZonesAndBoundaries() {
  val original=TimeZone.getDefault()
  try{D14UiFixture.launch().use{s->
   for((index,example)in listOf("0001-01-01" to "America/Los_Angeles","2028-02-29" to "Pacific/Kiritimati","9999-12-31" to "Pacific/Kiritimati").withIndex()){
    TimeZone.setDefault(TimeZone.getTimeZone(example.second));val p=Probe(example.first);val tag="flow-utc-$index";render(s,p,tag)
    click(tag);stage(tag,"day");click("$tag-confirm")
    assertEquals(example.first,p.value.get());assertEquals(1,p.changes.get())
   }
  }}finally{TimeZone.setDefault(original)}
 }

 // Catches nullable values being filled on open, unknown precision becoming editable, and unconfirmed clears.
 @Test fun emptyUnknownAndClearKeepTheirExistingContracts() {
  D14UiFixture.launch().use{s->
   val empty=Probe("");render(s,empty,"flow-empty",nullable=true);click("flow-empty")
   assertFalse(D14UiFixture.node("flow-empty-confirm").isEnabled);click("flow-empty-cancel")
   assertEquals("",empty.value.get());assertEquals(0,empty.changes.get())
   val unknown=Probe("");render(s,unknown,"flow-unknown",precision="unknown")
   assertFalse(D14UiFixture.node("flow-unknown").isEnabled);assertEquals(0,unknown.changes.get())
   val p=Probe("2028-02-29");val tag="flow-clear";render(s,p,tag,nullable=true);click(tag);click("$tag-clear")
   stage(tag,"clear");back();stage(tag,"day");assertEquals(0,p.changes.get())
   click("$tag-clear");click("$tag-cancel");assertEquals("2028-02-29",p.value.get());assertEquals(0,p.changes.get())
   click(tag);click("$tag-clear");click("$tag-confirm")
   assertEquals("",p.value.get());assertEquals(1,p.changes.get())
  }
 }

 // Catches the compact visual treatment reducing the interactive field below the requested touch size.
 @Test fun compactFieldRetainsA48DpTouchTarget() {
  D14UiFixture.launch().use{s->val p=Probe("1978-07-15");render(s,p,"flow-touch")
   val rect=Rect();var previous:Rect?=null;var stable=0;var windowId:Int?=null;var rawNode=""
   val density=C01Fixture.context.resources.displayMetrics.density
   try{
    D14UiFixture.waitUntil("actual compact field has stable non-empty screen bounds",25){
     D14UiFixture.instrumentation.waitForIdleSync();D14UiFixture.instrumentation.uiAutomation.clearCache()
     val node=D14UiFixture.find("flow-touch");node?.getBoundsInScreen(rect);windowId=node?.windowId;rawNode=node?.toString().orEmpty()
     stable=if(node?.isVisibleToUser==true&&!rect.isEmpty&&rect==previous)stable+1 else 0
     previous=Rect(rect);stable>=3
    }
   }finally{
    C01Fixture.safe("1033-date-touch-target.json",org.json.JSONObject().put("left",rect.left).put("top",rect.top).put("right",rect.right).put("bottom",rect.bottom).put("widthPx",rect.width()).put("heightPx",rect.height()).put("density",density).put("heightDp",rect.height()/density).put("windowId",windowId).put("stableSamples",stable).put("rawNode",rawNode))
    D14UiFixture.screenshot("1033-date-touch-target")
   }
   assertTrue("date field touch target remains at least 48dp",rect.height()/density>=48f)
   assertFalse(D14UiFixture.node("flow-touch").isEditable)
  }
 }
}
