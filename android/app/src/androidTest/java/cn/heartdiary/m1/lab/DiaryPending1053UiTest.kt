package cn.heartdiary.m1.lab

import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.data.AccountRow
import cn.heartdiary.m1.lab.data.OutboxRow
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.media.LocalOriginal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID

class DiaryPending1053UiTest {
    private val pendingText = "合成日记：需要核对上次保存结果"
    private val ordinaryText = "合成日记：普通草稿留在草稿箱"
    private val selectionText = "合成日记：上次选图未完成"

    private data class Fixture(val pending: String, val ordinary: String, val selection: String, val operation: OutboxRow, val original: LocalOriginal)

    private suspend fun unknownOperation(engine: LabEngine, account: AccountRow, id: String): OutboxRow {
        val role = account.accountKey
        val revision = checkNotNull(engine.db.drafts().get(role, id)).localRevision
        val operation = UUID.randomUUID().toString()
        val envelope = JSONObject().put("apiVersion", 2).put("operationId", operation)
            .put("deviceId", account.deviceId).put("datasetEpoch", account.datasetEpoch)
            .put("expectedRevision", JSONObject.NULL)
            .put("payload", D13Fixture.fields(pendingText).put("entryId", id))
        return OutboxRow(operation, role, id, account.deviceId, account.datasetEpoch, null, revision,
            engine.protection.encrypt(role, account.wrappedKey, "snapshot|$operation|$revision", envelope.toString()),
            state = "LOCAL_REVIEW", contractVersion = 2).also { engine.db.outbox().insert(it) }
    }

