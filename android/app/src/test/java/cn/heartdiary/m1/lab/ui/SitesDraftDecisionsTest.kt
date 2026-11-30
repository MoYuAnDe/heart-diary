package cn.heartdiary.m1.lab.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesDraftDecisionsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyExplicitlyUnpublishedNonblankCandidatesCanTriggerTheResumeDecision() {
        val oldProjection = JSONObject().put("id", "old-shape").put("hasChanges", true)
        val published = JSONObject().put("id", "published").put("remoteRevision", 7).put("hasChanges", true)
        val untouched = JSONObject().put("id", "blank").put("remoteRevision", JSONObject.NULL).put("hasChanges", false)
        val realDraft = JSONObject().put("id", "new-draft").put("remoteRevision", JSONObject.NULL).put("hasChanges", true)
        assertEquals(listOf("new-draft"), sitesUnpublishedDraftIds(listOf(oldProjection, published, untouched, realDraft)))
    }

    @Test fun candidateSelectionUsesContentMetadataAndDoesNotRequireDiaryText() {
        val photo = JSONObject().put("id", "photo-only").put("remoteRevision", JSONObject.NULL).put("hasChanges", true)
        val mood = JSONObject().put("id", "mood-only").put("remoteRevision", JSONObject.NULL).put("hasChanges", true)
        val sticker = JSONObject().put("id", "sticker-only").put("remoteRevision", JSONObject.NULL).put("hasChanges", true)
        assertEquals(listOf("photo-only", "mood-only", "sticker-only"), sitesUnpublishedDraftIds(listOf(photo, mood, sticker)))
    }

    @Test fun privateDecisionWindowDisappearsUnderTheGateWithoutLosingTheChoice() {
        val visible = mutableStateOf(true)
        val owner = SitesDraftDecisionPage(PageStamp(RequestStamp("peng", "dialog-test", 1, "scope", "epoch")),
            Screen.EDITOR, "READY", false, "draft-1", true, true, false)
        val queued = mutableListOf<suspend () -> Unit>()
        var mutations = 0
        val controller = SitesDraftDecisionController(
            dispatch = { queued += it }, visible = { visible.value }, page = { owner }, current = { it == owner.stamp },
            isDirty = { true }, prepare = {}, candidates = { emptyList() },
            deletion = { _, _ -> SitesDraftDeleteCheck(true) }, delete = { _, _ -> mutations++; true },
            close = { mutations++ }, create = { _, _ -> mutations++ }, resume = { _, _ -> mutations++ },
        )
        controller.requestClose()
        runBlocking { queued.removeAt(0).invoke() }
        compose.setContent {
            CompositionLocalProvider(LocalPrivateUiVisible provides visible.value,
                LocalPrivateUiVisibleNow provides { visible.value }) {
                DiaryTheme { SitesDraftDecisionDialogs(controller) }
            }
        }
        compose.onNodeWithTag("sites-draft-close-dialog").assertIsDisplayed()
        compose.runOnIdle { visible.value = false }
        compose.onNodeWithTag("sites-draft-close-dialog").assertDoesNotExist()
        compose.runOnIdle { assertTrue(controller.hasPrompt); assertEquals(0, mutations); visible.value = true }
        compose.onNodeWithTag("sites-draft-close-dialog").assertIsDisplayed()
        compose.onNodeWithTag("sites-draft-continue").performClick()
        compose.onNodeWithTag("sites-draft-close-dialog").assertDoesNotExist()
        compose.runOnIdle { assertFalse(controller.hasPrompt); assertEquals(0, mutations) }
    }
}
