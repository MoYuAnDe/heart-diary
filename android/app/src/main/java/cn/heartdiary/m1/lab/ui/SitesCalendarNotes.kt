package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import cn.heartdiary.m1.lab.data.checkedNoteId
import cn.heartdiary.m1.lab.data.notePath
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class CalendarNoteRead(val phase: String = "IDLE", val note: JSONObject? = null)

/** Detail GET only. Reading a calendar note must never load or mutate an editor form. */
internal suspend fun readCalendarNote(preview: JSONObject, day: String, get: suspend (String) -> ApiReply): CalendarNoteRead = try {
    val id = checkedNoteId(preview.getString("id"))
    check(StoryReadingPolicy.date(day) != null && preview.optString("date") == day)
    check(preview.optString("role") in listOf("peng", "ping") && preview.optLong("revision") > 0)
    val reply = get(notePath(id))
    when (reply.status) {
        401 -> CalendarNoteRead("AUTH_REQUIRED")
        403 -> CalendarNoteRead("FORBIDDEN")
        404, 410 -> CalendarNoteRead("NOT_FOUND")
        200 -> {
            val full = reply.body
            check(full.getString("id") == id && full.optString("date") == day && full.optString("role") == preview.getString("role"))
            check(full.optLong("revision") >= preview.getLong("revision"))
            if (!full.isNull("deletedAt")) CalendarNoteRead("NOT_FOUND")
            else {
                check(full.opt("content") is String && (!full.has("contentTruncated") || full.opt("contentTruncated") == false))
                // Older detail endpoints omit the preview flag. Never overwrite an explicit truncation marker.
                CalendarNoteRead("READY", JSONObject(full.toString()).put("contentTruncated", false))
            }
        }
        else -> CalendarNoteRead("FAILED")
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    CalendarNoteRead("FAILED")
}

/** Calendar-only presentation: no edit/delete callback or editor state is accepted here. */
@Composable internal fun SitesCalendarNote(
    preview: JSONObject,
    loadFull: suspend () -> CalendarNoteRead,
    bodyModifier: @Composable (JSONObject, Boolean) -> Modifier = { _, _ -> Modifier },
    sticker: @Composable (JSONObject, Boolean) -> Unit = { _, _ -> }
) {
    val id = preview.getString("id")
    val snapshot = preview.toString()
    var full by remember(snapshot) { mutableStateOf(CalendarNoteRead()) }
    var expanded by remember(snapshot) { mutableStateOf(false) }
    val jobs = rememberCoroutineScope()
    val latestSnapshot by rememberUpdatedState(snapshot)
    val unavailable = full.phase in listOf("AUTH_REQUIRED", "FORBIDDEN", "NOT_FOUND")
    val note = if (unavailable) null else full.note ?: preview
    val body = note?.let { fieldText(it, "content") }.orEmpty()
    var overflow by remember(snapshot, note?.optLong("revision"), body) { mutableStateOf<Boolean?>(null) }
    val complete = note?.let(::noteHistoryBodyComplete) == true
    val bodyShown = complete && (expanded || overflow == false)
    val role = (note ?: preview).optString("role")
    val time = runCatching {
        java.time.Instant.parse((note ?: preview).optString("createdAt")).atZone(java.time.ZoneId.of("Asia/Shanghai"))
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
    }.getOrDefault("")
    fun readFull() {
        if (full.phase == "LOADING") return
        full = CalendarNoteRead("LOADING")
        jobs.launch {
            val result = loadFull()
            if (latestSnapshot == snapshot) {
                full = result
                if (result.phase == "READY") expanded = true
            }
        }
    }
    Surface(color = DiaryWhite, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, DiaryLine), modifier = Modifier.fillMaxWidth().testTag("story-note-$id")) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(sitesFeatureRoleName(role), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = if (role == "peng") DiarySage else DiaryRose)
            if (time.isNotBlank()) Text(time, style = MaterialTheme.typography.labelSmall, color = DiarySecondary)
        }
        if (note != null) {
            val hasSticker = fieldText(note, "stickerId").isNotBlank()
            if (body.isNotBlank() || !hasSticker) {
                Text(body.ifBlank { "[表情包]" }, style = MaterialTheme.typography.bodyLarge,
                    maxLines = if (expanded) Int.MAX_VALUE else 7, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow },
                    modifier = Modifier.fillMaxWidth().testTag("story-note-body-$id")
                        .then(bodyModifier(note, bodyShown && body.isNotBlank())))
            }
            if (hasSticker) sticker(note, bodyShown)
        }
        when {
            unavailable -> Text(when (full.phase) {
                "AUTH_REQUIRED" -> "身份已变化，请重新验证后查看。"
                "FORBIDDEN" -> "暂时无法查看这张小纸条。"
                else -> "这张小纸条已不存在。"
            }, style = MaterialTheme.typography.bodySmall, color = DiarySecondary,
                modifier = Modifier.testTag("story-note-unavailable-$id"))
            full.phase == "LOADING" -> Text("正在加载全文…", style = MaterialTheme.typography.bodySmall,
                color = DiarySecondary, modifier = Modifier.testTag("story-note-loading-$id"))
            !complete -> TextButton(onClick = ::readFull, contentPadding = PaddingValues(0.dp),
                modifier = Modifier.heightIn(min = 44.dp).testTag("story-note-full-$id")) {
                Text(if (full.phase == "FAILED") "全文加载失败 · 重试" else "查看全文")
            }
            expanded || overflow == true -> TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp),
                modifier = Modifier.heightIn(min = 44.dp).testTag("story-note-expand-$id")
                    .semantics { stateDescription = if (expanded) "已展开" else "已收起" }) {
                Text(if (expanded) "收起" else "展开全文")
            }
        }
    }
    }
}
