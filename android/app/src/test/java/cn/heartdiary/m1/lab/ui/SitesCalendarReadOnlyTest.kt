package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesCalendarReadOnlyTest {
    @get:Rule val compose = createComposeRule()
    private val date = "2026-11-17"

    private fun question(day: String = date, own: Boolean = true, peer: Boolean = true,
        ownText: String? = if (own) "我的已保存答案" else null,
        peerText: String? = if (own && peer) "对方的已保存答案" else null): JSONObject =
        JSONObject().put("today", "2026-11-18").put("day", JSONObject()
            .put("id", "day:$day").put("date", day).put("question", "$day 的问题")
            .put("answered", JSONArray().put(own).put(peer)).put("answers", JSONObject().also {
                if (ownText != null) it.put("0", ownText)
                if (peerText != null) it.put("1", peerText)
            }).put("ownRevision", if (own) 1 else JSONObject.NULL))

    private fun note(id: String = "note:ping:calendar-test", text: String = "被截断的已保存预览", complete: Boolean = false,
        revision: Long = 1, day: String = date): JSONObject = JSONObject().put("id", id).put("role", "ping")
        .put("date", day).put("content", text).put("contentTruncated", !complete).put("revision", revision)
        .put("deletedAt", JSONObject.NULL).put("stickerId", JSONObject.NULL).put("createdAt", "2026-11-17T11:00:00Z")
        .put("canEdit", true)

    @Test fun existingAnswersExpandAndCollapseInlineWithoutCallingTheAnswerEditor() {
        var edits = 0
        val read = calendarQuestionRead(question(), date, "peng")
        compose.setContent { DiaryTheme { SitesCalendarQuestion(read, { edits++ }, {}) } }
        compose.onNodeWithTag("calendar-question-answer-0").assertDoesNotExist()
        compose.onNodeWithTag("calendar-question-open").performClick()
        compose.onNodeWithTag("calendar-question-answer-0").assertTextEquals("我的已保存答案")
        compose.onNodeWithTag("calendar-question-answer-1").assertTextEquals("对方的已保存答案")
        compose.onNodeWithTag("calendar-question-answer").assertDoesNotExist()
        compose.onNodeWithTag("question-text").assertDoesNotExist()
        compose.onNodeWithTag("calendar-question-open").performClick()
        compose.onNodeWithTag("calendar-question-answer-0").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, edits) }
    }

    @Test fun unansweredQuestionKeepsPeerLockedAndOnlyTheExplicitSupplementActionCanEdit() {
        var edits = 0
        compose.setContent { DiaryTheme {
            SitesCalendarQuestion(calendarQuestionRead(question(own = false), date, "peng"), { edits++ }, {})
        } }
        compose.onNodeWithTag("calendar-question-open").assertDoesNotExist()
        compose.onNodeWithTag("calendar-question-answer-1").assertDoesNotExist()
        compose.onNodeWithTag("calendar-question-answer").performClick()
        compose.runOnIdle { assertEquals(1, edits) }
    }

    @Test fun changingCalendarDayCollapsesAnswersAndCannotReuseThePreviousDayBody() {
        val read = mutableStateOf(calendarQuestionRead(question(), date, "peng"))
        compose.setContent { DiaryTheme { SitesCalendarQuestion(read.value, {}, {}) } }
        compose.onNodeWithTag("calendar-question-open").performClick()
        compose.onNodeWithText("我的已保存答案").assertExists()
        compose.runOnIdle { read.value = calendarQuestionRead(question("2026-11-16", ownText = "另一天的答案"), "2026-11-16", "peng") }
        compose.onNodeWithText("我的已保存答案").assertDoesNotExist()
        compose.onNodeWithTag("calendar-question-answer-0").assertDoesNotExist()
        compose.onNodeWithTag("calendar-question-open").performClick()
        compose.onNodeWithTag("calendar-question-answer-0").assertTextEquals("另一天的答案")
    }

    @Test fun missingDayLoadingAndFailureNeverOpenAnEditorAndFailureHasAnInlineRetry() {
        val read = mutableStateOf(CalendarQuestionRead())
        var retries = 0
        var edits = 0
        compose.setContent { DiaryTheme { SitesCalendarQuestion(read.value, { edits++ }, { retries++ }) } }
        compose.onNodeWithTag("calendar-question-open").assertDoesNotExist()
        compose.runOnIdle { read.value = CalendarQuestionRead(loading = false, failed = true) }
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle {
            assertEquals(1, retries)
            read.value = calendarQuestionRead(JSONObject().put("today", "2026-11-18").put("day", JSONObject.NULL), date, "peng")
        }
        compose.onNodeWithText("这一天没有题目。").assertExists()
        compose.onNodeWithTag("calendar-question-answer").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, edits) }
    }

    @Test fun questionProjectionRejectsUnearnedOrMalformedAnswersAndKeepsBothRoleIndicesCorrect() {
        assertTrue(runCatching { calendarQuestionRead(question(own = false, peerText = "不得泄露"), date, "peng") }.isFailure)
        assertTrue(runCatching { calendarQuestionRead(question(own = true, peer = false, peerText = "未回答却有正文"), date, "peng") }.isFailure)
        assertTrue(runCatching { calendarQuestionRead(question(own = true, ownText = null), date, "peng") }.isFailure)
        assertTrue(runCatching { calendarQuestionRead(question(), "2026-11-16", "peng") }.isFailure)
        assertTrue(runCatching { calendarQuestionRead(question(), date, "admin") }.isFailure)
        for (invalid in listOf(
            question().also { it.getJSONObject("day").getJSONObject("answers").put("2", "未知角色的正文") },
            question().also { it.getJSONObject("day").getJSONObject("answers").put("0", JSONObject().put("text", "错误类型")) },
            question().also { it.getJSONObject("day").getJSONArray("answered").put(0, "true") }
        )) assertTrue(runCatching { calendarQuestionRead(invalid, date, "peng") }.isFailure)
        val ping = question(own = false, peer = true).also { it.getJSONObject("day").getJSONObject("answers").put("1", "成员二自己的答案") }
        val projected = calendarQuestionRead(ping, date, "ping")
        assertEquals(1, projected.answers!!.own)
        assertEquals(listOf(null, "成员二自己的答案"), projected.answers!!.values)
    }

    @Test fun missingPartnerAnswerIsShownAsMissingWithoutInventingTextOrAnEditAction() {
        compose.setContent { DiaryTheme {
            SitesCalendarQuestion(calendarQuestionRead(question(peer = false), date, "peng"), {}, {})
        } }
        compose.onNodeWithTag("calendar-question-open").performClick()
        compose.onNodeWithTag("calendar-question-answer-1").assertTextEquals("TA 那天没有留下答案。")
        compose.onNodeWithTag("calendar-question-answer").assertDoesNotExist()
    }

    @Test fun truncatedNoteLoadsFullPublishedTextInlineAndOnlyItsShownRevisionCanBeRead() {
        val preview = note()
        val id = preview.getString("id")
        val fullText = (1..12).joinToString("\n") { "已保存的第 $it 行" }
        val full = note(text = fullText, complete = true, revision = 2)
        val reply = CompletableDeferred<CalendarNoteRead>()
        var shown: Pair<Long, String>? = null
        compose.setContent { DiaryTheme {
            Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                SitesCalendarNote(preview, { reply.await() }, bodyModifier = { value, visible ->
                    SideEffect { shown = if (visible) value.getLong("revision") to value.getString("content") else null }
                    Modifier
                })
            }
        } }
        compose.runOnIdle { assertNull(shown) }
        compose.onNodeWithTag("story-note-edit-$id").assertDoesNotExist()
        compose.onNodeWithTag("story-note-full-$id").performScrollTo().performClick()
        compose.onNodeWithTag("story-note-loading-$id").assertExists()
        compose.runOnIdle { reply.complete(CalendarNoteRead("READY", full)) }
        compose.onNodeWithTag("story-note-body-$id").performScrollTo().assertTextEquals(fullText)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("story-note-body-$id").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(12, layouts.single().lineCount)
        compose.runOnIdle { assertEquals(2L to fullText, shown) }
        compose.onNodeWithTag("story-note-expand-$id").performScrollTo().performClick()
        compose.runOnIdle { assertNull(shown) }
        compose.onNodeWithTag("note-text").assertDoesNotExist()
        compose.onNodeWithTag("note-save").assertDoesNotExist()
    }

    @Test fun deniedFullNoteRemovesTheOldPreviewAndOffersNoEditRoute() {
        val preview = note()
        val id = preview.getString("id")
        compose.setContent { DiaryTheme { SitesCalendarNote(preview, { CalendarNoteRead("FORBIDDEN") }) } }
        compose.onNodeWithTag("story-note-full-$id").performClick()
        compose.onNodeWithText("被截断的已保存预览").assertDoesNotExist()
        compose.onNodeWithTag("story-note-unavailable-$id").assertExists()
        compose.onNodeWithTag("story-note-edit-$id").assertDoesNotExist()
        compose.onNodeWithTag("note-text").assertDoesNotExist()
    }

    @Test fun noteFullReadValidatesScopeIdentityAndCompletenessWithoutAcceptingDrafts() = runBlocking {
        val preview = note()
        val full = note(text = "服务端完整正文", complete = true, revision = 2)
        var requested = ""
        val accepted = readCalendarNote(preview, date) { path -> requested = path; ApiReply(200, full) }
        assertEquals("/api/v2/small-notes/note%3Aping%3Acalendar-test", requested)
        assertEquals("READY", accepted.phase)
        assertEquals("服务端完整正文", accepted.note!!.getString("content"))
        for (invalid in listOf(
            note(id = "note:ping:other", complete = true),
            note(day = "2026-11-16", complete = true),
            note(complete = true).put("role", "peng"),
            note(complete = true, revision = 0),
            note(complete = false),
            note(complete = true).put("content", JSONObject.NULL)
        )) assertEquals("FAILED", readCalendarNote(preview, date) { ApiReply(200, invalid) }.phase)
        assertEquals("FORBIDDEN", readCalendarNote(preview, date) { ApiReply(403, JSONObject()) }.phase)
        assertEquals("AUTH_REQUIRED", readCalendarNote(preview, date) { ApiReply(401, JSONObject()) }.phase)
        assertEquals("NOT_FOUND", readCalendarNote(preview, date) { ApiReply(404, JSONObject()) }.phase)
        assertEquals("FAILED", readCalendarNote(note(revision = 2), date) { ApiReply(200, note(complete = true)) }.phase)
        val oldDetail = note(text = "旧服务端的完整正文", complete = true).also { it.remove("contentTruncated") }
        assertEquals("READY", readCalendarNote(preview, date) { ApiReply(200, oldDetail) }.phase)
        assertFalse("Normalization must not mutate the received server object", oldDetail.has("contentTruncated"))
        assertEquals("NOT_FOUND", readCalendarNote(preview, date) { ApiReply(200, full.put("deletedAt", "2026-11-18T00:00:00Z")) }.phase)
        assertEquals("FAILED", readCalendarNote(preview, date) { throw java.io.IOException("synthetic offline") }.phase)
    }

    @Test fun failedFullReadRetriesInlineAndOnlyDisplaysTheCompleteResponse() {
        val preview = note()
        val id = preview.getString("id")
        var attempts = 0
        compose.setContent { DiaryTheme { SitesCalendarNote(preview, {
            attempts++
            if (attempts == 1) CalendarNoteRead("FAILED") else CalendarNoteRead("READY", note(text = "重试取得的完整正文", complete = true))
        }) } }
        compose.onNodeWithTag("story-note-full-$id").performClick()
        compose.onNodeWithText("被截断的已保存预览").assertExists()
        compose.onNodeWithTag("story-note-full-$id").performClick()
        compose.onNodeWithTag("story-note-body-$id").assertTextEquals("重试取得的完整正文")
        compose.onNodeWithTag("note-text").assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, attempts) }
    }

    @Test fun changingDayDuringFullReadCannotPublishTheOldDayContent() {
        val preview = mutableStateOf(note())
        val pending = CompletableDeferred<CalendarNoteRead>()
        compose.setContent { DiaryTheme {
            key(preview.value.getString("date")) { SitesCalendarNote(preview.value, { pending.await() }) }
        } }
        compose.onNodeWithTag("story-note-full-note:ping:calendar-test").performClick()
        compose.runOnIdle {
            preview.value = note(id = "note:ping:another-day", text = "新日期的预览", day = "2026-11-16")
        }
        compose.runOnIdle { pending.complete(CalendarNoteRead("READY", note(text = "旧日期的完整正文", complete = true))) }
        compose.onNodeWithText("旧日期的完整正文").assertDoesNotExist()
        compose.onNodeWithText("新日期的预览").assertExists()
    }
}
