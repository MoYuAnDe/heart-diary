package cn.heartdiary.m1.lab.preview

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import cn.heartdiary.m1.lab.data.Screen
import org.junit.Assert.*
import kotlin.math.abs

/** Reuses the single offline Activity; installing or restarting another transport is forbidden. */
internal fun verifySitesQuestionHistoryReturn(compose:AndroidComposeTestRule<ActivityScenarioRule<OfflinePreviewActivity>,OfflinePreviewActivity>){
    val repo=checkNotNull(compose.activity.navigator)
    fun drawCurrentFrame(){
        compose.waitForIdle()
        compose.runOnIdle {
            val view=compose.activity.window.decorView
            assertTrue(view.width>0&&view.height>0)
            val bitmap=android.graphics.Bitmap.createBitmap(view.width,view.height,android.graphics.Bitmap.Config.ARGB_8888)
            try{view.draw(android.graphics.Canvas(bitmap))}finally{bitmap.recycle()}
        }
    }
    fun waitForPage(screen:Screen){
        try{
            compose.waitUntil(15_000){
                // The scoped backdrop capture resumes on Dispatchers.Main after
                // the Room write. This host does not run that Android looper
                // merely by advancing Compose's clock while polling a flow.
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                repo.state.value.let{it.screen==screen&&it.phase=="READY"}
            }
        }catch(failed:ComposeTimeoutException){
            val page=repo.state.value
            val historyDates=repo.questions.inlineHistory.value.items.map{it.optString("date")}
            throw AssertionError("Expected $screen READY; actual=${page.screen}/${page.phase}; date=${page.id}; filter=${page.filter}; notice=${page.notice}; historyToday=${repo.questions.inlineHistory.value.today}; historyDates=$historyDates",failed)
        }
        drawCurrentFrame()
    }
    waitForPage(Screen.HOME)
    compose.onNodeWithTag("nav-ours").performClick()
    waitForPage(Screen.OURS)
    compose.onNodeWithTag("ours-questions").performScrollTo().performClick()
    waitForPage(Screen.QUESTIONS)
    compose.waitUntil(15_000){repo.questions.inlineHistoryScope.value==repo.state.value.stamp&&repo.questions.inlineHistory.value.phase=="READY"}

    val answer="【单机回归】补答以前的问题后，保留现在的阅读位置。"
    compose.onNodeWithTag("question-text").performScrollTo().performTextReplacement(answer)
    compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("question-save") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
    compose.onNodeWithTag("question-save").performScrollTo().performClick()
    compose.waitUntil(15_000){repo.questions.state.value.phase=="SAVED"}
    compose.onNodeWithTag("question-answer-0").assertTextEquals(answer)
    compose.onNodeWithTag("question-incomplete").performScrollTo().performClick()
    compose.waitUntil(15_000){repo.questions.inlineHistory.value.let{it.phase=="READY"&&it.incomplete}}
    val historical=repo.questions.inlineHistory.value.items.firstOrNull()?.getString("date")
    assertNotNull("The synthetic fixture must contain a previous unanswered question",historical)
    assertTrue("The selected history row must precede the server's current day",checkNotNull(historical)<repo.questions.inlineHistory.value.today)
    val tag="question-day-"+checkNotNull(historical)
    compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
    val beforeTop=compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
    val beforeLoaded=repo.questions.inlineHistory.value.items.size
    drawCurrentFrame()
    compose.onNodeWithTag(tag).performClick()
    waitForPage(Screen.QUESTION_DAY)
    compose.onNodeWithTag("question-history-surface-close").performClick()
    waitForPage(Screen.QUESTIONS)
    compose.waitUntil(15_000){repo.questions.inlineHistoryScope.value==repo.state.value.stamp&&repo.questions.inlineHistory.value.let{it.phase=="READY"&&it.incomplete&&it.items.size>=beforeLoaded}}
    compose.onNodeWithTag("question-incomplete").assertIsSelected()
    compose.onNodeWithTag("question-answer-0").assertTextEquals(answer)
    compose.waitUntil(15_000){
        runCatching{compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top}.getOrNull()?.let{abs(it-beforeTop)<=8f}==true
    }
    compose.onNodeWithTag(tag).assertIsDisplayed()
    assertTrue("Returning to the visible historical answer must not jump to the heading",repo.state.value.scroll>0)
    compose.onNodeWithTag("nav-home").performClick()
    waitForPage(Screen.HOME)
}
