package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.graphics.Bitmap
import android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.notePath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class StickerPicker1054Test {
    @Test fun homeAndDiaryUseImageOnlyGridsAndSaveTheSameReference() = runBlocking {
        assumeTrue(BuildConfig.API_BASE == "http://127.0.0.1:47831" &&
            InstrumentationRegistry.getArguments().getString("stickerFixture") == "true")
        val fixture = JSONArray(C01Fixture.file("stickers-fixture.json").readText())
        val items = (0 until fixture.length()).map(fixture::getJSONObject)
        assertTrue(items.size >= 4)
        val first = items.first()
        val firstId = first.getString("id")
        val evidence = JSONObject()
        D14UiFixture.launch().use { scene ->
            val repo = D14UiFixture.navigator(scene)
            D14UiFixture.waitUntil("initial synthetic scope settled", 35) {
                val page = repo.state.value
                page.phase == "READY" && !page.busy && page.stamp?.let(repo::current) == true
            }
            if (repo.state.value.screen != Screen.HOME) {
                withContext(Dispatchers.Main) { repo.go(checkNotNull(repo.state.value.stamp), Screen.HOME) }
            }
            D14UiFixture.waitUntil("bound synthetic home composer", 35) {
                val p = repo.state.value.stamp
                repo.state.value.screen == Screen.HOME && p != null && repo.current(p) && repo.notes.ownsHome(p)
            }
            fun tap(tag: String) {
                Home1037Ui.reveal(tag)
                D14UiFixture.click(tag)
            }
            fun grid(prefix: String, stage: String, inDialog: Boolean) {
                D14UiFixture.node("$prefix-grid")
                assertTrue(D14UiFixture.node("$prefix-add").isEnabled)
                val cells = if (inDialog) items.take(4) else listOf(first)
                val bounds = cells.map { item ->
                    val tag = "$prefix-${item.getString("id")}"
                    val node = D14UiFixture.node(tag)
                    val accessibilityText = D14UiFixture.visibleText(tag)
                    assertFalse(accessibilityText.contains(item.getString("label")))
                    assertTrue(accessibilityText.contains("表情包"))
                    Rect().also(node::getBoundsInScreen)
                }
                if (inDialog) {
                    assertEquals(List(3) { bounds[0].top }, bounds.take(3).map { it.top })
                    assertTrue(bounds[1].left > bounds[0].left && bounds[2].left > bounds[1].left && bounds[3].top > bounds[0].top)
                    assertTrue(bounds.take(3).all { kotlin.math.abs(it.width() - bounds[0].width()) <= 2 })
                }
                D14UiFixture.waitUntil("real sticker thumbnail has decoded") {
                    D14UiFixture.find("thumbnail-ready-${first.getString("assetId")}") != null
                }
                evidence.put(stage, JSONArray(bounds.map(Rect::toShortString)))
                D14UiFixture.screenshot("1054-stickers-$stage")
            }
            if (repo.notes.state.value.phase == "SAVED") {
                tap("home-note-another")
                D14UiFixture.waitUntil("new synthetic note opened") { repo.notes.state.value.phase == "EDIT" }
            }
            if (Home1037Ui.fresh("home-note-expand") != null) tap("home-note-expand")
            tap("home-note-pick-sticker")
            grid("home-note-sticker", "home", inDialog = true)
            val before = repo.state.value.catalogs?.optJSONArray("stickers").toString()
            val selection = repo.notes.state.value.stickerId
            val document = "catalog-alpha-png"
            val source = KnownImageProvider.source(D14UiFixture.instrumentation.context, document)
            val provisioned = !source.isFile
            if (provisioned) {
                val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                bitmap.setPixel(8, 8, 0xffff7184.toInt())
                try { source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
                finally { bitmap.recycle() }
            }
            try {
                FunctionalUi.selectDocument(document, "home-note-sticker-add")
                D14UiFixture.waitUntil("chosen image shown in preview before submission") {
                    D14UiFixture.find("home-note-sticker-upload-preview") != null
                }
                assertTrue(D14UiFixture.node("home-note-sticker-upload-confirm").isEnabled)
                assertEquals(before, repo.state.value.catalogs?.optJSONArray("stickers").toString())
                assertEquals(selection, repo.notes.state.value.stickerId)
                D14UiFixture.screenshot("stickers-upload-transparent-preview")
                D14UiFixture.click("home-note-sticker-upload-cancel")
            } finally {
                if (provisioned) assertTrue(source.delete())
            }
            D14UiFixture.click("home-note-sticker-$firstId")
            D14UiFixture.waitUntil("chosen image persisted in the home form") {
                repo.notes.state.value.let { it.stickerId == firstId && !it.pending }
            }
            tap("home-note-pick-sticker")
            val selected = D14UiFixture.node("home-note-sticker-$firstId")
            assertTrue(selected.isSelected || selected.isChecked)
            D14UiFixture.instrumentation.uiAutomation.performGlobalAction(GLOBAL_ACTION_BACK)
            D14UiFixture.waitUntil("picker closed") { D14UiFixture.find("review-dialog") == null }
            assertEquals(firstId,repo.notes.state.value.stickerId)
            val noteId = repo.notes.state.value.id
            Home1037Ui.reveal("home-note-text")
            D14UiFixture.text("home-note-text","1054 sticker fixture")
            Home1037Ui.hideIme(scene)
            tap("home-note-save")
            D14UiFixture.waitUntil("note with selected sticker saved") { repo.notes.state.value.phase == "SAVED" }
            val p = checkNotNull(repo.state.value.stamp)
            val session = repo.engine.pageSession(p.scope)
            val saved = repo.engine.api.call("GET",notePath(noteId),session.token)
            assertEquals(200,saved.status)
            assertEquals(firstId,saved.body.getString("stickerId"))
            evidence.put("savedNoteReference",firstId)
            D14UiFixture.screenshot("1054-stickers-note-saved")
            tap("home-write")
            D14UiFixture.waitUntil("diary editor opened") { repo.state.value.screen == Screen.EDITOR && repo.state.value.phase == "READY" }
            tap("editor-sticker-open")
            grid("editor-sticker", "diary", inDialog = true)
            D14UiFixture.click("editor-sticker-$firstId")
            D14UiFixture.waitUntil("diary form stored the same reference") {
                repo.state.value.editor?.fields?.optString("stickerId") == firstId
            }
            C01Fixture.safe("1054-sticker-ui.json",evidence)
        }
    }
}
