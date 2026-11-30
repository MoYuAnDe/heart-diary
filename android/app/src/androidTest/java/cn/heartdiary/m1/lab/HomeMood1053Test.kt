package cn.heartdiary.m1.lab

import android.graphics.Rect
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class HomeMood1053Test {
    @Test fun confirmedSelectionClosesAndOnlyExplicitReopenEditsAgain(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("moodFixture") == "true")
        assertEquals("http://127.0.0.1:47831", BuildConfig.API_BASE)
        assertTrue(BuildConfig.LEGACY_FIXTURE_LOGIN)
        val engine = LabEngine.get(C01Fixture.context)
        val results = JSONArray()
        D14UiFixture.launch().use { scenario ->
            assertTrue(engine.login("peng", C01Fixture.password("peng")))
            val repo = D14UiFixture.navigator(scenario)
            D14UiFixture.waitUntil("signed-in synthetic fixture scope") {
                repo.state.value.let { page ->
                    page.phase == "READY" && page.stamp?.let { it.scope.accountKey == "peng" && repo.current(it) } == true
                }
            }
            if (repo.state.value.screen != Screen.HOME) {
                withContext(Dispatchers.Main) { repo.go(checkNotNull(repo.state.value.stamp), Screen.HOME) }
            }
            awaitHome(repo)
            assertFalse("Use an empty dedicated mood slot", repo.moods.home.value.rows.any { it.getString("role") == "peng" })
            val options = repo.moods.home.value.options.take(2).map { it.getString("moodKey") }
            assertEquals(2, options.size)
            var firstId: String? = null
            for ((index, key) in options.withIndex()) {
                D14UiFixture.click("home-my-mood")
                D14UiFixture.waitUntil("visible own mood selector") {
                    repo.moods.state.value.let { it.role == "peng" && it.phase == "EDIT" && !it.leaving } &&
                        D14UiFixture.find("home-mood-dialog")?.isVisibleToUser == true
                }
                D14UiFixture.click("home-mood-option-$key")
                D14UiFixture.waitUntil("choice staged on this device") {
                    repo.moods.state.value.let { it.moodKey == key && !it.pending }
                }
                if (index == 0) {
                    assertSelectorLayout()
                    D14UiFixture.screenshot("1053-mood-selection")
                    D14UiFixture.click("home-mood-close")
                    reopenStagedChoice(repo, key)
                    D14PhysicalInput.back()
                    reopenStagedChoice(repo, key)
                }
                D14UiFixture.click("home-mood-save")
                val expectedRevision = index + 1L
                D14UiFixture.waitUntil("confirmed save and closed selector") {
                    repo.moods.state.value.let { it.phase == "SAVED" && it.revision == expectedRevision } &&
                        D14UiFixture.find("home-mood-dialog") == null
                }
                awaitHome(repo)
                assertNull(D14UiFixture.find("home-mood-edit"))
                assertNull(D14UiFixture.find("home-mood-status"))
                val p = checkNotNull(repo.state.value.stamp)
                val reply = engine.api.call("GET", "/api/v2/daily-moods", engine.pageSession(p.scope).token)
                assertEquals(200, reply.status)
                val rows = reply.body.getJSONArray("dailyMoods")
                val own = (0 until rows.length()).map(rows::getJSONObject).single { it.getString("role") == "peng" }
                assertEquals(key, own.getString("moodKey"))
                assertEquals(expectedRevision, own.getLong("revision"))
                if (firstId == null) firstId = own.getString("id") else assertEquals(firstId, own.getString("id"))
                val localKey = "moods-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
                val local = engine.readPageCache(p.scope, localKey)?.let(::JSONObject) ?: JSONObject()
                assertFalse(local.has("${own.getString("date")}_peng"))
                results.put(JSONObject().put("id", own.getString("id")).put("revision", expectedRevision)
                    .put("role", "peng").put("selectorClosed", true).put("localSlotRetired", true))
                D14UiFixture.screenshot("1053-mood-home-after-$expectedRevision")
            }
            D14UiFixture.click("nav-stories")
            D14UiFixture.waitUntil("story page") { repo.state.value.screen == Screen.STORIES && repo.state.value.phase == "READY" }
            D14UiFixture.click("nav-home")
            awaitHome(repo)
            C01Fixture.safe("1053-mood-saved.json", JSONObject().put("saves", results).put("homeDialogAbsent", true))
            assertNull(D14UiFixture.find("home-mood-dialog"))
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            // The password-only fixture has no device proof. Resume can clear
            // it during the normal identity check. Re-open the same test role.
            if (D14UiFixture.find("device-access-screen") != null) {
                assertTrue(engine.login("peng", C01Fixture.password("peng")))
            }
            awaitHome(D14UiFixture.navigator(scenario))
            assertNull(D14UiFixture.find("home-mood-dialog"))
            C01Fixture.safe("1053-mood-saved.json", JSONObject().put("saves", results).put("homeAndResumeDialogAbsent", true))
        }
    }

    private fun assertSelectorLayout() {
        fun bounds(tag: String) = Rect().also { D14UiFixture.node(tag).getBoundsInScreen(it) }
        val title = bounds("home-mood-title")
        val close = bounds("home-mood-close")
        val panel = bounds("home-mood-panel")
        val save = bounds("home-mood-save")
        assertEquals("选择心情", D14UiFixture.visibleText("home-mood-title"))
        assertEquals("关闭心情选择", D14UiFixture.visibleText("home-mood-close"))
        assertTrue("Close sits to the right of the title", close.left >= title.right)
        assertTrue("Close shares the title row", title.centerY() in close.top until close.bottom)
        assertTrue("Save sits below the scrollable choices", save.top >= panel.bottom)
        assertEquals("Save spans the content width", panel.width(), save.width())
    }

    private fun reopenStagedChoice(repo: DiaryScreenModel, key: String) {
        D14UiFixture.waitUntil("dismissal closes only the selector") {
            repo.state.value.screen == Screen.HOME && !repo.moods.homeSelector.value &&
                D14UiFixture.find("home-mood-dialog") == null
        }
        D14UiFixture.click("home-my-mood")
        D14UiFixture.waitUntil("reopening restores the unsent choice") {
            repo.moods.state.value.let { it.moodKey == key && it.phase == "EDIT" && it.frozen == null } &&
                D14UiFixture.find("home-mood-save")?.isEnabled == true
        }
    }

    private fun awaitHome(repo: DiaryScreenModel) {
        D14UiFixture.waitUntil("current home mood data", 35) {
            val page = repo.state.value
            page.screen == Screen.HOME && page.phase == "READY" &&
                page.stamp?.let { repo.current(it) && it.scope.accountKey == "peng" } == true &&
                repo.moods.home.value.phase == "READY"
        }
        Home1037Ui.reveal("home-my-mood")
        D14UiFixture.waitUntil("my mood is reachable and visible") { D14UiFixture.find("home-my-mood")?.isVisibleToUser == true }
    }
}
