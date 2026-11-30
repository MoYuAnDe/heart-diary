package cn.heartdiary.m1.lab

import android.graphics.Bitmap
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.data.OutboxRow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/** Only run on a disposable bound device and synthetic backend. No replacement install here. */
class UpdatePreservation1041Test {
    private val context get() = C01Fixture.context
    private val privateSnapshot get() = File(context.filesDir, "update-1041-before-private.json")
    private val text = "1041 synthetic draft kept across Android installation"
    private val key = "entry|update-1041-preservation-fixture"
    private fun version() = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    private fun photo() = Bitmap.createBitmap(11, 9, Bitmap.Config.ARGB_8888).let { bitmap ->
        try { ByteArrayOutputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)); it.toByteArray() } }
        finally { bitmap.recycle() }
    }
    private fun localFiles(e: LabEngine): JSONObject {
        val root = context.noBackupFilesDir
        // The AppLock policy is independently hashed immediately before/after install, before unlock.
        // Successful PIN verification intentionally re-encrypts that policy with a new AES-GCM IV.
        val files = listOf(File(root, "device-installation-v1.json")) +
            File(root, "media/drafts").walkTopDown().filter { it.isFile && it.name == "original.enc" }.sortedBy { it.path }.toList()
        check(files.size >= 2 && files.all { it.length() > 0 })
        return JSONObject().apply { files.forEach { put(it.relativeTo(root).path, e.originals.hash(it)) } }
    }
    @Test fun seedAndCapture1041() = runBlocking {
        assertEquals(1041L, version())
        assertTrue(BuildConfig.UPDATE_BASE.startsWith("https://127.0.0.1:"))
        check(!privateSnapshot.exists())
        D14UiFixture.launch().use { scene ->
            D14UiFixture.node("app-lock-pin")
            D14UiFixture.text("app-lock-pin", "162738") // synthetic emulator PIN
            D14UiFixture.node("nav-home")
            val e = LabEngine.get(context, false)
            val account = checkNotNull(e.db.sessions().account("peng"))
            assertEquals("peng", e.state.value.accountKey)
            val originalId = e.createDraft(text)
            val originalPhoto = e.originals.copyOriginal(photo().inputStream(), "image/png", account, e.state.value.stamp!!)
            assertTrue(e.acceptPhoto(e.state.value.stamp!!, originalPhoto))
            val pending = e.createDraft("1041 synthetic queued revision")
            val stamp = e.state.value.stamp!!
            val revision = stamp.draftRevision!!
            val operationId = java.util.UUID.randomUUID().toString()
            val cipher = e.protection.encrypt("peng", account.wrappedKey, "snapshot|$operationId|$revision", "synthetic frozen request")
            // Paused review fixture: the test must not send an unrelated write during startup.
            e.db.outbox().insert(OutboxRow(operationId, "peng", pending, account.deviceId, account.datasetEpoch, null, revision, cipher, state = "REVIEW_REQUIRED", contractVersion = 2))
            assertTrue(e.writePageCache(stamp, key, "1041 synthetic encrypted local record"))
            val row = e.db.drafts().get("peng", originalId)!!
            val identity = InstallationIdentity(context)
            privateSnapshot.writeText(JSONObject().put("id", originalId).put("draftCipher", row.contentCipher)
                .put("revision", row.localRevision).put("wrappedKey", account.wrappedKey).put("deviceId", account.deviceId)
                .put("installation", identity.installationId).put("publicKey", identity.publicKeySha256)
                .put("op", operationId).put("opCipher", cipher).put("opRevision", revision).put("queuedDraft", pending)
                .put("files", localFiles(e)).toString())
            val navigator = D14UiFixture.navigator(scene)
            if (navigator.state.value.screen != cn.heartdiary.m1.lab.data.Screen.HOME)
                Home1037Ui.nav(navigator, "nav-home", cn.heartdiary.m1.lab.data.Screen.HOME)
            C01Fixture.safe("update-before-data.json", JSONObject().put("version", version()).put("role", "peng").put("encryptedOriginals", localFiles(e).length() - 1).put("trackedDrafts", 2).put("trackedPausedOperations", 1))
        }
    }
    @Test fun verifyAfterSystemInstall() = runBlocking {
        assertEquals(1042L, version())
        val before = JSONObject(privateSnapshot.readText())
        D14UiFixture.launch().use { scene ->
            D14UiFixture.node("app-lock-pin")
            assertNull(D14UiFixture.find("nav-home"))
            assertNull(D14UiFixture.find("password"))
            D14UiFixture.text("app-lock-pin", "162738")
            D14UiFixture.node("nav-home")
            val e = LabEngine.get(context, false)
            assertEquals("peng", e.state.value.accountKey)
            val account = checkNotNull(e.db.sessions().account("peng"))
            val identity = InstallationIdentity(context)
            assertTrue(account.authorized)
            assertEquals(before.getString("installation"), identity.installationId)
            assertEquals(before.getString("publicKey"), identity.publicKeySha256)
            assertEquals(before.getString("deviceId"), account.deviceId)
            assertTrue(before.getString("wrappedKey") == account.wrappedKey)
            val id = before.getString("id")
            assertEquals(text, e.loadDraft(id).text)
            val row = e.db.drafts().get("peng", id)!!
            assertEquals(before.getLong("revision"), row.localRevision)
            assertTrue(before.getString("draftCipher") == row.contentCipher)
            val op = e.db.outbox().get("peng", before.getString("op"))!!
            assertEquals("REVIEW_REQUIRED", op.state)
            assertEquals(before.getString("queuedDraft"), op.draftId)
            assertEquals(before.getLong("opRevision"), op.submitRevision)
            assertTrue(before.getString("opCipher") == op.snapshotCipher)
            assertEquals("1041 synthetic encrypted local record", e.readPageCache(e.state.value.stamp!!, key))
            val original = before.getJSONObject("files"); val after = localFiles(e)
            assertEquals(original.keys().asSequence().toSet(), after.keys().asSequence().toSet())
            original.keys().forEach { assertEquals(original.getString(it), after.getString(it)) }
            val repo = D14UiFixture.navigator(scene)
            if (repo.state.value.screen != cn.heartdiary.m1.lab.data.Screen.HOME)
                Home1037Ui.nav(repo, "nav-home", cn.heartdiary.m1.lab.data.Screen.HOME)
            D14UiFixture.waitUntil("loaded shared diary after upgrade", 40) { repo.state.value.panel?.optJSONArray("entries")?.length()?.let { it >= 2 } == true }
            assertEquals(3, e.db.openHelper.writableDatabase.version)
            D14UiFixture.screenshot("after-system-upgrade-home")
            C01Fixture.safe("update-after-data.json", JSONObject().put("version", version()).put("role", "peng")
                .put("sameInstallationKeyAndDevice", true).put("unlockedWithOriginalPin", true).put("sameWrappedKey", true)
                .put("sameDraftTextAndCipher", true).put("sameEncryptedOriginal", true).put("samePausedOperationAndCipher", true)
                .put("sameEncryptedLocalRecord", true).put("sharedDiaryRead", true).put("roomSchema", 3))
        }
    }
}
