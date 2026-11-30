package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageStamp
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun successExpiresWithoutMovingOrBlockingPageControls() {
        val p = PageStamp(RequestStamp("peng", "device", 1, "session", "dataset"), "home")
        val successes = MutableSharedFlow<PageSuccess>(extraBufferCapacity = 1)
        val message = "日记已保存"
        var clicks = 0
        compose.setContent { DiaryTheme {
            Box(Modifier.size(360.dp, 400.dp)) {
                TextButton(onClick = { clicks++ },
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = 16.dp).testTag("body-action")) { Text("打开日记") }
                PageSuccessFeedback(successes, p, allowed = true, accepts = { it == p },
                    modifier = Modifier.align(Alignment.BottomCenter))
            }
        } }
        val action = compose.onNodeWithTag("body-action")
        val bounds = action.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { check(successes.tryEmit(PageSuccess(p, message))) }
        compose.onNodeWithText(message).assertIsDisplayed()
        assertEquals(bounds, action.fetchSemanticsNode().boundsInRoot)
        action.performTouchInput { click() }
        assertEquals(1, clicks)
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText(message).assertDoesNotExist()
        assertEquals(bounds, action.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun successIsRemovedWhenLeavingAndNeverReplays() {
        val home = PageStamp(RequestStamp("peng", "device", 1, "session", "dataset"), "home")
        val page = mutableStateOf(home)
        val allowed = mutableStateOf(true)
        val successes = MutableSharedFlow<PageSuccess>(extraBufferCapacity = 1)
        compose.setContent { DiaryTheme {
            PageSuccessFeedback(successes, page.value, allowed.value, accepts = { it == page.value })
        } }
        val message = "日记已保存"
        compose.runOnIdle { check(successes.tryEmit(PageSuccess(home, message))) }
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.runOnIdle { page.value = home.copy(nonce = "stories") }
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.runOnIdle { page.value = home.copy(nonce = "home-again") }
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.runOnIdle { check(successes.tryEmit(PageSuccess(page.value, message))) }
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.runOnIdle { allowed.value = false }
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.runOnIdle { allowed.value = true }
        compose.onNodeWithText(message).assertDoesNotExist()
    }

    @Test fun identicalFailureAfterDismissalReappearsWithoutMovingBody() {
        val feedback = mutableStateOf(PageFeedback())
        val message = "暂时无法完成操作，请查看页面提示后重试。"
        compose.setContent { DiaryTheme {
            var dismissed by rememberPageNoticeDismissal("same-page", feedback.value, "", false, false)
            SitesPageFrame(Modifier.size(360.dp, 400.dp),
                notice = if (dismissed) "" else feedback.value.message,
                onDismissNotice = { dismissed = true }) {
                Text("合成冲突编辑页", Modifier.fillMaxSize().testTag("body"))
            }
        } }
        val bounds = compose.onNodeWithTag("body").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { feedback.value = feedback.value.next(message) }
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭提示").performClick()
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.runOnIdle { feedback.value = feedback.value.next(message) }
        compose.onNodeWithText(message).assertIsDisplayed()
        assertEquals(bounds, compose.onNodeWithTag("body").fetchSemanticsNode().boundsInRoot)
    }
}
