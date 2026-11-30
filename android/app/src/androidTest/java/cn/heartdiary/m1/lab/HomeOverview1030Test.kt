package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.HomeOverviewPolicy
import cn.heartdiary.m1.lab.data.ReferenceReadRuntimeProbe
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Pure presentation rules: fixtures mirror the existing events/home contracts. */
class HomeOverview1030Test {
 private fun home(days:Any?=117,start:Any?="2026-01-01")=JSONObject()
  .put("today","2026-11-03")
  .put("couple",JSONObject().put("start",JSONObject().put("date",start?:JSONObject.NULL)).put("daysTogether",days?:JSONObject.NULL))
 private fun event(id:String,date:String,meeting:Any?=true,title:String="见面",annual:Any?=false)=JSONObject()
  .put("id",id).put("title",title).put("date",date).put("annual",annual?:JSONObject.NULL)
  .put("meeting",meeting?:JSONObject.NULL).put("endDate","").put("sample",false)
  .put("legacyOrder",0).put("revision",1).put("deletedAt",JSONObject.NULL)
 private fun rows(vararg values:JSONObject)=JSONArray(values.toList())

 @Test fun relationshipUsesAuthoritativeCountWithoutRecalculatingStartDate(){
  assertEquals("第117天",HomeOverviewPolicy.relationship(home()).value)
  assertEquals("第803天",HomeOverviewPolicy.relationship(home(803,"2026-11-03")).value)
 }

 @Test fun unsetFutureAndUnavailableRelationshipDoNotInventDayOne(){
  assertEquals("还未设置",HomeOverviewPolicy.relationship(home(null,null)).value)
  assertEquals("等待开始",HomeOverviewPolicy.relationship(home(0,"2026-12-01")).value)
  assertEquals("天数暂未读到",HomeOverviewPolicy.relationship(home(null)).value)
  assertEquals("天数暂未读到",HomeOverviewPolicy.relationship(home(-1)).value)
  assertEquals("天数暂未读到",HomeOverviewPolicy.relationship(home(1.5)).value)
  assertEquals("天数暂未读到",HomeOverviewPolicy.relationship(JSONObject()).value)
 }

 @Test fun nearestMeetingSkipsPastReviewAndOngoingEvenWhenHomeWouldPreferThem(){
  val review=event("review","2026-10-30").put("endDate","2026-11-01")
   .put("display",JSONObject().put("phase","review").put("days",2))
  val ongoing=event("ongoing","2026-11-01").put("endDate","2026-11-09")
   .put("display",JSONObject().put("phase","ongoing").put("days",0))
  val next=HomeOverviewPolicy.nearestMeeting("2026-11-03",rows(event("far","2026-11-15"),review,ongoing,event("near","2026-11-06")))!!
  assertEquals("near",next.id)
  assertEquals(3L,next.days)
 }

 @Test fun todayMeetingWinsAndDaysUseBusinessDateAcrossLeapDay(){
  val today=HomeOverviewPolicy.nearestMeeting("2024-02-29",rows(event("later","2024-03-01"),event("today","2024-02-29")))!!
  assertEquals("today",today.id)
  assertEquals(0L,today.days)
  assertEquals(1L,HomeOverviewPolicy.nearestMeeting("2024-02-29",rows(event("tomorrow","2024-03-01")))!!.days)
  assertEquals(1L,HomeOverviewPolicy.nearestMeeting("2026-12-31",rows(event("newyear","2027-01-01")))!!.days)
 }

 @Test fun deletedAnniversaryAndInvalidRowsNeverBecomeNextMeeting(){
  val rejected=rows(
   event("deleted","2026-11-03").put("deletedAt",1793664000000L),
   event("annual","2026-11-03",annual=true),
   event("anniversary","2026-11-03",meeting=false,title="纪念日"),
   event("invalid-date","2026-11-31"),
   event("bad-end","2026-11-04").put("endDate","2026-11-03"),
   event("null-end","2026-11-04").put("endDate",JSONObject.NULL),
   event("missing-annual","2026-11-04").apply{remove("annual")},
   event("null-meeting","2026-11-04",meeting=null),
   event("string-meeting","2026-11-04",meeting="true"),
   event("bad-sample","2026-11-04").put("sample","false"),
   event("bad title","2026-11-04"),
   event("blank","2026-11-04",title=" "),
   event("display-invalid","2026-11-04").put("display",JSONObject().put("phase","invalid"))
  )
  assertNull(HomeOverviewPolicy.nearestMeeting("2026-11-03",rejected))
 }

 @Test fun legacyMeetingInferenceOnlyAppliesWhenMeetingFieldIsAbsent(){
  val inferred=event("legacy","2026-11-05",title="周末见面").apply{remove("meeting")}
  val explicitFalse=event("explicit-false","2026-11-03",meeting=false,title="见面纪念")
  val ordinaryLegacy=event("ordinary","2026-11-03",title="一起散步").apply{remove("meeting")}
  val annualLegacy=event("annual-legacy","2026-11-03",title="见面纪念",annual=true).apply{remove("meeting")}
  assertEquals("legacy",HomeOverviewPolicy.nearestMeeting("2026-11-03",rows(explicitFalse,ordinaryLegacy,annualLegacy,inferred))!!.id)
  assertEquals("explicit-true",HomeOverviewPolicy.nearestMeeting("2026-11-03",rows(event("explicit-true","2026-11-04",title="一起散步")))!!.id)
 }

