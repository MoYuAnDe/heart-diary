package cn.heartdiary.m1.lab.data

import java.net.URLEncoder
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONArray
import org.json.JSONObject

private val diaryId = Regex("[A-Za-z0-9_-]{1,80}")
private val diaryCursor = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
private val diaryTime = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")

internal fun diaryReadId(id: String): String = id.also { require(diaryId.matches(it)) }

internal fun allowedDiaryReadPath(method: String, path: String): Boolean {
    if (method != "GET" || path.length > 4_800) return false
    val route = path.substringBefore('?')
    if (route.matches(Regex("/api/v3/entries/[A-Za-z0-9_-]{1,80}/history/[A-Za-z0-9_-]{1,80}"))) return path == route
    val keys = when {
        route == "/api/v3/entries" -> setOf("date", "from", "to", "undated", "favorite", "author", "q", "limit", "cursor", "anchorId")
        route == "/api/v3/entry-days" -> setOf("month", "from", "to")
        route.matches(Regex("/api/v3/entries/[A-Za-z0-9_-]{1,80}/history")) -> setOf("limit", "cursor")
        else -> return false
    }
    if (route == path) return route != "/api/v3/entry-days"
    val seen = mutableSetOf<String>()
    return path.substringAfter('?').split('&').all { part ->
        val key = part.substringBefore('=')
        val value = part.substringAfter('=', "")
        key in keys && seen.add(key) && value.matches(Regex("(?:[A-Za-z0-9_.~*-]|%[A-Fa-f0-9]{2})+"))
    }
}

internal data class DiaryEntryQuery(
    val date: LocalDate? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val undated: Boolean = false,
    val favorite: Boolean = false,
    val author: String? = null,
    val text: String? = null,
    val limit: Int = 24
) {
    init {
        require(listOfNotNull(date, from, to).all { it.year in 1..9999 })
        require(!(date != null && undated) && (!(date != null || undated) || from == null && to == null))
        require(from == null || to == null || from <= to)
        require(author == null || author in setOf("peng", "ping", "unknown"))
        require(text == null || text.length in 1..200)
        require(limit in 1..48)
    }

    fun path(cursor: String? = null, anchorId: String? = null): String {
        require(cursor == null || anchorId == null)
        return "/api/v3/entries?" + listOfNotNull(
            date?.let { "date=$it" }, from?.let { "from=$it" }, to?.let { "to=$it" },
            if (undated) "undated=1" else null, if (favorite) "favorite=1" else null,
            author?.let { "author=$it" }, text?.let { "q=" + URLEncoder.encode(it, "UTF-8").replace("+", "%20") },
            "limit=$limit", cursor?.let { "cursor=" + checkedDiaryCursor(it) },
            anchorId?.let { "anchorId=" + diaryReadId(it) }
        ).joinToString("&")
    }

    fun acceptsDay(day: LocalDate?): Boolean = when {
        undated -> day == null
        date != null -> day == date
        from != null || to != null -> day != null && (from == null || day >= from) && (to == null || day <= to)
        else -> true
    }
}

private fun checkedDiaryCursor(value: String): String = value.also {
    require(it.length <= 2048 && diaryCursor.matches(it)) { "INVALID_DIARY_CURSOR" }
}

internal fun diaryDaysPath(month: YearMonth): String {
    require(month.year in 1..9999)
    return "/api/v3/entry-days?month=$month"
}

internal fun diaryHistoryPath(id: String, cursor: String? = null, historyId: String? = null): String {
    require(cursor == null || historyId == null)
    val path = "/api/v3/entries/${diaryReadId(id)}/history"
    return when {
        historyId != null -> "$path/${diaryReadId(historyId)}"
        cursor != null -> "$path?cursor=${checkedDiaryCursor(cursor)}"
        else -> path
    }
}

internal data class DiaryReadWindow(
    val snapshot: String?,
    val rows: List<JSONObject>,
    val nextCursor: String?,
    private val usedCursors: Set<String> = emptySet()
) {
    fun append(cursor: String, next: DiaryReadWindow, idKey: String): DiaryReadWindow {
        check(snapshot != null && snapshot == next.snapshot && cursor == nextCursor && cursor !in usedCursors) { "DIARY_PAGE_CHANGED" }
        val used = usedCursors + cursor
        check(next.nextCursor !in used) { "REPEATED_DIARY_CURSOR" }
        val ids = rows.mapTo(mutableSetOf()) { it.getString(idKey) }
        check(next.rows.all { ids.add(it.getString(idKey)) }) { "DUPLICATE_DIARY_PAGE_ROW" }
        return DiaryReadWindow(snapshot, rows + next.rows, next.nextCursor, used)
    }

    fun resumed(first: DiaryReadWindow): DiaryReadWindow =
        if (snapshot != null && snapshot == first.snapshot && first.rows.map(JSONObject::toString) == rows.take(first.rows.size).map(JSONObject::toString) &&
            (first.nextCursor == nextCursor || first.nextCursor in usedCursors)) this else first
}

