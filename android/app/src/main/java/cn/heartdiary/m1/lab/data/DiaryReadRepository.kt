package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.sync.ApiReply
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

internal data class DiaryReadLane(
    val window: DiaryReadWindow? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val more: Boolean = false,
    val retryBase: DiaryReadWindow? = null
) {
    val rows get() = window?.rows.orEmpty()
    val cursor get() = retryBase?.nextCursor ?: window?.nextCursor
}

internal data class StoryDiaryRead(val nonce: String? = null, val dated: DiaryReadLane = DiaryReadLane(), val undated: DiaryReadLane = DiaryReadLane())
internal data class DiaryMarksRead(val marks: DiaryDayMarks? = null, val loading: Boolean = false, val failed: Boolean = false,
    val dayCounts: Map<LocalDate, Long> = emptyMap(), val entryCount: Long? = null)

internal fun storyEntryQuery(reading: StoryReading, undated: Boolean = false): DiaryEntryQuery {
    val selected = StoryReadingPolicy.timeline(reading)
    if (undated) return DiaryEntryQuery(undated = true, favorite = selected.favoritesOnly)
    if (selected.calendar) return DiaryEntryQuery(date = checkNotNull(StoryReadingPolicy.date(selected.timelineDay)), favorite = selected.favoritesOnly)
    val month = checkNotNull(StoryReadingPolicy.month(selected.month))
    return DiaryEntryQuery(from = month.atDay(1), to = month.atEndOfMonth(), favorite = selected.favoritesOnly)
}

/** v2 supplies the complete legacy collection; filter before deriving the visible window. */
internal fun legacyStoryWindow(rows: List<JSONObject>, query: DiaryEntryQuery): DiaryReadWindow {
    val matches = rows.filter { row ->
        query.acceptsDay(StoryReadingPolicy.date(row.opt("date") as? String)) &&
            (!query.favorite || row.optBoolean("favorite")) &&
            (query.author == null || row.optString("authorRole", row.optString("owner_role")) == query.author) &&
            (query.text == null || row.optString("text", row.optString("textPreview")).contains(query.text))
    }
    val byId = matches.associateBy { it.getString("id") }
    val ordered = StoryReadingPolicy.select(matches.map {
        ReadingRow(it.getString("id"), it.opt("date") as? String, it.optBoolean("favorite"), time = it.opt("time") as? String)
    }, StoryReading())
    return DiaryReadWindow(null, ordered.map { byId.getValue(it.id) }, null)
}

/** Scope-owned reading state. Durable pages and validators stay in the existing protected Room store. */
internal class DiaryReadRepository(private val pageAccess:PageAccess,private val privateReads:PrivateReads,private val request:suspend (PageStamp,String)->cn.heartdiary.m1.lab.sync.ApiReply) {
    val story = MutableStateFlow(StoryDiaryRead())
    val marks = MutableStateFlow<Map<YearMonth, DiaryMarksRead>>(emptyMap())
    val history = MutableStateFlow(DiaryReadLane())
    private val remembered = linkedMapOf<DiaryEntryQuery, DiaryReadWindow>()
    private val paths = linkedMapOf<DiaryEntryQuery, MutableSet<String>>()
    private var datedRequest = 0L
    private var undatedRequest = 0L
    private var historyRequest = 0L
    private var markRequest = 0L
    private val markOwners = mutableMapOf<YearMonth, Pair<String, Long>>()
    private var v3Available = false
    private var legacyEntries: List<JSONObject>? = null

    private fun activeStory(p: PageStamp) = pageAccess.current(p) && pageAccess.value.screen == Screen.STORIES
    private fun activeHistory(p: PageStamp) = pageAccess.current(p) && pageAccess.value.screen == Screen.HISTORY
    private fun historyLegacyPath(id: String) = "/api/v1/entries/$id/history"
    private fun unsupported(reply: ApiReply) = reply.status == 404 && reply.body.optString("code") == "NOT_FOUND"
    private fun stale(reply: ApiReply) = reply.status == 409 && reply.body.optString("code") == "CURSOR_STALE" ||
        reply.status == 400 && reply.body.optString("code") == "INVALID_CURSOR"
    private fun denied(reply: ApiReply) = reply.status == 401 || reply.status == 403 || reply.status == 410

