package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.DraftPresentation
import cn.heartdiary.m1.lab.OutboxView
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.DraftRow
import cn.heartdiary.m1.lab.data.Screen
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiaryDraftContentTest {
    private val createdAt = Instant.parse("2026-11-21T03:42:10Z").toEpochMilli()
    private val row = DraftRow("peng", "draft", "synthetic", 3, null, createdAt)

    private fun editor(fields: JSONObject, operation: OutboxView? = null) =
        DraftPresentation(row, fields, emptyList(), true, false, operation)

    private fun page(draft: DraftPresentation) = DiaryPage(screen = Screen.EDITOR, editor = draft)

    private fun fields() = JSONObject().put("date", "2026-11-21").put("time", "11:42")

    @Test fun whitespaceOnlyRevisionsDoNotPromptToKeepAnEmptyDraft() {
        val draft = editor(fields().put("text", " \t\n\u3000\uFEFF\u200B\u2060").put("why", "\u00A0\u034F"))
        assertFalse(sitesEditorHasUnsavedChanges(page(draft)))
    }

    @Test fun emptyWorkingFormDoesNotClaimThatADraftWasSaved() {
        assertEquals("", draftStatus(editor(fields().put("text", "\n"))))
    }

    @Test fun validDraftEditsStayRecoverableEvenWithoutBodyText() {
        val meaningful = listOf("why" to "想留下一句话", "mood" to "平静", "moodOptionId" to "mood-a",
            "stickerId" to "sticker-a", "favorite" to true, "memorial" to true,
            "date" to "2026-11-20", "time" to JSONObject.NULL)
        for ((key, value) in meaningful) {
            assertTrue(key, sitesEditorHasUnsavedChanges(page(editor(fields().put(key, value)))))
        }
        assertTrue(sitesEditorHasUnsavedChanges(page(editor(fields().put("text", " \n 一句话 ")))))
    }
}
