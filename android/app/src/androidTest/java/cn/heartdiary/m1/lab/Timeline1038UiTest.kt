package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReading
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Uses real rendered controls against the isolated schema-16 service. */
class Timeline1038UiTest {
 @Test fun dateNotesAndAuthorMenu()=runBlocking {
  val fixture=JSONObject(java.io.File(C01Fixture.context.filesDir,"timeline-1038-fixture.json").readText())
  val today=LocalDate.parse(fixture.getString("date"))
  D14UiFixture.launch().use{s->
   val repo=Home1037Ui.login(s,"peng")
   if(repo.state.value.screen!=Screen.STORIES)Home1037Ui.nav(repo,"nav-stories",Screen.STORIES)
   fun click(tag:String)=Home1037Ui.tap(tag)
   fun waitFor(tag:String)=D14UiFixture.node(tag)
   fun shot(name:String)=D14UiFixture.screenshot("1038-$name")
   if(repo.state.value.reading.timelineDay!=today.toString())click("story-today")
   // Route once with persisted-style 1038 search flags and an impossible keyword.
   repo.go(repo.state.value.stamp!!,Screen.STORIES,filter="no record can match this keyword",scroll=811,
    reading=StoryReading(month=today.minusMonths(1).toString().take(7),favoritesOnly=true,unknownOnly=true,timelineDay=today.toString()),searchOpen=true)
   assertEquals(StoryReading(timelineDay=today.toString()),repo.state.value.reading)
   assertEquals("",repo.state.value.filter)
   assertFalse(repo.state.value.searchOpen)
   assertNull(D14UiFixture.find("story-search"));assertNull(D14UiFixture.find("story-filter"));assertNull(D14UiFixture.find("stories-filters"))
   waitFor("story-mood-peng")
   waitFor("story-mood-ping")
   waitFor("story-notes-toggle")
   val first=fixture.getString("firstNote");val other=fixture.getString("secondNote")
   assertNotNull(D14UiFixture.find("story-note-$first"))
   assertNull(D14UiFixture.find("story-note-$other"))
   shot("timeline-collapsed")
   click("story-notes-toggle");waitFor("story-note-$other");shot("timeline-expanded")
   Home1037Ui.nav(repo,"story-note-$other",Screen.NOTE_EDITOR)
   Home1037Ui.nav(repo,"page-back",Screen.STORIES)
   assertEquals(today.toString(),repo.state.value.reading.timelineDay)
   assertTrue(repo.state.value.storyFolds.notes);waitFor("story-note-$other")
   click("story-notes-toggle");D14UiFixture.waitUntil("notes have collapsed"){D14UiFixture.find("story-note-$other")==null}
   click("story-date");waitFor("story-date-confirm");shot("timeline-date-picker")
   val previous=today.minusDays(1)
   if(previous.month!=today.month)click("story-date-prev-month")
   click("story-date-day-${previous.dayOfMonth}");click("story-date-confirm")
   D14UiFixture.waitUntil("prior day selected"){repo.state.value.reading.timelineDay==previous.toString()}
   waitFor("reading-empty")
   assertNull(D14UiFixture.find("story-notes-toggle"))
   click("story-next-day")
   waitFor("story-notes-toggle")
   for(role in listOf("ping","peng")){
    val id=fixture.getString(role+"Entry")
    Home1037Ui.nav(repo,"entry-row-$id",Screen.DETAIL)
    click("detail-actions");waitFor("entry-history")
    if(role=="peng")waitFor("entry-delete") else assertNull(D14UiFixture.find("entry-delete"))
    shot("$role-diary-actions")
    D14UiFixture.instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
    Home1037Ui.nav(repo,"page-back",Screen.STORIES)
    assertEquals(today.toString(),repo.state.value.reading.timelineDay)
   }
   Home1037Ui.nav(repo,"nav-ours",Screen.OURS)
   assertNull(D14UiFixture.find("ours-note-write"));assertNull(D14UiFixture.find("ours-notes"));assertNull(D14UiFixture.find("ours-moods"))
   shot("ours-history-moved")
   Home1037Ui.nav(repo,"ours-events",Screen.EVENTS);shot("events-list")
   Home1037Ui.nav(repo,"page-back",Screen.OURS)
   Home1037Ui.nav(repo,"ours-wishes",Screen.WISHES)
   Home1037Ui.nav(repo,"wish-new",Screen.WISH_EDITOR)
   assertEquals("尚未完成 · 尚未关联日记",D14UiFixture.visibleText("wish-business-state"));shot("wish-editor")
  }
 }
 @Test fun automaticQuestionAndAnswerPrivacy()=runBlocking {
  D14UiFixture.launch().use{s->
   suspend fun open(role:String):cn.heartdiary.m1.lab.ui.DiaryScreenModel{
    val r=Home1037Ui.login(s,role)
    if(r.state.value.screen!=Screen.OURS)Home1037Ui.nav(r,"nav-ours",Screen.OURS)
    Home1037Ui.nav(r,"ours-questions",Screen.QUESTIONS)
    D14UiFixture.waitUntil("today assigned automatically"){r.questions.view.value.day!=null&&r.questions.view.value.phase=="READY"}
    return r
   }
   fun answer(r:cn.heartdiary.m1.lab.ui.DiaryScreenModel,body:String){
    D14UiFixture.text("question-text",body);FunctionalUi.hideIme(s)
    Home1037Ui.tap("question-save")
    D14UiFixture.waitUntil("answer confirmed"){r.questions.state.value.phase=="SAVED"}
   }
   var r=open("peng")
   val id=r.questions.view.value.day!!.getString("id")
   assertEquals("双方待回答",D14UiFixture.visibleText("question-peer-locked"))
   assertNull(D14UiFixture.find("question-assign"))
   val a="想一起散步，看看傍晚的云。"
   answer(r,a)
   assertEquals("我已回答 · 等TA回答",D14UiFixture.visibleText("question-answer-status"));D14UiFixture.screenshot("1038-question-waiting")
   r=open("ping")
   assertEquals(id,r.questions.view.value.day!!.getString("id"))
   assertEquals("TA 已回答，回答后可查看",D14UiFixture.visibleText("question-peer-locked"))
   assertFalse(r.questions.view.value.day!!.getJSONObject("answers").has("0"));assertNull(D14UiFixture.find("question-answer-0"))
   D14UiFixture.screenshot("1038-question-peer-ready")
   answer(r,"我们可以一起带上相机。")
   assertEquals(a,D14UiFixture.visibleText("question-answer-0"))
   assertNull(D14UiFixture.find("question-status"))
   D14UiFixture.screenshot("1038-question-both-answered")
   val original=D14UiFixture.visibleText("question-answer-1")
   Home1037Ui.tap("question-edit-again")
   D14UiFixture.node("question-text")
   assertNull(D14UiFixture.find("question-answer-1"))
   D14UiFixture.text("question-text","只保存在本机的修改")
   FunctionalUi.hideIme(s)
   Home1037Ui.tap("question-edit-cancel")
   D14UiFixture.waitUntil("saved original returns after cancelling only the unsent modification"){r.questions.state.value.phase=="READ_ONLY"&&D14UiFixture.find("question-answer-1")!=null}
   assertEquals(original,D14UiFixture.visibleText("question-answer-1"))
   assertNull(D14UiFixture.find("question-text"))
   assertEquals(a,D14UiFixture.visibleText("question-answer-0"))
  }
 }
}
