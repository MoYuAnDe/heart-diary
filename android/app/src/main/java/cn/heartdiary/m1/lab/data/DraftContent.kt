package cn.heartdiary.m1.lab.data

import org.json.JSONArray
import org.json.JSONObject

internal fun String.hasDraftText(): Boolean = codePoints().anyMatch { point ->
    val type = Character.getType(point)
    !Character.isWhitespace(point) && !Character.isSpaceChar(point) &&
        type != Character.CONTROL.toInt() && type != Character.FORMAT.toInt() && type != Character.SURROGATE.toInt() &&
        point !in 0x115F..0x1160 && point !in 0x17B4..0x17B5 && point !in 0x180B..0x180F &&
        point !in 0xFE00..0xFE0F && point !in 0xE0000..0xE0FFF &&
        point != 0x034F && point != 0x2800 && point != 0x3164 && point != 0xFFA0
}

internal fun JSONObject.hasDraftText(vararg names: String): Boolean =
    names.any { (opt(it) as? String)?.hasDraftText() == true }

internal fun hasFormDraftContent(kind: String, row: JSONObject, hasOriginal: Boolean = false): Boolean {
    if (hasOriginal || row.optJSONObject("local") != null) return true
    return when (kind) {
        "notes" -> row.hasDraftText("text", "stickerId")
        "comments" -> row.hasDraftText("text", "stickerId", "moodOptionId")
        "questions", "album-comments" -> row.hasDraftText("text")
        "wishes" -> row.hasDraftText("text", "entryId", "doneDate") || row.optBoolean("done")
        "suggestions" -> row.hasDraftText("title", "description") ||
            row.optBoolean("statusChanged") || row.optBoolean("processingNoteChanged")
        "events" -> row.hasDraftText("title", "date", "endDate") || row.optBoolean("annual") || row.optBoolean("meeting")
        "moods" -> row.hasDraftText("moodKey")
        "album" -> !row.isNull("revision")
        "couple" -> if (row.optString("target") == "start") row.hasDraftText("date")
            else if (!row.has("publishedName")) row.hasDraftText("name", "avatar") || !row.isNull("revision")
            else row.opt("avatar") != row.opt("publishedAvatar") ||
                row.hasDraftText("name") && row.optString("name") != row.optString("publishedName")
        "monthly" -> row.hasDraftText("title", "body", "summary", "dateStart", "dateEnd", "action") ||
            row.optString("mode") == "summary" && !row.isNull("revision") ||
            row.optBoolean("existing") || row.optBoolean("review") || row.optString("sourceRefs", "[]") != "[]"
        "catalogs" -> row.optString("action") != "create" || row.hasDraftText("label")
        else -> true
    }
}

internal fun keepLocalFormDraft(kind: String, row: JSONObject): Boolean {
    val phase = row.optString("phase", if (kind == "album-comments") "EDIT" else "")
    return !row.isNull("frozen") || (phase != "EDIT" && phase != "DAY_CHANGED") || hasFormDraftContent(kind, row)
}

/** Strip empty editor rows without interpreting unreadable records or other cached data. */
internal fun filterPageDrafts(key: String, raw: String): String? {
    val kind = when (key.substringBefore('|')) {
        "album-forms-v1" -> "album"
        "album-comment-forms" -> "album-comments"
        "monthly-forms-v1" -> "monthly"
        "catalogs-forms-v1" -> "catalogs"
        "couple-form" -> "couple"
        "notes-forms", "comments-forms", "events-forms", "wishes-forms", "questions-forms",
        "moods-forms", "suggestions-forms" -> key.substringBefore('-')
        else -> return raw
    }
    if (key.startsWith("notes-forms|home|") && key.count { it == '|' } == 3) return raw
    val value = runCatching { JSONObject(raw) }.getOrNull() ?: return raw
    if (kind == "couple") return raw.takeIf { keepLocalFormDraft(kind, value) }
    if (kind == "catalogs") {
        val forms = value.optJSONArray("forms") ?: return raw
        val rows = runCatching { (0 until forms.length()).map(forms::getJSONObject) }.getOrElse { return raw }
        val kept = rows.filter { keepLocalFormDraft(kind, it) }
        if (kept.size == forms.length()) return raw
        if (kept.isEmpty()) return null
        if (kept.none { it.optString("key") == value.optString("selected") })
            value.put("selected", JSONObject.NULL)
        return value.put("forms", JSONArray(kept)).toString()
    }
    val empty = value.keys().asSequence().filter { slot ->
        value.optJSONObject(slot)?.let { !keepLocalFormDraft(kind, it) } == true
    }.toList()
    empty.forEach(value::remove)
    return when {
        !value.keys().hasNext() -> null
        empty.isEmpty() -> raw
        else -> value.toString()
    }
}
