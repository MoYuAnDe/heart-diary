package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReading
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class SitesNavigationTest {
    @get:Rule val compose=createComposeRule()

    @Test fun fivePositionsHaveFourLabeledTabsAndIndependentCreateAction() {
        val picked=mutableListOf<SitesTab>();var created=0
        compose.setContent{DiaryTheme{SitesBottomNavigation(SitesTab.CALENDAR,{picked+=it},{created++})}}
        for(tab in SitesTab.entries)compose.onNodeWithTag("nav-${tab.name.lowercase()}").assertExists()
        compose.onNodeWithTag("nav-calendar").assertIsSelected()
        compose.onNodeWithTag("nav-stories").assertIsNotSelected()
        for(label in listOf("首页","故事","日历","我们的"))compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithTag("nav-create").performClick()
        compose.runOnIdle{assertEquals(1,created);assertTrue(picked.isEmpty())}
        compose.onNodeWithTag("nav-stories").performClick()
        compose.runOnIdle{assertEquals(listOf(SitesTab.STORIES),picked);assertEquals(1,created)}
    }

    @Test fun storyFailureSeparatesTheMessageFromTheCorrectRetryAction() {
        val read = androidx.compose.runtime.mutableStateOf(cn.heartdiary.m1.lab.data.DiaryReadLane(failed=true, more=true))
        var more = 0
        var refresh = 0
        compose.setContent { DiaryTheme { DiaryPageFooter(read.value,"story-page",{more++},{refresh++}) } }
        compose.onNodeWithText("没能加载更多日记。").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithTag("story-page-retry").assertTextEquals("重试").performClick()
        compose.runOnIdle {
            assertEquals(1,more)
            assertEquals(0,refresh)
            read.value = read.value.copy(more=false)
        }
        compose.onNodeWithText("日记暂时无法加载。").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithTag("story-page-retry").performClick()
        compose.runOnIdle { assertEquals(1,more); assertEquals(1,refresh) }
    }

    @Test fun secondaryPagesKeepTheirParentAndCalendarDoesNotBecomeStory() {
        for(screen in listOf(Screen.ALBUM,Screen.WISHES,Screen.EVENTS,Screen.SUGGESTIONS,Screen.QUESTIONS))
            assertEquals(SitesTab.OURS,sitesParentTab(screen,StoryReading(),SitesTab.HOME))
        assertEquals(SitesTab.CALENDAR,sitesParentTab(Screen.STORIES,StoryReading(calendar=true),SitesTab.HOME))
        assertEquals(SitesTab.STORIES,sitesParentTab(Screen.STORIES,StoryReading(calendar=false),SitesTab.CALENDAR))
        assertEquals(SitesTab.CALENDAR,sitesParentTab(Screen.DETAIL,StoryReading(),SitesTab.CALENDAR))
        assertEquals(SitesTab.OURS,sitesParentTab(Screen.EDITOR,StoryReading(),SitesTab.OURS))
    }

    @Test fun restoredDetailAndEditorUseThePersistedParentStack() {
        val calendar=listOf(Screen.HOME to StoryReading(),Screen.STORIES to StoryReading(calendar=true),Screen.DETAIL to StoryReading())
        assertEquals(SitesTab.CALENDAR,sitesNavigationTab(Screen.EDITOR,StoryReading(),calendar))
        assertEquals(SitesTab.STORIES,sitesNavigationTab(Screen.HISTORY,StoryReading(),listOf(Screen.STORIES to StoryReading())))
        assertEquals(SitesTab.OURS,sitesNavigationTab(Screen.DETAIL,StoryReading(),listOf(Screen.OURS to StoryReading(),Screen.ALBUM to StoryReading())))
        assertEquals(SitesTab.HOME,sitesNavigationTab(Screen.DETAIL,StoryReading(),emptyList()))
    }
}
