package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Catches the real regression: a new status row shifting the page while reading. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesParityLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun feedbackAndProgressDoNotMoveReadingContent() {
        val notice = mutableStateOf("")
        val refreshing = mutableStateOf(false)
        var retries = 0
        compose.setContent {
            DiaryTheme {
                SitesPageFrame(Modifier.size(360.dp, 600.dp), refreshing = refreshing.value,
                    notice = notice.value, onDismissNotice = { notice.value = "" },
                    onRetryNotice = { retries++ }) {
                    Text("合成日记内容", Modifier.fillMaxSize().testTag("reading"))
                }
            }
        }
        val before = compose.onNodeWithTag("reading").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { notice.value = "标记已读失败，请重试"; refreshing.value = true }
        compose.onNodeWithText("标记已读失败，请重试").assertIsDisplayed()
        compose.onNodeWithTag("page-refreshing").assertIsDisplayed()
        assertEquals(before, compose.onNodeWithTag("reading").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle { assertEquals(1, retries) }
        compose.onNodeWithContentDescription("关闭提示").performClick()
        compose.onNodeWithText("标记已读失败，请重试").assertDoesNotExist()
        assertEquals(before, compose.onNodeWithTag("reading").fetchSemanticsNode().boundsInRoot)
        // Closing the explanation must not remove the only retry path.
        compose.onNodeWithTag("page-refresh-retry").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(2, retries) }
    }

    @Test fun firstLoadUsesOverlayWithoutChangingBodyBounds() {
        val loading = mutableStateOf(true)
        compose.setContent {
            DiaryTheme {
                SitesPageFrame(Modifier.size(360.dp, 600.dp), loading = loading.value) {
                    Text("占位内容", Modifier.fillMaxSize().testTag("body"))
                }
            }
        }
        compose.onNodeWithTag("page-loading").assertIsDisplayed()
        val before = compose.onNodeWithTag("body").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { loading.value = false }
        compose.onNodeWithTag("page-loading").assertDoesNotExist()
        assertEquals(before, compose.onNodeWithTag("body").fetchSemanticsNode().boundsInRoot)
    }
}
