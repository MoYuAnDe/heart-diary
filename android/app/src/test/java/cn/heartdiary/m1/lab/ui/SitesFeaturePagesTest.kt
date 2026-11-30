package cn.heartdiary.m1.lab.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.PageMotion
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.PageTransition
import cn.heartdiary.m1.lab.data.QuestionForm
import cn.heartdiary.m1.lab.data.QuestionView
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.WishForm
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** Presentation and action checks only; these do not certify full-device screenshot parity. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesFeaturePagesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun wishFeedbackRequiresANewConfirmedCompletion() {
        val row = JSONObject().put("id", "first-wish").put("revision", 4).put("done", false)
        val before = WishForm(id = "first-wish", revision = 4, remote = row)
        val saved = before.copy(done = true, revision = 5, phase = "SAVED")
        val feedback = before.confirmedCompletion(saved)
        assertEquals(FeedbackReceipt("first-wish", 5), feedback)
        assertTrue(checkNotNull(feedback).matchesCompletedWish(JSONObject(row.toString())
            .put("revision", 5).put("done", "2026-11-24")))
        assertFalse(feedback.matchesCompletedWish(JSONObject(row.toString()).put("revision", 5)))
        assertFalse(feedback.matchesCompletedWish(JSONObject(row.toString()).put("done", true)))
        assertNull(before.confirmedCompletion(saved.copy(id = "another-wish")))
        assertNull(before.confirmedCompletion(saved.copy(phase = "PENDING", frozen = "request")))
        assertNull(before.confirmedCompletion(saved.copy(phase = "DELETED")))
        assertNull(before.confirmedCompletion(saved.copy(done = false)))
        assertNull(before.copy(remote = null).confirmedCompletion(saved))
        assertNull(before.copy(remote = JSONObject(row.toString()).put("done", true)).confirmedCompletion(saved))
        assertNull(saved.confirmedCompletion(saved))
        assertEquals(FeedbackReceipt("first-wish", 1),
            WishForm(id = "first-wish", done = true).confirmedCompletion(saved.copy(revision = 1)))
    }

    @Test fun questionFeedbackRequiresTheConfirmedAnswerOnTheCurrentProjection() {
        val before = QuestionForm(assignmentId = "question", date = "2026-11-24", text = "answer")
        val saved = before.copy(answerId = "answer-id", revision = 1, phase = "SAVED")
        val day = JSONObject().put("id", before.assignmentId).put("date", before.date).put("ownRevision", 1)
        val ready = QuestionView(phase = "READY", day = day)
        assertEquals(FeedbackReceipt("answer-id", 1), before.confirmedAnswer(saved, ready))
        assertNull(before.confirmedAnswer(saved.copy(phase = "PENDING"), ready))
        assertNull(before.confirmedAnswer(saved, ready.copy(phase = "STALE")))
        assertNull(before.confirmedAnswer(saved.copy(revision = 2), ready))
        assertNull(before.confirmedAnswer(saved, ready.copy(day = JSONObject(day.toString()).put("id", "another"))))
        assertNull(saved.confirmedAnswer(saved, ready))
    }

    @Test fun specialDatesConsumeAnActiveForwardEntryOncePerBeijingDateAndSession() {
        val today = LocalDate.parse("2025-03-01")
        fun event(id: String, date: String?, target: LocalDate, phase: String = "today") =
            JSONObject().put("id", id).put("date", date ?: JSONObject.NULL)
                .put("display", JSONObject().put("phase", phase).put("targetDate", target.toString()))
        val leapAnniversary = event("anniversary", "2020-02-29", today)
        val rows = listOf(leapAnniversary, event("unknown", null, today),
            event("tomorrow", "2025-03-02", today.plusDays(1), "upcoming"))
        val scope = RequestStamp("peng", "device", 1, "session", "dataset")
        val open = DiaryPage(stamp = PageStamp(scope, "open"), screen = Screen.EVENTS, phase = "READY",
            transition = PageTransition(PageMotion.FORWARD, "home"), rows = rows)
        val feedback = ImportantDateFeedback()
        feedback.updateSession(scope.scopeNonce)
        assertTrue(feedback.takeForEntry(open.copy(transition = null), today, allowed = true).isEmpty())
        assertTrue(feedback.takeForEntry(open.copy(stamp = PageStamp(scope, "back"),
            transition = PageTransition(PageMotion.BACK, "editor")), today, allowed = true).isEmpty())
        assertTrue(feedback.takeForEntry(open.copy(stamp = PageStamp(scope, "locked")), today, allowed = false).isEmpty())
        assertTrue(feedback.takeForEntry(open.copy(stamp = PageStamp(scope, "locked")), today, allowed = true).isEmpty())
        val explicit = open.copy(stamp = PageStamp(scope, "forward"))
        assertEquals(setOf("anniversary"), feedback.takeForEntry(explicit, today, allowed = true))
        assertTrue(feedback.takeForEntry(explicit.copy(rows = listOf(event("reload", "2025-03-01", today))),
            today, allowed = true).isEmpty())
        feedback.updateSession(scope.scopeNonce)
        assertTrue(feedback.takeForEntry(open.copy(stamp = PageStamp(scope, "reopen")), today, allowed = true).isEmpty())
        val next = today.plusYears(1)
        assertEquals(setOf("anniversary"), feedback.takeForEntry(open.copy(stamp = PageStamp(scope, "next-year"),
            rows = listOf(event("anniversary", "2020-02-29", next))), next, allowed = true))
        val other = scope.copy(accountKey = "ping", scopeNonce = "other-session")
        feedback.updateSession(null)
        feedback.updateSession(other.scopeNonce)
        assertTrue(feedback.takeForEntry(open, today, allowed = true).isEmpty())
        assertEquals(setOf("anniversary"), feedback.takeForEntry(open.copy(stamp = PageStamp(other)), today, allowed = true))
    }

    @Test fun emotionPulseReturnsToRestAndCannotReplayAfterAVisibilityChangeOrAtZeroScale() {
        val trigger = mutableStateOf<Int?>(null)
        val window = mutableStateOf<Any?>(Any())
        val current = mutableStateOf(true)
        val redraw = mutableStateOf(false)
        lateinit var nativeView: View
        compose.setContent {
            nativeView = LocalView.current
            CompositionLocalProvider(LocalEmotionFeedbackWindow provides window.value) {
                val pulse = rememberEmotionPulse(trigger.value) { current.value }
                val color = if (redraw.value) Color.Blue else Color.Red
                Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
                    Box(pulse.size(80.dp).background(color))
                }
            }
        }
        fun paintedWidth() = compose.runOnIdle {
            val image = Bitmap.createBitmap(nativeView.width, nativeView.height, Bitmap.Config.ARGB_8888)
            try {
                nativeView.draw(Canvas(image))
                (0 until image.width).count {
                    val pixel = image.getPixel(it, image.height / 2)
                    pixel == android.graphics.Color.RED || pixel == android.graphics.Color.BLUE
                }
            } finally {
                image.recycle()
            }
        }
        val baseline = paintedWidth()
        assertTrue(baseline > 0)
        val setScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", java.lang.Float.TYPE)
        val originalScale = ValueAnimator.getDurationScale()
        compose.mainClock.autoAdvance = false
        fun advanceIntoPulse() {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(144)
        }
        try {
            compose.runOnIdle { setScale.invoke(null, 1f); trigger.value = 1 }
            advanceIntoPulse()
            val activeWidth = paintedWidth()
            assertTrue("The active pulse should exceed the resting width of $baseline px, measured $activeWidth px", activeWidth > baseline)
            compose.mainClock.advanceTimeBy(MotionTokens.EmotionMillis.toLong())
            assertEquals(baseline, paintedWidth())
            compose.runOnIdle { redraw.value = true }
            compose.mainClock.advanceTimeBy(160)
            assertEquals(baseline, paintedWidth())

            compose.runOnIdle { trigger.value = 2 }
            advanceIntoPulse()
            assertTrue(paintedWidth() > baseline)
            compose.runOnIdle { window.value = null }
            compose.mainClock.advanceTimeBy(32)
            assertEquals(baseline, paintedWidth())
            compose.runOnIdle { window.value = Any() }
            compose.mainClock.advanceTimeBy(160)
            assertEquals(baseline, paintedWidth())

            compose.runOnIdle { trigger.value = 3; current.value = false }
            compose.mainClock.advanceTimeBy(160)
            assertEquals(baseline, paintedWidth())
            compose.runOnIdle { current.value = true }
            compose.mainClock.advanceTimeBy(160)
            assertEquals(baseline, paintedWidth())

            compose.runOnIdle { setScale.invoke(null, 0f); trigger.value = 4 }
            compose.mainClock.advanceTimeBy(160)
            assertEquals(baseline, paintedWidth())
        } finally {
            compose.runOnIdle { setScale.invoke(null, originalScale) }
        }
    }

    @Test fun falseCompletionValueCannotBecomeACompletedDate() {
        compose.setContent { DiaryTheme {
            Column { WishBusiness(JSONObject().put("text", "合成愿望").put("done", false).put("addedBy", "peng"), compact = true) }
        } }
        compose.onAllNodes(hasText("完成于 false", substring = true)).assertCountEquals(0)
        compose.onAllNodes(hasText("完成日期：false", substring = true)).assertCountEquals(0)
        compose.onNodeWithText("合成愿望").assertIsDisplayed()
    }

    @Test fun completionDatesAreValidatedWithoutInventingDatesForBooleans() {
        assertNull(wishCompletionDate(JSONObject().put("done", false)))
        assertNull(wishCompletionDate(JSONObject().put("done", true)))
        assertNull(wishCompletionDate(JSONObject().put("done", "false")))
        assertNull(wishCompletionDate(JSONObject().put("done", "2026-02-30")))
        assertEquals("2026-11-18", wishCompletionDate(JSONObject().put("done", "2026-11-18")))
        assertFalse(wishIsCompleted(JSONObject().put("done", false)))
        assertFalse(wishIsCompleted(JSONObject().put("done", JSONObject.NULL)))
        assertTrue(wishIsCompleted(JSONObject().put("done", "2026-11-18")))
    }

    @Test fun sixMenuCardsRemainReachableAndMonthlyMemoriesAreRemoved() {
        val opened = mutableListOf<Screen>()
        val offsets = mutableListOf<Int>()
        lateinit var scroll: ScrollState
        compose.setContent { DiaryTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                scroll = rememberScrollState()
                Column(Modifier.size(320.dp, 520.dp).verticalScroll(scroll)) {
                    SitesOursMenu { opened += it }
                }
            }
        } }
        val expected = listOf(
            "ours-questions" to Screen.QUESTIONS,
            "ours-wishes" to Screen.WISHES,
            "ours-events" to Screen.EVENTS,
            "ours-album" to Screen.ALBUM,
            "ours-suggestions" to Screen.SUGGESTIONS,
            "ours-profile" to Screen.PROFILE,
        )
        expected.forEach { (tag, _) ->
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
            compose.runOnIdle { offsets += scroll.value }
        }
        compose.runOnIdle {
            assertEquals(expected.map { it.second }, opened)
            assertEquals("Rendered menu order must match the observed navigation order", offsets.sorted(), offsets)
            assertTrue(offsets.last() > offsets.first())
        }
        compose.onNodeWithTag("ours-monthly").assertDoesNotExist()
        compose.onNodeWithText("月度回忆").assertDoesNotExist()
    }

    @Test fun wishCardCountsOnlyPendingItemsAndAlwaysShowsZero() {
        val pending = JSONObject().put("done", false)
        val done = JSONObject().put("done", "2026-11-22")
        val legacyDone = JSONObject().put("done", true)
        val deleted = JSONObject().put("done", false).put("deletedAt", "2026-11-22T00:00:00Z")
        val rows = mutableStateOf(listOf(pending, pending, pending, done, legacyDone, deleted))
        compose.setContent { DiaryTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SitesOursMenu(countPendingWishes(rows.value)) {}
            }
        } }
        fun shows(count: Int) {
            compose.onNodeWithTag("ours-wishes").performScrollTo()
            compose.onNodeWithText("还有 ${count} 件小事等我们完成").assertIsDisplayed()
        }
        shows(3)
        compose.runOnIdle { rows.value = listOf(pending, pending, done, legacyDone, deleted) }
        shows(2)
        compose.runOnIdle { rows.value += JSONObject().put("done", JSONObject.NULL) }
        shows(3)
        compose.runOnIdle { rows.value = listOf(pending, pending, done, legacyDone, deleted) }
        shows(2)
        compose.runOnIdle { rows.value = listOf(done, legacyDone, deleted) }
        shows(0)
    }

    @Test fun observedMenuOrderDoesNotPutLegacyManagementAheadOfSitesDestinations() {
        val expected = listOf("今晚聊什么", "想和你一起做", "特别日子", "纪念册", "我们的足迹", "建议箱", "我的")
        assertEquals(expected, sitesOursLinks.map { it.title })
        assertEquals(expected.size, sitesOursLinks.map { it.screen }.distinct().size)
    }

    @Test fun featureBackActionDoesNotTriggerWhenHeadingIsOnlyRead() {
        var backs = 0
        compose.setContent { DiaryTheme { SitesOursSectionHeader("特别日子") { backs++ } } }
        compose.onNodeWithText("特别日子").assertExists()
        compose.runOnIdle { assertEquals(0, backs) }
        compose.onNodeWithTag("sites-back-ours").performClick()
        compose.runOnIdle { assertEquals(1, backs) }
    }

    @Test fun monthSelectorKeepsItsOwnRangeAndAppliesOnlyOnDatePickerConfirmation() {
        val applied = mutableListOf<String>()
        compose.setContent { DiaryTheme {
            Column(Modifier.width(320.dp)) {
                AlbumFilterControls("month:2026-11", false, { applied += it }, {}, {})
            }
        } }
        compose.onNodeWithTag("album-filters").assertIsDisplayed()
        compose.onNodeWithTag("album-day-filter").assertIsDisplayed()
        compose.onNodeWithTag("album-month-filter").performClick()
        compose.runOnIdle { assertTrue(applied.isEmpty()) }
        compose.onNodeWithTag("album-month-filter-cancel").performClick()
        compose.runOnIdle { assertTrue(applied.isEmpty()) }
        compose.onNodeWithTag("album-month-filter").performClick()
        compose.onNodeWithTag("album-month-filter-confirm").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("month:2026-11"), applied) }
    }

    @Test fun photoRowsUseThreeColumnsAndOldThirdPhotoAnchorStillResolves() {
        val photos = (1..7).map { JSONObject().put("id", "photo-$it") }
        val rows = albumGridRows(photos)
        assertEquals(listOf(3, 3, 1), rows.map { it.size })
        assertEquals(photos.map { it.getString("id") }, rows.flatten().map { it.getString("id") })
        val keys = listOf("sites-brand-header", "header", "group:2026-11-18", "photo:photo-1", "photo:photo-4", "photo:photo-7", "footer")
        assertEquals(3, albumPhotoAnchorIndex(keys, rows.map { row -> row.map { "photo:" + it.getString("id") } }, "photo:photo-3"))
    }

    @Test fun choosingAFullDateDoesNotPopulateTheIndependentYearField() {
        val applied = mutableListOf<String>()
        compose.setContent { DiaryTheme {
            AlbumFilterControls("day:2026-11-18", false, { applied += it }, {}, {})
        } }
        compose.onNodeWithTag("album-filters").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithTag("album-filters").performTextInput("2027")
        compose.runOnIdle { assertEquals(listOf("year:2027"), applied) }
    }

    @Test fun suggestionSupplementRequiresItsExplicitActionAndDoesNotMakeTheBodyClickable() {
        var edits = 0
        val item = JSONObject().put("id", "suggestion:peng:one").put("title", "保留原生功能")
            .put("description", "把操作和照片说明补齐").put("status", "idea").put("authorRole", "peng")
            .put("createdAt", "2026-11-18T08:00:00Z").put("processingNote", "下次一起讨论")
        compose.setContent { DiaryTheme { SitesSuggestionContent(item, actionLabel = "补充说明", onOpen = { edits++ }) } }
        compose.onNodeWithText("保留原生功能").assertHasNoClickAction()
        compose.onNodeWithText("把操作和照片说明补齐").assertIsDisplayed()
        compose.onNodeWithText("待评估").assertIsDisplayed()
        compose.onNodeWithText("处理说明：下次一起讨论").assertIsDisplayed()
        compose.onNodeWithTag("suggestion-edit-suggestion:peng:one").performClick()
        compose.runOnIdle { assertEquals(1, edits) }
    }

    @Test fun suggestionsShowAllFiveReadableStatusesWithDistinctCompletionAtLargeTextSize() {
        val states = listOf(
            Triple("idea", "待评估", "question"), Triple("backlog", "已列入计划", "calendar"),
            Triple("doing", "进行中", "clock-field"), Triple("done", "已完成", "check"),
            Triple("wont_do", "暂不实施", "close"),
        )
        assertEquals("draft", sitesOursLinks.single { it.screen == Screen.SUGGESTIONS }.icon)
        lateinit var nativeView: View
        compose.setContent { DiaryTheme {
            nativeView = LocalView.current
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                Column(Modifier.size(300.dp, 360.dp).verticalScroll(rememberScrollState())) {
                    for ((status, _, _) in states) SitesSuggestionContent(JSONObject()
                        .put("title", "建议 $status").put("status", status)
                        .put("completedAt", if (status == "done") "2026-11-18T08:00:00Z" else JSONObject.NULL))
                    SitesSuggestionContent(JSONObject().put("title", "旧建议").put("status", "done"))
                }
            }
        } }
        for ((_, text, icon) in states) {
            val labels = compose.onAllNodes(hasTestTag("suggestion-current-state") and hasText(text))
            labels[0].performScrollTo().assertIsDisplayed().assertHasNoClickAction()
            compose.onAllNodesWithTag("suggestion-state-icon-$icon", useUnmergedTree = true)[0].assertIsDisplayed()
        }
        fun badgeColor(status: String): Int {
            val bounds = compose.onAllNodesWithTag("suggestion-state-badge-$status")[0]
                .performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val image = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
            return try {
                compose.runOnIdle { nativeView.draw(Canvas(image).apply { translate(-bounds.left, -bounds.top) }) }
                image.getPixel(3, image.height / 2)
            } finally {
                image.recycle()
            }
        }
        assertEquals(DiaryCanvas.toArgb(), badgeColor("doing"))
        assertEquals(DiarySageSoft.toArgb(), badgeColor("done"))
        compose.onNodeWithText("完成时间：2026-11-18 16:00（北京时间）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("完成时间：未知（旧资料未记载）").performScrollTo().assertIsDisplayed()
    }

    @Test fun aPreviouslyBookmarkedSecondPhotoReturnsToItsNewGridRow() {
        val keys = listOf("header", "group:2026-11-18", "photo:a", "photo:c", "footer")
        val photos = listOf(emptyList(), listOf("photo:a", "photo:b"), listOf("photo:c"))
        assertEquals(2, albumPhotoAnchorIndex(keys, photos, "photo:b"))
        assertEquals(2, albumPhotoAnchorIndex(keys, photos, "photo:a"))
        assertEquals(1, albumPhotoAnchorIndex(keys, photos, "group:2026-11-18"))
        assertEquals(-1, albumPhotoAnchorIndex(keys, photos, "photo:missing"))
        assertEquals(-1, albumPhotoAnchorIndex(keys, photos, null))
    }
}
