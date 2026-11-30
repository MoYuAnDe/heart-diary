package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.MoodForm
import cn.heartdiary.m1.lab.data.NoteForm
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class NoteMoodInteractionPolicyTest {
    private val day = "2026-11-18"
    private fun row() = JSONObject().put("id", "note:peng:fixture").put("role", "peng")
        .put("date", day).put("revision", 2).put("content", "完整内容")
        .put("contentTruncated", false).put("canEdit", true).put("deletedAt", JSONObject.NULL)

    @Test fun serverPreviewMissingCompletenessAndDeletedBodiesCannotAcknowledgeAFullRead() {
        assertTrue(noteHistoryBodyComplete(row()))
        assertFalse(noteHistoryBodyComplete(row().put("contentTruncated", true)))
        assertFalse(noteHistoryBodyComplete(row().also { it.remove("contentTruncated") }))
        assertFalse(noteHistoryBodyComplete(row().put("contentTruncated", "false")))
        assertFalse(noteHistoryBodyComplete(row().put("deletedAt", "2026-11-18T00:00:00Z")))
        assertFalse(noteHistoryBodyComplete(row().put("revision", 0)))
        assertFalse(noteHistoryBodyComplete(row().put("role", "")))
    }

    @Test fun explicitEditRequiresBothTheRealPermissionAndTheAuthorBusinessDate() {
        assertTrue(noteHistoryCanEdit("peng", day, row()))
        assertFalse(noteHistoryCanEdit("ping", day, row()))
        assertFalse(noteHistoryCanEdit("peng", "2026-11-19", row()))
        assertFalse(noteHistoryCanEdit("peng", "", row()))
        assertFalse(noteHistoryCanEdit("peng", day, row().put("canEdit", false)))
        assertTrue(noteHistoryCanEdit("admin", day, row().put("date", "2020-01-01")))
        assertFalse(noteHistoryCanEdit("admin", day, row().put("canEdit", false)))
        assertFalse(noteHistoryCanEdit("admin", day, row().put("deletedAt", "2026-11-18T00:00:00Z")))
    }

    @Test fun viewingAnAlreadySavedNoteOrAnUnconfirmedWriteNeverCountsAsANewSave() {
        val before = NoteForm(id = "note:peng:fixture", text = "待保存", businessDate = day, revision = 2)
        val ack = before.copy(phase = "SAVED", revision = 3)
        assertTrue(noteWriteAcknowledged(before, ack, false))
        assertFalse(noteWriteAcknowledged(ack, ack, false))
        for (phase in listOf("EDIT", "SENDING", "PENDING", "CONFLICT", "FORBIDDEN", "AUTH_REQUIRED"))
            assertFalse(phase, noteWriteAcknowledged(before, ack.copy(phase = phase), false))
        assertFalse(noteWriteAcknowledged(before, ack.copy(revision = 2), false))
        assertFalse(noteWriteAcknowledged(before, ack.copy(id = "another-note"), false))
        assertFalse(noteWriteAcknowledged(before, ack.copy(text = "其他内容"), false))
        assertFalse(noteWriteAcknowledged(before, ack.copy(frozen = "original-command"), false))
        assertFalse(noteWriteAcknowledged(before, ack.copy(pending = true), false))
        assertFalse(noteWriteAcknowledged(before, ack.copy(leaving = true), false))
    }

    @Test fun deletionClosesOnlyItsOwnConfirmedCommandIncludingAnExplicitRetry() {
        val before = NoteForm(id = "note:peng:fixture", businessDate = day, revision = 2)
        val ack = before.copy(phase = "DELETED", method = "DELETE", revision = 3)
        assertTrue(noteWriteAcknowledged(before, ack, true))
        assertFalse(noteWriteAcknowledged(before, ack, false))
        assertTrue(noteWriteAcknowledged(before.copy(phase = "PENDING", method = "DELETE", frozen = "original-command"), ack, false))
        assertFalse(noteWriteAcknowledged(before, ack.copy(phase = "SAVED"), true))
    }

    @Test fun onlyTheOrdinaryConfirmedTodayMoodReturnsToItsOrigin() {
        val before = MoodForm(date = day, role = "peng", moodKey = "happy")
        val ack = before.copy(id = "mood-fixture", revision = 1, phase = "SAVED")
        assertTrue(todayMoodWriteAcknowledged("peng", "", day, before, ack))
        for (filter in listOf("history", "draft", "drafts", "maintenance"))
            assertFalse(filter, todayMoodWriteAcknowledged("peng", filter, day, before, ack))
        assertFalse(todayMoodWriteAcknowledged("admin", "", day, before, ack))
        assertFalse(todayMoodWriteAcknowledged("ping", "", day, before, ack))
        assertFalse(todayMoodWriteAcknowledged("peng", "", "2026-11-19", before, ack))
        assertFalse(todayMoodWriteAcknowledged("peng", "", "", before, ack))
        assertFalse(todayMoodWriteAcknowledged("peng", "", day, ack, ack))
        assertFalse(todayMoodWriteAcknowledged("peng", "", day, before, ack.copy(frozen = "original-command")))
        assertFalse(todayMoodWriteAcknowledged("peng", "", day, before, ack.copy(revision = 2)))
        assertFalse(todayMoodWriteAcknowledged("peng", "", day, before, ack.copy(moodKey = "sad")))
        assertFalse(todayMoodWriteAcknowledged("peng", "", day, before, ack.copy(phase = "CONFLICT")))
    }
}
