package cn.heartdiary.m1.lab.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONObject

internal const val DIARY_DRAFT_INITIAL_DATE_TIME = "initialDateTime"
internal val diaryDraftZone = ZoneId.of("Asia/Shanghai")
internal val diaryDraftTimeFormat = DateTimeFormatter.ofPattern("HH:mm")

internal fun hasDiaryDraftContent(
    fields: JSONObject,
    row: DraftRow,
    hasPhotos: Boolean,
    initialDateTime: JSONObject? = null,
): Boolean = hasDiaryDraftContent(fields, row.createdAt, hasPhotos, initialDateTime, row.localRevision)

internal fun hasDiaryDraftContent(
    fields: JSONObject,
    createdAt: Long,
    hasPhotos: Boolean,
    initialDateTime: JSONObject? = null,
    localRevision: Long = 1,
): Boolean {
    if (hasPhotos || fields.optBoolean("favorite") || fields.optBoolean("memorial")) return true
    if (fields.hasDraftText("text", "why", "mood", "moodOptionId", "stickerId")) return true

    if (initialDateTime != null) {
        return fields.hasDraftText("date") && fields.opt("date") != initialDateTime.opt("date") ||
            fields.has("time") && fields.opt("time") != initialDateTime.opt("time")
    }

    // Older rows lack the calendar's original date. Preserve dates and times that
    // could be edits, including a cleared time, and retain ambiguous revisions.
    if (fields.opt("date") !is String || createdAt <= 0L) return localRevision > 1
    val created = Instant.ofEpochMilli(createdAt).atZone(diaryDraftZone)
    return fields.opt("date") != created.toLocalDate().toString() ||
        fields.has("time") && fields.opt("time") != created.format(diaryDraftTimeFormat)
}
