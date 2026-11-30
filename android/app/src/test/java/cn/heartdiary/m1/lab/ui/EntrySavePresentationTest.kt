package cn.heartdiary.m1.lab.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The footer must preserve the former navigator button's exact freeze/revision gates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EntrySavePresentationTest {
    private val stamp = RequestStamp("peng", "synthetic-device", 1, "synthetic-scope", "synthetic-epoch", entityId = "draft-a", draftRevision = 3)
    private val page = PageStamp(stamp, "synthetic-page")
    private val row = DraftRow("peng", "draft-a", "synthetic-not-a-cipher", 3, null, 0)
    private fun state(operation: OutboxView? = null, source: Boolean = true, selecting: Boolean = false, saved: Long? = null, body: String = "") =
        DiaryPage(stamp = page, screen = Screen.EDITOR, phase = "READY", editor =
            DraftPresentation(row.copy(lastAckRevision = saved), JSONObject().put("text", body), emptyList(), source, selecting, operation))
    private fun operation(status: String, revision: Long = 3) = OutboxView("synthetic-operation", "draft-a", revision, status, null)
    private fun presentation(s: DiaryPage, drawn: RequestStamp? = stamp) = entrySavePresentation(page, s, LabUi(stamp = drawn))

    @Test fun emptyTextDoesNotDisablePhotoOrStickerSubmissionPrematurely() {
        val model = presentation(state())
        assertTrue(model.enabled)
        assertEquals(stamp, model.drawn)
        assertEquals("保存日记", model.label)
    }

    @Test fun onlyTheDrawnEntityRevisionAndScopeCanSave() {
        assertFalse(presentation(state(), null).enabled)
        assertFalse(presentation(state(), stamp.copy(entityId = "another")).enabled)
        assertFalse(presentation(state(), stamp.copy(draftRevision = 2)).enabled)
        assertFalse(presentation(state(), stamp.copy(scopeNonce = "old-scope")).enabled)
    }

    @Test fun acknowledgedCurrentRevisionCannotSubmitTwice() {
        val saved = presentation(state(operation("ACK"), saved = 3))
        assertTrue(saved.confirmedSaved)
        assertFalse(saved.enabled)
        assertEquals("已保存", saved.label)
        assertTrue(presentation(state(operation("ACK", 2), saved = 2)).enabled)
    }

    @Test fun sameRevisionUncertainRequestsCanRetryButOlderOnesCannotBeReplaced() {
        for (status in listOf("PENDING", "AUTH_REQUIRED", "LOCAL_REVIEW")) {
            val same = presentation(state(operation(status)))
            assertTrue(status, same.enabled)
            assertEquals("重试保存", same.label)
            assertFalse(status, presentation(state(operation(status, 2))).enabled)
        }
    }

    @Test fun conflictRejectedAndReviewRequiredStayBlocked() {
        for (status in listOf("CONFLICT", "CATALOG_REJECTED", "REJECTED", "REVIEW_REQUIRED"))
            assertFalse(status, presentation(state(operation(status))).enabled)
    }

    @Test fun pendingInputSelectionBusyAndStaleSourceStayBlocked() {
        assertFalse(presentation(state(source = false)).enabled)
        assertFalse(presentation(state(selecting = true)).enabled)
        assertFalse(presentation(state().copy(formPending = true)).enabled)
        val busy = presentation(state().copy(busy = true))
        assertFalse(busy.enabled)
        assertEquals("保存中…", busy.label)
    }

    @Test fun composingTextBlocksSavingAnOldOrEmptyRevisionUntilTheInputIsConfirmed() {
        val composing = TextFieldValue("中文", selection = TextRange(2), composition = TextRange(1, 2))
        val empty = TextFieldValue()
        for (input in listOf(EntryEditorText(composing, empty, empty), EntryEditorText(empty, composing, empty),
            EntryEditorText(empty, empty, composing))) {
            for (body in listOf("已有正文", "")) {
                val s = state(body = body)
                assertFalse(entrySavePresentation(page, s, LabUi(stamp = stamp), input.composing).enabled)
                assertTrue(entrySavePresentation(page, s, LabUi(stamp = stamp), false).enabled)
            }
        }
    }

    @Test fun draftFlushUsesVisibleTextAndPreservesCompositionCursorAndNonTextFields() {
        val old = JSONObject().put("text", "旧正文").put("why", "旧说明").put("mood", "旧备注").put("favorite", true)
        val body = TextFieldValue("新的正文", TextRange(1, 3), TextRange(2, 4))
        val input = EntryEditorText(body, TextFieldValue("新的说明"), TextFieldValue("新的备注"))
        val visible = input.draftFields(old)
        assertEquals("新的正文", visible.getString("text"))
        assertEquals("新的说明", visible.getString("why"))
        assertEquals("新的备注", visible.getString("mood"))
        assertTrue(visible.getBoolean("favorite"))
        assertEquals("旧正文", old.getString("text"))
        assertEquals(TextRange(1, 3), input.body.selection)
        assertEquals(TextRange(2, 4), input.body.composition)
        val cleared = EntryEditorText(TextFieldValue(), TextFieldValue(), TextFieldValue()).draftFields(old)
        assertEquals("", cleared.getString("text"))
        assertEquals("", cleared.getString("why"))
        assertTrue(cleared.isNull("mood"))
    }
}
