package cn.heartdiary.m1.lab.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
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
class HomeProfileActionTest {
    @get:Rule val compose = createComposeRule()

    private fun centerTapOpensProfile(phase: String) {
        var edits = 0
        var retries = 0
        val bitmap = if (phase == "loaded") Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(0xffa45f6b.toInt()) } else null
        compose.setContent { DiaryTheme {
            HomeProfileButton(onEdit = { edits++ }) { allowRetry ->
                if (phase == "absent") CoupleAvatarFallback("peng", "示例", 32)
                else CompactThumbnailView(bitmap, phase == "failed", Modifier.size(32.dp), "示例头像", "example",
                    allowRetry = allowRetry, onRetry = { retries++ })
            }
        } }
        compose.onNodeWithTag("home-profile").performTouchInput { click(center) }
        compose.runOnIdle {
            assertEquals("$phase: center tap must edit the profile once", 1, edits)
            assertEquals("$phase: child thumbnail must not steal navigation", 0, retries)
        }
    }

    @Test fun loadedAvatarCenterOpensProfile() = centerTapOpensProfile("loaded")
    @Test fun absentAvatarCenterOpensProfile() = centerTapOpensProfile("absent")
    @Test fun loadingAvatarCenterOpensProfile() = centerTapOpensProfile("loading")
    @Test fun failedAvatarCenterStillOpensProfile() = centerTapOpensProfile("failed")

    @Test fun standaloneFailedThumbnailStillHasItsOwnRetry() {
        var retries = 0
        compose.setContent { DiaryTheme {
            CompactThumbnailView(null, true, Modifier.size(48.dp), "示例头像", "example", onRetry = { retries++ })
        } }
        compose.onNodeWithTag("thumbnail-retry-example").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, retries) }
    }
}
