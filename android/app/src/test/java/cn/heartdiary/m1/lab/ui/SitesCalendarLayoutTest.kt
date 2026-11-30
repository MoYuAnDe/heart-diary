package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.DiaryDayMarks
import cn.heartdiary.m1.lab.data.DiaryMarksRead
import cn.heartdiary.m1.lab.data.StoryDayRead
import java.time.LocalDate
import java.time.YearMonth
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
class SitesCalendarLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun calendarRendersEveryLeapDayAndOnlyTheChosenDayIsSelected() {
        val chosen = mutableStateOf(LocalDate.parse("2024-02-28"))
        val count = mapOf(LocalDate.parse("2024-02-29") to 2L)
        var previousMonth: YearMonth? = null
        compose.setContent { DiaryTheme {
            Box(Modifier.width(360.dp)) {
                SitesCalendarGrid(YearMonth.parse("2024-02"), chosen.value,
                    DiaryMarksRead(DiaryDayMarks(count.keys, 0), dayCounts = count, entryCount = 2),
                    { previousMonth = it }, { chosen.value = it }, {})
            }
        } }
        compose.onNodeWithTag("calendar-day-2024-02-28").assertIsSelected()
        compose.onNodeWithTag("calendar-day-2024-02-29").assertIsNotSelected().performClick()
        compose.onNodeWithTag("calendar-day-2024-02-29").assertIsSelected()
        compose.onNodeWithTag("calendar-day-2024-02-28").assertIsNotSelected()
        compose.onNodeWithTag("calendar-mark-2024-02-29-0", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("calendar-mark-2024-02-29-1", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("calendar-day-2024-02-30").assertDoesNotExist()
        compose.onNodeWithTag("calendar-prev-month").performClick()
        compose.runOnIdle { assertEquals(YearMonth.parse("2024-01"), previousMonth) }
        compose.onNodeWithTag("story-month-select").performClick()
        compose.onNodeWithTag("story-month-year-prev").performClick()
        compose.onNodeWithTag("story-month-option-2").performClick()
        compose.runOnIdle { assertEquals(YearMonth.parse("2023-02"), previousMonth) }
    }

    @Test fun aFailedMarkerReadOffersRetryWithoutClaimingZeroEntries() {
        var attempts = 0
        compose.setContent { DiaryTheme {
            SitesCalendarGrid(YearMonth.parse("2024-02"), LocalDate.parse("2024-02-29"),
                DiaryMarksRead(failed = true), {}, {}, { attempts++ }, Modifier.width(360.dp))
        } }
        compose.onNodeWithTag("calendar-entry-count").assertDoesNotExist()
        compose.onNodeWithTag("calendar-marker-retry").performClick()
        compose.runOnIdle { assertEquals(1, attempts) }
    }

    @Test fun monthPickerChangesSelectionOnlyAfterAChosenMonth() {
        var selected: YearMonth? = null
        compose.setContent { DiaryTheme { SitesMonthControl(YearMonth.parse("2024-12"), { selected = it }) } }
        compose.onNodeWithTag("story-month-select").performClick()
        compose.onNodeWithTag("story-month-year-next").performClick()
        compose.runOnIdle { assertNull(selected) }
        compose.onNodeWithTag("story-month-option-2").performClick()
        compose.runOnIdle { assertEquals(YearMonth.parse("2025-02"), selected) }
    }

    @Test fun daySummaryOffersBothShortcutsBeforeTheSelectedDayFinishesLoading() {
        val read = mutableStateOf<StoryDayRead?>(null)
        val question = mutableStateOf(CalendarQuestionRead())
        val opening = mutableStateOf<CalendarDaySection?>(null)
        compose.setContent { DiaryTheme {
            SitesCalendarDaySummary(LocalDate.parse("2024-02-29"), read.value, question.value,
                showQuestion = true, opening = opening.value, onOpen = { opening.value = it }, onRetry = {})
        } }

        val openingState = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "正在定位")
        compose.onNodeWithText("小纸条", substring = true).assertHasClickAction().assertIsEnabled().performClick().assert(openingState)
        compose.onNodeWithText("问答", substring = true).assertHasClickAction().assertIsEnabled().performClick().assert(openingState)
        compose.onNodeWithText("小纸条", substring = true).assert(!openingState)
        compose.runOnIdle {
            read.value = StoryDayRead(moods = emptyList(), notes = emptyList())
            question.value = CalendarQuestionRead(loading = false)
            opening.value = null
        }
        compose.onNodeWithText("小纸条  0").assertHasClickAction().assertIsEnabled()
        compose.onNodeWithText("问答  0").assertHasClickAction().assertIsEnabled()
    }

    @Test fun passiveQuestionProjectionRejectsTheWrongDayAndDoesNotExposeAnswers() {
        val answerBody = JSONObject().put("0", JSONObject().put("text", "synthetic private answer"))
        val question = JSONObject().put("id", "day:2024-02-29").put("date", "2024-02-29")
            .put("question", "合成问题").put("answered", JSONArray(listOf(true, false))).put("answers", answerBody)
        val body = JSONObject().put("today", "2024-03-01").put("day", question)
        val summary = checkNotNull(calendarQuestionSummary(body, "2024-02-29"))
        assertEquals("合成问题", summary.question)
        assertEquals(listOf(true, false), summary.answered)
        assertFalse(summary.toString().contains("synthetic private answer"))
        var rejected = false
        try { calendarQuestionSummary(body, "2024-02-28") } catch (_: IllegalStateException) { rejected = true }
        assertTrue(rejected)
        assertNull(calendarQuestionSummary(JSONObject().put("today", "2024-03-01").put("day", JSONObject.NULL), "2024-02-29"))
    }
}
