package cn.heartdiary.m1.lab.preview

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.sync.LabApi
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*

/** Actual Activity + scoped repositories, using only the installed local preview responder. */
internal fun verifySitesFeatureReturns(compose:AndroidComposeTestRule<ActivityScenarioRule<OfflinePreviewActivity>,OfflinePreviewActivity>){
    val scenarios=SitesFeatureReturnScenarios(compose)
    scenarios.cancellingDeleteFromTheDatesListReturnsDirectlyToThatList()
    scenarios.linkingKeepsThePickerAfterRevisionConflictAndClosesOnlyAfterSaved()
    compose.onNodeWithTag("nav-home").performClick()
    compose.waitUntil(15_000){compose.activity.navigator?.state?.value?.let{it.screen==Screen.HOME&&it.phase=="READY"}==true}
}

private class SitesFeatureReturnScenarios(private val compose:AndroidComposeTestRule<ActivityScenarioRule<OfflinePreviewActivity>,OfflinePreviewActivity>){

    private fun drawCurrentFrame() {
        compose.waitForIdle()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            assertTrue(view.width > 0 && view.height > 0)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            try { view.draw(android.graphics.Canvas(bitmap)) } finally { bitmap.recycle() }
        }
    }
    private fun waitForPage(screen: Screen) {
        compose.waitUntil(15_000) { compose.activity.navigator?.state?.value?.let { it.screen == screen && it.phase == "READY" } == true }
        drawCurrentFrame()
    }
    private fun openOurs() {
        compose.onNodeWithTag("nav-home").performClick()
        waitForPage(Screen.HOME)
        if (compose.onAllNodesWithText("开始对照").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("开始对照").performClick()
        compose.onNodeWithTag("nav-ours").performClick()
        waitForPage(Screen.OURS)
    }
    private fun readWish() = runBlocking {
        LabApi().call("GET", "/api/v2/wishes/preview-wish", "c".repeat(64)).also { assertEquals(200, it.status) }.body
    }

    fun cancellingDeleteFromTheDatesListReturnsDirectlyToThatList() {
        openOurs()
        compose.onNodeWithTag("ours-events").performScrollTo().performClick()
        waitForPage(Screen.EVENTS)
        compose.onNodeWithTag("event-delete-preview-meeting").performScrollTo()
        drawCurrentFrame()
        compose.onNodeWithTag("event-delete-preview-meeting").performClick()
        waitForPage(Screen.EVENT_EDITOR)
        compose.onNodeWithTag("event-delete-cancel").assertIsDisplayed().performClick()
        waitForPage(Screen.EVENTS)
        compose.onNodeWithTag("event-row-preview-meeting").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("event-editor").assertDoesNotExist()
        val stored = OfflinePreviewBackend(compose.activity).request("GET", "/api/v2/events/preview-meeting")
        assertEquals(200, stored.status)
        assertTrue("Cancelling never deletes the shared record", stored.body.isNull("deletedAt"))
    }

    fun linkingKeepsThePickerAfterRevisionConflictAndClosesOnlyAfterSaved() {
        openOurs()
        compose.onNodeWithTag("ours-wishes").performScrollTo().performClick()
        waitForPage(Screen.WISHES)
        val repo = checkNotNull(compose.activity.navigator)
        compose.waitUntil(15_000) { repo.wishes.inlineScope.value == repo.state.value.stamp }
        compose.onNodeWithTag("wish-complete-preview-wish").performScrollTo().performClick()
        compose.waitUntil(15_000) { !repo.state.value.busy && repo.state.value.rows.any { it.optString("id") == "preview-wish" && it.opt("done") is String } }
        compose.onNodeWithTag("wish-edit-preview-wish").performScrollTo().performClick()
        compose.onNodeWithTag("wish-link-preview-wish").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("wish-link-entry-preview-entry-1").fetchSemanticsNodes().isNotEmpty() }

        // A second accepted write advances the actual local backend while this picker holds its displayed revision.
        val previous = readWish()
        val changed = JSONObject().put("operationId", "return-flow-concurrent-wish")
            .put("deviceId", "ui-preview-device").put("datasetEpoch", "ui-preview-epoch")
            .put("expectedRevision", previous.getLong("revision"))
            .put("payload", JSONObject().put("wishId", "preview-wish").put("text", "另一端更新的合成愿望")
                .put("done", true).put("entryId", JSONObject.NULL))
        runBlocking { assertEquals(200, LabApi().call("PUT", "/api/v2/wishes/preview-wish", "c".repeat(64), changed.toString()).status) }
        compose.onNodeWithTag("wish-link-entry-preview-entry-1").performScrollTo().performClick()
        compose.waitUntil(15_000) { repo.wishes.inlineOperation.value.phase == "CHANGED" }
        compose.onNodeWithTag("wish-link-dialog").assertIsDisplayed()
        compose.onNodeWithTag("wish-link-status").performScrollTo().assertIsDisplayed()
        assertEquals(Screen.WISHES, repo.state.value.screen)
        assertTrue(readWish().isNull("entry"))

        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithTag("sites-back-ours").performScrollTo().performClick()
        waitForPage(Screen.OURS)
        compose.onNodeWithTag("ours-wishes").performScrollTo().performClick()
        waitForPage(Screen.WISHES)
        compose.waitUntil(15_000) { repo.wishes.inlineScope.value == repo.state.value.stamp }
        compose.onNodeWithTag("wish-edit-preview-wish").performScrollTo().performClick()
        compose.onNodeWithTag("wish-link-preview-wish").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("wish-link-entry-preview-entry-1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("wish-link-entry-preview-entry-1").performScrollTo().performClick()
        compose.waitUntil(15_000) { repo.wishes.inlineOperation.value.phase == "SAVED" && !repo.state.value.busy }
        compose.onNodeWithTag("wish-link-dialog").assertDoesNotExist()
        assertEquals(Screen.WISHES, repo.state.value.screen)
        assertEquals("preview-entry-1", readWish().getString("entry"))
    }
}
