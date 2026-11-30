package cn.heartdiary.m1.lab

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
import cn.heartdiary.m1.lab.ui.ChoiceTimeField
import cn.heartdiary.m1.lab.ui.DiaryTheme
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Real Material3 controls. Isolated rendering avoids changing any account or saved record. */
class DateTime1030Test {
 private class Probe(initial:String) {
  val value=AtomicReference(initial)
  val changes=AtomicInteger(0)
 }
 private fun date(s:ActivityScenario<MainActivity>,probe:Probe,tag:String,precision:String="day",nullable:Boolean=false,enabled:Boolean=true) {
  s.onActivity{activity->activity.setContent{
   val value=remember(tag){mutableStateOf(probe.value.get())}
   DiaryTheme{Surface{Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp).semantics{testTagsAsResourceId=true}){
    ChoiceDateField(value.value,{probe.value.set(it);probe.changes.incrementAndGet();value.value=it},"测试日期",tag,enabled,precision,nullable)
   }}}
  }}
  D14UiFixture.waitUntil("date control rendered"){D14UiFixture.find(tag)!=null}
 }
 private fun time(s:ActivityScenario<MainActivity>,probe:Probe,tag:String,enabled:Boolean=true) {
  s.onActivity{activity->activity.setContent{
   val value=remember(tag){mutableStateOf(probe.value.get())}
   DiaryTheme{Surface{Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp).semantics{testTagsAsResourceId=true}){
    ChoiceTimeField(value.value,{probe.value.set(it);probe.changes.incrementAndGet();value.value=it},"测试时间",tag,enabled)
   }}}
  }}
  D14UiFixture.waitUntil("time control rendered"){D14UiFixture.find(tag)!=null}
 }
 private fun click(tag:String){D14UiFixture.click(tag);D14UiFixture.instrumentation.waitForIdleSync()}

 @Test fun absentDateOpenAndCancelDoNotWriteToday() {
  D14UiFixture.launch().use{s->val p=Probe("");date(s,p,"date-probe",nullable=true)
   assertFalse("field opens a selector",D14UiFixture.node("date-probe").isEditable)
   click("date-probe");assertNotNull(D14UiFixture.node("date-probe-dialog"));assertEquals(0,p.changes.get())
   assertFalse("no default date to silently confirm",D14UiFixture.node("date-probe-confirm").isEnabled)
   click("date-probe-cancel");assertEquals("",p.value.get());assertEquals(0,p.changes.get())
  }
 }
 @Test fun dateRoundTripKeepsLeapDayAndBoundaryYearsAcrossTimeZones() {
  val original=TimeZone.getDefault()
  try{D14UiFixture.launch().use{s->
   for((index,example)in listOf("2028-02-29" to "Pacific/Kiritimati","0001-01-01" to "America/Los_Angeles","9999-12-31" to "Pacific/Kiritimati").withIndex()){
    TimeZone.setDefault(TimeZone.getTimeZone(example.second));val p=Probe(example.first);val tag="roundtrip-$index";date(s,p,tag)
    click(tag);assertEquals(0,p.changes.get());click("$tag-confirm")
    assertEquals("UTC date must not shift in ${example.second}",example.first,p.value.get());assertEquals(1,p.changes.get())
   }
  }}finally{TimeZone.setDefault(original)}
 }
 @Test fun yearAndMonthConfirmWithoutInventingADay() {
  D14UiFixture.launch().use{s->
   val year=Probe("");date(s,year,"year-probe",precision="year");click("year-probe")
   click("year-probe-pick-year");click("year-probe-year-ranges");click("year-probe-century-1");click("year-probe-decade-1");click("year-probe-year-1");assertEquals(0,year.changes.get());click("year-probe-confirm")
   assertEquals("0001",year.value.get());assertEquals(1,year.changes.get())
   val month=Probe("");date(s,month,"month-probe",precision="month");click("month-probe")
   click("month-probe-pick-year");click("month-probe-year-ranges");click("month-probe-century-9901");click("month-probe-decade-9991");click("month-probe-year-9999");click("month-probe-month-2");assertEquals(0,month.changes.get());click("month-probe-confirm")
   assertEquals("9999-02",month.value.get());assertEquals(1,month.changes.get())
  }
 }
 @Test fun browsingYearsAndCancelKeepsOriginalPrecision() {
  D14UiFixture.launch().use{s->val p=Probe("2020-05");date(s,p,"month-invalid",precision="month");click("month-invalid")
   click("month-invalid-pick-year");click("month-invalid-year-ranges");click("month-invalid-century-1901");click("month-invalid-decade-1971");click("month-invalid-year-1978");assertEquals(0,p.changes.get())
   click("month-invalid-cancel");assertEquals("2020-05",p.value.get());assertEquals(0,p.changes.get())
  }
 }
 @Test fun clearingOptionalDateRequiresConfirmAndCancelRetainsIt() {
  D14UiFixture.launch().use{s->val p=Probe("2000-02-29");date(s,p,"optional-day",nullable=true)
   click("optional-day");click("optional-day-clear");assertEquals(0,p.changes.get());click("optional-day-cancel")
   assertEquals("2000-02-29",p.value.get());click("optional-day");click("optional-day-clear");click("optional-day-confirm")
   assertEquals("",p.value.get());assertEquals(1,p.changes.get())
  }
 }
 @Test fun emptyTimeCancelKeepsNullRepresentation() {
  D14UiFixture.launch().use{s->val p=Probe("");time(s,p,"time-empty");click("time-empty")
   assertNotNull(D14UiFixture.node("time-empty-dialog"));assertEquals(0,p.changes.get());click("time-empty-cancel")
   assertEquals("",p.value.get());assertEquals(0,p.changes.get())
  }
 }
 @Test fun timeUses24HourFormatAndClearRequiresConfirm() {
  D14UiFixture.launch().use{s->
   for((index,value)in listOf("00:00","23:59").withIndex()){
    val p=Probe(value);val tag="time-boundary-$index";time(s,p,tag);click(tag)
    val shown=D14UiFixture.visibleText("$tag-dialog")
    for(period in listOf("AM","PM","上午","下午"))assertFalse("24h picker must not require a day period",shown.contains(period))
    click("$tag-confirm")
    assertEquals(value,p.value.get());assertEquals(1,p.changes.get())
    click(tag);click("$tag-clear");assertEquals(value,p.value.get());click("$tag-confirm")
    assertEquals("",p.value.get());assertEquals(2,p.changes.get())
   }
  }
 }
 @Test fun disabledDateAndTimeDoNotOpenOrWrite() {
  D14UiFixture.launch().use{s->val p=Probe("2020-01-01");date(s,p,"date-disabled",enabled=false)
   assertFalse(D14UiFixture.node("date-disabled").isEnabled);assertNull(D14UiFixture.find("date-disabled-dialog"));assertEquals(0,p.changes.get())
   val t=Probe("");time(s,t,"time-disabled",enabled=false)
   assertFalse(D14UiFixture.node("time-disabled").isEnabled);assertNull(D14UiFixture.find("time-disabled-dialog"));assertEquals(0,t.changes.get())
  }
 }
}