    private fun checked(p: PageStamp, undated: Boolean): DiaryEntryQuery {
        check(activeStory(p))
        return storyEntryQuery(pageAccess.value.reading, undated)
    }

    private fun publishStory(p: PageStamp, undated: Boolean, lane: DiaryReadLane, deniedStatus: Int? = null) {
        if (!activeStory(p)) return
        val before = story.value.takeIf { it.nonce == p.nonce } ?: StoryDiaryRead(nonce = p.nonce)
        val next = if (undated) before.copy(undated = lane) else before.copy(dated = lane)
        story.value = next
        val page = pageAccess.value
        pageAccess.value = page.copy(
            phase = when {
                deniedStatus != null -> if (deniedStatus == 401) "AUTH_REQUIRED" else "FORBIDDEN"
                next.dated.window != null -> "READY"
                next.dated.failed -> "NETWORK_ERROR"
                else -> "LOADING"
            },
            rows = next.dated.rows + next.undated.rows,
            refreshing = next.dated.window != null && next.dated.loading && !next.dated.more,
            refreshFailed = next.dated.window != null && next.dated.failed && !next.dated.more
        )
    }

    private fun remember(query: DiaryEntryQuery, window: DiaryReadWindow) {
        remembered.remove(query)
        remembered[query] = window
        while (remembered.size > 12) remembered.remove(remembered.keys.first())
    }

    private fun track(query: DiaryEntryQuery, path: String) {
        val recent = paths.getOrPut(query) { linkedSetOf() }
        recent.add(path)
        while (recent.size > 48) recent.remove(recent.first())
        while (paths.size > 16) paths.remove(paths.keys.first())
    }

    private fun readLegacy(body: JSONObject): List<JSONObject> {
        val array = body.getJSONArray("entries")
        return (0 until array.length()).map(array::getJSONObject)
    }

    private fun legacyWindow(rows: List<JSONObject>, query: DiaryEntryQuery) = legacyStoryWindow(rows, query)

