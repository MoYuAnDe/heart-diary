package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.auth.DeviceAuthController
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** A real device-proof/HTTP path using only the isolated ADMIN-01 AVD and service. */
class AdminWebRebind1052Test {
    private suspend fun privateDraftIds(engine: LabEngine, token: String): Set<String> {
        val found = mutableSetOf<String>()
        var cursor = 0L
        repeat(20) {
            val reply = engine.api.call("GET", "/api/v2/private-drafts?after=$cursor", token)
            assertEquals(200, reply.status)
            val rows = reply.body.getJSONArray("rows")
            for (index in 0 until rows.length()) found += rows.getJSONObject(index).getString("draftId")
            if (!reply.body.getBoolean("more")) return found
            val next = reply.body.getLong("cursor")
            assertTrue(next > cursor)
            cursor = next
        }
        error("ISOLATED_DRAFT_FIXTURE_EXCEEDED_PAGE_LIMIT")
    }

    @Test fun rebindRevokesOldBearerAndKeepsBothLocalDraftsInTheirOriginalRole(): Unit = runBlocking {
        val context = C01Fixture.context
        assertEquals(1052L, context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode)
        assertEquals("http://127.0.0.1:47831", BuildConfig.API_BASE)
        val engine = LabEngine.get(context, false)
        val device = DeviceAuthController(context)
        val identity = InstallationIdentity(context)
        device.refresh(engine.deviceSessions)
        val prior = device.state.value
        assertEquals("peng", prior.role)
        val migrated = JSONObject(C01Fixture.file("admin01-owner-before.json").readText()).getString("draftId")
        assertNotNull(engine.db.drafts().get("peng", migrated))
        val unsynced = engine.createDraft("ADMIN-01 合成旧角色未同步草稿")
        val unsyncedBefore = checkNotNull(engine.db.drafts().get("peng", unsynced))
        val priorScope = checkNotNull(engine.state.value.stamp)
        val peng = checkNotNull(engine.db.sessions().account("peng"))
        val oldBearer = engine.sessions.token(peng)
        assertEquals(200, engine.api.call("GET", "/api/v2/device-auth/session", oldBearer).status)
        assertFalse(privateDraftIds(engine, oldBearer).contains(unsynced))
        C01Fixture.safe("admin01-rebind-ready.json", JSONObject().put("installationId", identity.installationId)
            .put("bindingGeneration", prior.bindingGeneration).put("fromRole", "peng").put("toRole", "ping"))

        withContext(Dispatchers.IO) { C01Fixture.waitFor("admin01-rebind-confirmed.json") }
        val oldSessionStatus = engine.api.call("GET", "/api/v2/device-auth/session", oldBearer).status
        val oldDraftFeedStatus = engine.api.call("GET", "/api/v2/private-drafts?after=0", oldBearer).status
        assertEquals(401, oldSessionStatus)
        assertEquals(401, oldDraftFeedStatus)
        device.refresh(engine.deviceSessions)
        val after = device.state.value
        assertEquals("BOUND", after.phase)
        assertEquals("ping", after.role)
        assertEquals(identity.installationId, after.installationId)
        assertEquals(prior.bindingGeneration + 1, after.bindingGeneration)
        assertEquals("ping", engine.state.value.accountKey)
        assertFalse(engine.isCurrentOperation(priorScope))
        assertFalse(engine.db.sessions().account("peng")!!.authorized)
        val ping = checkNotNull(engine.db.sessions().account("ping"))
        assertNotEquals(peng.deviceId, ping.deviceId)
        val activeScope = checkNotNull(engine.state.value.stamp)
        val worker = launch(start = CoroutineStart.UNDISPATCHED) {
            engine.privateDraftSync.foreground(activeScope) { true }
        }
        try {
            withTimeout(25_000) { engine.privateDraftSync.status.first { it.name == "SYNCED" } }
        } finally {
            worker.cancelAndJoin()
        }
        val newIds = privateDraftIds(engine, engine.sessions.token(ping))
        assertFalse(newIds.contains(unsynced))
        assertFalse(newIds.contains(migrated))
        assertEquals(unsyncedBefore, engine.db.drafts().get("peng", unsynced))
        assertNotNull(engine.db.drafts().get("peng", migrated))
        for (id in listOf(unsynced, migrated)) {
            assertNull(engine.db.drafts().get("ping", id))
            assertEquals("DRAFT_NOT_IN_ACCOUNT", runCatching { engine.loadDraft(id) }.exceptionOrNull()?.message)
        }
        C01Fixture.safe("admin01-rebind-result.json", JSONObject().put("oldRole", "peng").put("newRole", "ping")
            .put("oldSessionStatus", oldSessionStatus).put("oldDraftFeedStatus", oldDraftFeedStatus)
            .put("newBindingGeneration", after.bindingGeneration).put("sameInstallation", true)
            .put("newDeviceId", true).put("oldScopeFenced", true).put("newRoleSyncCompleted", true)
            .put("unsyncedDraftPreserved", true).put("upgradedDraftPreserved", true).put("newRoleDraftLeak", false))
    }
}