private fun rows(body: JSONArray): List<JSONObject> = (0 until body.length()).map(body::getJSONObject)
private fun version(body: JSONObject): String = (body.get("snapshot") as String).also { check(it.length in 1..256) }
private fun integer(row: JSONObject, key: String, min: Long): Long {
    val value = when (val raw = row.get(key)) {
        is Int -> raw.toLong()
        is Long -> raw
        else -> error("INVALID_DIARY_REVISION")
    }
    check(value in min..9007199254740991L)
    return value
}

private fun readWindow(body: JSONObject, rowKey: String, idKey: String, limit: Int): DiaryReadWindow {
    val page = rows(body.getJSONArray(rowKey))
    val cursor = body.get("nextCursor").let { if (it == JSONObject.NULL) null else checkedDiaryCursor(it as String) }
    check(page.size <= limit && (cursor == null || page.isNotEmpty()) && page.map { diaryReadId(it.getString(idKey)) }.toSet().size == page.size)
    return DiaryReadWindow(version(body), page, cursor)
}

internal fun readDiaryEntries(body: JSONObject, query: DiaryEntryQuery): DiaryReadWindow =
    readWindow(body, "entries", "id", query.limit).also { window ->
        for (entry in window.rows) {
            val date = entry.get("date").let { if (it == JSONObject.NULL) null else checkNotNull(StoryReadingPolicy.date(it as String)) }
            val time = entry.get("time")
            val author = entry.getString("authorRole")
            check(query.acceptsDay(date) && (time == JSONObject.NULL || time is String && diaryTime.matches(time)))
            check(author in setOf("peng", "ping", "unknown") && (query.author == null || author == query.author))
            check(!query.favorite || entry.getBoolean("favorite"))
            integer(entry, "revision", 1)
            integer(entry, "orderRevision", 0)
            check(entry.getString("textPreview").toByteArray(Charsets.UTF_8).size <= 2048 && entry.get("textTruncated") is Boolean)
            val photos = rows(entry.getJSONArray("photos"))
            check(photos.size <= 9)
            val attachments = mutableSetOf<String>()
            for ((index, photo) in photos.withIndex()) {
                val attachment = diaryReadId(photo.getString("attachmentId"))
                val asset = diaryReadId(photo.getString("assetId"))
                check(attachment != asset && integer(photo, "sortOrder", 0) == index.toLong() && attachments.add(attachment))
            }
            if (entry.has("assetId")) check(photos.isEmpty() && diaryId.matches(entry.getString("assetId")))
        }
    }

internal data class DiaryDayMarks(val dates: Set<LocalDate>, val undatedCount: Long)

internal fun readDiaryDays(body: JSONObject, month: YearMonth): DiaryDayMarks {
    version(body)
    val days = rows(body.getJSONArray("days")).map { day ->
        val date = checkNotNull(StoryReadingPolicy.date(day.getString("date")))
        check(YearMonth.from(date) == month)
        integer(day, "count", 1)
        date
    }
    check(days.zipWithNext().all { (a, b) -> a < b })
    return DiaryDayMarks(days.toSet(), integer(body, "undatedCount", 0))
}

internal fun readDiaryHistory(body: JSONObject): DiaryReadWindow = readWindow(body, "history", "historyId", 48).also { window ->
    for (row in window.rows) {
        val toRevision = integer(row, "toRevision", 1)
        if (!row.isNull("fromRevision")) check(integer(row, "fromRevision", 1) < toRevision)
        check(row.getString("actorRole") in setOf("peng", "ping", "admin") && row.get("deleted") is Boolean)
    }
}

internal fun readDiarySnapshot(body: JSONObject, id: String, historyId: String): JSONObject {
    check(body.getString("historyId") == historyId)
    val snapshot = body.getJSONObject("snapshot")
    check(snapshot.getJSONObject("entry").getString("id") == id && snapshot.get("deleted") is Boolean)
    snapshot.getJSONArray("links")
    return body
}