    suspend fun refreshStory(p: PageStamp, undated: Boolean = false) {
        if (!activeStory(p)) return
        val query = checked(p, undated)
        val request = if (undated) ++undatedRequest else ++datedRequest
        fun active() = activeStory(p) && (if (undated) undatedRequest else datedRequest) == request
        val anchorPrefix = if (undated) "undated-entry-" else "entry-row-"
        val savedAnchor = pageAccess.value.storyAnchor?.takeIf { it.startsWith(anchorPrefix) }?.removePrefix(anchorPrefix)
        var shown = remembered[query]
        val firstPath = query.path()
        val reads = privateReads
        publishStory(p, undated, DiaryReadLane(shown, loading = true))
        try {
            track(query, firstPath)
            val reply = reads.get(p, firstPath, ::active) { cached ->
                if (shown == null && active()) {
                    var window = runCatching { readDiaryEntries(cached, query) }.getOrNull() ?: return@get
                    while (savedAnchor != null && window.rows.none { it.getString("id") == savedAnchor }) {
                        val cursor = window.nextCursor ?: break
                        val next = reads.snapshot(p, query.path(cursor = cursor)) ?: break
                        window = runCatching { window.append(cursor, readDiaryEntries(next, query), "id") }.getOrNull() ?: break
                    }
                    if (active()) {
                        shown = window
                        publishStory(p, undated, DiaryReadLane(window, loading = true))
                    }
                }
            }
            if (!active()) return
            if (reply.status == 200) {
                v3Available = true
                val first = readDiaryEntries(reply.body, query)
                var window = shown?.resumed(first) ?: first
                val previousCount = shown?.rows?.size ?: 0
                if (window === first) {
                    val needAnchor = savedAnchor != null && shown?.rows.orEmpty().none { it.getString("id") == savedAnchor } && first.rows.none { it.getString("id") == savedAnchor }
                    if (needAnchor) {
                        val path = query.path(anchorId = savedAnchor)
                        track(query, path)
                        shown = shown ?: first
                        val anchored = reads.get(p, path, ::active)
                        if (denied(anchored)) {
                            remembered.remove(query)
                            publishStory(p, undated, DiaryReadLane(), anchored.status)
                            return
                        }
                        if (anchored.status == 200) window = readDiaryEntries(anchored.body, query)
                        else if (!unsupported(anchored)) check(anchored.status == 200) { "DIARY_ANCHOR_UNAVAILABLE" }
                    }
                    while (!needAnchor && window.rows.size < previousCount) {
                        val cursor = window.nextCursor ?: break
                        val nextPath = query.path(cursor = cursor)
                        track(query, nextPath)
                        val next = reads.get(p, nextPath, ::active)
                        if (next.status != 200) {
                            if (denied(next)) {
                                remembered.remove(query)
                                publishStory(p, undated, DiaryReadLane(), next.status)
                                return
                            }
                            // The fresh first page is valid. Preserve the last coherent window when the revalidation cannot complete.
                            check(next.status == 200) { "DIARY_REFRESH_INCOMPLETE" }
                        }
                        window = window.append(cursor, readDiaryEntries(next.body, query), "id")
                    }
                }
                if (!active()) return
                remember(query, window)
                publishStory(p, undated, DiaryReadLane(window))
            } else if (unsupported(reply) && !v3Available && shown?.snapshot == null) {
                val legacy = if (undated && legacyEntries != null) ApiReply(200, JSONObject().put("entries", org.json.JSONArray(legacyEntries.orEmpty())))
                else reads.get(p, "/api/v2/entries", ::active) { cached ->
                    if (active() && shown == null) {
                        legacyEntries = readLegacy(cached)
                        shown = legacyWindow(legacyEntries.orEmpty(), query)
                        publishStory(p, undated, DiaryReadLane(shown, loading = true))
                    }
                }
                if (!active()) return
                if (denied(legacy)) {
                    remembered.remove(query)
                    publishStory(p, undated, DiaryReadLane(), legacy.status)
                    return
                }
                check(legacy.status == 200)
                legacyEntries = readLegacy(legacy.body)
                val window = legacyWindow(legacyEntries.orEmpty(), query)
                remember(query, window)
                publishStory(p, undated, DiaryReadLane(window))
            } else if (denied(reply)) {
                remembered.remove(query)
                publishStory(p, undated, DiaryReadLane(), reply.status)
            } else publishStory(p, undated, DiaryReadLane(shown, failed = true))
        } catch (e: CancellationException) {
            if (active()) publishStory(p, undated, DiaryReadLane(shown, failed = true))
            throw e
        } catch (_: Exception) {
            if (!active()) return
            if (shown == null && !v3Available) {
                val cached = runCatching { reads.snapshot(p, "/api/v2/entries") }.getOrNull()
                if (cached != null) {
                    legacyEntries = readLegacy(cached)
                    shown = legacyWindow(legacyEntries.orEmpty(), query)
                }
            }
            if (active()) publishStory(p, undated, DiaryReadLane(shown, failed = true))
        }
    }

