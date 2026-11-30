package cn.heartdiary.m1.lab.preview

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import cn.heartdiary.m1.lab.data.DiaryEntryQuery
import cn.heartdiary.m1.lab.data.readDiaryEntries
import cn.heartdiary.m1.lab.data.readDiaryDays
import cn.heartdiary.m1.lab.data.originalReceiptDecision
import cn.heartdiary.m1.lab.data.trashPreview
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** These tests catch wrong routes/dates, duplicate writes and lost local saves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class OfflinePreviewBackendTest {
    private lateinit var backend: OfflinePreviewBackend
    private lateinit var context: Context
    private val stateFixture get() = File(context.filesDir, "offline-preview-state.json")
    private val today get() = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()

    @Before fun prepare() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("offline-ui-preview", Context.MODE_PRIVATE).edit().clear().commit()
        android.util.AtomicFile(stateFixture).delete()
        backend = OfflinePreviewBackend(context)
    }

    @Test fun homeShowsCurrentSyntheticDayAndBothPeople() {
        val reply = backend.request("GET", "/api/v2/home")
        assertEquals(200, reply.status)
        assertEquals(today, reply.body.getString("today"))
        val profiles = reply.body.getJSONObject("couple").getJSONArray("profiles")
        assertEquals(setOf("peng", "ping"), (0 until profiles.length()).map { profiles.getJSONObject(it).getString("role") }.toSet())
        assertTrue(reply.body.getJSONArray("entries").length() >= 2)
    }

    @Test fun diarySavePersistsAcrossBackendRecreationAndRetriesOnlyOnce() {
        val envelope = JSONObject().put("operationId", "preview-save-1")
            .put("expectedRevision", JSONObject.NULL)
            .put("payload", JSONObject().put("entryId", "preview-created-1").put("text", "离线保存的测试文字")
                .put("date", today).put("time", "10:30").put("expectedOrderRevision", 0).put("photos", org.json.JSONArray()))
        assertEquals(404, backend.request("GET", "/api/v1/operations/preview-save-1").status)
        val first = backend.request("PUT", "/api/v2/entries/preview-created-1", envelope.toString())
        assertEquals(200, first.status)
        assertEquals(1L, first.body.getJSONObject("result").getLong("revision"))
        assertEquals(first.body.toString(), backend.request("PUT", "/api/v2/entries/preview-created-1", envelope.toString()).body.toString())
        backend = OfflinePreviewBackend(context)
        assertEquals("离线保存的测试文字", backend.request("GET", "/api/v2/entries/preview-created-1").body.getString("text"))
        assertEquals(1L, backend.request("GET", "/api/v1/operations/preview-save-1").body.getJSONObject("result").getLong("revision"))
    }

    @Test fun entryCardsNeverLeakRowsFromAnotherDay() {
        val reply = backend.request("GET", "/api/v3/entries?date=$today&limit=24")
        assertEquals(200, reply.status)
        assertTrue(readDiaryEntries(reply.body, DiaryEntryQuery(date = LocalDate.parse(today))).rows.isNotEmpty())
        val rows = reply.body.getJSONArray("entries")
        assertTrue(rows.length() > 0)
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            assertEquals(today, row.getString("date"))
            assertTrue(row.getLong("revision") > 0)
            assertFalse(row.getString("textPreview").isBlank())
            assertTrue(row.has("textTruncated"))
        }
        assertEquals(0, backend.request("GET", "/api/v3/entries?date=2001-01-01&limit=24").body.getJSONArray("entries").length())
    }

    @Test fun unknownRoutesFailWithoutPretendingToSave() {
        val result = backend.request("POST", "/api/v2/not-a-preview-operation", "{}")
        assertTrue(result.status >= 400)
        assertFalse(result.body.has("result"))
    }

    @Test fun noteWriteUsesBusinessDateAndRealReceiptContract() {
        val wire = JSONObject().put("operationId", "note-op").put("expectedRevision", JSONObject.NULL)
            .put("payload", JSONObject().put("noteId", "note:peng:preview-new").put("content", "小纸条预览")
                .put("businessDate", today).put("stickerId", JSONObject.NULL))
        val reply = backend.request("PUT", "/api/v2/small-notes/note%3Apeng%3Apreview-new", wire.toString())
        assertEquals(200, reply.status)
        assertEquals("small_note", reply.body.getJSONObject("result").getString("kind"))
        val note = backend.request("GET", "/api/v2/small-notes/note%3Apeng%3Apreview-new").body
        assertEquals("小纸条预览", note.getString("content"))
        assertEquals(today, note.getString("date"))
        assertEquals("peng", note.getString("role"))
    }

    @Test fun moodWriteUpdatesTheMatchingRoleSlot() {
        val wire = JSONObject().put("operationId", "mood-op").put("expectedRevision", JSONObject.NULL)
            .put("payload", JSONObject().put("date", today).put("moodKey", "happy"))
        val reply = backend.request("PUT", "/api/v2/daily-moods", wire.toString())
        assertEquals(200, reply.status)
        assertEquals("daily_mood", reply.body.getJSONObject("result").getString("kind"))
        val view = backend.request("GET", "/api/v2/daily-moods?date=$today").body
        val rows = view.getJSONArray("dailyMoods")
        val own = (0 until rows.length()).map(rows::getJSONObject).single { it.getString("role") == "peng" }
        val slots = view.getJSONArray("slots")
        val slot = (0 until slots.length()).map(slots::getJSONObject).single { it.getString("role") == "peng" }
        assertEquals(own.getString("id"), slot.getString("id"))
        assertEquals(own.getLong("revision"), slot.getLong("revision"))
        assertEquals("happy", own.getString("moodKey"))
    }

    @Test fun calendarProjectionSatisfiesTheRealNativeParser() {
        val reply = backend.request("GET", "/api/v3/entry-days?month=${today.take(7)}")
        assertEquals(200, reply.status)
        assertTrue(LocalDate.parse(today) in readDiaryDays(reply.body, YearMonth.parse(today.take(7))).dates)
    }

    @Test fun relationshipDateCanBeConfirmedThroughTheRealReceiptRecoveryPolicy() {
        val wire = JSONObject().put("operationId", "start-op").put("expectedRevision", 1)
            .put("payload", JSONObject().put("date", "2026-01-01"))
        backend.request("PUT", "/api/v2/start", wire.toString())
        val receipt = backend.request("GET", "/api/v1/operations/start-op")
        assertEquals("ACK", originalReceiptDecision(receipt.status, receipt.body, "relationship", "couple-lab", 2))
    }

    @Test fun visibleReadReceiptsAreAcknowledgedAndRetainedWithoutACloud() {
        val payload = JSONObject().put("items", org.json.JSONArray().put(JSONObject()
            .put("contentType", "small_note").put("contentId", "note:ping:preview-1").put("contentRevision", 1)))
            .put("notifications", org.json.JSONArray())
        val receipt = backend.request("POST", "/api/v2/read-receipts", wire("seen-op", null, payload))
        assertEquals(200, receipt.body.optInt("status"))
        assertEquals("visible_reads", receipt.body.getJSONObject("result").getString("kind"))
        assertEquals(1, receipt.body.getJSONObject("result").getJSONArray("readReceipts").length())
        backend = OfflinePreviewBackend(context)
        assertEquals(receipt.body.toString(), backend.request("GET", "/api/v1/operations/seen-op").body.toString())
    }

    @Test fun aFailedLocalCommitCannotBecomeASuccessfulReceiptOnRetry() {
        val realStore = backend
        val failing = OfflinePreviewBackend(context) { throw java.io.IOException("injected disk failure") }
        val wire = JSONObject().put("operationId", "disk-failure-op").put("expectedRevision", JSONObject.NULL)
            .put("payload", JSONObject().put("entryId", "preview-disk-failure").put("text", "未落盘不得确认")
                .put("date", today).put("time", "10:30").put("expectedOrderRevision", 0).put("photos", org.json.JSONArray()))
        try {
            failing.request("PUT", "/api/v2/entries/preview-disk-failure", wire.toString())
            fail("A failing store must never acknowledge a write")
        } catch (_: java.io.IOException) { }
        assertEquals(404, failing.request("GET", "/api/v1/operations/disk-failure-op").status)
        assertEquals(404, failing.request("GET", "/api/v2/entries/preview-disk-failure").status)
        assertEquals(200, realStore.request("PUT", "/api/v2/entries/preview-disk-failure", wire.toString()).status)
        assertEquals(1, OfflinePreviewBackend(context).request("GET", "/api/v1/operations/disk-failure-op").body.getJSONObject("result").getInt("revision"))
    }

    private fun wire(operation: String, revision: Long?, payload: JSONObject) = JSONObject()
        .put("operationId", operation).put("deviceId", "preview-device").put("datasetEpoch", "preview-epoch")
        .put("expectedRevision", revision ?: JSONObject.NULL).put("payload", payload).toString()

    @Test fun wishesCanBeCreatedCompletedLinkedAndDeletedAcrossRecreation() {
        val path = "/api/v2/wishes/preview-new-wish"
        val create = wire("wish-create", null, JSONObject().put("wishId", "preview-new-wish")
            .put("text", "【示例愿望】一起去公园").put("done", false).put("entryId", JSONObject.NULL))
        val saved = backend.request("PUT", path, create)
        assertEquals(200, saved.status)
        assertEquals("ACK", originalReceiptDecision(saved.status, saved.body, "wish", "preview-new-wish", 1))
        assertEquals(saved.body.toString(), backend.request("PUT", path, create).body.toString())
        backend = OfflinePreviewBackend(context)
        val fresh = backend.request("GET", path)
        assertEquals(200, fresh.status)
        assertTrue(fresh.body.isNull("done"))
        assertTrue(fresh.body.isNull("entry"))
        val candidates = backend.request("GET", "/api/v2/wish-entries").body.getJSONArray("entries")
        assertTrue((0 until candidates.length()).any { candidates.getJSONObject(it).getString("id") == "preview-entry-1" })
        val complete = backend.request("PUT", path, wire("wish-done", 1, JSONObject().put("wishId", "preview-new-wish")
            .put("text", "【示例愿望】一起去公园").put("done", true).put("entryId", "preview-entry-1")))
        assertEquals(200, complete.status)
        val done = backend.request("GET", path).body
        assertEquals(today, done.getString("done"))
        assertEquals("peng", done.getString("completedByRole"))
        assertEquals("preview-entry-1", done.getString("entry"))
        assertTrue(done.getBoolean("entryAvailable"))
        val deleted = backend.request("DELETE", path, wire("wish-delete", 2, JSONObject().put("wishId", "preview-new-wish")))
        assertEquals(200, deleted.status)
        backend = OfflinePreviewBackend(context)
        assertFalse(backend.request("GET", path).body.isNull("deletedAt"))
        val listed = backend.request("GET", "/api/v2/wishes").body.getJSONArray("wishes")
        assertFalse((0 until listed.length()).any { listed.getJSONObject(it).getString("id") == "preview-new-wish" })
    }

    @Test fun wishConflictAndUnavailableLinkCannotMutateOrCreateReceipts() {
        val path = "/api/v2/wishes/preview-wish"
        val before = backend.request("GET", path)
        assertEquals(200, before.status)
        val stale = backend.request("PUT", path, wire("wish-stale", 99, JSONObject().put("wishId", "preview-wish")
            .put("text", "不应覆盖").put("done", false).put("entryId", JSONObject.NULL)))
        assertEquals(409, stale.status)
        assertEquals("REVISION_CONFLICT", stale.body.getString("code"))
        val link = backend.request("PUT", path, wire("wish-bad-link", 1, JSONObject().put("wishId", "preview-wish")
            .put("text", "不应覆盖").put("done", true).put("entryId", "missing-entry")))
        assertEquals(409, link.status)
        assertEquals("LINK_UNAVAILABLE", link.body.getString("code"))
        assertEquals(before.body.toString(), backend.request("GET", path).body.toString())
        assertEquals(404, backend.request("GET", "/api/v1/operations/wish-bad-link").status)
    }

    @Test fun operationIdCannotAcknowledgeDifferentPayloadOrRoute() {
        val payload = JSONObject().put("name", "预览昵称").put("avatarAssetId", JSONObject.NULL)
        val first = wire("profile-once", 1, payload)
        assertEquals(200, backend.request("PUT", "/api/v2/profiles/peng", first).status)
        backend = OfflinePreviewBackend(context)
        assertEquals(200, backend.request("PUT", "/api/v2/profiles/peng", first).status)
        val changed = wire("profile-once", 1, JSONObject(payload.toString()).put("name", "另一次修改"))
        assertEquals(409, backend.request("PUT", "/api/v2/profiles/peng", changed).status)
        assertEquals(409, backend.request("PUT", "/api/v2/profiles/ping", first).status)
        assertEquals("预览昵称", backend.request("GET", "/api/v2/couple").body.getJSONArray("profiles").getJSONObject(0).getString("name"))
    }

    @Test fun commentsUseTheFixedPreviewAuthorAndPersistRevisionedEditsAndDeletion() {
        val listPath = "/api/v2/entries/preview-entry-1/comments"
        val path = "/api/v2/entry-comments/preview-comment-new"
        val payload = JSONObject().put("entryId", "preview-entry-1").put("commentId", "preview-comment-new")
            .put("role", "ping").put("content", "【示例留言】也想记住这一天").put("stickerId", JSONObject.NULL).put("moodOptionId", JSONObject.NULL)
        val create = wire("comment-create", null, payload)
        val first = backend.request("POST", listPath, create)
        assertEquals(200, first.status)
        assertEquals("ACK", originalReceiptDecision(first.status, first.body, "entry_comment", "preview-comment-new", 1))
        assertEquals("preview-entry-1", first.body.getJSONObject("result").getString("entryId"))
        assertEquals(first.body.toString(), backend.request("POST", listPath, create).body.toString())
        backend = OfflinePreviewBackend(context)
        assertEquals("peng", backend.request("GET", path).body.getString("role"))
        val edit = wire("comment-edit", 1, JSONObject().put("entryId", "preview-entry-1").put("content", "修改后的本机留言")
            .put("stickerId", JSONObject.NULL).put("moodOptionId", JSONObject.NULL))
        assertEquals(200, backend.request("PUT", path, edit).status)
        assertEquals("修改后的本机留言", backend.request("GET", path).body.getString("content"))
        val remove = wire("comment-delete", 2, JSONObject().put("entryId", "preview-entry-1").put("confirm", "这个操作无法撤销。"))
        assertTrue(backend.request("DELETE", path, remove).body.getJSONObject("result").getBoolean("deleted"))
        backend = OfflinePreviewBackend(context)
        assertFalse(backend.request("GET", path).body.isNull("deletedAt"))
        val rows = backend.request("GET", listPath).body.getJSONArray("comments")
        assertFalse((0 until rows.length()).any { rows.getJSONObject(it).getString("id") == "preview-comment-new" })
        assertEquals(409, backend.request("PUT", path, wire("comment-after-delete", 3, JSONObject().put("entryId", "preview-entry-1").put("content", "不能复活"))).status)
    }

    @Test fun commentsCannotEditThePartnerOrMoveToAnotherEntry() {
        val path = "/api/v2/entry-comments/preview-comment-ping"
        val before = backend.request("GET", path)
        assertEquals(200, before.status)
        assertFalse(before.body.getBoolean("canEdit"))
        val payload = JSONObject().put("entryId", "preview-entry-1").put("content", "不能覆盖对方留言")
        assertEquals(403, backend.request("PUT", path, wire("comment-forbidden", 1, payload)).status)
        assertEquals(before.body.toString(), backend.request("GET", path).body.toString())
        val missing = backend.request("POST", "/api/v2/entries/missing-entry/comments", wire("comment-missing-parent", null,
            JSONObject().put("entryId", "missing-entry").put("commentId", "new-orphan").put("content", "不应保存")))
        assertEquals(404, missing.status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/comment-forbidden").status)
    }

    @Test fun yesterdayQuestionRevealsPeerOnlyAfterAnAcknowledgedOwnAnswer() {
        val day = LocalDate.parse(today).minusDays(1).toString()
        val history = backend.request("GET", "/api/v2/questions?view=incomplete").body
        val items = history.getJSONArray("items")
        assertTrue(items.length() > 0)
        val previous = (0 until items.length()).map(items::getJSONObject).single { it.getString("date") == day }
        assertFalse(previous.getJSONArray("answered").getBoolean(0))
        assertTrue(previous.getJSONArray("answered").getBoolean(1))
        assertFalse(previous.getJSONObject("answers").has("1"))
        val sent = wire("answer-yesterday", null, JSONObject().put("assignmentId", "day:$day").put("date", day).put("text", "我的合成回答"))
        assertEquals(200, backend.request("PUT", "/api/v2/question-answers", sent).status)
        backend = OfflinePreviewBackend(context)
        val read = backend.request("GET", "/api/v2/questions?date=$day").body.getJSONObject("day")
        assertEquals("我的合成回答", read.getJSONObject("answers").getString("0"))
        assertTrue(read.getJSONObject("answers").getString("1").contains("示例"))
        assertEquals(1L, read.getLong("ownRevision"))
        assertEquals(0, backend.request("GET", "/api/v2/questions?view=incomplete").body.getJSONArray("items").length())
        assertEquals(0, backend.request("GET", "/api/v2/questions?view=all&cursor=$day").body.getJSONArray("items").length())
        val stale = wire("answer-stale", null, JSONObject().put("assignmentId", "day:$day").put("date", day).put("text", "不能覆盖"))
        assertEquals(409, backend.request("PUT", "/api/v2/question-answers", stale).status)
    }

    @Test fun profileRequiresCurrentRevisionAndNeverAcknowledgesUnsupportedMedia() {
        val valid = wire("name-save", 1, JSONObject().put("name", "已保存昵称").put("avatarAssetId", JSONObject.NULL))
        assertEquals(200, backend.request("PUT", "/api/v2/profiles/peng", valid).status)
        val stale = wire("name-stale", 1, JSONObject().put("name", "不应覆盖").put("avatarAssetId", JSONObject.NULL))
        assertEquals(409, backend.request("PUT", "/api/v2/profiles/peng", stale).status)
        val media = wire("avatar-unsupported", 2, JSONObject().put("name", "已保存昵称").put("avatarAssetId", "unuploaded-media"))
        assertEquals(501, backend.request("PUT", "/api/v2/profiles/peng", media).status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/avatar-unsupported").status)
        backend = OfflinePreviewBackend(context)
        val profile = backend.request("GET", "/api/v2/couple").body.getJSONArray("profiles").getJSONObject(0)
        assertEquals("已保存昵称", profile.getString("name"))
        assertTrue(profile.isNull("avatarAssetId"))
        assertEquals(2L, profile.getLong("revision"))
    }

    @Test fun upgradingPreviewTwoStateKeepsLocalEditsWhileAddingNewCollections() {
        val saved = wire("retained-entry-op", null, JSONObject().put("entryId", "preview-retained-entry")
            .put("text", "升级前在本机改过的合成文字").put("date", today).put("time", "11:20")
            .put("expectedOrderRevision", 0).put("photos", org.json.JSONArray()))
        assertEquals(200, backend.request("PUT", "/api/v2/entries/preview-retained-entry", saved).status)
        val old = JSONObject(stateFixture.readText())
        listOf("comments", "questionHistory", "requestSignatures", "suggestions", "entryHistory", "notifications", "readReceipts").forEach(old::remove)
        stateFixture.writeText(old.toString())
        backend = OfflinePreviewBackend(context)
        assertEquals("升级前在本机改过的合成文字", backend.request("GET", "/api/v2/entries/preview-retained-entry").body.getString("text"))
        assertTrue(backend.request("GET", "/api/v2/entries/preview-entry-1/comments").body.getJSONArray("comments").length() > 0)
        assertTrue(backend.request("GET", "/api/v2/questions?view=all").body.getJSONArray("items").length() > 0)
        assertEquals(200, backend.request("GET", "/api/v2/wishes/preview-wish").status)
        assertEquals(0, backend.request("GET", "/api/v2/suggestions").body.getJSONArray("suggestions").length())
        assertEquals(0, backend.request("GET", "/api/v1/entries/preview-entry-1/history").body.getJSONArray("history").length())
        assertEquals(3, backend.request("GET", "/api/v2/notifications?scope=unread").body.getInt("unreadCount"))
        assertEquals(200, backend.request("GET", "/api/v1/operations/retained-entry-op").status)
        val update = wire("upgrade-save", 1, JSONObject().put("name", "升级后的昵称").put("avatarAssetId", JSONObject.NULL))
        assertEquals(200, backend.request("PUT", "/api/v2/profiles/peng", update).status)
        assertEquals("升级前在本机改过的合成文字", OfflinePreviewBackend(context)
            .request("GET", "/api/v2/entries/preview-retained-entry").body.getString("text"))
    }

    @Test fun ownedDiaryDeletionKeepsRecoverableLocalContentAndInvalidatesLinkedViews() {
        val id = "preview-entry-1"
        val original = backend.request("GET", "/api/v2/entries/$id").body
        assertEquals(200, backend.request("PUT", "/api/v2/wishes/preview-wish", wire("link-before-delete", 1,
            JSONObject().put("wishId", "preview-wish").put("text", "关联这段回忆").put("done", true).put("entryId", id))).status)
        val remove = wire("entry-delete", 1, JSONObject().put("entryId", id))
        val first = backend.request("DELETE", "/api/v1/entries/$id", remove)
        assertEquals(200, first.status)
        assertEquals("ACK", originalReceiptDecision(first.status, first.body, "entry", id, 2))
        assertTrue(first.body.getJSONObject("result").getBoolean("deleted"))
        backend = OfflinePreviewBackend(context)
        assertEquals(first.body.toString(), backend.request("DELETE", "/api/v1/entries/$id", remove).body.toString())
        assertEquals(first.body.toString(), backend.request("GET", "/api/v1/operations/entry-delete").body.toString())
        assertEquals(404, backend.request("GET", "/api/v2/entries/$id").status)
        val cards = backend.request("GET", "/api/v3/entries").body.getJSONArray("entries")
        assertTrue((0 until cards.length()).none { cards.getJSONObject(it).getString("id") == id })
        val trash = backend.request("GET", "/api/v1/trash").body.getJSONArray("entries").getJSONObject(0)
        assertEquals(id, trash.getString("id"))
        assertEquals("peng", trash.getString("owner_role"))
        assertEquals(2L, trash.getLong("deleted_revision"))
        val preview = checkNotNull(trashPreview(trash, backend.request("GET", "/api/v1/entries/$id/history").body))
        assertEquals(original.getString("text"), preview.text)
        assertEquals(original.getString("date"), preview.date)
        assertEquals(409, backend.request("GET", "/api/v2/entries/$id/comments").status)
        assertEquals("ENTRY_DELETED", backend.request("GET", "/api/v2/entry-comments/preview-comment-ping").body.getString("code"))
        assertFalse(backend.request("GET", "/api/v2/wishes/preview-wish").body.getBoolean("entryAvailable"))
        assertEquals(409, backend.request("PUT", "/api/v2/entries/$id", wire("deleted-entry-update", 2,
            JSONObject().put("entryId", id).put("text", "不能普通保存复活").put("date", today))).status)
        assertEquals(409, backend.request("PATCH", "/api/v2/entries/$id/favorite", wire("deleted-entry-favorite", 2,
            JSONObject().put("entryId", id).put("favorite", true))).status)
    }

    @Test fun diaryDeletionRejectsThePartnerAndStaleRevisionWithoutReceipts() {
        val peer = backend.request("DELETE", "/api/v1/entries/preview-entry-2", wire("delete-peer", 1,
            JSONObject().put("entryId", "preview-entry-2")))
        assertEquals(403, peer.status)
        val stale = backend.request("DELETE", "/api/v1/entries/preview-entry-1", wire("delete-stale", 0,
            JSONObject().put("entryId", "preview-entry-1")))
        assertEquals("REVISION_CONFLICT", stale.body.getString("code"))
        assertEquals(409, stale.status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/delete-peer").status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/delete-stale").status)
        assertEquals(200, backend.request("GET", "/api/v2/entries/preview-entry-1").status)
        assertEquals(0, backend.request("GET", "/api/v1/trash").body.getJSONArray("entries").length())
    }

    @Test fun sharedEventsPersistCreateUpdateDeletionAndExactReceipts() {
        val id = "preview-event-local"
        val path = "/api/v2/events/$id"
        val create = wire("event-create", null, JSONObject().put("eventId", id).put("title", "一起过周末")
            .put("date", today).put("endDate", today).put("annual", false).put("meeting", true))
        val first = backend.request("PUT", path, create)
        assertEquals(200, first.status)
        assertEquals("ACK", originalReceiptDecision(first.status, first.body, "event", id, 1))
        backend = OfflinePreviewBackend(context)
        assertEquals(first.body.toString(), backend.request("PUT", path, create).body.toString())
        assertTrue(backend.request("GET", path).body.getBoolean("meeting"))
        val edit = wire("event-update", 1, JSONObject().put("eventId", id).put("title", "我们的纪念日")
            .put("date", today).put("endDate", "").put("annual", true).put("meeting", false))
        assertEquals(200, backend.request("PUT", path, edit).status)
        assertEquals("我们的纪念日", backend.request("GET", path).body.getString("title"))
        val removed = backend.request("DELETE", path, wire("event-delete", 2, JSONObject().put("eventId", id)))
        assertEquals(200, removed.status)
        assertEquals(3L, removed.body.getJSONObject("result").getLong("revision"))
        assertFalse(OfflinePreviewBackend(context).request("GET", path).body.isNull("deletedAt"))
        val visible = backend.request("GET", "/api/v2/events").body.getJSONArray("events")
        assertTrue((0 until visible.length()).none { visible.getJSONObject(it).getString("id") == id })
        assertEquals("EVENT_DELETED", backend.request("PUT", path, wire("event-revive", 3,
            JSONObject(edit).getJSONObject("payload"))).body.getString("code"))
    }

    @Test fun invalidOrStaleEventCannotOverwriteTheAcceptedEvent() {
        val path = "/api/v2/events/preview-meeting"
        val payload = JSONObject().put("eventId", "preview-meeting").put("title", "不能覆盖")
            .put("date", today).put("annual", false).put("meeting", true).put("endDate", today)
        val stale = backend.request("PUT", path, wire("event-stale", 0, payload))
        assertEquals(409, stale.status)
        assertEquals("REVISION_CONFLICT", stale.body.getString("code"))
        payload.put("annual", true)
        assertEquals(400, backend.request("PUT", path, wire("event-invalid", 1, payload)).status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/event-invalid").status)
        assertEquals("下一次见面（示例）", backend.request("GET", path).body.getString("title"))
    }

    @Test fun suggestionsPersistNativeCreatePatchPermissionsAndCompletionTime() {
        val id = "suggestion:peng:preview-local"
        val path = "/api/v2/suggestions/suggestion%3Apeng%3Apreview-local"
        val create = wire("suggestion-create", null, JSONObject().put("suggestionId", id)
            .put("title", "让日子更有仪式感").put("description", "每周一起吃一顿饭"))
        val first = backend.request("PUT", path, create)
        assertEquals(200, first.status)
        assertEquals("ACK", originalReceiptDecision(first.status, first.body, "suggestion", id, 1))
        backend = OfflinePreviewBackend(context)
        assertEquals(first.body.toString(), backend.request("PUT", path, create).body.toString())
        val fresh = backend.request("GET", path).body
        assertEquals("peng", fresh.getString("authorRole"))
        assertTrue(fresh.getBoolean("canEditDescription"))
        assertTrue(fresh.getBoolean("canChangeStatus"))
        assertEquals("idea", fresh.getString("status"))
        assertTrue(fresh.isNull("completedAt"))
        val edit = wire("suggestion-done", 1, JSONObject().put("suggestionId", id)
            .put("description", "周六早餐").put("status", "done").put("processingNote", "已经约好时间"))
        assertEquals(200, backend.request("PATCH", path, edit).status)
        val accepted = OfflinePreviewBackend(context).request("GET", path).body
        assertEquals("周六早餐", accepted.getString("description"))
        assertEquals("已经约好时间", accepted.getString("processingNote"))
        assertEquals("done", accepted.getString("status"))
        assertFalse(accepted.isNull("completedAt"))
        assertEquals(2L, accepted.getLong("revision"))
        assertEquals(1, backend.request("GET", "/api/v2/suggestions").body.getJSONArray("suggestions").length())
        assertEquals(409, backend.request("PATCH", path, wire("suggestion-stale", 1,
            JSONObject().put("suggestionId", id).put("description", "不能覆盖"))).status)
        assertEquals(400, backend.request("PATCH", path, wire("suggestion-title-edit", 2,
            JSONObject().put("suggestionId", id).put("title", "标题不可改"))).status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/suggestion-title-edit").status)
    }

    @Test fun suggestionsCannotImpersonateThePartnerOrInventUnsupportedDeletion() {
        val id = "suggestion:ping:forged"
        val forged = backend.request("PUT", "/api/v2/suggestions/suggestion%3Aping%3Aforged", wire("suggestion-forged", null,
            JSONObject().put("suggestionId", id).put("title", "冒用对方").put("description", "")))
        assertEquals(403, forged.status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/suggestion-forged").status)
        val unsupported = backend.request("DELETE", "/api/v2/suggestions/suggestion%3Apeng%3Aunknown", wire("suggestion-delete", 1,
            JSONObject().put("suggestionId", "suggestion:peng:unknown")))
        assertEquals(501, unsupported.status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/suggestion-delete").status)
    }

    private fun notificationRef(id: String, revision: Long = 1) = JSONObject().put("id", id).put("revision", revision)
    private fun noteReadPayload(notification: String? = "preview-notification-note", revision: Long = 1) = JSONObject()
        .put("items", org.json.JSONArray().put(JSONObject().put("contentType", "small_note")
            .put("contentId", "note:ping:preview-1").put("contentRevision", revision)))
        .put("notifications", org.json.JSONArray().also { if (notification != null) it.put(notificationRef(notification)) })

    @Test fun syntheticNotificationsHaveFreshOwnedTargetsAndReadingTheListDoesNotMarkThem() {
        val first = backend.request("GET", "/api/v2/notifications?scope=unread")
        assertEquals(200, first.status)
        assertEquals(3, first.body.getInt("unreadCount"))
        assertTrue(first.body.getString("snapshot").isNotBlank())
        val rows = first.body.getJSONArray("notifications")
        assertEquals(3, rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.getJSONObject(index)
            assertEquals("peng", row.getString("recipientRole"))
            assertTrue(row.isNull("readAt"))
            val fresh = backend.request("GET", "/api/v2/notifications/${row.getString("id")}")
            assertEquals(200, fresh.status)
            assertEquals(row.getLong("revision"), fresh.body.getLong("revision"))
        }
        val entry = backend.request("GET", "/api/v2/notifications/preview-notification-entry-comment/target")
        assertEquals(200, entry.status)
        assertEquals("entry", entry.body.getString("kind"))
        assertEquals("preview-entry-1", entry.body.getString("entryId"))
        assertEquals("preview-comment-ping", entry.body.getString("commentId"))
        val note = backend.request("GET", "/api/v2/notifications/preview-notification-note/target")
        assertEquals("small_note", note.body.getString("kind"))
        assertEquals("note:ping:preview-1", note.body.getString("noteId"))
        assertEquals(404, backend.request("GET", "/api/v2/notifications/does-not-exist/target").status)
        assertEquals(first.body.toString(), OfflinePreviewBackend(context)
            .request("GET", "/api/v2/notifications?scope=unread").body.toString())
    }

    @Test fun notificationPaginationBindsScopeSnapshotAndPageSize() {
        val seen = mutableSetOf<String>()
        var cursor: String? = null
        var firstCursor: String? = null
        var snapshot: String? = null
        do {
            val path = "/api/v2/notifications?scope=all&limit=1" + (cursor?.let { "&cursor=$it" } ?: "")
            val response = backend.request("GET", path)
            assertEquals(200, response.status)
            if (snapshot == null) snapshot = response.body.getString("snapshot")
            assertEquals(snapshot, response.body.getString("snapshot"))
            val rows = response.body.getJSONArray("notifications")
            assertEquals(1, rows.length()); assertTrue(seen.add(rows.getJSONObject(0).getString("id")))
            cursor = response.body.optString("nextCursor").takeUnless { it.isBlank() || it == "null" }
            if (firstCursor == null) firstCursor = cursor
        } while (cursor != null)
        assertEquals(3, seen.size)
        assertEquals(400, backend.request("GET", "/api/v2/notifications?scope=unread&limit=1&cursor=$firstCursor").status)
        assertEquals(400, backend.request("GET", "/api/v2/notifications?scope=all&limit=2&cursor=$firstCursor").status)
        assertEquals(400, backend.request("GET", "/api/v2/notifications?scope=unknown").status)
        assertEquals(400, backend.request("GET", "/api/v2/notifications?scope=all&cursor=invalid").status)
        assertEquals(200, backend.request("POST", "/api/v2/notifications/read-all",
            wire("read-page-snapshot", null, JSONObject().put("snapshot", snapshot))).status)
        assertEquals(409, backend.request("GET", "/api/v2/notifications?scope=all&limit=1&cursor=$firstCursor").status)
    }

    @Test fun visibleNoteReadPersistsExactContentAndNotificationReceiptsIdempotently() {
        val request = wire("note-visible-read", null, noteReadPayload())
        val first = backend.request("POST", "/api/v2/read-receipts", request)
        assertEquals(200, first.status)
        val result = first.body.getJSONObject("result")
        assertEquals("visible_reads", result.getString("kind"))
        val receipt = result.getJSONArray("readReceipts").getJSONObject(0)
        assertEquals("small_note", receipt.getString("contentType"))
        assertEquals("note:ping:preview-1", receipt.getString("contentId"))
        assertEquals(1, receipt.getInt("contentRevision"))
        assertEquals("peng", receipt.getString("readerRole"))
        assertEquals("preview-notification-note", result.getJSONArray("notificationReads").getJSONObject(0).getString("id"))
        assertEquals(2, result.getInt("unreadCount"))
        backend = OfflinePreviewBackend(context)
        assertEquals(first.body.toString(), backend.request("POST", "/api/v2/read-receipts", request).body.toString())
        assertEquals(first.body.toString(), backend.request("GET", "/api/v1/operations/note-visible-read").body.toString())
        assertEquals(1, backend.request("GET", "/api/v2/read-receipts").body.getJSONArray("readReceipts").length())
        assertFalse(backend.request("GET", "/api/v2/notifications/preview-notification-note").body.isNull("readAt"))
        assertEquals(2, backend.request("GET", "/api/v2/notifications?scope=unread").body.getJSONArray("notifications").length())
        assertEquals(409, backend.request("POST", "/api/v2/read-receipts",
            wire("note-visible-read", null, noteReadPayload(notification = null))).status)
    }

    @Test fun explicitNotificationReadUsesItsOwnReceiptWithoutInventingContentVisibility() {
        val payload = JSONObject().put("notifications", org.json.JSONArray().put(notificationRef("preview-notification-entry")))
        val request = wire("explicit-notification-read", null, payload)
        val accepted = backend.request("POST", "/api/v2/notifications/read", request)
        assertEquals(200, accepted.status)
        val result = accepted.body.getJSONObject("result")
        assertEquals("notification_reads", result.getString("kind"))
        assertEquals(2, result.getInt("unreadCount"))
        assertEquals(0, result.getJSONArray("readReceipts").length())
        assertEquals(1, result.getJSONArray("notificationReads").length())
        backend = OfflinePreviewBackend(context)
        assertEquals(accepted.body.toString(), backend.request("POST", "/api/v2/notifications/read", request).body.toString())
        assertEquals(0, backend.request("GET", "/api/v2/read-receipts").body.getJSONArray("readReceipts").length())
    }

    @Test fun notificationReadAllNeedsTheCurrentSnapshotAndNeverInventsPeerContentReads() {
        val stale = backend.request("GET", "/api/v2/notifications?scope=all").body.getString("snapshot")
        assertEquals(200, backend.request("POST", "/api/v2/read-receipts", wire("first-note-read", null, noteReadPayload())).status)
        assertEquals(409, backend.request("POST", "/api/v2/notifications/read-all",
            wire("stale-read-all", null, JSONObject().put("snapshot", stale))).status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/stale-read-all").status)
        val current = backend.request("GET", "/api/v2/notifications?scope=unread").body.getString("snapshot")
        val request = wire("current-read-all", null, JSONObject().put("snapshot", current))
        val accepted = backend.request("POST", "/api/v2/notifications/read-all", request)
        assertEquals(200, accepted.status)
        assertEquals("notification_reads", accepted.body.getJSONObject("result").getString("kind"))
        assertEquals(0, accepted.body.getJSONObject("result").getInt("unreadCount"))
        assertEquals(0, accepted.body.getJSONObject("result").getJSONArray("readReceipts").length())
        backend = OfflinePreviewBackend(context)
        assertEquals(0, backend.request("GET", "/api/v2/notifications?scope=unread").body.getJSONArray("notifications").length())
        assertEquals(3, backend.request("GET", "/api/v2/notifications?scope=all").body.getJSONArray("notifications").length())
        assertEquals(1, backend.request("GET", "/api/v2/read-receipts").body.getJSONArray("readReceipts").length())
        assertEquals(accepted.body.toString(), backend.request("POST", "/api/v2/notifications/read-all", request).body.toString())
    }

    @Test fun invalidReadReferencesCannotPartiallyPersistOrReceiveSuccessfulReceipts() {
        assertEquals(400, backend.request("POST", "/api/v2/read-receipts", wire("empty-read", null, JSONObject())).status)
        assertEquals(409, backend.request("POST", "/api/v2/read-receipts", wire("stale-content", null, noteReadPayload(revision = 99))).status)
        val wrongNotification = noteReadPayload().put("notifications", org.json.JSONArray().put(notificationRef("preview-notification-note", 99)))
        assertEquals(409, backend.request("POST", "/api/v2/read-receipts", wire("stale-notification", null, wrongNotification)).status)
        val missing = noteReadPayload().put("notifications", org.json.JSONArray().put(notificationRef("not-here")))
        assertEquals(404, backend.request("POST", "/api/v2/read-receipts", wire("missing-notification", null, missing)).status)
        assertEquals(0, backend.request("GET", "/api/v2/read-receipts").body.getJSONArray("readReceipts").length())
        assertEquals(3, backend.request("GET", "/api/v2/notifications?scope=unread").body.getInt("unreadCount"))
        for (id in listOf("empty-read", "stale-content", "stale-notification", "missing-notification"))
            assertEquals(404, backend.request("GET", "/api/v1/operations/$id").status)
    }

    @Test fun aNotificationForTheOtherRoleCannotBeListedOpenedOrAcknowledged() {
        val saved = JSONObject(stateFixture.readText())
        val notices = saved.getJSONArray("notifications")
        (0 until notices.length()).map(notices::getJSONObject).single { it.getString("id") == "preview-notification-note" }
            .put("recipientRole", "ping")
        stateFixture.writeText(saved.toString())
        backend = OfflinePreviewBackend(context)
        assertEquals(2, backend.request("GET", "/api/v2/notifications?scope=all").body.getJSONArray("notifications").length())
        assertEquals(404, backend.request("GET", "/api/v2/notifications/preview-notification-note").status)
        assertEquals(404, backend.request("GET", "/api/v2/notifications/preview-notification-note/target").status)
        assertEquals(404, backend.request("POST", "/api/v2/read-receipts", wire("foreign-notification", null, noteReadPayload())).status)
        assertEquals(0, backend.request("GET", "/api/v2/read-receipts").body.getJSONArray("readReceipts").length())
        assertEquals(404, backend.request("GET", "/api/v1/operations/foreign-notification").status)
    }

    @Test fun deletedNotificationTargetsAreUnavailableAndTheirPreviewsAreWithdrawn() {
        val deleted = backend.request("DELETE", "/api/v1/entries/preview-entry-1",
            wire("delete-notification-entry", 1, JSONObject().put("entryId", "preview-entry-1")))
        assertEquals(200, deleted.status)
        val target = backend.request("GET", "/api/v2/notifications/preview-notification-entry-comment/target")
        assertEquals(200, target.status); assertEquals("missing", target.body.getString("kind"))
        assertEquals("", backend.request("GET", "/api/v2/notifications/preview-notification-entry-comment").body.getString("preview"))
        val payload = JSONObject().put("items", org.json.JSONArray().put(JSONObject().put("contentType", "entry_comment")
            .put("contentId", "preview-comment-ping").put("contentRevision", 1)))
            .put("notifications", org.json.JSONArray().put(notificationRef("preview-notification-entry-comment")))
        assertEquals(404, backend.request("POST", "/api/v2/read-receipts", wire("missing-comment-read", null, payload)).status)
        assertEquals(404, backend.request("GET", "/api/v1/operations/missing-comment-read").status)
        assertTrue(backend.request("GET", "/api/v2/notifications/preview-notification-entry-comment").body.isNull("readAt"))
    }

    @Test fun notificationMigrationAddsOnlyMissingCollectionsAndRetainsLocalContentAndReadState() {
        assertEquals(200, backend.request("POST", "/api/v2/read-receipts", wire("retained-notification-read", null, noteReadPayload())).status)
        val before = backend.request("GET", "/api/v2/notifications?scope=all").body.toString()
        val old = JSONObject(stateFixture.readText())
        old.getJSONArray("entries").getJSONObject(0).put("text", "【合成迁移测试】之前在本机修改的内容")
        old.remove("readReceipts")
        stateFixture.writeText(old.toString())
        backend = OfflinePreviewBackend(context)
        assertEquals(before, backend.request("GET", "/api/v2/notifications?scope=all").body.toString())
        assertEquals("【合成迁移测试】之前在本机修改的内容", backend.request("GET", "/api/v2/entries/preview-entry-1").body.getString("text"))
        assertEquals(200, backend.request("GET", "/api/v1/operations/retained-notification-read").status)
        assertEquals(0, backend.request("GET", "/api/v2/read-receipts").body.getJSONArray("readReceipts").length())
        val again = JSONObject(stateFixture.readText())
        assertTrue(again.has("readReceipts")); assertEquals(3, again.getJSONArray("notifications").length())
    }

    @Test fun failedReadReceiptCommitLeavesNeitherReadFlagsNorAnOperationAcknowledgement() {
        val failing = OfflinePreviewBackend(context) { throw java.io.IOException("injected notification commit failure") }
        try {
            failing.request("POST", "/api/v2/read-receipts", wire("read-disk-failure", null, noteReadPayload()))
            fail("A read fact is not acknowledged until the local state is durable")
        } catch (_: java.io.IOException) { }
        assertEquals(404, failing.request("GET", "/api/v1/operations/read-disk-failure").status)
        assertEquals(3, failing.request("GET", "/api/v2/notifications?scope=unread").body.getInt("unreadCount"))
        assertEquals(0, failing.request("GET", "/api/v2/read-receipts").body.getJSONArray("readReceipts").length())
        assertEquals(3, OfflinePreviewBackend(context).request("GET", "/api/v2/notifications?scope=unread").body.getInt("unreadCount"))
    }
}
