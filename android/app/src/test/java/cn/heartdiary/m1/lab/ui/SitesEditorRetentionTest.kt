package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercises the real sheet's composition boundary; repository flush failures are tested separately. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesEditorRetentionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun createButtonSheetWaitsForDecisionAndRetainsItsContentOnCloseRequest() {
        var ready by mutableStateOf(false)
        var panel: Rect? = null
        var mounts = 0
        var closeRequests = 0
        compose.setContent { DiaryTheme {
            Box(Modifier.size(360.dp, 640.dp)) {
                SitesEditorSheet(SitesTab.HOME, { closeRequests++ },
                    buttonBounds = Rect(310f, 1100f, 414f, 1196f), motionReady = ready,
                    onPanelBounds = { panel = it },
                ) {
                    DisposableEffect(Unit) { mounts++; onDispose {} }
                    Text("合成草稿", Modifier.testTag("motion-editor-body"))
                }
            }
        } }
        compose.runOnIdle { assertNull(panel); ready = true }
        compose.waitForIdle()
        compose.onNodeWithTag("editor-close").performClick()
        compose.onNodeWithTag("motion-editor-body").assertExists()
        compose.runOnIdle {
            assertNotNull(panel)
            assertEquals(1, mounts)
            assertEquals(1, closeRequests)
        }
    }

    @Test fun composingAndReadingSheetSemanticsNeverRequestsClose() {
        var closes = 0
        compose.setContent { DiaryTheme {
            Box(Modifier.size(360.dp, 640.dp)) {
                SitesEditorSheet(SitesTab.HOME, { closes++ }) {
                    Text("合成草稿", Modifier.testTag("retained-editor-body"))
                }
            }
        } }
        // Material3 1.3.2 probes PartiallyExpanded in the handle semantics builder.
        // A callback with a close side effect for every non-Expanded state fails here.
        compose.onNodeWithTag("sites-entry-sheet").assertIsDisplayed()
        compose.onNodeWithTag("retained-editor-body").assertIsDisplayed()
        compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnIdle { assertEquals(0, closes) }
    }

    @Test fun privacyGateRetainsLatestInputAndItsRegisteredSnapshotReader() {
        val visible = mutableStateOf(true)
        var registrations = 0
        var disposals = 0
        var readLatest: (() -> String)? = null
        compose.setContent { DiaryTheme {
            CompositionLocalProvider(
                LocalPrivateUiVisible provides visible.value,
                LocalPrivateUiVisibleNow provides { visible.value },
            ) {
                Box(Modifier.size(360.dp, 640.dp)) {
                    // MainActivity retains the same account's content beneath its opaque gate.
                    val retained = if (visible.value) Modifier else Modifier
                        .graphicsLayer { alpha = 0f }.clearAndSetSemantics { }
                    Box(Modifier.fillMaxSize().then(retained)) {
                        SitesEditorSheet(SitesTab.CALENDAR, {}) {
                            val form = remember { mutableStateOf("原始合成草稿") }
                            DisposableEffect(Unit) {
                                registrations++
                                readLatest = { form.value }
                                onDispose { disposals++; readLatest = null }
                            }
                            BasicTextField(form.value, { form.value = it },
                                Modifier.testTag("retained-editor-input"))
                        }
                    }
                    if (!visible.value) Surface(Modifier.fillMaxSize()) {
                        Text("隐私遮罩", Modifier.testTag("privacy-gate"))
                    }
                }
            }
        } }
        compose.onNodeWithTag("retained-editor-input").performTextReplacement("最后一帧尚待保存的合成输入")
        compose.runOnIdle { visible.value = false }
        compose.onNodeWithTag("privacy-gate").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, registrations)
            assertEquals(0, disposals)
            assertEquals("最后一帧尚待保存的合成输入", checkNotNull(readLatest).invoke())
            visible.value = true
        }
        compose.onNodeWithTag("retained-editor-input")
            .assertTextEquals("最后一帧尚待保存的合成输入")
        compose.runOnIdle {
            assertEquals(1, registrations)
            assertEquals(0, disposals)
        }
    }

    @Test fun aCloseRequestDoesNotDiscardContentUntilTheOwnerAcceptsNavigation() {
        var closes = 0
        compose.setContent { DiaryTheme {
            Box(Modifier.size(360.dp, 640.dp)) {
                SitesEditorSheet(SitesTab.STORIES, { closes++ }) {
                    var input by remember { mutableStateOf("待保存的合成草稿") }
                    BasicTextField(input, { input = it }, Modifier.testTag("retained-editor-input"))
                }
            }
        } }
        compose.onNodeWithTag("retained-editor-input").performTextReplacement("保留用户的最后输入")
        compose.onNodeWithTag("editor-close").performClick()
        // The caller deliberately keeps the route, as happens when a local flush fails.
        compose.onNodeWithTag("sites-entry-sheet").assertIsDisplayed()
        compose.onNodeWithTag("retained-editor-input").assertTextEquals("保留用户的最后输入")
        compose.runOnIdle { assertEquals(1, closes) }
    }

    @Test fun sharedDraftFieldTracksCompositionAndDeletionWithoutResettingSelection() {
        var stored by mutableStateOf("已有正文")
        var rendered = TextFieldValue(stored)
        var accept: (TextFieldValue) -> Unit = {}
        compose.setContent {
            val (value, edit) = rememberDraftTextField(stored) { stored = it }
            SideEffect { rendered = value; accept = edit }
        }
        val composing = TextFieldValue("已有正文新", TextRange(5), TextRange(4, 5))
        compose.runOnIdle { accept(composing); assertEquals(composing.text, stored) }
        compose.runOnIdle { assertEquals(composing, rendered); accept(composing.copy(composition = null)) }
        compose.runOnIdle { assertNull(rendered.composition); accept(TextFieldValue()); assertEquals("", stored) }
    }
}
