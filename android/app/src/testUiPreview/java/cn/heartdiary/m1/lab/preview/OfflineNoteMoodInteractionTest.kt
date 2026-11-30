package cn.heartdiary.m1.lab.preview

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReading
import cn.heartdiary.m1.lab.sync.LabApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Uses the launcher's one Application and its synthetic, socket-free transport. */
internal fun verifySitesNoteMoodReturns(compose: AndroidComposeTestRule<*, OfflinePreviewActivity>) {
    NoteMoodInteractionChecks(compose).verify()
}

private class NoteMoodInteractionChecks(private val compose: AndroidComposeTestRule<*, OfflinePreviewActivity>) {
    private val today get() = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()
    private val repo get() = checkNotNull(compose.activity.navigator)
    private fun ready(screen: Screen) {
        compose.waitUntil(15_000) { compose.activity.navigator?.state?.value?.let { it.screen == screen && it.phase == "READY" && !it.busy } == true }
        compose.waitForIdle()
        // This host has no hardware Window redraw; record the real current page.
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            try { view.draw(android.graphics.Canvas(bitmap)) } finally { bitmap.recycle() }
        }
    }
    private fun go(screen: Screen, id: String? = null, filter: String = "", calendar: Boolean = false) {
        val source = checkNotNull(repo.state.value.stamp)
        compose.runOnIdle { CoroutineScope(AndroidUiDispatcher.Main).launch {
            repo.go(source, screen, id, filter, reading = StoryReading(calendar = calendar))
        } }
        compose.waitUntil(15_000) { repo.state.value.stamp?.nonce != source.nonce }
        ready(screen)
    }
    private fun seedNote(id: String, text: String, revision: Long? = null) {
        val wire = JSONObject().put("operationId", UUID.randomUUID().toString())
            .put("deviceId", "ui-preview-device").put("datasetEpoch", "ui-preview-epoch")
            .put("expectedRevision", revision ?: JSONObject.NULL)
            .put("payload", JSONObject().put("noteId", id).put("content", text)
                .put("businessDate", today).put("stickerId", JSONObject.NULL))
        runBlocking { assertEquals(200, LabApi().call("PUT", cn.heartdiary.m1.lab.data.notePath(id), "c".repeat(64), wire.toString()).status) }
    }
    private fun editAndSave(text: String) {
        compose.onNodeWithTag("note-text").performScrollTo().performTextReplacement(text)
        compose.waitUntil(10_000) { !repo.notes.state.value.pending }
        compose.onNodeWithTag("note-save").performScrollTo().performClick()
    }

    fun verify() {
        ready(Screen.HOME)
        historyUsesAnExplicitEditActionAndReadingANotificationNoteNeverAutoCloses()
        fullReadingAndExpansionKeepUnpublishedLocalTextSeparate()
        explicitNoteSaveReturnsToItsActualHistoryCalendarOrHomeParentAfterAcknowledgement()
        aRealRevisionConflictKeepsTheNoteAndUnsavedTextOpen()
        confirmedOrdinaryTodayMoodReturnsButHistoryRemainsReadOnly()
        go(Screen.HOME)
    }

    private fun explicitNoteSaveReturnsToItsActualHistoryCalendarOrHomeParentAfterAcknowledgement() {
        for ((parent, calendar) in listOf(Screen.NOTES to false, Screen.STORIES to true, Screen.HOME to false)) {
            go(Screen.HOME)
            val id = "note:peng:${UUID.randomUUID()}"
            seedNote(id, "尚未修改的合成纸条")
            if (parent != Screen.HOME) go(parent, calendar = calendar)
            go(Screen.NOTE_EDITOR, id, "edit")
            val written = "已明确保存 · ${parent.name}"
            editAndSave(written)
            ready(parent)
            assertEquals(written, OfflinePreviewBackend(compose.activity).request("GET", cn.heartdiary.m1.lab.data.notePath(id)).body.getString("content"))
            if (calendar) assertTrue(repo.state.value.reading.calendar)
        }
    }

    private fun historyUsesAnExplicitEditActionAndReadingANotificationNoteNeverAutoCloses() {
        go(Screen.HOME)
        val id = "note:peng:${UUID.randomUUID()}"
        seedNote(id, "从明确的编辑入口修改")
        go(Screen.NOTES)
        compose.onNodeWithTag("note-row-$id").assertHasNoClickAction()
        compose.onNodeWithTag("note-edit-$id").performScrollTo().performClick()
        ready(Screen.NOTE_EDITOR)
        compose.onNodeWithTag("note-text").assertExists()
        go(Screen.HOME)
        go(Screen.NOTIFICATIONS)
        go(Screen.NOTE_EDITOR, "note:ping:preview-1", "read")
        compose.onNodeWithTag("note-full-text").assertExists()
        compose.onNodeWithTag("note-save").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(Screen.NOTE_EDITOR, repo.state.value.screen)
    }

    private fun aRealRevisionConflictKeepsTheNoteAndUnsavedTextOpen() {
        go(Screen.HOME)
        val id = "note:peng:${UUID.randomUUID()}"
        seedNote(id, "初始合成版本")
        go(Screen.NOTES)
        go(Screen.NOTE_EDITOR, id, "edit")
        seedNote(id, "另一处已保存的版本", 1)
        editAndSave("必须留在此页的本机修改")
        compose.waitUntil(10_000) { repo.notes.state.value.phase == "CONFLICT" }
        assertEquals(Screen.NOTE_EDITOR, repo.state.value.screen)
        assertEquals("必须留在此页的本机修改", repo.notes.state.value.text)
        assertNotNull(repo.notes.state.value.frozen)
    }

    private fun fullReadingAndExpansionKeepUnpublishedLocalTextSeparate() {
        go(Screen.HOME)
        val id = "note:peng:${UUID.randomUUID()}"
        val published = (1..12).joinToString("\n") { "已保存的第 $it 行。" }
        seedNote(id, published)
        go(Screen.NOTES)
        val collapsed = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("note-body-$id").performScrollTo()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(collapsed) }
        assertEquals(7, collapsed.single().lineCount)
        assertTrue(collapsed.single().hasVisualOverflow)
        compose.onNodeWithTag("note-expand-$id").performScrollTo().performClick()
        val expanded = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("note-body-$id").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(expanded) }
        assertEquals(12, expanded.single().lineCount)

        go(Screen.NOTE_EDITOR, id, "edit")
        val local = "这段本机修改还没有发布"
        compose.onNodeWithTag("note-text").performScrollTo().performTextReplacement(local)
        compose.waitUntil(10_000) { !repo.notes.state.value.pending }
        go(Screen.HOME)
        go(Screen.NOTES)
        go(Screen.NOTE_EDITOR, id, "read")
        compose.onNodeWithTag("note-full-text").assertTextEquals(published)
        compose.onNodeWithTag("note-save").assertDoesNotExist()
        compose.onNodeWithTag("note-edit-$id").performScrollTo().performClick()
        compose.waitUntil(10_000) { repo.state.value.filter == "edit" }
        ready(Screen.NOTE_EDITOR)
        compose.onNodeWithTag("note-text").performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(local)))
        compose.onNodeWithTag("note-editor-sheet-close").performClick()
        ready(Screen.NOTES)
        assertEquals(published, OfflinePreviewBackend(compose.activity).request("GET", cn.heartdiary.m1.lab.data.notePath(id)).body.getString("content"))
    }

    private fun confirmedOrdinaryTodayMoodReturnsButHistoryRemainsReadOnly() {
        go(Screen.HOME)
        go(Screen.OURS)
        go(Screen.MOODS)
        compose.onNodeWithTag("mood-option-happy").performScrollTo().performClick()
        compose.waitUntil(10_000) { !repo.moods.state.value.pending }
        compose.onNodeWithTag("mood-save").performScrollTo().performClick()
        ready(Screen.OURS)
        val moods = OfflinePreviewBackend(compose.activity).request("GET", "/api/v2/daily-moods").body.getJSONArray("dailyMoods")
        assertTrue((0 until moods.length()).map { moods.getJSONObject(it) }.any { it.getString("role") == "peng" && it.getString("moodKey") == "happy" })
        go(Screen.MOODS, filter = "history")
        compose.onNodeWithTag("mood-save").assertDoesNotExist()
        assertEquals(Screen.MOODS, repo.state.value.screen)
    }
}