    suspend fun moreStory(p: PageStamp, undated: Boolean = false) {
        if (!activeStory(p) || story.value.nonce != p.nonce) return
        val before = if (undated) story.value.undated else story.value.dated
        val window = before.retryBase ?: before.window ?: return
        val cursor = window.nextCursor ?: return
        if (before.loading) return
        val request = if (undated) ++undatedRequest else ++datedRequest
        val query = checked(p, undated)
        fun active() = activeStory(p) && (if (undated) undatedRequest else datedRequest) == request
        var shown = before.window ?: window
        publishStory(p, undated, before.copy(loading = true, failed = false, more = true))
        try {
            val path = query.path(cursor = cursor)
            track(query, path)
            val reply = privateReads.get(p, path, ::active) { cached ->
                if (active()) {
                    val restored = runCatching { window.append(cursor, readDiaryEntries(cached, query), "id") }.getOrNull() ?: return@get
                    shown = restored
                    publishStory(p, undated, DiaryReadLane(shown, loading = true, more = true, retryBase = window))
                }
            }
            if (!active()) return
            when {
                reply.status == 200 -> {
                    shown = window.append(cursor, readDiaryEntries(reply.body, query), "id")
                    remember(query, shown)
                    publishStory(p, undated, DiaryReadLane(shown))
                }
                stale(reply) -> refreshStory(p, undated)
                denied(reply) -> {
                    remembered.remove(query)
                    publishStory(p, undated, DiaryReadLane(), reply.status)
                }
                else -> publishStory(p, undated, DiaryReadLane(shown, failed = true, more = true, retryBase = window))
            }
        } catch (e: CancellationException) {
            if (active()) publishStory(p, undated, DiaryReadLane(shown, failed = true, more = true, retryBase = window))
            throw e
        } catch (_: Exception) {
            if (active()) {
                remember(query, shown)
                publishStory(p, undated, DiaryReadLane(shown, failed = true, more = true, retryBase = window))
            }
        }
    }

    private fun legacyMarks(month: YearMonth): DiaryMarksRead? = legacyEntries?.let { rows ->
        val dates = rows.filterNot { it.optBoolean("sample") }.map { StoryReadingPolicy.date(it.opt("date") as? String) }
        val counts = dates.filterNotNull().filter { YearMonth.from(it) == month }.groupingBy { it }.eachCount().mapValues { it.value.toLong() }
        DiaryMarksRead(DiaryDayMarks(counts.keys, dates.count { it == null }.toLong()), dayCounts = counts, entryCount = counts.values.sum())
    }

    private fun readMarkerCounts(body: JSONObject, month: YearMonth): DiaryMarksRead {
        val valid = readDiaryDays(body, month)
        val days = body.getJSONArray("days")
        val counts = (0 until days.length()).associate { index ->
            val row = days.getJSONObject(index)
            LocalDate.parse(row.getString("date")) to row.getLong("count")
        }
        return DiaryMarksRead(valid, dayCounts = counts, entryCount = counts.values.sum())
    }

    suspend fun readMarks(p: PageStamp, month: YearMonth) {
        if (!activeStory(p) || markOwners[month]?.first == p.nonce && marks.value[month]?.loading == true) return
        val owner = p.nonce to ++markRequest
        markOwners[month] = owner
        fun active() = activeStory(p) && markOwners[month] == owner
        var previous = marks.value[month] ?: DiaryMarksRead()
        fun update(value: DiaryMarksRead) {
            if (active()) marks.value = (marks.value - month + (month to value)).entries.toList().takeLast(12).associate { it.toPair() }
        }
        update(previous.copy(loading = true, failed = false))
        try {
            val reply = privateReads.get(p, diaryDaysPath(month), ::active) { cached ->
                previous = runCatching { readMarkerCounts(cached, month) }.getOrNull() ?: return@get
                update(previous.copy(loading = true))
            }
            when {
                reply.status == 200 -> {
                    v3Available = true
                    update(readMarkerCounts(reply.body, month))
                }
                unsupported(reply) && !v3Available && previous.marks == null -> update(legacyMarks(month) ?: DiaryMarksRead(failed = true))
                denied(reply) -> update(DiaryMarksRead(failed = true))
                else -> update(previous.copy(loading = false, failed = true))
            }
        } catch (e: CancellationException) {
            update(previous.copy(loading = false, failed = true))
            throw e
        } catch (_: Exception) {
            update((if (previous.marks == null && !v3Available) legacyMarks(month) ?: previous else previous).copy(loading = false, failed = true))
        } finally {
            // A dialog month or page can leave while its request is suspended.
            if (markOwners[month] == owner && marks.value[month]?.loading == true) marks.value += month to previous.copy(loading = false, failed = true)
        }
    }

