package cn.heartdiary.m1.lab.ui

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StickerUploadConfirmationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previewRequiresConfirmationAndFailedUploadCanRetryWithoutChangingTheImage() {
        val preview = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val busy = mutableStateOf(false)
        val error = mutableStateOf<String?>(null)
        var confirmations = 0
        var cancellations = 0
        compose.setContent { DiaryTheme {
            StickerUploadConfirmation(preview, busy.value, error.value, "sticker", { confirmations++ }, { cancellations++ })
        } }
        compose.onNodeWithTag("sticker-upload-preview").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, confirmations) }
        compose.onNodeWithTag("sticker-upload-confirm").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, confirmations); busy.value = true }
        compose.onNodeWithText("正在上传并校验…").assertIsDisplayed()
        compose.onNodeWithTag("sticker-upload-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("sticker-upload-cancel").assertIsNotEnabled()
        compose.runOnIdle { busy.value = false; error.value = "暂时无法确认，请重试。" }
        compose.onNodeWithTag("sticker-upload-preview").assertIsDisplayed()
        compose.onNodeWithText("暂时无法确认，请重试。").assertIsDisplayed()
        compose.onNodeWithText("重试").assertIsEnabled().performClick()
        compose.onNodeWithTag("sticker-upload-cancel").performClick()
        compose.runOnIdle { assertEquals(2, confirmations); assertEquals(1, cancellations) }
    }
}
