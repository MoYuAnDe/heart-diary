package cn.heartdiary.m1.lab

import android.graphics.Bitmap
import android.graphics.Color
import android.view.KeyEvent
import cn.heartdiary.m1.lab.auth.AppLockPhase
import cn.heartdiary.m1.lab.auth.AppLockStore
import cn.heartdiary.m1.lab.auth.DeviceAuthController
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Runs after the owned Android fixture binds via DeviceFlow1039UiTest. */
class Arch05BoundDeviceTest {
    @Test fun administratorGrantAndOriginalSubmissionPreserveTheBoundIdentity() = runBlocking {
        assertFalse(BuildConfig.LEGACY_FIXTURE_LOGIN)
        assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
        val context=C01Fixture.context
        val engine=LabEngine.get(context,false)
        val before=checkNotNull(engine.state.value.stamp)
        val installation=InstallationIdentity(context)
        assertEquals("peng",before.accountKey)
        assertEquals(installation.installationId,engine.currentDeviceInstallation(engine.captureDeviceAuthNonce()))

        val lock=AppLockStore(context)
        lock.refresh()
        assertEquals(AppLockPhase.LOCKED,lock.state.value.phase)
        val controller=DeviceAuthController(context)
        assertFalse(lock.recover{controller.recoverAppLock(engine.deviceSessions)})
        assertEquals(AppLockPhase.LOCKED,lock.state.value.phase)

        val adminPassword=C01Fixture.password("admin")
        val login=engine.api.call("POST","/api/v1/login",body=JSONObject()
            .put("role","admin").put("password",adminPassword).toString())
        assertEquals(200,login.status)
        val token=login.body.getString("token")
        val listing=engine.api.call("GET","/api/v2/account-security/installations",token)
        assertEquals(200,listing.status)
        val rows=listing.body.getJSONArray("installations")
        val row=(0 until rows.length()).map{rows.getJSONObject(it)}.single{
            it.getString("installationId")==installation.installationId
        }
        val generation=row.getLong("bindingGeneration")
        val grant=engine.api.call("POST","/api/v2/account-security/reset-app-lock",token,JSONObject()
            .put("installationId",installation.installationId).put("adminPassword",adminPassword)
            .put("expectedBindingGeneration",generation).toString())
        assertEquals(200,grant.status)
        assertEquals(generation,grant.body.getLong("bindingGeneration"))
        assertTrue(lock.recover{controller.recoverAppLock(engine.deviceSessions)})
        assertFalse(controller.recoverAppLock(engine.deviceSessions))

        val id=engine.createEntryDraft(JSONObject().put("text","ARCH-05 synthetic original submission")
            .put("date",StoryReadingPolicy.today().toString()))
        val originalStamp=checkNotNull(engine.state.value.stamp)
        val pixels=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
        val bytes=ByteArrayOutputStream().use{out->
            try{assertTrue(pixels.compress(Bitmap.CompressFormat.PNG,100,out));out.toByteArray()}
            finally{pixels.recycle()}
        }
        val account=checkNotNull(engine.db.sessions().account("peng"))
        val local=engine.originals.copyOriginal(bytes.inputStream(),"image/png",account,originalStamp)
        assertTrue(engine.acceptPhoto(originalStamp,local))
        val operation=engine.freezeSubmission(checkNotNull(engine.state.value.stamp))
        assertEquals(SubmissionDelivery.ACKNOWLEDGED,engine.deliverSubmitted(operation))
        assertEquals("ACK",engine.outbox(operation).state)
        val entry=engine.fetchEntry(id)
        assertEquals(200,entry.status)
        assertEquals(local.assetId,entry.body.getJSONArray("photos").getJSONObject(0).getString("assetId"))
        val session=engine.pageSession(checkNotNull(engine.state.value.stamp))
        engine.mediaFiles.http.get(local.assetId,"original",session.token){mime,sha,size,input->
            assertEquals("image/png",mime)
            assertEquals(local.sha256,sha)
            assertEquals(bytes.size.toLong(),size)
            assertArrayEquals(bytes,input.readBytes())
        }
        val after=checkNotNull(engine.state.value.stamp)
        assertEquals(installation.installationId,InstallationIdentity(context).installationId)
        assertEquals(before.deviceId,after.deviceId)
        assertEquals(before.sessionGeneration,after.sessionGeneration)
        assertEquals(before.datasetEpoch,after.datasetEpoch)
        C01Fixture.safe("arch05-bound-device.json",JSONObject().put("oneUseAdminGrant",true)
            .put("sameInstallation",true).put("sameDeviceSession",true)
            .put("originalUploadedAndReadBack",true).put("originalSha256",local.sha256)
            .put("assetId",local.assetId))
    }

    @Test fun albumOriginalClosesToItsDetailAndReturnsToTheAlbum() = runBlocking {
        assertFalse(BuildConfig.LEGACY_FIXTURE_LOGIN)
        val media = JSONObject(C01Fixture.file("arch05-bound-device.json").readText())
        val engine = LabEngine.get(C01Fixture.context, false)
        val scope = checkNotNull(engine.state.value.stamp)
        val session = engine.pageSession(scope)
        val albumId = UUID.randomUUID().toString()
        val caption = "ARCH-05 synthetic album original"
        val payload = JSONObject().put("albumId", albumId).put("assetId", media.getString("assetId"))
            .put("photoDate", "2024-02-29").put("datePrecision", "day").put("caption", caption)
            .put("originalFilename", JSONObject.NULL)
        val wire = JSONObject().put("operationId", UUID.randomUUID().toString()).put("deviceId", scope.deviceId)
            .put("datasetEpoch", scope.datasetEpoch).put("expectedRevision", JSONObject.NULL).put("payload", payload)
        assertEquals(200, engine.api.call("PUT", "/api/v2/album/$albumId", session.token, wire.toString()).status)

        D14UiFixture.launch().use { scene ->
            D14UiFixture.waitUntil("restored navigation or lock setup", 30) {
                D14UiFixture.find("nav-home") != null || D14UiFixture.find("page-back") != null ||
                    D14UiFixture.find("app-lock-settings") != null
            }
            if (D14UiFixture.find("app-lock-settings") != null) D14UiFixture.click("app-lock-skip")
            val page = D14UiFixture.navigator(scene)
            D14UiFixture.waitUntil("restored page ready", 30) {
                page.state.value.phase == "READY" && !page.state.value.busy
            }
            Home1037Ui.returnToTabs(page)
            if (page.state.value.screen != Screen.OURS) Home1037Ui.nav(page, "nav-ours", Screen.OURS)
            Home1037Ui.nav(page, "ours-album", Screen.ALBUM)
            Home1037Ui.nav(page, "album-details-$albumId", Screen.ALBUM_DETAIL)
            assertEquals(albumId, page.state.value.entry?.getString("id"))
            assertEquals("2024-02-29", page.state.value.entry?.getString("photoDate"))
            Home1037Ui.tap("album-view-photo")
            D14UiFixture.waitUntil("album original decoded", 45) { page.album.viewer.value?.state?.value?.phase == "ORIGINAL" }
            assertEquals(media.getString("originalSha256"), page.album.viewer.value?.state?.value?.originalHash)
            D14UiFixture.instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            D14UiFixture.waitUntil("album viewer released", 25) { page.album.viewer.value == null }
            assertEquals(albumId, page.state.value.id)
            Home1037Ui.nav(page, "page-back", Screen.ALBUM)
            assertTrue(page.state.value.rows.any { it.optString("id") == albumId })
        }
    }
}
