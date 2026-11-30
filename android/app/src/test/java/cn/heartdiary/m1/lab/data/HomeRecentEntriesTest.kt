package cn.heartdiary.m1.lab.data

import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class HomeRecentEntriesTest {
    private val today = LocalDate.parse("2026-11-25")
    private val yesterday = today.minusDays(1)

    private fun row(id: String, date: LocalDate = today, role: String = "peng") = JSONObject()
        .put("id", id).put("date", date.toString()).put("authorRole", role)
        .put("revision", 1).put("orderRevision", 0).put("time", "10:15")
        .put("textPreview", "Synthetic diary").put("textTruncated", false).put("photos", JSONArray())

    private fun body(rows: List<JSONObject>, count: Int = rows.size, mode: String = "history") = JSONObject()
        .put("entries", JSONArray(rows)).put("storyCount", count).put("mode", mode)

    private fun page(rows: List<JSONObject>, next: String? = null, snapshot: String = "confirmed") = JSONObject()
        .put("entries", JSONArray(rows)).put("nextCursor", next ?: JSONObject.NULL).put("snapshot", snapshot)

    @Test fun keepsEveryTodayEntryInServiceOrderWithoutHistoricalPadding() {
        for (size in listOf(1, 3, 10)) {
            val todays = (1..size).map { row("d-$it", role = if (it % 2 == 0) "ping" else "peng") }
            val selection = homeRecentSelection(body(todays + row("past", yesterday)), today)
            assertEquals(todays, selection.rows)
            assertFalse(selection.needsHistory)
        }
    }

    @Test fun retainsZeroOneOrTwoAndBoundsAnAlreadyCompleteHistoryToThree() {
        val past = (1..5).map { row("past-$it", yesterday) }
        for (size in listOf(0, 1, 2, 5)) {
            val selection = homeRecentSelection(body(past.take(size)), today)
            assertEquals(past.take(size.coerceAtMost(3)), selection.rows)
            assertFalse(selection.needsHistory)
        }
        assertTrue(homeRecentSelection(body(past.take(1), 5, "recent-days"), today).needsHistory)
    }

    @Test fun businessDayRolloverAndDeletedLastEntrySwitchToVerifiedHistory() {
        val last = row("last-today")
        val older = row("older", yesterday)
        assertEquals(listOf(last), homeRecentSelection(body(listOf(last, older)), today).rows)
        assertEquals(listOf(last, older), homeRecentSelection(body(listOf(last, older)), today.plusDays(1)).rows)
        val deleted = row("deleted").put("deleted", true)
        val draft = row("draft").put("draft", true)
        val selection = homeRecentSelection(body(listOf(deleted, draft, older), 4), today)
        assertEquals(listOf(older), selection.rows)
        assertTrue(selection.needsHistory)
    }

    @Test fun readsEveryTodayPageAndOnlyTheFirstThreeHistoricalCards() = runBlocking {
        val paths = mutableListOf<String>()
        val todayQuery = homeRecentTodayQuery(today)
        val archiveQuery = homeRecentHistoryQuery(today)
        val rows = (1..27).map { row("day-$it") }
        val historical = (1..3).map { row("past-$it", yesterday) }
        val answers = mapOf(
            "/api/v3/entries?date=$today&limit=24" to page(rows.take(24), "second.signature"),
            "/api/v3/entries?date=$today&limit=24&cursor=second.signature" to page(rows.drop(24)),
            "/api/v3/entries?to=$yesterday&limit=3" to page(historical, "history.signature"),
        )
        suspend fun read(path: String): JSONObject? {
            paths.add(path)
            return answers[path]
        }
        assertEquals(rows.map { it.getString("id") }, readHomeDiaryRows(todayQuery, ::read)?.map { it.getString("id") })
        assertEquals(historical.map { it.getString("id") }, readHomeDiaryRows(archiveQuery, ::read)?.map { it.getString("id") })
        assertEquals(answers.keys.toList(), paths)
        assertNull(readHomeDiaryRows(todayQuery) { path -> answers[path].takeIf { path == todayQuery.path() } })
    }
}
