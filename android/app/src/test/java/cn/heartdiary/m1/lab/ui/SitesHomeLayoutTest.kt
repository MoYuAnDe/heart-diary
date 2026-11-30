package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.ScrollState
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
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesHomeLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Composable private fun label(id: String) { Text(id, Modifier.testTag(id)) }

    @Test fun homeUsesSitesOrderAndSmallPhoneGutter() {
        compose.setContent { DiaryTheme {
            SitesHomeLayout(rememberScrollState(), Modifier.size(360.dp, 700.dp),
                greeting = { label("greeting") }, fromPartner = { label("partner") },
                composer = { label("composer") }, write = { label("write") },
                overview = { label("overview") }, question = { label("question") }, recent = { label("recent") })
        } }
        val order = listOf("greeting", "partner", "composer", "write", "overview", "question", "recent")
        val positions = order.map { compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(positions.sorted(), positions)
        assertEquals(order.size, positions.distinct().size)
        compose.onNodeWithTag("greeting").assertLeftPositionInRootIsEqualTo(20.dp)
        compose.onNodeWithTag("greeting").assertTopPositionInRootIsEqualTo(16.dp)
    }

    @Test fun widerPhoneUsesTwentyFourDpGutter() {
        compose.setContent { DiaryTheme {
            SitesHomeLayout(rememberScrollState(), Modifier.size(480.dp, 700.dp),
                greeting = { label("greeting") }, fromPartner = {}, composer = {}, write = {},
                overview = {}, question = {}, recent = {})
        } }
        compose.onNodeWithTag("greeting").assertLeftPositionInRootIsEqualTo(24.dp)
    }

    @Test fun narrowLargeTextHomeCanReachRecentStories() {
        lateinit var scroll: ScrollState
        compose.setContent { DiaryTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                scroll = rememberScrollState()
                val longText: @Composable () -> Unit = {
                    Text("今天的小事也值得慢慢记录。".repeat(12), style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
                }
                SitesHomeLayout(scroll, Modifier.size(360.dp, 320.dp),
                    greeting = longText, fromPartner = longText, composer = longText, write = longText,
                    overview = longText, question = longText, recent = { label("last-story") })
            }
        } }
        compose.onNodeWithTag("last-story").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertTrue(scroll.value > 0) }
    }

    @Test fun collapsedNotePromptOpensOnlyWhenTapped() {
        var opens = 0
        val opened = mutableStateOf(false)
        compose.setContent { DiaryTheme {
            Column(Modifier.width(320.dp)) {
                if (opened.value) Text("输入小纸条", Modifier.testTag("note-input"))
                else SitesNotePrompt { opens++; opened.value = true }
            }
        } }
        compose.onNodeWithText("今天有什么话，想偷偷留给 TA？").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, opens) }
        compose.onNodeWithTag("home-note-expand").performClick()
        compose.onNodeWithTag("note-input").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun storyCardPreservesHeaderBodyAndActionWithSitesPadding() {
        var opens = 0
        compose.setContent { DiaryTheme {
            SitesStoryCardFrame(Modifier.width(360.dp).testTag("card"), onOpen = { opens++ },
                header = { Text("成员二 · 11月17日", Modifier.testTag("author")) },
                body = "合成日记，真实记录普通的一天。", bodyTag = "excerpt", maxLines = 4) {
                Text("合成附件状态", Modifier.testTag("attachment"))
            }
        } }
        compose.onNodeWithTag("author", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo(20.dp)
        compose.onNodeWithTag("excerpt", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo(20.dp)
        val header = compose.onNodeWithTag("author", true).fetchSemanticsNode().boundsInRoot
        val body = compose.onNodeWithTag("excerpt", true).fetchSemanticsNode().boundsInRoot
        val media = compose.onNodeWithTag("attachment", true).fetchSemanticsNode().boundsInRoot
        assertTrue(header.bottom < body.top && body.bottom < media.top)
        compose.onNodeWithTag("card").performClick()
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun fromPartnerNeverSelectsOwnOrOtherDateNote() {
        fun note(id: String, role: String, date: String) = JSONObject().put("id", id).put("role", role).put("date", date)
        val rows = listOf(note("own", "peng", "2026-11-17"), note("old", "ping", "2026-11-16"),
            note("newer", "ping", "2026-11-17"), note("older", "ping", "2026-11-17"))
        assertEquals(listOf("newer", "older"), homePartnerNotes(rows, "peng", "2026-11-17").map { it.getString("id") })
        assertEquals(listOf("own"), homePartnerNotes(rows, "ping", "2026-11-17").map { it.getString("id") })
        assertTrue(homePartnerNotes(rows, "admin", "2026-11-17").isEmpty())
        assertTrue(homePartnerNotes(rows.take(2), "peng", "2026-11-17").isEmpty())
    }

    @Test fun datePagingRetainsReadOrderAndResumesFromLastConfirmedCursor() {
        val date = "2026-11-17"
        fun note(id: Int, truncated: Boolean = false) = JSONObject().put("id", "note-$id")
            .put("role", if (id == 2) "peng" else "ping").put("date", date).put("revision", 1L)
            .put("content", "预览 $id").put("contentTruncated", truncated).put("stickerId", "sticker-$id")
        fun page(rows: List<JSONObject>, next: String?) = JSONObject().put("today", date).put("date", date)
            .put("notes", org.json.JSONArray(rows)).put("nextCursor", next ?: JSONObject.NULL)
        val pages = HomeNotePages(date, "peng")
        pages.acceptPage(page((1..20).map { note(it, it <= 2) }, "c2Vjb25k"))
        assertEquals("c2Vjb25k", pages.cursor)
        assertEquals(19, pages.rows.size)
        assertThrows(IllegalStateException::class.java) { pages.acceptPage(page(listOf(note(21)), null).put("today", "2026-11-18")) }
        assertEquals("c2Vjb25k", pages.cursor)
        assertEquals(19, pages.rows.size)
        pages.acceptPage(page(listOf(note(21, true), note(22)), null))
        assertTrue(pages.listed)
        assertEquals(listOf("note-1", "note-21"), pages.pendingDetails.map { it.getString("id") })
        val long = "完整长文".repeat(50)
        val first = pages.pendingDetails.first()
        pages.acceptDetail(first, JSONObject(first.toString()).put("content", long))
        assertEquals(long, pages.rows.first().getString("content"))
        assertEquals("sticker-1", pages.rows.first().getString("stickerId"))
        assertTrue(noteHistoryBodyComplete(pages.rows.first()))
        assertEquals("note-22", pages.rows.last().getString("id"))
    }
}
