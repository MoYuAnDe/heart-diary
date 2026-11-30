package cn.heartdiary.m1.lab.data

import java.time.LocalDate
import org.json.JSONObject

internal const val HOME_PATH = "/api/v2/home"
private const val homeHistorySize = 3

internal data class HomeRecentSelection(val rows: List<JSONObject>?, val needsHistory: Boolean = false)

internal fun homeRecentSelection(home: JSONObject, today: LocalDate): HomeRecentSelection {
    val entries = home.optJSONArray("entries") ?: return HomeRecentSelection(null)
    val dated = (0 until entries.length()).mapNotNull { index ->
        val entry = entries.getJSONObject(index)
        val date = StoryReadingPolicy.date(entry.opt("date") as? String) ?: return@mapNotNull null
        if (date > today || entry.optBoolean("draft") || entry.optBoolean("deleted") || !entry.isNull("deletedAt")) {
            return@mapNotNull null
        }
        entry to date
    }
    val current = dated.filter { (_, date) -> date == today }
    if (current.isNotEmpty()) return HomeRecentSelection(current.map { it.first })
    val history = dated.take(homeHistorySize).map { it.first }
    return HomeRecentSelection(history, history.size < homeHistorySize &&
        home.optString("mode") != "empty" && home.optLong("storyCount", history.size.toLong()) > history.size)
}

internal fun homeRecentTodayQuery(today: LocalDate) = DiaryEntryQuery(date = today)

internal fun homeRecentHistoryQuery(today: LocalDate) = DiaryEntryQuery(to = today.minusDays(1), limit = homeHistorySize)

internal suspend fun readHomeDiaryRows(
    query: DiaryEntryQuery,
    read: suspend (String) -> JSONObject?,
): List<JSONObject>? {
    var window = read(query.path())?.let { readDiaryEntries(it, query) } ?: return null
    if (query.date != null) {
        while (true) {
            val cursor = window.nextCursor ?: break
            val next = read(query.path(cursor)) ?: return null
            window = window.append(cursor, readDiaryEntries(next, query), "id")
        }
    }
    return window.rows
}
