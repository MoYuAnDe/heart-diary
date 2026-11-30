package cn.heartdiary.m1.lab.preview

import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReading
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import cn.heartdiary.m1.lab.data.notePath
import cn.heartdiary.m1.lab.sync.LabApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs

/** Extends the single real offline launch; no second Application or transport. */
internal fun verifySitesCalendarReadOnly(compose: AndroidComposeTestRule<*, OfflinePreviewActivity>) {
    val repo = checkNotNull(compose.activity.navigator)
    val today = StoryReadingPolicy.today().toString()
    val noteId = "note:peng:${UUID.randomUUID()}"
    val noteText = (1..12).joinToString("\n") { "日历里已保存的第 $it 行。" }
    val answer = "【日历回归】在当天卡片内回看这份已保存的答案。"
    val backend = OfflinePreviewBackend(compose.activity)
    fun put(path: String, payload: JSONObject, revision: Long? = null) {
        val wire = JSONObject().put("operationId", UUID.randomUUID().toString())
            .put("deviceId", "ui-preview-device").put("datasetEpoch", "ui-preview-epoch")
            .put("expectedRevision", revision ?: JSONObject.NULL).put("payload", payload)
        runBlocking { assertEquals(200, LabApi().call("PUT", path, "c".repeat(64), wire.toString()).status) }
    }
    fun ready(screen: Screen) {
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            repo.state.value.let { it.screen == screen && it.phase == "READY" && !it.busy }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            try { view.draw(android.graphics.Canvas(bitmap)) } finally { bitmap.recycle() }
        }
    }
    put(notePath(noteId), JSONObject().put("noteId", noteId).put("content", noteText)
        .put("businessDate", today).put("stickerId", JSONObject.NULL))
    val existing = backend.request("GET", "/api/v2/questions?date=$today").body.getJSONObject("day")
    put("/api/v2/question-answers", JSONObject().put("assignmentId", existing.getString("id"))
        .put("date", today).put("text", answer), existing.optLong("ownRevision").takeIf { it > 0 })
    fun selectDate(date: String) {
        val origin = checkNotNull(repo.state.value.stamp)
        compose.runOnIdle { CoroutineScope(AndroidUiDispatcher.Main).launch {
            repo.go(origin, Screen.STORIES, reading = StoryReading(calendar = true, day = date, timelineDay = date))
        } }
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            repo.state.value.reading.timelineDay == date
        }
        ready(Screen.STORIES)
    }
    fun jump(tag: String) {
        compose.onNodeWithTag("stories-list").performScrollToKey("story-context")
        compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
    }
    fun waitForDisplayed(node: SemanticsNodeInteraction) {
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            node.isDisplayed()
        }
    }

    val emptyNoteDay = LocalDate.parse(today).minusYears(4).toString()
    selectDate(emptyNoteDay)
    jump("calendar-notes-shortcut")
    waitForDisplayed(compose.onNodeWithText("这一天没有小纸条。"))
    jump("calendar-question-shortcut")
    val unanswered = compose.onNodeWithTag("calendar-question-answer")
    waitForDisplayed(unanswered)
    val answerTop = unanswered.fetchSemanticsNode().boundsInRoot.top
    val scrollBefore = repo.state.value.let { it.storyAnchor to it.scroll }
    unanswered.performClick()
    ready(Screen.QUESTION_DAY)
    assertEquals(emptyNoteDay, repo.state.value.id)
    compose.onNodeWithTag("question-history-surface-close").performClick()
    ready(Screen.STORIES)
    assertEquals(emptyNoteDay, repo.state.value.reading.timelineDay)
    try {
        compose.waitUntil(15_000) {
            ShadowLooper.idleMainLooper()
            runCatching { abs(unanswered.fetchSemanticsNode().boundsInRoot.top - answerTop) <= 8f }.getOrDefault(false)
        }
    } catch (timeout: ComposeTimeoutException) {
        val actualTop = runCatching { unanswered.fetchSemanticsNode().boundsInRoot.top }.getOrNull()
        val scrollAfter = repo.state.value.let { it.storyAnchor to it.scroll }
        throw AssertionError("Calendar question position changed from $answerTop ($scrollBefore) to $actualTop ($scrollAfter)", timeout)
    }
    unanswered.assertIsDisplayed()

    val nextDay = LocalDate.parse(emptyNoteDay).let { it.withDayOfMonth(if (it.dayOfMonth == 1) 2 else 1) }
    compose.onNodeWithTag("stories-list").performScrollToKey("story-calendar")
    val selectNextDay = compose.onNodeWithTag("calendar-day-$nextDay").fetchSemanticsNode().config[SemanticsActions.OnClick].action
    compose.onNodeWithTag("stories-list").performScrollToKey("story-context")
    val openOldQuestion = compose.onNodeWithTag("calendar-question-shortcut").fetchSemanticsNode().config[SemanticsActions.OnClick].action
    compose.runOnIdle {
        assertTrue(checkNotNull(openOldQuestion).invoke())
        assertTrue(checkNotNull(selectNextDay).invoke())
    }
    compose.waitUntil(15_000) {
        ShadowLooper.idleMainLooper()
        repo.state.value.reading.timelineDay == nextDay.toString()
    }
    ready(Screen.STORIES)
    compose.onNodeWithTag("calendar-day-$nextDay").assertIsSelected().assertIsDisplayed()

    selectDate(today)
    val calendar = checkNotNull(repo.state.value.stamp)
    val before = repo.state.value.reading
    val failures = mutableListOf<String>()
    // The published note is visible, but even the author must have no calendar edit affordance.
    jump("calendar-notes-shortcut")
    waitForDisplayed(compose.onNodeWithTag("story-note-body-$noteId"))
    if (compose.onAllNodesWithTag("story-note-edit-$noteId").fetchSemanticsNodes().isNotEmpty()) failures += "Calendar notes expose an edit action"
    compose.onNodeWithTag("story-note-body-$noteId").assertTextEquals(noteText)
    compose.onNodeWithTag("story-note-expand-$noteId").performScrollTo().performClick()
    compose.onNodeWithTag("story-note-body-$noteId").assertTextEquals(noteText)
    compose.onNodeWithTag("stories-list").performScrollToKey("story-context")
    val openNotes = compose.onNodeWithTag("calendar-notes-shortcut").fetchSemanticsNode().config[SemanticsActions.OnClick].action
    val openQuestion = compose.onNodeWithTag("calendar-question-shortcut").fetchSemanticsNode().config[SemanticsActions.OnClick].action
    compose.runOnIdle {
        assertTrue(checkNotNull(openNotes).invoke())
        assertTrue(checkNotNull(openQuestion).invoke())
    }
    val questionOpen = compose.onNodeWithTag("calendar-question-open")
    waitForDisplayed(questionOpen)
    questionOpen.performClick()
    compose.waitUntil(15_000) {
        ShadowLooper.idleMainLooper()
        repo.state.value.screen != Screen.STORIES || compose.onAllNodesWithText(answer).fetchSemanticsNodes().isNotEmpty()
    }
    if (repo.state.value.screen != Screen.STORIES) failures += "Opening historical answers navigated to ${repo.state.value.screen}"
    assertTrue(failures.joinToString("; "), failures.isEmpty())
    assertEquals(calendar, repo.state.value.stamp)
    assertEquals(before, repo.state.value.reading)
    compose.onNodeWithTag("calendar-question-answer-0").assertTextEquals(answer)
    compose.onNodeWithTag("question-history-surface").assertDoesNotExist()
    compose.onNodeWithTag("question-text").assertDoesNotExist()
    compose.onNodeWithTag("note-text").assertDoesNotExist()
    compose.onNodeWithTag("calendar-question-open").performScrollTo().performClick()
    compose.onNodeWithTag("calendar-question-answer-0").assertDoesNotExist()
    assertEquals(calendar, repo.state.value.stamp)
    compose.onNodeWithTag("calendar-question-open").performClick()
    compose.onNodeWithTag("calendar-question-answer-0").assertTextEquals(answer)
    assertEquals(Screen.STORIES, repo.state.value.screen)
    assertTrue(repo.state.value.reading.calendar)
    assertEquals(calendar, repo.state.value.stamp)
    // Leave the real calendar expanded for the launcher's capture evidence.
    compose.onNodeWithTag("calendar-question").performScrollTo()
    compose.onNodeWithTag("calendar-question-answer-0").assertIsDisplayed()
    ready(Screen.STORIES)
}
