package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.data.ScopeRow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Runs only on the dedicated loopback emulator profiles from ADMIN-01D. */
class AdminWebUpgrade1052Test {
    private val context get() = C01Fixture.context
    private val version get() = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    private val draftText = "ADMIN-01 合成覆盖升级草稿"

    @Test fun seedOwnerDraftOn1051(): Unit = runBlocking {
        assertEquals(1051L, version)
        val engine = LabEngine.get(context, false)
        assertEquals("peng", engine.state.value.accountKey)
        val identity = InstallationIdentity(context)
        val draft = engine.createDraft(draftText)
        assertEquals(draftText, engine.loadDraft(draft).text)
        C01Fixture.safe("admin01-owner-before.json", JSONObject().put("draftId", draft)
            .put("installationId", identity.installationId).put("publicKeySha256", identity.publicKeySha256))
    }

    @Test fun verifyOwnerDraftOn1052(): Unit = runBlocking {
        assertEquals(1052L, version)
        val engine = LabEngine.get(context, false)
        val before = JSONObject(C01Fixture.file("admin01-owner-before.json").readText())
        val identity = InstallationIdentity(context)
        assertEquals(before.getString("installationId"), identity.installationId)
        assertEquals(before.getString("publicKeySha256"), identity.publicKeySha256)
        assertEquals(3, engine.db.openHelper.readableDatabase.version)
        assertEquals("peng", engine.state.value.accountKey)
        assertEquals(draftText, engine.loadDraft(before.getString("draftId")).text)
    }

    @Test fun seedLegacyAdminScopeOn1051(): Unit = runBlocking {
        assertEquals(1051L, version)
        val engine = LabEngine.get(context, false)
        assertEquals("ping", engine.state.value.accountKey)
        assertNull(engine.db.sessions().account("admin"))
        val body = JSONObject().put("deviceId", "synthetic-retired-admin").put("deviceCredential", "a".repeat(64))
            .put("datasetEpoch", "synthetic-retired-epoch").put("authGeneration", "synthetic-retired-auth")
            .put("sessionGeneration", 1).put("token", "b".repeat(64))
        engine.db.sessions().put(engine.sessions.accept("admin", body))
        engine.db.sessions().scope(ScopeRow(accountKey = "admin", nonce = "synthetic-retired-scope"))
        assertTrue(engine.db.sessions().account("admin")!!.authorized)
    }

    @Test fun verifyLegacyAdminScopeRetiredOn1052(): Unit = runBlocking {
        assertEquals(1052L, version)
        val engine = LabEngine.get(context, false)
        assertNull(engine.state.value.accountKey)
        val scope = checkNotNull(engine.db.sessions().scope())
        assertNull(scope.accountKey)
        assertNotEquals("synthetic-retired-scope", scope.nonce)
        assertFalse(engine.db.sessions().account("admin")!!.authorized)
        assertTrue(engine.db.sessions().account("ping")!!.authorized)
    }
}
