package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

/** Uses the retained isolated question history. No assignment, answer edit or save. */
class QuestionClarity1036Test {
 private fun ready(r:DiaryScreenModel,screen:Screen=Screen.QUESTIONS){
  D14UiFixture.waitUntil("1036 current question content ready",60){
   r.state.value.screen==screen&&r.state.value.phase=="READY"&&r.state.value.stamp?.let(r::current)==true&&r.questions.view.value.phase=="READY"
  }
 }
 private fun tabs(history:Boolean){
  assertEquals("Today selection follows the rendered view",!history,D14UiFixture.node("question-today").isSelected)
  assertEquals("History selection follows the rendered view",history,D14UiFixture.node("question-history").isSelected)
 }
 private fun roundTrip(r:DiaryScreenModel,date:String){
  val filter=r.state.value.filter;val position=r.state.value.scroll
  val card=Polish30Ui.fresh("question-day-$date")!!
  val originalBounds=Rect();card.getBoundsInScreen(originalBounds)
  assertTrue("the original card is already visible",card.isVisibleToUser)
  assertTrue("open original day without moving the source list",card.performAction(AccessibilityNodeInfo.ACTION_CLICK))
  ready(r,Screen.QUESTION_DAY)
  assertEquals(date,r.questions.view.value.day!!.getString("date"))
  assertNull(D14UiFixture.find("question-today"));assertNull(D14UiFixture.find("question-history"))
  Polish30Ui.nav(r,"page-back",Screen.QUESTIONS);ready(r)
  D14UiFixture.waitUntil("1036 original list scroll restored",30){
   val restored=Rect();Polish30Ui.fresh("question-day-$date")?.getBoundsInScreen(restored)
   r.state.value.scroll==position&&restored==originalBounds
  }
  assertEquals("return retains the source filter",filter,r.state.value.filter)
  assertEquals(filter=="incomplete",r.questions.view.value.incomplete)
  tabs(true)
 }

 @Test fun historySelectionFilterAndScrollSurviveDetailReturnWithoutAnswerWrites():Unit=runBlocking {
  Clarity1036Network.prepare()
  D14UiFixture.launch().use { s ->
   Clarity1036Network.afterActivity(s);val r=Polish30Ui.peng(s)
   Polish30Ui.nav(r,"nav-ours",Screen.OURS)
   Polish30Ui.nav(r,"ours-questions",Screen.QUESTIONS);ready(r);tabs(false);Thread.sleep(500);D14UiFixture.screenshot("1036-question-today")
   val initial=r.state.value.stamp!!
   val cache="questions-forms|${initial.scope.datasetEpoch}|${initial.scope.deviceId}"
   val answers=r.engine.readPageCache(initial.scope,cache)
   Polish30Ui.nav(r,"question-history",Screen.QUESTIONS);ready(r);tabs(true);Thread.sleep(500);D14UiFixture.screenshot("1036-question-history")
   assertTrue("requires already assigned isolated historical days",r.questions.view.value.items.isNotEmpty())
   assertTrue(D14UiFixture.visibleText("question-incomplete").contains("查看未回答（${r.questions.view.value.incompleteCount}）"))
   D14UiFixture.node("questions-screen").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
   var previous=-1;var stable=0
   D14UiFixture.waitUntil("1036 history has a settled nonzero position",30){
    val position=r.state.value.scroll
    stable=if(position>0&&position==previous)stable+1 else 0;previous=position;stable>=4
   }
   val visibleDate=r.questions.view.value.items.last { row -> Polish30Ui.fresh("question-day-${row.getString("date")}")?.isVisibleToUser==true }.getString("date")
   roundTrip(r,visibleDate)

   // The existing synthetic history must include an unanswered day; the test creates none.
   Polish30Ui.nav(r,"question-incomplete",Screen.QUESTIONS);ready(r)
   tabs(true);val chip=D14UiFixture.node("question-incomplete")
   C01Fixture.safe("1036-filter-semantics.json",JSONObject().put("filter",r.state.value.filter).put("incomplete",r.questions.view.value.incomplete).put("selected",chip.isSelected).put("checked",chip.isChecked).put("checkable",chip.isCheckable))
   assertTrue(r.questions.view.value.incomplete);assertEquals("incomplete",r.state.value.filter)
   assertTrue("Material FilterChip exposes its toggle selection as checked",chip.isCheckable&&chip.isChecked)
   assertTrue("requires an unanswered isolated historical fixture",r.questions.view.value.items.isNotEmpty())
   assertTrue(r.questions.view.value.items.all{!it.getJSONArray("answered").getBoolean(0)})
   val date=r.questions.view.value.items.first().getString("date")
   D14UiFixture.node("question-day-$date").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   roundTrip(r,date)
   assertEquals("passive navigation never modifies a local answer or original assignment request",answers,r.engine.readPageCache(r.state.value.stamp!!.scope,cache))
   D14UiFixture.screenshot("1036-question-filter-return")
  }
 }
}
