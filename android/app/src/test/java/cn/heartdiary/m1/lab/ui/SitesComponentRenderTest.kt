package cn.heartdiary.m1.lab.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Actual native component renders with synthetic slots, NOT full App/device screenshots. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesComponentRenderTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var nativeView: View

    private fun capture(name: String) {
        // Compose's Window/PixelCopy capture waits for an unavailable hardware-window redraw
        // on this host. Draw the actual laid-out Compose view with Android's native Canvas.
        // This is a component render, not a device/window screenshot.
        val bounds = compose.onNodeWithTag("render-scene").fetchSemanticsNode().boundsInRoot
        val bitmap = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
        compose.runOnIdle {
            val canvas = Canvas(bitmap)
            canvas.translate(-bounds.left, -bounds.top)
            nativeView.draw(canvas)
        }
        assertEquals(720, bitmap.width)
        assertEquals(1280, bitmap.height)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        assertTrue("The real component render must not be a blank canvas", pixels.distinct().size > 20)
        val folder = File("build/outputs/sites-parity")
        check(folder.isDirectory || folder.mkdirs())
        File(folder, name).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun renderActualReadingComponentsWithSyntheticContent() {
        compose.setContent { DiaryTheme {
            nativeView = LocalView.current
            SitesPageFrame(Modifier.size(360.dp, 640.dp).background(DiaryCanvas).testTag("render-scene")) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("组件验证 · 合成数据", style = MaterialTheme.typography.titleLarge)
                    Text("非完整 App 截图；无真实日记或照片。", style = MaterialTheme.typography.bodySmall)
                    SitesStoryCardFrame(onOpen = {}, header = {
                        Text("示例作者", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text("11月17日", style = MaterialTheme.typography.labelSmall)
                    }, body = "一起走过平凡的一天，也有很多值得留下的小瞬间。\n这些文字只用于验证中文排版和卡片留白。", bodyTag = "render-body", maxLines = 6) {
                        Text("今天的小事，也值得记住。", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
                    }
                    Surface(shape = RoundedCornerShape(24.dp), color = DiaryWhite, border = BorderStroke(1.dp, DiaryLine)) {
                        Column(Modifier.padding(20.dp)) {
                            Text("留给 TA 的小纸条", style = MaterialTheme.typography.titleMedium)
                            SitesNotePrompt {}
                        }
                    }
                }
            }
        } }
        compose.onNodeWithTag("render-body", useUnmergedTree = true).assertIsDisplayed()
        capture("components-phone-360.png")
    }

    @Test fun renderFixedEditorFooterAtLargeFontScale() {
        compose.setContent { DiaryTheme {
            nativeView = LocalView.current
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                SitesEditorLayout(rememberScrollState(), Modifier.size(360.dp, 640.dp).testTag("render-scene"),
                    footer = { SitesSaveButton(true, "保留这份心动") {} }) {
                    Text("布局验证 · 1.3倍字号", style = MaterialTheme.typography.titleLarge)
                    Text("以下是合成内容，不是实际编辑页截图。", style = MaterialTheme.typography.bodySmall)
                    repeat(10) { Text("第 ${it + 1} 段：长内容可滚动，底部保存区保持固定。", style = MaterialTheme.typography.bodyLarge) }
                }
            }
        } }
        compose.onNodeWithTag("submit").assertIsDisplayed()
        capture("editor-footer-phone-360.png")
    }
}
