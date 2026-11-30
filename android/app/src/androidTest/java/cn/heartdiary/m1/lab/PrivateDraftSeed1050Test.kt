package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.auth.InstallationIdentity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Runs against the signed 1049 APK before 1050 is installed on the owned emulator. */
class PrivateDraftSeed1050Test {
    @Test fun seed1049() = runBlocking {
        val context = C01Fixture.context
        assertEquals(1049L, context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode)
        val engine = LabEngine.get(context, false)
        val epoch = "migration-${UUID.randomUUID()}"
        val installation = InstallationIdentity(context).installationId
        suspend fun useRole(role: String) {
            val session = JSONObject().put("role", role).put("state", "bound").put("installationId", installation)
                .put("bindingGeneration", 1).put("deviceId", "old-$role-$epoch").put("sessionId", "old-$role")
                .put("datasetEpoch", epoch).put("authGeneration", "old-auth").put("sessionGeneration", 1)
                .put("token", (if (role == "peng") "a" else "b").repeat(64))
            assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(), installation, session))
        }
        useRole("peng")
        val first = engine.createEntryDraft(JSONObject().put("text", "1049 合成草稿一").put("date", "2025-04-05"))
        val second = engine.createEntryDraft(JSONObject().put("text", "1049 合成草稿二").put("date", "2025-04-05"))
        useRole("ping")
        val other = engine.createEntryDraft(JSONObject().put("text", "另一账号的合成草稿").put("date", "2025-04-05"))
        C01Fixture.safe("1050-migration-seed.json", JSONObject().put("epoch", epoch).put("first", first).put("second", second).put("other", other))
    }
}
