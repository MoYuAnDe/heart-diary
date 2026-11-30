package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SitesQuestionHistoryRepositoryTest {
    private val stamp = PageStamp(RequestStamp("peng", "test-device", 1, "test-scope", "test-epoch"))
    private var page = DiaryPage(stamp = stamp, screen = Screen.QUESTIONS, phase = "READY")
    private val access = PageAccess({ it == page.stamp }, { page }, { page = it }, { _, _ -> })
    private val data = SitesInlineWishRepositoryTest.Storage()
    private val disposable = object : DisposableReadCache {
        override suspend fun readDisposableCache(stamp: RequestStamp, key: String): String? = null
        override suspend fun writeDisposableCache(stamp: RequestStamp, key: String, value: String, keep: Int, current: () -> Boolean) = emptyList<String>()
        override suspend fun removeDisposableCache(stamp: RequestStamp, key: String, current: () -> Boolean): String? = null
        override suspend fun dropAlbumCacheFamily(stamp: RequestStamp, prefix: String, current: () -> Boolean) = Unit
    }
    private fun repository() = QuestionsRepository(data, access, PrivateReads(data, disposable) { it == page.stamp }, { _, _ -> }, { _, _, _, _ -> })
    private fun day(date: String, ownAnswered: Boolean = false, peerAnswered: Boolean = true) = JSONObject()
        .put("id", "day:$date").put("date", date).put("question", "合成问题")
        .put("answered", JSONArray().put(ownAnswered).put(peerAnswered))
        .put("answers", JSONObject().also { if (ownAnswered) it.put("0", "我的合成答案") })
    private fun history(item: JSONObject, cursor: String? = null) = JSONObject().put("today", "2026-11-18")
        .put("items", JSONArray().put(item)).put("nextCursor", cursor ?: JSONObject.NULL)
        .put("total", 2).put("incompleteCount", 2)

    @Test fun loadingAndFilteringHistoryKeepsTodayInputAndItsFrozenCommand() {
        val repository = repository()
        val current = QuestionForm("day:2026-11-18", "2026-11-18", "今天的合成问题", "尚未提交的最后输入", frozen = "opaque-retained-request", phase = "PENDING")
        repository.state.value = current
        repository.view.value = QuestionView("READY", "2026-11-18", day("2026-11-18"))
        repository.acceptInlineHistory(stamp, history(day("2026-11-17")), incomplete = false)
        repository.acceptInlineHistory(stamp, history(day("2026-11-16")), incomplete = true)
        assertEquals(current, repository.state.value)
        assertFalse(repository.view.value.history)
        assertEquals("2026-11-18", repository.view.value.day!!.getString("date"))
        assertEquals("2026-11-16", repository.inlineHistory.value.items.single().getString("date"))
    }

    @Test fun unearnedPeerAnswerIsRejectedBeforeHistoryCanExposeIt() {
        val repository = repository()
        val invalid = day("2026-11-17").also { it.getJSONObject("answers").put("1", "不得展示的合成答案") }
        assertTrue(runCatching { repository.acceptInlineHistory(stamp, history(invalid), false) }.isFailure)
        assertTrue(repository.inlineHistory.value.items.isEmpty())
    }

    @Test fun stalePageCannotAppendRowsOrChangeTheActiveAccount() {
        val repository = repository()
        repository.acceptInlineHistory(stamp, history(day("2026-11-17"), "2026-11-17"), false)
        page = page.copy(stamp = PageStamp(stamp.scope.copy(accountKey = "ping", scopeNonce = "new-scope")))
        assertTrue(runCatching { repository.acceptInlineHistory(stamp, history(day("2026-11-16")), false, "2026-11-17") }.isFailure)
        assertEquals(listOf("2026-11-17"), repository.inlineHistory.value.items.map { it.getString("date") })
    }

    @Test fun historyPaginationAppendsWithoutDuplicatesAndNeverIncludesToday() {
        val repository = repository()
        repository.acceptInlineHistory(stamp, history(day("2026-11-17"), "2026-11-17"), false)
        repository.acceptInlineHistory(stamp, history(day("2026-11-16")), false, "2026-11-17")
        assertEquals(2, repository.inlineHistory.value.items.size)
        assertTrue(runCatching { repository.acceptInlineHistory(stamp, history(day("2026-11-18")), false) }.isFailure)
        assertEquals(2, repository.inlineHistory.value.items.size)
    }
}
