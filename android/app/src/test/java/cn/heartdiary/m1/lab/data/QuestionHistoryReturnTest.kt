package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QuestionHistoryReturnTest {
    private val origin = PageStamp(RequestStamp("peng", "device", 2, "session", "dataset"), "questions")
    private val child = origin.copy(scope = origin.scope.copy(mediaGeneration = "child-media"), nonce = "past-answer")
    private val returned = origin.copy(scope = origin.scope.copy(mediaGeneration = "return-media"), nonce = "questions-again")
    private var page = DiaryPage(stamp = origin, screen = Screen.QUESTIONS, filter = "incomplete", phase = "READY")
    private val data = SitesInlineWishRepositoryTest.Storage()
    private val access = PageAccess({ it == page.stamp }, { page }, { page = it }, { _, _ -> })
    private val cache = object : DisposableReadCache {
        override suspend fun readDisposableCache(stamp: RequestStamp, key: String): String? = null
        override suspend fun writeDisposableCache(stamp: RequestStamp, key: String, value: String, keep: Int, current: () -> Boolean) = emptyList<String>()
        override suspend fun removeDisposableCache(stamp: RequestStamp, key: String, current: () -> Boolean): String? = null
        override suspend fun dropAlbumCacheFamily(stamp: RequestStamp, prefix: String, current: () -> Boolean) = Unit
    }
    private fun repo() = QuestionsRepository(data, access, PrivateReads(data, cache) { it == page.stamp }, { _, _ -> }, { _, _, _, _ -> })
    private fun row(date: String) = JSONObject().put("id", "day:$date").put("date", date).put("question", "合成问题")
        .put("answered", JSONArray().put(false).put(true)).put("answers", JSONObject())
    private fun body(vararg dates: String) = JSONObject().put("today", "2026-11-18")
        .put("items", JSONArray(dates.map(::row))).put("nextCursor", "2026-11-15").put("total", 10).put("incompleteCount", 10)
    private fun childPage() = DiaryPage(stamp = child, screen = Screen.QUESTION_DAY, id = "2026-11-17", phase = "READY")

    @Test fun clearDropsAnswersButReturnsFilterRevealLoadedRangeAndAnchorIntent() = runBlocking {
        val repository = repo()
        repository.acceptInlineHistory(origin, body("2026-11-17", "2026-11-16"), true)
        val captured = repository.captureHistoryReturn(origin, "2026-11-17", true, true, 860, "2026-11-17", -20)
        repository.clear() // The same boundary used before entering QUESTION_DAY.
        page = childPage()
        repository.bindHistoryReturn(child, captured)
        repository.clear() // Back clears the child before publishing the restored parent.
        page = DiaryPage(stamp = returned, screen = Screen.QUESTIONS, filter = "incomplete", phase = "READY")
        val intent = checkNotNull(repository.takeHistoryReturn(returned))
        assertEquals("incomplete", intent.filter)
        assertTrue(intent.revealToday)
        assertTrue(intent.draftsExpanded)
        assertEquals(2, intent.loadedItems)
        assertEquals("2026-11-16", intent.loadedThroughDate)
        assertEquals(860, intent.scroll)
        assertEquals("2026-11-17", intent.anchorDate)
        assertEquals(-20, intent.anchorOffset)
        assertTrue(repository.inlineHistory.value.items.isEmpty())
        assertNull(repository.view.value.day)
        assertEquals("", repository.state.value.text)
        assertNull(repository.takeHistoryReturn(returned))

        repository.loadInlineHistory(returned, incomplete = true)
        assertEquals("A failed fresh read must not revive the old answers", "FAILED", repository.inlineHistory.value.phase)
        assertTrue(repository.inlineHistory.value.items.isEmpty())
    }

    @Test fun anotherRouteOrAnotherIdentityCannotConsumeTheReadingReturn() {
        val intent = QuestionHistoryReturn(origin.scope, "2026-11-17", "incomplete", true, false, 300, 40, "2026-10-01", "2026-11-17", 20)
        val returns = QuestionHistoryReturns()
        returns.bind(childPage(), intent)
        returns.leaving(childPage())
        returns.leaving(DiaryPage(stamp = returned, screen = Screen.OURS))
        assertNull(returns.take(page.copy(stamp = returned)))
        returns.bind(childPage(), intent)
        returns.leaving(childPage())
        assertNull(returns.take(page.copy(stamp = returned.copy(scope = returned.scope.copy(accountKey = "ping")))))
        assertTrue(runCatching { returns.bind(childPage().copy(stamp = child.copy(scope = child.scope.copy(datasetEpoch = "another"))), intent) }.isFailure)
        assertTrue(runCatching { returns.bind(childPage().copy(id = "2026-11-16"), intent) }.isFailure)
    }

    @Test fun freshPaginationRestoresTheLoadedRangeEvenWhenTheSavedScrollIsNearTheTop() {
        val intent = QuestionHistoryReturn(origin.scope, "2026-11-17", "incomplete", true, false, 10, 2, "2026-11-15", null, 0)
        val first = QuestionView(phase = "READY", history = true, incomplete = true,
            items = listOf(row("2026-11-17"), row("2026-11-16")), nextCursor = "2026-11-16")
        assertTrue("Newer rows must not erase the previously loaded older range", intent.needsMore(first))
        assertFalse(intent.needsMore(first.copy(items = first.items + row("2026-11-15"))))
        assertFalse(intent.needsMore(first.copy(nextCursor = null)))
        assertFalse(intent.needsMore(first.copy(phase = "FAILED")))
        assertFalse(intent.needsMore(first.copy(incomplete = false)))
    }

    @Test fun restoredRevealNeverAuthorizesAnUnearnedPeerAnswer() {
        val repository = repo()
        val invalid = body("2026-11-17").also {
            it.getJSONArray("items").getJSONObject(0).getJSONObject("answers").put("1", "不应显示的合成答案")
        }
        assertTrue(runCatching { repository.acceptInlineHistory(origin, invalid, true) }.isFailure)
        assertTrue(repository.inlineHistory.value.items.isEmpty())
    }
}
