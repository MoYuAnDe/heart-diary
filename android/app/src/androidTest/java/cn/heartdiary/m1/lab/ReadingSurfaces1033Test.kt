package cn.heartdiary.m1.lab

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import cn.heartdiary.m1.lab.ui.*
import org.junit.Assert.*
import org.junit.Test

/** Isolated 1033 component data only. No account, service, repository or stored-photo edits. */
class ReadingSurfaces1033Test {
 @Test fun storyDayControlsHaveNoSearchAndCalendarCancelKeepsDay() {
  val today=java.time.LocalDate.of(2026,10,21)
  val day=mutableStateOf(today)
  D14UiFixture.launch().use { scenario ->
   scenario.onActivity { activity -> activity.setContent { DiaryTheme {
    Column(Modifier.semantics { testTagsAsResourceId=true }) {
     StoryDayChooser(day.value,today){day.value=it}
    }
   } } }
   D14UiFixture.node("story-date")
   assertNull(D14UiFixture.find("story-search"))
   assertNull(D14UiFixture.find("stories-filters"))
   assertNull(D14UiFixture.find("story-today"))
   D14UiFixture.click("story-prev-day")
   D14UiFixture.node("story-today")
   assertEquals(today.minusDays(1),day.value)
   D14UiFixture.click("story-date")
   D14UiFixture.node("story-date-confirm")
   D14UiFixture.click("story-date-cancel")
   D14UiFixture.waitUntil("date dialog closed"){D14UiFixture.find("story-date-confirm")==null}
   assertEquals(today.minusDays(1),day.value)
   D14UiFixture.click("story-today")
   D14UiFixture.waitUntil("back at today"){day.value==today&&D14UiFixture.find("story-today")==null}
   assertNotNull(D14UiFixture.node("story-next-day"))
  }
 }

 @Test fun albumDatesStayBehindTheFilterEntryAndCancelKeepsTheAppliedRange() {
  D14UiFixture.launch().use { scenario ->
   scenario.onActivity { activity -> activity.setContent { DiaryTheme {
    Column(Modifier.semantics { testTagsAsResourceId=true }) {
     AlbumFilterControls("month:1903-02",false,{ error("1033 cancellation must not apply") },{},{})
    }
   } } }
   D14UiFixture.waitUntil("1033 album range summary") { D14UiFixture.find("album-filters")!=null }
   assertNull(D14UiFixture.find("album-filter-year"))
   assertTrue(D14UiFixture.visibleText("album-active-filter").contains("1903"))
   D14UiFixture.click("album-filters")
   D14UiFixture.waitUntil("1033 album panel expanded") { D14UiFixture.find("album-filter-panel")!=null }
   for(kind in listOf("year","month","day"))assertNotNull(D14UiFixture.node("album-filter-$kind"))
   D14UiFixture.click("album-filter-day")
   D14UiFixture.click("album-filter-cancel")
   D14UiFixture.waitUntil("1033 album panel cancelled") { D14UiFixture.find("album-filter-panel")==null }
   assertTrue(D14UiFixture.visibleText("album-active-filter").contains("1903"))
   assertNull(D14UiFixture.find("album-filter-value"))
  }
 }

}