 @Test fun emptyMeetingCollectionRemainsEmptyAndTiesAreStable(){
  assertNull(HomeOverviewPolicy.nearestMeeting("2026-11-03",JSONArray()))
  assertEquals("a",HomeOverviewPolicy.nearestMeeting("2026-11-03",rows(event("z","2026-11-04"),event("a","2026-11-04")))!!.id)
 }

 @Test fun invalidAuthoritativeDateIsAnErrorRatherThanAnEmptySchedule(){
  try{HomeOverviewPolicy.nearestMeeting("2026-02-30",JSONArray());fail("invalid home business date must fail")}
  catch(_:IllegalArgumentException){}
 }

 @Test fun dailyQuoteIsStableByBusinessDateAndAdjacentDatesDiffer(){
  val first=HomeOverviewPolicy.dailyQuote("2026-11-03")
  assertFalse(first.isNullOrBlank())
  assertEquals(first,HomeOverviewPolicy.dailyQuote("2026-11-03"))
  for(day in 1..29){
   val a="2026-11-"+day.toString().padStart(2,'0')
   val b="2026-11-"+(day+1).toString().padStart(2,'0')
   assertNotEquals(a,HomeOverviewPolicy.dailyQuote(a),HomeOverviewPolicy.dailyQuote(b))
  }
  assertNotEquals(HomeOverviewPolicy.dailyQuote("2026-12-31"),HomeOverviewPolicy.dailyQuote("2027-01-01"))
  assertNotEquals(HomeOverviewPolicy.dailyQuote("2024-02-29"),HomeOverviewPolicy.dailyQuote("2024-03-01"))
 }

 @Test fun invalidBusinessDateNeverFallsBackToDeviceClockForQuote(){
  assertNull(HomeOverviewPolicy.dailyQuote(""))
  assertNull(HomeOverviewPolicy.dailyQuote("2026-02-30"))
  assertNull(HomeOverviewPolicy.dailyQuote("2026-11-03T00:00:00Z"))
 }
}

/** Real GET and rendered controls; the existing read-boundary hook injects a client read failure. */
class HomeOverview1030UiTest {
 private fun meetingText():String {
  D14UiFixture.instrumentation.uiAutomation.clearCache()
  return D14UiFixture.visibleText("home-meeting")
 }

 @Test fun loadingFailureRetryAndBothEventRoutes():Unit=runBlocking {
  D14UiFixture.launch().use { scenario->
   val repo=Polish30Ui.peng(scenario)
   // First exercise the real meeting route, then hold the next real Home reply for loading QA.
   Polish30Ui.nav(repo,"home-meeting",Screen.EVENTS)
   val entered=CompletableDeferred<Int>();val release=CompletableDeferred<Unit>()
   val once=java.util.concurrent.atomic.AtomicBoolean(true)
   ReferenceReadRuntimeProbe.afterReply={_,kind,status->
    if(kind=="home-meeting"&&once.compareAndSet(true,false)){
     entered.complete(status);release.await()
     throw java.io.IOException("1030_TEST_CLIENT_READ_FAILURE_AFTER_REAL_GET")
    }
   }
   try{
    Polish30Ui.nav(repo,"page-back",Screen.HOME)
    assertEquals("fault boundary follows a successful existing GET",200,withTimeout(15000){entered.await()})
    assertTrue("loading must not claim there are no arrangements",meetingText().contains("读取中"))
    assertFalse(meetingText().contains("约个见面日"))
    D14UiFixture.screenshot("1030-home-meeting-loading")
    release.complete(Unit)
    D14UiFixture.waitUntil("Home exposes direct retry after failed read"){
     Polish30Ui.fresh("home-meeting-retry")!=null&&meetingText().contains("读取失败")
    }
    assertFalse("a failed read is not an empty event list",meetingText().contains("约个见面日"))
    D14UiFixture.screenshot("1030-home-meeting-failed")
    ReferenceReadRuntimeProbe.afterReply=null
    Polish30Ui.tap("home-meeting-retry")
    D14UiFixture.waitUntil("direct retry shows successful existing event data"){
     val value=meetingText()
     listOf("今天见面","还有","约个见面日").any(value::contains)&&Polish30Ui.fresh("home-meeting-retry")==null
    }
    val density=C01Fixture.context.resources.displayMetrics.density
    for(tag in listOf("home-together","home-meeting")){
     val bounds=android.graphics.Rect();Polish30Ui.fresh(tag)!!.getBoundsInScreen(bounds)
     assertTrue("$tag touch width >=48dp",bounds.width()/density>=48f)
     assertTrue("$tag touch height >=48dp",bounds.height()/density>=48f)
    }
    D14UiFixture.screenshot("1030-home-meeting-retried")
    Polish30Ui.nav(repo,"home-together",Screen.EVENTS)
    Polish30Ui.nav(repo,"page-back",Screen.HOME)
    Polish30Ui.record("1030-home-meeting-read-result.json",repo)
   }finally{
    release.complete(Unit)
    ReferenceReadRuntimeProbe.afterReply=null
   }
  }
 }
}
