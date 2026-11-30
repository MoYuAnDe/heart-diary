package cn.heartdiary.m1.lab

import androidx.activity.compose.setContent
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReading
import cn.heartdiary.m1.lab.ui.DiaryTheme
import cn.heartdiary.m1.lab.ui.DiaryRose
import cn.heartdiary.m1.lab.ui.StoryBrowser
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real story calendar with synthetic projections, without a private service connection. */
class StoryCalendar1048UiTest {
 @Test fun calendarOnlyMarksDatedDiaryRowsAndKeepsSelectionWhileBrowsingMonths()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context,false)
  val stamp=PageStamp(engine.pageBoundary(checkNotNull(engine.state.value.stamp)))
  val repo=DiaryScreenModel(engine)
  fun row(id:String,day:String?)=JSONObject().put("id",id).put("date",day?:JSONObject.NULL)
  val page=DiaryPage(stamp,Screen.STORIES,phase="READY",rows=listOf(
   row("nov-one","2026-11-04"),row("nov-two","2026-11-04"),
   row("dec-one","2026-12-06"),row("unknown",null)),
   reading=StoryReading(timelineDay="2026-11-04"))
  D14UiFixture.launch().use{scenario->
   scenario.onActivity{activity->activity.setContent{DiaryTheme{
    Column(Modifier.fillMaxSize().safeDrawingPadding().semantics{testTagsAsResourceId=true}){
     StoryBrowser(repo,stamp,page,{})
    }
   }}}
   D14UiFixture.click("story-date")
   fun spoken(node:AccessibilityNodeInfo):String=(listOfNotNull(node.contentDescription?.toString())+
    (0 until node.childCount).mapNotNull{node.getChild(it)?.let(::spoken)}).joinToString(" ")
   fun description(day:Int)=spoken(D14UiFixture.node("story-date-day-$day"))
   assertEquals("two diaries on Nov 4 should mark one day",1,Regex("有日记").findAll(description(4)).count())
   assertTrue("the marked date is still selected",D14UiFixture.visibleText("story-date-stage-day").contains("已选 2026年11月4日"))
   for(day in listOf(5,6,7))assertFalse("a day with no diary is unmarked: $day",description(day).contains("有日记"))
   fun box(day:Int)=Rect().also{D14UiFixture.node("story-date-day-$day").getBoundsInScreen(it)}
   val first=box(1);val columnWidth=box(2).centerX()-first.centerX();val rowHeight=box(8).centerY()-first.centerY()
   assertTrue(columnWidth>0&&rowHeight>0)
   D14UiFixture.screenshot("1048-story-calendar")
   D14UiFixture.click("story-date-next-month")
   // Accessibility services can retain nodes with recycled day numbers across months. Verify the
   // rendered markers in the real Android frame, using the unchanged calendar grid coordinates.
   fun dot(frame:android.graphics.Bitmap,column:Int,row:Int):Boolean {
    val x=first.centerX()+column*columnWidth
    val y=first.bottom+row*rowHeight-(7*C01Fixture.context.resources.displayMetrics.density).toInt()
    return (-2..2).any{dx->(-2..2).any{dy->frame.getPixel(x+dx,y+dy)==DiaryRose.toArgb()}}
   }
   D14UiFixture.waitUntil("Sunday Dec 6 has the dot and Friday Dec 4 does not",seconds=5){
    D14UiFixture.screenshot("1048-story-calendar-next-month")
    val frame=checkNotNull(BitmapFactory.decodeFile(C01Fixture.file("d14-screen-1048-story-calendar-next-month.png").path))
    try {dot(frame,0,1)&&!dot(frame,5,0)} finally {frame.recycle()}
   }
   val tap="input tap ${first.centerX()} ${first.centerY()+rowHeight}"
   android.os.ParcelFileDescriptor.AutoCloseInputStream(D14UiFixture.instrumentation.uiAutomation.executeShellCommand(tap)).use{it.readBytes()}
   D14UiFixture.waitUntil("the date stays selected after its press feedback ends",seconds=4){
    D14UiFixture.screenshot("1048-story-calendar-picked")
    val picked=checkNotNull(BitmapFactory.decodeFile(C01Fixture.file("d14-screen-1048-story-calendar-picked.png").path))
    try {picked.getPixel(first.centerX()-20,first.centerY()+rowHeight-20)==DiaryRose.toArgb()} finally {picked.recycle()}
   }
   D14UiFixture.click("story-date-cancel")
   assertTrue(D14UiFixture.visibleText("story-date").contains("2026-11-04"))
  }
  repo.close()
 }
}
