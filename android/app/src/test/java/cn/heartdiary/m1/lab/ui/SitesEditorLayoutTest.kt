package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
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
class SitesEditorLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longFormScrollLeavesSaveFooterFixedAndDoesNotSave() {
        var saves = 0
        compose.setContent { DiaryTheme {
            SitesEditorLayout(rememberScrollState(), Modifier.size(360.dp, 440.dp),
                footer = { SitesSaveButton(true, "保留这份心动") { saves++ } }) {
                repeat(20) { Text("第 $it 段合成日记", Modifier.height(40.dp).testTag("line-$it")) }
            }
        } }
        val before = compose.onNodeWithTag("editor-footer").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("line-19").performScrollTo().assertIsDisplayed()
        assertEquals(before, compose.onNodeWithTag("editor-footer").fetchSemanticsNode().boundsInRoot)
        assertTrue(compose.onNodeWithTag("line-19").fetchSemanticsNode().boundsInRoot.bottom <= before.top)
        compose.runOnIdle { assertEquals(0, saves) }
        compose.onNodeWithTag("submit").performClick()
        compose.runOnIdle { assertEquals(1, saves) }
    }

    @Test fun resizedLargeTextViewportKeepsSaveVisible() {
        val height = mutableStateOf(600.dp)
        var saves = 0
        compose.setContent { DiaryTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                SitesEditorLayout(rememberScrollState(), Modifier.size(360.dp, height.value),
                    footer = { SitesSaveButton(true, "保留这份心动") { saves++ } }) {
                    repeat(15) { Text("保留中文长段落以及照片说明。".repeat(3)) }
                    Text("日期与纪念标记", Modifier.testTag("metadata"))
                }
            }
        } }
        compose.runOnIdle { height.value = 260.dp }
        compose.onNodeWithTag("submit").assertIsDisplayed()
        compose.onNodeWithTag("metadata").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("submit").performClick()
        compose.runOnIdle { assertEquals(1, saves) }
    }

    @Test fun disabledSaveRemainsInert() {
        var saves = 0
        compose.setContent { DiaryTheme {
            SitesEditorLayout(rememberScrollState(), Modifier.size(360.dp, 280.dp),
                footer = { SitesSaveButton(false, "保存中…") { saves++ } }) { Text("合成输入内容") }
        } }
        compose.onNodeWithTag("submit").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, saves) }
    }

    @Test fun editorFeedbackDoesNotCoverFixedSaveAtLargeFont() {
        val notice = mutableStateOf("")
        val footerHeightPx = mutableIntStateOf(0)
        var saves = 0
        compose.setContent { DiaryTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                SitesPageFrame(Modifier.size(360.dp, 340.dp), notice = notice.value,
                    noticeBottomInset = with(LocalDensity.current) { footerHeightPx.intValue.toDp() },
                    onDismissNotice = { notice.value = "" }) {
                    SitesEditorLayout(rememberScrollState(), Modifier.fillMaxSize(),
                        onFooterHeightChanged = { footerHeightPx.intValue = it },
                        footer = { SitesSaveButton(true, "保留这份心动") { saves++ } }) {
                        Text("合成日记输入", Modifier.testTag("input"))
                        repeat(8) { Text("保留输入与原请求，允许继续核对或重试。") }
                    }
                }
            }
        } }
        val body = compose.onNodeWithTag("input").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { notice.value = "暂时无法完成操作，当前输入内容仍然保留。请查看页面提示后重试，不需要再次创建日记。" }
        val feedback = compose.onNodeWithTag("page-feedback").fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("editor-footer").fetchSemanticsNode().boundsInRoot
        assertTrue("Feedback must stay above the fixed editor footer: $feedback / $footer", feedback.bottom <= footer.top)
        assertEquals(body, compose.onNodeWithTag("input").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("submit").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, saves) }
    }
}
