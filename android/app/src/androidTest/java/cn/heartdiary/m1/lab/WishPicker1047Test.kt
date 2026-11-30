package cn.heartdiary.m1.lab

import android.graphics.Rect
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import cn.heartdiary.m1.lab.ui.DiaryTheme
import cn.heartdiary.m1.lab.ui.WishEntryPicker
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WishPicker1047Test {
 @Test fun businessDateFilterAndCancelKeepTheExistingLink(){
  val today=StoryReadingPolicy.today()
  fun row(id:String,date:String?,body:String)=JSONObject().put("id",id).put("date",date?:JSONObject.NULL).put("text",body)
  val rows=listOf(
   row("earlier",today.minusDays(2).toString(),"更早\n之前的正文"),
   row("today-a",today.toString(),"同日甲\n甲篇的正文"),
   row("today-b",today.toString(),"同日乙\n乙篇的正文"),
   row("unknown",null,"日期未记载的旧日记"),
  )
  val linked=mutableStateOf("today-b")
  val open=mutableStateOf(true)
  D14UiFixture.launch().use{scenario->
   scenario.onActivity{activity->activity.setContent{DiaryTheme{
    Surface(Modifier.semantics{testTagsAsResourceId=true}.testTag("wish-picker-test-dialog")){}
    if(open.value)WishEntryPicker(rows,linked.value,onClose={open.value=false},onChoose={linked.value=it;open.value=false})
   }}}
   fun rect(tag:String)=Rect().also{D14UiFixture.node(tag).getBoundsInScreen(it)}
   assertTrue(rect("wish-entry-today-a").top<rect("wish-entry-earlier").top)
   assertTrue(D14UiFixture.visibleText("wish-entry-today-b").contains("已关联日记"))
   D14UiFixture.click("wish-entry-date")
   D14UiFixture.click("wish-entry-date-day-${today.dayOfMonth}")
   D14UiFixture.click("wish-entry-date-confirm")
   D14UiFixture.waitUntil("both entries on the selected date are displayed"){
    D14UiFixture.find("wish-entry-today-a")!=null&&D14UiFixture.find("wish-entry-today-b")!=null&&D14UiFixture.find("wish-entry-earlier")==null
   }
   assertTrue(D14UiFixture.visibleText("wish-entry-today-a").contains("甲篇的正文"))
   assertTrue(D14UiFixture.visibleText("wish-entry-today-b").contains("乙篇的正文"))
   D14UiFixture.screenshot("1047-wish-date-choices")
   val emptyDay=(1..today.lengthOfMonth()).first{today.withDayOfMonth(it) !in listOf(today,today.minusDays(2))}
   D14UiFixture.click("wish-entry-date")
   D14UiFixture.click("wish-entry-date-day-$emptyDay")
   D14UiFixture.click("wish-entry-date-confirm")
   assertTrue(D14UiFixture.visibleText("wish-entry-empty").contains("当天没有可关联的日记"))
   D14UiFixture.click("wish-entry-clear-date")
   assertNotNull(D14UiFixture.node("wish-entry-earlier"))
   D14UiFixture.click("wish-entry-cancel")
   D14UiFixture.waitUntil("picker dismissed without a selection"){!open.value}
   assertEquals("today-b",linked.value)
   scenario.onActivity{open.value=true}
   D14UiFixture.click("wish-entry-today-a")
   D14UiFixture.waitUntil("the explicit row selection replaces the link"){!open.value&&linked.value=="today-a"}
  }
 }
}