    private suspend fun createFixture(engine: LabEngine, account: AccountRow): Fixture {
        val pending = engine.createEntryDraft(D13Fixture.fields(pendingText).put("date", "2026-10-23"))
        val operation = unknownOperation(engine, account, pending)
        val ordinary = engine.createEntryDraft(D13Fixture.fields(ordinaryText))
        val selection = engine.createEntryDraft(D13Fixture.fields(selectionText).put("date", "2026-10-24"))
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val jpeg = ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }.toByteArray()
        bitmap.recycle()
        val selected = checkNotNull(engine.state.value.stamp)
        val original = engine.originals.copyOriginal(jpeg.inputStream(), "image/jpeg", account, selected)
        assertTrue(engine.acceptPhoto(selected, original))
        engine.beginPhotoSelection(checkNotNull(engine.state.value.stamp))
        return Fixture(pending, ordinary, selection, operation, original)
    }

    private suspend fun existingFixture(engine: LabEngine, account: AccountRow): Fixture {
        val rows = engine.pageDrafts(checkNotNull(engine.state.value.stamp))
        fun id(text: String) = rows.single { it.optString("text") == text }.getString("id")
        val pending = id(pendingText)
        val selection = id(selectionText)
        val operation = checkNotNull(engine.db.outbox().unresolved(account.accountKey, pending))
        val attachment = engine.db.attachments().ordered(account.accountKey, selection).single()
        val original = engine.originals.decode(D13Fixture.meta(engine, attachment).getJSONObject("local"))
        return Fixture(pending, id(ordinaryText), selection, operation, original)
    }

    private suspend fun privateHistory(id: String, token: String): JSONArray? = withContext(Dispatchers.IO) {
        // The App uses the head feed. The fixture also compares the server's stored revisions.
        val url = URI("${BuildConfig.API_BASE}/api/v2/private-drafts/diary/${UUID.fromString(id)}/revisions?after=0").toURL()
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer $token")
            val status = connection.responseCode
            if (status == 404) return@withContext null
            assertEquals(200, status)
            connection.inputStream.bufferedReader().use { JSONObject(it.readText()).getJSONArray("rows") }
        } finally {
            connection.disconnect()
        }
    }

    @Test fun rendersActualPendingCardsAndKeepsRemovalLocal(): Unit = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val stage = arguments.getString("pendingStage")
        val useLegacyFixture = BuildConfig.LEGACY_FIXTURE_LOGIN && arguments.getString("pendingNative") != "true"
        assumeTrue("Requires the dedicated pending fixture run", stage in setOf("before", "after"))
        assertEquals("127.0.0.1", URI(BuildConfig.API_BASE).host)
        val engine = LabEngine.get(C01Fixture.context)

        D14UiFixture.launch().use { scenario ->
            if (useLegacyFixture) {
                assertTrue("synthetic fixture login", engine.login("ping", C01Fixture.password("ping")))
            }
            val repo = D14UiFixture.navigator(scenario)
            D14UiFixture.waitUntil("synthetic bound home") { repo.state.value.phase == "READY" }
            val role = checkNotNull(repo.state.value.stamp).scope.accountKey
            assertTrue(role in setOf("peng", "ping"))
            val account = checkNotNull(engine.db.sessions().account(role))
            val (pending, ordinary, selection, originalOperation, original) =
                if (arguments.getString("pendingReuse") == "true") existingFixture(engine, account) else createFixture(engine, account)
            val row = checkNotNull(engine.db.drafts().get(role, pending))

            withContext(Dispatchers.Main) {
                // Direct fixture writes rotate the engine's media boundary.
                repo.start(checkNotNull(engine.state.value.stamp))
                repo.go(checkNotNull(repo.state.value.stamp), Screen.CONFLICTS)
            }
            D14UiFixture.waitUntil("actual pending page") { D14UiFixture.find("conflicts-screen")?.isVisibleToUser == true }
            D14UiFixture.screenshot("1053-diary-pending-$stage")
            assertFalse("The card itself must not be the action", D14UiFixture.node("entry-row-$selection").isClickable)
            assertNull(D14UiFixture.find("entry-row-$ordinary"))
            assertNotNull(D14UiFixture.node("pending-diary-open-$pending"))
            val deleteTag = "delete-local-diary-$selection"
            D14UiFixture.node(deleteTag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            D14UiFixture.screenshot("1053-diary-pending-selection-action")

            val token = engine.sessions.token(account)
            val remoteBefore = if (engine.sessions.installation(account) == null) null else withTimeout(30_000) {
                suspend fun savedHistory(): String? {
                    val revisions = privateHistory(selection, token) ?: return null
                    val attachments = revisions.optJSONObject(revisions.length() - 1)?.optJSONArray("attachments")
                    return revisions.toString().takeIf { attachments?.optString(0) == original.sha256 }
                }
                var saved = savedHistory()
                while (saved == null) { delay(250); saved = savedHistory() }
                checkNotNull(saved)
            }
            val sharedId = D14UiFixture.remote(engine, "合成日记：共享日记保留")
            val sharedPath = "/api/v2/entries/$sharedId"
            val sharedBefore = engine.api.call("GET", sharedPath, token).also { assertEquals(200, it.status) }.body.toString()

            D14UiFixture.click(deleteTag)
            D14UiFixture.node("delete-local-confirm")
            D14UiFixture.screenshot("1053-diary-pending-delete-confirmation")
            D14UiFixture.click("delete-local-cancel")
            assertNotNull(engine.db.drafts().get(role, selection))
            assertNotNull(D14UiFixture.node("entry-row-$selection"))

            val protectedDelete = D14UiFixture.node("delete-local-diary-$pending")
            assertFalse("An operation with an unknown send outcome cannot be removed", protectedDelete.isEnabled)
            assertEquals(originalOperation, engine.db.outbox().get(role, originalOperation.operationId))

            D14UiFixture.click(deleteTag)
            D14UiFixture.node("delete-local-confirm")
            val lateOperation = unknownOperation(engine, account, selection)
            D14UiFixture.click("delete-local-confirm")
            D14UiFixture.node("delete-local-review")
            D14UiFixture.screenshot("1053-diary-pending-delete-refused")
            assertNotNull(engine.db.drafts().get(role, selection))
            assertEquals(lateOperation, engine.db.outbox().get(role, lateOperation.operationId))
            D14UiFixture.click("delete-local-cancel")
            engine.db.outbox().supersede(role, selection, account.deviceId, account.datasetEpoch)

            D14UiFixture.click(deleteTag)
            D14UiFixture.click("delete-local-confirm")
            D14UiFixture.waitUntil("only the selected card was removed") {
                repo.state.value.screen == Screen.CONFLICTS && repo.state.value.phase == "READY" &&
                    repo.state.value.rows.none { it.optString("id") == selection }
            }
            assertNull(engine.db.drafts().get(role, selection))
            assertTrue(engine.db.attachments().ordered(role, selection).isEmpty())
            assertEquals(original.cipherSha256, engine.originals.hash(original.cipherFile))
            assertNotNull(engine.db.drafts().get(role, ordinary))
            assertEquals(row, engine.db.drafts().get(role, pending))
            assertEquals(originalOperation, engine.db.outbox().get(role, originalOperation.operationId))
            assertNotNull(D14UiFixture.node("entry-row-$pending"))
            if (remoteBefore != null) assertEquals(remoteBefore, privateHistory(selection, token).toString())
            assertEquals(sharedBefore, engine.api.call("GET", sharedPath, token).body.toString())
            C01Fixture.safe("1053-diary-pending.json", JSONObject().put("pendingRetained", true)
                .put("cancelPreservedDraft", true).put("lateOperationProtectedDraft", true)
                .put("onlySelectedLocalDraftRemoved", true)
                .put("privateRevisionsUnchanged", remoteBefore?.let { true } ?: JSONObject.NULL)
                .put("sharedEntryUnchanged", true).put("originalCipherHashUnchanged", true))
        }
    }
}
