package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs the real app against the ARCH-02 in-memory backend over the isolated emulator reverse. */
class DiaryPagination1051UiTest {
    @Test fun scrollToNextPageAndReturnToTheSameEntry() = runBlocking {
        assertTrue(BuildConfig.LEGACY_FIXTURE_LOGIN)
        assertEquals("http://127.0.0.1:47831", BuildConfig.API_BASE)
        val engine = LabEngine.get(C01Fixture.context)
        assertTrue(engine.registerDevice("peng", "arch02-peng-synthetic"))
        D14UiFixture.launch().use { scenario ->
            val repo = D14UiFixture.navigator(scenario)
            D14UiFixture.waitUntil("initial app destination is ready") {
                val page = repo.state.value
                page.phase == "READY" && !page.busy && page.stamp?.let(repo::current) == true
            }
            if (repo.state.value.screen != Screen.STORIES) Home1037Ui.nav(repo, "nav-stories", Screen.STORIES)
            val today = StoryReadingPolicy.today()
            assertEquals(today.toString(), repo.state.value.reading.timelineDay)
            D14UiFixture.node("entry-row-arch02-entry-31")
            assertNull(D14UiFixture.find("story-search"))
            D14UiFixture.screenshot("1051-stories-first")

            D14UiFixture.click("story-date")
            val dateTag = "story-date-day-" + today.dayOfMonth
            D14UiFixture.waitUntil("today marker obtained from the date endpoint") {
                Home1037Ui.fresh(dateTag) != null && D14UiFixture.visibleText(dateTag).contains("有日记")
            }
            D14UiFixture.screenshot("1051-date-markers")
            D14UiFixture.click("story-date-confirm")

            val target = "entry-row-arch02-entry-06"
            val before = Rect()
            Home1037Ui.reveal(target)
            D14UiFixture.screenshot("1051-stories-second")
            val row = checkNotNull(Home1037Ui.fresh(target))
            row.getBoundsInScreen(before)
            assertTrue(row.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            Home1037Ui.ready(repo, Screen.DETAIL)
            assertEquals("arch02-entry-06", repo.state.value.id)
            D14UiFixture.screenshot("1051-entry-detail")
            Home1037Ui.nav(repo, "page-back", Screen.STORIES)
            assertEquals(today.toString(), repo.state.value.reading.timelineDay)
            val after = Rect()
            try {
                D14UiFixture.waitUntil("the second-page entry returns to its original position without scrolling") {
                    val current = Home1037Ui.fresh(target)
                    current?.getBoundsInScreen(after)
                    !repo.state.value.refreshing && current?.isVisibleToUser == true &&
                        kotlin.math.abs(before.top - after.top) <= 24
                }
            } catch (error: AssertionError) {
                throw AssertionError("scroll anchor changed from $before to $after", error)
            }
            D14UiFixture.screenshot("1051-stories-return")

            Home1037Ui.nav(repo, target, Screen.DETAIL)
            D14UiFixture.click("detail-actions")
            Home1037Ui.nav(repo, "entry-history", Screen.HISTORY)
            D14UiFixture.waitUntil("history index loaded from v3") {
                repo.state.value.history.any { it.optString("historyId") == "arch02-history-06" }
            }
            D14UiFixture.screenshot("1051-history-index")
            D14UiFixture.click("history-open-arch02-history-06")
            D14UiFixture.node("history-body-arch02-history-06")
            D14UiFixture.screenshot("1051-history-detail")
            Home1037Ui.nav(repo, "page-back", Screen.DETAIL)
            Home1037Ui.nav(repo, "page-back", Screen.STORIES)
            D14UiFixture.click("story-next-day")
            D14UiFixture.waitUntil("date switch uses an independent page") {
                repo.state.value.reading.timelineDay == today.plusDays(1).toString() &&
                    repo.state.value.rows.map { it.optString("id") } == listOf("arch02-adjacent")
            }
            D14UiFixture.screenshot("1051-stories-adjacent")
        }
    }
}
