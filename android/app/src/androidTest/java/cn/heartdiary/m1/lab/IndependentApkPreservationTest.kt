package cn.heartdiary.m1.lab

import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/** Seed a disposable installation, then compare it after a real in-place APK update. */
class IndependentApkPreservationTest {
    private val diary = "Synthetic local record for an independent APK release"
    private val draft = "Synthetic encrypted draft retained during installation"
    private val cacheKey = "entry|independent-apk-rehearsal"
    private val snapshot get() = C01Fixture.file("independent-apk-before.json")

    private fun requireRehearsal(phase: String) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("apkRehearsalPhase") == phase)
        val context = C01Fixture.context
        val version = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        assertEquals(checkNotNull(args.getString("apkRehearsalVersion")).toLong(), version)
        assertEquals("http://127.0.0.1:47831", BuildConfig.API_BASE)
        assertEquals("https://127.0.0.1:47832", BuildConfig.UPDATE_BASE)
    }

    @Test fun seedBeforeUpdate() = runBlocking {
        requireRehearsal("before")
        check(!snapshot.exists())
        val context = C01Fixture.context
        val engine = LabEngine.get(context, restoreQueue = false)
        val identity = InstallationIdentity(context)
        val deviceId = UUID.randomUUID().toString()
        val token = "a".repeat(64)
        val binding = JSONObject().put("state", "bound").put("role", "peng")
            .put("installationId", identity.installationId).put("deviceId", deviceId)
            .put("bindingGeneration", 1).put("sessionId", UUID.randomUUID().toString())
            .put("sessionGeneration", 1).put("datasetEpoch", "apk-rehearsal-epoch")
            .put("authGeneration", "apk-rehearsal-auth").put("token", token)
        assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(), identity.installationId, binding))
        val id = engine.createDraft(draft)
        val stamp = checkNotNull(engine.state.value.stamp)
        assertTrue(engine.writePageCache(stamp, cacheKey, diary))
        val row = checkNotNull(engine.db.drafts().get("peng", id))
        val account = checkNotNull(engine.db.sessions().account("peng"))
        snapshot.writeText(JSONObject().put("id", id).put("draftSha", C01Fixture.hash(row.contentCipher))
            .put("revision", row.localRevision).put("installation", identity.installationId)
            .put("device", deviceId).put("publicKey", identity.publicKeySha256)
            .put("contentKeySha", C01Fixture.hash(account.wrappedKey)).put("tokenSha", C01Fixture.hash(token)).toString())
    }

    @Test fun verifyAfterUpdate() = runBlocking {
        requireRehearsal("after")
        val before = JSONObject(snapshot.readText())
        val context = C01Fixture.context
        val engine = LabEngine.get(context, restoreQueue = false)
        val identity = InstallationIdentity(context)
        val account = checkNotNull(engine.db.sessions().account("peng"))
        assertEquals("peng", engine.state.value.accountKey)
        assertTrue(account.authorized)
        assertEquals(before.getString("installation"), identity.installationId)
        assertEquals(before.getString("publicKey"), identity.publicKeySha256)
        assertEquals(before.getString("device"), account.deviceId)
        assertEquals(before.getString("contentKeySha"), C01Fixture.hash(account.wrappedKey))
        val token = checkNotNull(engine.deviceSessions.currentDeviceToken(engine.captureDeviceAuthNonce(), identity.installationId))
        assertEquals(before.getString("tokenSha"), C01Fixture.hash(token))
        val id = before.getString("id")
        val row = checkNotNull(engine.db.drafts().get("peng", id))
        assertEquals(before.getString("draftSha"), C01Fixture.hash(row.contentCipher))
        assertEquals(before.getLong("revision"), row.localRevision)
        assertEquals(draft, engine.loadDraft(id).text)
        assertEquals(diary, engine.readPageCache(checkNotNull(engine.state.value.stamp), cacheKey))
    }
}