    suspend fun loadHistory(p: PageStamp, id: String) {
        if (!activeHistory(p)) return
        var cached: JSONObject? = null
        val path = "/api/v2/entries/${diaryReadId(id)}"
        val reply = try {
            privateReads.get(p, path, { activeHistory(p) }) { value ->
                if (value.optString("id") == id) cached = value
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: java.io.IOException) {
            null
        }
        if (!activeHistory(p)) return
        val visible = when {
            reply?.status == 200 -> reply.body
            (reply == null || reply.status >= 500) && cached != null -> checkNotNull(cached)
            reply?.status == 404 -> {
                val trash = request(p, "/api/v1/trash")
                if (!activeHistory(p)) return
                if (trash.status != 200) {
                    publishHistoryError(trash.status)
                    return
                }
                val rows = trash.body.getJSONArray("entries")
                (0 until rows.length()).map(rows::getJSONObject).singleOrNull { it.getString("id") == id }
            }
            else -> null
        }
        if (visible == null) publishHistoryError(reply?.status ?: 500) else refreshHistory(p, visible)
    }

    suspend fun refreshHistory(p: PageStamp, visible: JSONObject) {
        if (!activeHistory(p)) return
        val id = diaryReadId(visible.getString("id"))
        val request = ++historyRequest
        fun active() = activeHistory(p) && historyRequest == request
        var shown: DiaryReadWindow? = null
        history.value = DiaryReadLane(loading = true)
        fun publish(window: DiaryReadWindow, loading: Boolean = false, failed: Boolean = false) {
            if (!active()) return
            history.value = DiaryReadLane(window, loading = loading, failed = failed)
            pageAccess.value = pageAccess.value.copy(phase = "READY", entry = visible, history = window.rows)
        }
        try {
            val path = diaryHistoryPath(id)
            val reply = privateReads.get(p, path, ::active) { cached ->
                shown = runCatching { readDiaryHistory(cached) }.getOrNull() ?: return@get
                publish(checkNotNull(shown), loading = true)
            }
            if (!active()) return
            if (reply.status == 200) {
                v3Available = true
                publish(readDiaryHistory(reply.body))
            } else if (unsupported(reply) && !v3Available && shown == null) {
                val legacy = request(p, historyLegacyPath(id))
                if (!active()) return
                if (legacy.status == 200) {
                    val array = legacy.body.getJSONArray("history")
                    publish(DiaryReadWindow(null, (0 until array.length()).map(array::getJSONObject), null))
                } else publishHistoryError(legacy.status)
            } else if (denied(reply) || reply.status == 404) publishHistoryError(reply.status)
            else shown?.let { publish(it, failed = true) } ?: publishHistoryError(reply.status)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (active()) shown?.let { publish(it, failed = true) } ?: publishHistoryError(500)
        }
    }

    private fun publishHistoryError(status: Int) {
        history.value = DiaryReadLane(failed = true)
        pageAccess.value = pageAccess.value.copy(entry = null, history = emptyList(), phase = when (status) {
            401 -> "AUTH_REQUIRED"
            403 -> "FORBIDDEN"
            404, 410 -> "NOT_FOUND"
            else -> "NETWORK_ERROR"
        })
    }

    suspend fun moreHistory(p: PageStamp) {
        if (!activeHistory(p)) return
        val before = history.value
        val window = before.window ?: return
        val cursor = window.nextCursor ?: return
        val visible = pageAccess.value.entry ?: return
        if (before.loading) return
        val request = ++historyRequest
        val id = visible.getString("id")
        fun active() = activeHistory(p) && historyRequest == request
        history.value = before.copy(loading = true, failed = false, more = true)
        try {
            val reply = privateReads.get(p, diaryHistoryPath(id, cursor = cursor), ::active)
            if (!active()) return
            when {
                reply.status == 200 -> {
                    val next = window.append(cursor, readDiaryHistory(reply.body), "historyId")
                    history.value = DiaryReadLane(next)
                    pageAccess.value = pageAccess.value.copy(history = next.rows)
                }
                stale(reply) -> refreshHistory(p, visible)
                denied(reply) || reply.status == 404 -> publishHistoryError(reply.status)
                else -> history.value = before.copy(failed = true, more = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (active()) history.value = before.copy(failed = true, more = true)
        }
    }

    suspend fun historySnapshot(p: PageStamp, id: String, historyId: String, fresh: Boolean): JSONObject {
        check(activeHistory(p))
        val window = checkNotNull(history.value.window)
        if (window.snapshot == null) {
            val array = if (fresh) {
                val reply = request(p, historyLegacyPath(id))
                check(reply.status == 200)
                val rows = reply.body.getJSONArray("history")
                (0 until rows.length()).map(rows::getJSONObject)
            } else window.rows
            return array.single { it.getString("historyId") == historyId }
        }
        val path = diaryHistoryPath(id, historyId = historyId)
        val reads = privateReads
        var cached: JSONObject? = null
        val reply = try {
            if (fresh) request(p, path) else reads.get(p, path, { activeHistory(p) }) { cached = runCatching { readDiarySnapshot(it, id, historyId) }.getOrNull() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            return cached ?: throw e
        }
        check(activeHistory(p))
        if (reply.status >= 500 && cached != null) return checkNotNull(cached)
        check(reply.status == 200) { "HISTORY_SNAPSHOT_UNAVAILABLE" }
        return readDiarySnapshot(reply.body, id, historyId)
    }

    suspend fun changed(p: PageStamp, id: String, date: LocalDate?, previousDate: LocalDate? = null, removed: Boolean = false, favorite: Boolean? = null, revision: Long? = null, orderRevision: Long? = null) {
        if (!pageAccess.current(p)) return
        val knownRows = remembered.values.flatMap { it.rows }.filter { it.optString("id") == id }
        val dates = setOfNotNull(date, previousDate) + knownRows.mapNotNull { StoryReadingPolicy.date(it.opt("date") as? String) }
        // A missing old/new date may represent a move into or out of the undated lane.
        val undatedAffected = date == null || previousDate == null || knownRows.any { StoryReadingPolicy.date(it.opt("date") as? String) == null }
        val affected = (remembered.keys + paths.keys).filter { query ->
            dates.any(query::acceptsDay) || undatedAffected && query.acceptsDay(null) ||
                remembered[query]?.rows?.any { it.optString("id") == id } == true
        }
        val invalid = mutableSetOf("/api/v2/entries", diaryHistoryPath(id))
        for (query in affected) {
            invalid += query.path()
            invalid += paths.remove(query).orEmpty()
            val window = remembered[query] ?: continue
            val next = window.rows.mapNotNull { row ->
                if (row.getString("id") != id) row
                else if (removed || date != null && !query.acceptsDay(date) || favorite == false && query.favorite) null
                else if (favorite != null && revision != null && orderRevision != null && row.optLong("revision") < revision) {
                    JSONObject(row.toString()).put("favorite", favorite).put("revision", revision).put("orderRevision", orderRevision)
                } else row
            }
            remembered[query] = window.copy(rows = next)
        }
        // Durable first pages can outlive this repository or its bounded in-memory windows.
        for (day in dates) {
            val month = YearMonth.from(day)
            for (favoritesOnly in listOf(false, true)) {
                invalid += DiaryEntryQuery(date = day, favorite = favoritesOnly).path()
                invalid += DiaryEntryQuery(from = month.atDay(1), to = month.atEndOfMonth(), favorite = favoritesOnly).path()
            }
        }
        if (undatedAffected) for (favoritesOnly in listOf(false, true))
            invalid += DiaryEntryQuery(undated = true, favorite = favoritesOnly).path()
        if (favorite == null) for (month in dates.map(YearMonth::from).toSet()) {
            invalid += diaryDaysPath(month)
            marks.value -= month
        }
        legacyEntries = null
        privateReads.forget(p, *invalid.toTypedArray())
    }
}
