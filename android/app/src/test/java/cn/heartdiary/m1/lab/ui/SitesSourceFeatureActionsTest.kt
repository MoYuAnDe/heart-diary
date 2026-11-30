package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.json.JSONArray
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
class SitesSourceFeatureActionsTest {
    @get:Rule val compose = createComposeRule()
    private fun wish(done: Boolean) = JSONObject().put("id", "test-wish").put("text", "一起完成合成小事")
        .put("done", if (done) "2026-11-18" else JSONObject.NULL).put("addedBy", "peng")

    @Test fun pendingWishCompletesInPlaceAndItsMenuOnlyOffersDeletion() {
        val events = mutableListOf<String>()
        compose.setContent { DiaryTheme {
            Column(Modifier.width(340.dp)) {
                SitesWishRow(wish(false), false, { events += "done:$it" }, { events += "delete" },
                    { events += "link" }, { events += "open" })
            }
        } }
        compose.onNodeWithTag("wish-complete-test-wish").performClick()
        compose.runOnIdle { assertEquals(listOf("done:true"), events) }
        compose.onNodeWithTag("wish-edit-test-wish").performClick()
        compose.onNodeWithText("放回清单").assertDoesNotExist()
        compose.onNodeWithText("关联心动").assertDoesNotExist()
        compose.onNodeWithTag("wish-delete-test-wish").performClick()
        compose.runOnIdle { assertEquals(listOf("done:true", "delete"), events) }
    }

    @Test fun completedWishHasSeparateUndoAndLinkActions() {
        val events = mutableListOf<String>()
        compose.setContent { DiaryTheme {
            Column(Modifier.width(340.dp)) {
                SitesWishRow(wish(true), false, { events += "done:$it" }, { events += "delete" },
                    { events += "link" }, { events += "open" })
            }
        } }
        compose.onNodeWithTag("wish-complete-test-wish").assertDoesNotExist()
        compose.onNodeWithTag("wish-edit-test-wish").performClick()
        compose.onNodeWithTag("wish-undo-test-wish").performClick()
        compose.onNodeWithTag("wish-edit-test-wish").performClick()
        compose.onNodeWithTag("wish-link-test-wish").performClick()
        compose.runOnIdle { assertEquals(listOf("done:false", "link"), events) }
    }

    @Test fun historyStillHidesPeerTextUntilOwnAnswerExists() {
        var edits = 0
        val day = JSONObject().put("id", "day:2026-11-17").put("date", "2026-11-17")
            .put("question", "历史合成问题").put("answered", JSONArray().put(false).put(true))
            .put("answers", JSONObject().put("1", "不得展示的合成文本"))
        compose.setContent { DiaryTheme {
            Column(Modifier.width(340.dp)) { SitesQuestionHistoryItem(day, 0, { edits++ }) }
        } }
        compose.onAllNodes(hasText("不得展示的合成文本", substring = true)).assertCountEquals(0)
        compose.onNodeWithText("先留下自己的答案，才能看到 TA 的答案。", substring = true).assertIsDisplayed()
        compose.onNodeWithText("补答我的答案").performClick()
        compose.runOnIdle { assertEquals(1, edits) }
    }
}
