package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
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
class SitesFeatureSurfaceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun privacyGateKeepsFeatureInputAndDoesNotIssueDismiss() {
        val visible = mutableStateOf(true)
        var disposed = 0
        var closes = 0
        var snapshot: (() -> String)? = null
        compose.setContent { DiaryTheme {
            CompositionLocalProvider(LocalPrivateUiVisible provides visible.value,
                LocalPrivateUiVisibleNow provides { visible.value }) {
                Box(Modifier.size(360.dp, 680.dp)) {
                    SitesFeatureSurface("合成表单", "用于状态回归", { closes++ }) {
                        var value by remember { mutableStateOf("") }
                        DisposableEffect(Unit) {
                            snapshot = { value }
                            onDispose { disposed++; snapshot = null }
                        }
                        BasicTextField(value, { value = it }, Modifier.testTag("feature-input"))
                    }
                }
            }
        } }
        compose.onNodeWithTag("feature-input").performTextInput("尚未持久化的最后输入")
        compose.runOnIdle { visible.value = false }
        compose.onNodeWithTag("sites-feature-surface-close").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals("尚未持久化的最后输入", checkNotNull(snapshot).invoke())
            assertEquals(0, disposed)
            assertEquals(0, closes)
            visible.value = true
        }
        compose.onNodeWithTag("feature-input").assertTextEquals("尚未持久化的最后输入")
        compose.onNodeWithTag("sites-feature-surface-close").performClick()
        compose.onNodeWithTag("feature-input").assertTextEquals("尚未持久化的最后输入")
        compose.runOnIdle { assertEquals(1, closes); assertEquals(0, disposed) }
    }

    @Test fun readingCenteredSurfaceDoesNotDismissOrSelectAnotherEntity() {
        var closes = 0
        compose.setContent { DiaryTheme {
            Box(Modifier.size(360.dp, 680.dp)) {
                SitesFeatureSurface("记住一个特别的日子", "把关于我们的记忆，放在一起。",
                    { closes++ }, sheet = false, tag = "event-surface") {
                    BasicTextField("合成纪念日", {}, Modifier.testTag("event-input"))
                }
            }
        } }
        compose.onNodeWithTag("event-surface").assertIsDisplayed()
        compose.onNodeWithTag("event-input").assertIsDisplayed()
        compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnIdle { assertEquals(0, closes) }
    }
}
