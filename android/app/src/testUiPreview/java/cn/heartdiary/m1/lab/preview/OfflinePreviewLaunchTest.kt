package cn.heartdiary.m1.lab.preview

import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.CommentFormRuntimeProbe
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import java.security.Security
import java.time.YearMonth
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = OfflinePreviewApplication::class, qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflinePreviewLaunchTest {
    private val captureRecords = mutableListOf<JSONObject>()
    private val destinations = linkedMapOf("nav-home" to "首页", "nav-stories" to "故事", "nav-calendar" to "日历", "nav-ours" to "我们的")
    @get:Rule(order = 0) val keys = object : ExternalResource() {
        override fun before() {
            Security.addProvider(PreviewHostKeyStore())
            val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            try { androidx.work.WorkManager.getInstance(app) }
            catch (missing: IllegalStateException) {
                // The host runner does not execute this merged startup provider.
                // Initialize the same real scheduler, not a fake submission ACK.
                println("Host WorkManager initialization prerequisite: ${missing.message}")
                androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
            }
        }
        override fun after() { CommentFormRuntimeProbe.beforePersist=null;Security.removeProvider("AndroidKeyStore"); PreviewHostKeyStore.keys.clear() }
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<OfflinePreviewActivity>()

    private fun openHomeInlineComment(entry: String) {
        compose.onNodeWithTag("home-entry-$entry").performScrollTo().assertIsDisplayed()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("story-comment-compose-$entry").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("story-comment-compose-$entry").performScrollTo().performClick()
    }

    private fun verifyNewEntryWaitsForLastInlineCommentInputAndDoesNotPublishIt() {
        waitForPage(Screen.HOME, 15_000)
        if (compose.onAllNodesWithText("开始对照").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("开始对照").performClick()
        val repo=checkNotNull(compose.activity.navigator)
        val p=checkNotNull(repo.state.value.stamp)
        // The shared comments map must pause background imports even before a specific card opens.
        assertFalse(repo.engine.privateDraftEditorAllows(p.scope,"comments","unopened-local-comment"))
        // A journal published earlier in this test can be newer than the 18:30 seed.
        val entry=previewRows("/api/v2/home","entries").first().getString("id")
        openHomeInlineComment(entry)
        val session=repo.comments.inline(p,entry){true}
        val entered=CompletableDeferred<Unit>()
        val release=CompletableDeferred<Unit>()
        val draft="【单机回归】尚未保存完，就点了新增。"
        CommentFormRuntimeProbe.beforePersist={entered.complete(Unit);release.await()}
        try {
            compose.onNodeWithTag("story-comment-text-$entry").performScrollTo().performTextInput(draft)
            compose.waitUntil(10_000) { entered.isCompleted }
            compose.onNodeWithTag("nav-create").performClick()
            compose.waitUntil(10_000) { session.state.value.leaving||!repo.current(p) }
            assertEquals("Create must wait on the original page until the visible comment is durable",Screen.HOME,repo.state.value.screen)
            assertTrue("The original media/page scope must still be current",repo.current(p))
            release.complete(Unit)
            waitForPage(Screen.EDITOR,15_000)
            compose.onNodeWithTag("editor-close").performClick()
            waitForPage(Screen.HOME)
            openHomeInlineComment(entry)
            compose.onNodeWithTag("story-comment-text-$entry").performScrollTo().assertTextEquals(draft)
            assertFalse("Leaving only saves a private draft",previewRows("/api/v2/entries/$entry/comments","comments").any{it.optString("content")==draft})
        } finally {
            CommentFormRuntimeProbe.beforePersist=null
            release.complete(Unit)
        }
    }

    private fun verifyStoriesRestoreTheirViewportAfterCalendarAndReselectInPlace() {
        compose.onNodeWithTag("nav-home").performClick()
        waitForPage(Screen.HOME, 15_000)
        val repo = checkNotNull(compose.activity.navigator)
        compose.onNodeWithTag("nav-stories").performClick()
        waitForPage(Screen.STORIES, 15_000)
        val stories = compose.onNodeWithTag("stories-list")
        fun scrollIndex() = stories.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        stories.performScrollToIndex(2)
        compose.waitUntil(10_000) { scrollIndex() >= 1f }

        compose.onNodeWithTag("nav-calendar").performClick()
        compose.waitUntil(15_000) { repo.state.value.let { it.reading.calendar && it.phase == "READY" } }
        compose.onNodeWithTag("nav-stories").performClick()
        compose.waitUntil(15_000) { repo.state.value.let { !it.reading.calendar && it.phase == "READY" } }
        compose.waitUntil(10_000) { scrollIndex() >= 1f }
        val restored = checkNotNull(repo.state.value.stamp)

        compose.onNodeWithTag("nav-stories").performClick()
        compose.waitUntil(10_000) { scrollIndex() == 0f }
        assertEquals(restored, repo.state.value.stamp)
    }

    @Test fun realOfflineLauncherOpensHomeAndNavigatesWithoutServerBinding() {
        resetCaptures()
        waitForPage(Screen.HOME, 15_000)
        if (compose.onAllNodesWithText("开始对照").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("开始对照").performClick()
        assertDestinationSelected("nav-home")
        for ((tag, label) in destinations) {
            compose.onNodeWithTag(tag).assertHasClickAction().assertContentDescriptionEquals(label)
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        }
        compose.onNodeWithTag("nav-create").assertIsDisplayed().assertHasClickAction()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
        compose.waitUntil(10_000) { compose.activity.navigator?.moods?.home?.value?.phase == "READY" }
        compose.waitUntil(10_000) { compose.activity.navigator?.questions?.home?.value?.phase == "READY" }
        capture("offline-preview-home.png", "home-greeting")
        compose.onNodeWithTag("home-questions").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("sites-brand-header").assertIsNotDisplayed()
        capture("offline-preview-home-lower.png", "home-questions")
        val scrolledHomeNonce=checkNotNull(compose.activity.navigator).state.value.stamp?.nonce
        compose.onNodeWithTag("nav-home").performClick()
        compose.waitUntil(10_000){compose.activity.navigator?.state?.value?.let{it.screen==Screen.HOME&&it.phase=="READY"&&it.stamp?.nonce==scrolledHomeNonce&&it.tabReselection==1L&&it.scroll==0}==true}
        compose.onNodeWithTag("sites-brand-header").assertIsDisplayed()


        // Real inline comments stay on the reading page and persist through the scoped repository.
        val inlineEntry = "preview-entry-1"
        openHomeInlineComment(inlineEntry)
        val commentText = "【单机测试】直接在日记下面留言，仍留在首页。"
        compose.onNodeWithTag("story-comment-text-$inlineEntry").performScrollTo().performTextInput(commentText)
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("story-comment-send-$inlineEntry") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("story-comment-send-$inlineEntry").performScrollTo().performClick()
        try {
            compose.waitUntil(15_000) {
                val rows=OfflinePreviewBackend(compose.activity).request("GET", "/api/v2/entries/$inlineEntry/comments").body.optJSONArray("comments")
                rows!=null&&(0 until rows.length()).any{rows.getJSONObject(it).optString("content")==commentText}
            }
        } catch (timeout: ComposeTimeoutException) {
            val navigator=checkNotNull(compose.activity.navigator)
            val stamp=checkNotNull(navigator.state.value.stamp)
            val session=navigator.comments.inline(stamp,inlineEntry){true}
            fun status():String {
                val form=session.state.value
                val rows=OfflinePreviewBackend(compose.activity).request("GET", "/api/v2/entries/$inlineEntry/comments").body.optJSONArray("comments")
                val saved=rows!=null&&(0 until rows.length()).any{rows.getJSONObject(it).optString("content")==commentText}
                return "page=${navigator.state.value.screen}/${navigator.state.value.phase}, comment=${form.phase}, pending=${form.pending}, leaving=${form.leaving}, textLength=${form.text.length}, frozen=${form.frozen!=null}, message=${form.message}, saved=$saved"
            }
            val before=status()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            compose.waitForIdle()
            throw AssertionError("Inline comment save timed out; beforeMainDrain=[$before]; afterMainDrain=[${status()}]",timeout)
        }
        val inlineRepo=checkNotNull(compose.activity.navigator)
        val inlineStamp=checkNotNull(inlineRepo.state.value.stamp)
        val inlineSession=inlineRepo.comments.inline(inlineStamp,inlineEntry){true}
        compose.waitUntil(15_000) {
            inlineSession.detail.value.let { detail ->
                detail.phase == "READY" && detail.rows.any { it.optString("content") == commentText }
            } && inlineSession.state.value.let { form ->
                form.phase == "EDIT" && !form.pending && form.text.isBlank()
            }
        }
        compose.onNodeWithTag("story-comment-text-$inlineEntry")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithText(commentText).performScrollTo().assertIsDisplayed()
        assertEquals(Screen.HOME,compose.activity.navigator?.state?.value?.screen)
        capture("offline-preview-inline-comments.png", "story-comments-$inlineEntry")

        // Stories owns a month/favorite query; Calendar owns an independent month/day query.
        compose.onNodeWithTag("nav-stories").performClick()
        waitForReading(calendar = false)
        waitForStoryRows()
        assertDestinationSelected("nav-stories")
        compose.onNodeWithText("我们的故事").assertIsDisplayed()
        compose.onNodeWithTag("story-month-select").assertIsDisplayed()
        compose.onNodeWithTag("sites-calendar").assertDoesNotExist()
        val storyMonth = checkNotNull(compose.activity.navigator?.state?.value?.reading?.month)
        capture("offline-preview-story.png", "stories-list")
        compose.onNodeWithTag("story-favorites").performClick()
        compose.waitUntil(10_000) { compose.activity.navigator?.state?.value?.reading?.favoritesOnly == true }
        waitForStoryRows()
        compose.onNodeWithTag("story-favorites").assertIsSelected()

        compose.onNodeWithTag("nav-calendar").performClick()
        waitForReading(calendar = true)
        assertDestinationSelected("nav-calendar")
        assertFalse(checkNotNull(compose.activity.navigator).state.value.reading.favoritesOnly)
        val calendarMonth = YearMonth.parse(checkNotNull(compose.activity.navigator?.state?.value?.reading?.month))
        waitForCalendarMarks(calendarMonth)
        compose.onNodeWithTag("sites-calendar").performScrollTo().assertIsDisplayed()
        for (number in 1..calendarMonth.lengthOfMonth())
            compose.onNodeWithTag("calendar-day-${calendarMonth.atDay(number)}").assertExists()
        compose.onNodeWithTag("calendar-day-${calendarMonth.atDay(1)}").assertIsDisplayed()
        compose.onNodeWithTag("calendar-day-${calendarMonth.atEndOfMonth()}").assertIsDisplayed()
        compose.onNodeWithTag("calendar-entry-count").assertExists()
        capture("offline-preview-calendar.png", "sites-calendar")

        compose.onNodeWithTag("calendar-prev-month").performClick()
        val previousMonth = calendarMonth.minusMonths(1)
        waitForReading(calendar = true, month = previousMonth.toString())
        val calendarDay = previousMonth.atDay(1)
        compose.onNodeWithTag("calendar-day-$calendarDay").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.activity.navigator?.state?.value?.reading?.timelineDay == calendarDay.toString() }
        // Choosing a day creates a new page before its content is READY. Wait for
        // the real calendar to return before asserting the selected date node.
        waitForReading(calendar = true, month = previousMonth.toString())
        compose.onNodeWithTag("calendar-day-$calendarDay").assertIsSelected()
        compose.onNodeWithTag("nav-stories").performClick()
        waitForReading(calendar = false, month = storyMonth)
        assertDestinationSelected("nav-stories")
        compose.onNodeWithTag("story-favorites").assertIsSelected()
        assertNull(checkNotNull(compose.activity.navigator).state.value.reading.day)
        compose.onNodeWithTag("sites-calendar").assertDoesNotExist()
        compose.onNodeWithTag("nav-calendar").performClick()
        waitForReading(calendar = true, month = previousMonth.toString())
        assertDestinationSelected("nav-calendar")
        assertEquals(calendarDay.toString(), checkNotNull(compose.activity.navigator).state.value.reading.day)
        assertFalse(checkNotNull(compose.activity.navigator).state.value.reading.favoritesOnly)
        // Central + means today; the dated calendar action means the selected day.
        compose.onNodeWithTag("nav-create").performClick()
        waitForPage(Screen.EDITOR)
        compose.onNodeWithTag("sites-page-backdrop-STORIES").assertExists()
        assertEquals(cn.heartdiary.m1.lab.data.StoryReadingPolicy.today().toString(),compose.activity.navigator?.state?.value?.editor?.fields?.optString("date"))
        compose.onNodeWithTag("editor-close").performClick()
        waitForReading(calendar=true,month=previousMonth.toString())
        assertEquals(calendarDay.toString(),compose.activity.navigator?.state?.value?.reading?.day)
        compose.onNodeWithTag("stories-list").performScrollToKey("story-calendar-diaries")
        compose.onNodeWithTag("calendar-new-entry").performScrollTo().performClick()
        waitForPage(Screen.EDITOR)
        assertEquals(calendarDay.toString(),compose.activity.navigator?.state?.value?.editor?.fields?.optString("date"))
        compose.onNodeWithTag("editor-close").performClick()
        waitForReading(calendar=true,month=previousMonth.toString())

        compose.onNodeWithTag("nav-ours").performClick()
        waitForPage(Screen.OURS)
        assertDestinationSelected("nav-ours")
        capture("offline-preview-ours.png", "ours-couple")
        compose.onNodeWithTag("ours-wishes").performScrollTo().performClick()
        waitForPage(Screen.WISHES)
        assertDestinationSelected("nav-ours")
        compose.onNodeWithTag("wish-new").performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.waitUntil(10_000) { compose.activity.navigator?.let{it.wishes.inlineScope.value==it.state.value.stamp&&it.wishes.inlineComposer.value.id.isNotBlank()}==true }
        capture("offline-preview-wishes.png", "wish-new-prompt")
        val wishText="【单机测试】一起完成一件小事"
        compose.onNodeWithTag("wish-new-prompt").performTextInput(wishText)
        compose.waitUntil(10_000) { compose.activity.navigator?.wishes?.inlineComposer?.value?.let{!it.pending&&it.text==wishText}==true }
        compose.onNodeWithTag("wish-new").assertIsEnabled().performClick()
        compose.waitUntil(15_000) { previewRows("/api/v2/wishes","wishes").any{it.optString("text")==wishText} }
        val createdWish=previewRows("/api/v2/wishes","wishes").single{it.optString("text")==wishText}.getString("id")
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("wish-complete-$createdWish").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("wish-complete-$createdWish").performScrollTo().performClick()
        compose.waitUntil(15_000) { previewRows("/api/v2/wishes","wishes").single{it.getString("id")==createdWish}.let{!it.isNull("done")} }
        compose.waitUntil(10_000) {
            compose.activity.navigator?.let { navigator ->
                val page = navigator.state.value
                page.screen == Screen.WISHES && page.phase == "READY" && !page.busy &&
                    navigator.wishes.inlineOperation.value.phase == "SAVED" &&
                    page.rows.any { it.optString("id") == createdWish && !it.isNull("done") }
            } == true
        }
        compose.onNodeWithTag("wish-edit-$createdWish").performScrollTo().performClick()
        compose.onNodeWithTag("wish-undo-$createdWish").performClick()
        compose.waitUntil(15_000) { previewRows("/api/v2/wishes","wishes").single{it.getString("id")==createdWish}.isNull("done") }
        assertEquals(Screen.WISHES,compose.activity.navigator?.state?.value?.screen)
        compose.onNodeWithTag("sites-back-ours").performScrollTo().performClick()
        waitForPage(Screen.OURS)
        compose.onNodeWithTag("ours-album").performScrollTo().performClick()
        waitForPage(Screen.ALBUM)
        assertDestinationSelected("nav-ours")
        compose.onNodeWithTag("album-add").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("sites-back-ours").performScrollTo().performClick()
        waitForPage(Screen.OURS)

        // The retired feature is absent, while My is a real page with independently saved fields.
        compose.onNodeWithTag("ours-monthly").assertDoesNotExist()
        compose.onNodeWithTag("ours-profile").performScrollTo().performClick()
        waitForPage(Screen.PROFILE)
        compose.onNodeWithTag("profile-name").performScrollTo().assertIsDisplayed()
        capture("offline-preview-profile.png","profile-panel")
        val nickname="本机测试昵称"
        compose.onNodeWithTag("profile-name").performTextReplacement(nickname)
        compose.waitUntil(10_000) { compose.activity.navigator?.couple?.state?.value?.let{it.name==nickname&&!it.pending}==true }
        compose.onNodeWithTag("profile-save").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(15_000) { compose.activity.navigator?.couple?.state?.value?.let{it.phase=="SAVED"&&it.publishedName==nickname}==true }
        assertEquals(nickname,previewRows("/api/v2/couple","profiles").single{it.getString("role")=="peng"}.getString("name"))
        compose.onNodeWithTag("sites-back-ours").performScrollTo().performClick()
        waitForPage(Screen.OURS)
        compose.onNodeWithTag("ours-questions").performScrollTo().performClick()
        waitForPage(Screen.QUESTIONS)
        compose.waitUntil(10_000) { compose.activity.navigator?.questions?.inlineHistory?.value?.phase=="READY" }
        compose.onNodeWithTag("question-inline-history").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("question-text").assertExists()
        capture("offline-preview-question-history.png","question-inline-history")
        val yesterday=cn.heartdiary.m1.lab.data.StoryReadingPolicy.today().minusDays(1).toString()
        compose.onNodeWithTag("question-day-$yesterday").performScrollTo().performClick()
        waitForPage(Screen.QUESTION_DAY)
        compose.onNodeWithTag("question-history-surface").assertIsDisplayed()
        compose.onNodeWithTag("sites-bottom-navigation").assertDoesNotExist()
        compose.onNodeWithTag("question-history-surface-close").performClick()
        waitForPage(Screen.QUESTIONS)
        compose.onNodeWithTag("sites-back-ours").performScrollTo().performClick()
        waitForPage(Screen.OURS)
        compose.onNodeWithTag("sites-brand-header").performScrollTo()
        compose.onNodeWithTag("top-notifications").performClick()
        waitForPage(Screen.NOTIFICATIONS)
        compose.onNodeWithTag("notifications-sheet").assertIsDisplayed()
        compose.onNodeWithTag("sites-bottom-navigation").assertDoesNotExist()
        compose.onNodeWithTag("notifications-all").performClick()
        compose.waitUntil(10_000) {
            compose.activity.navigator?.state?.value?.let {
                it.screen == Screen.NOTIFICATIONS && it.phase == "READY" && !it.busy && it.filter == "all"
            } == true
        }
        compose.onNodeWithTag("notifications-all").assertIsSelected()
        compose.onNodeWithTag("sites-page-backdrop-OURS").assertExists()
        capture("offline-preview-notifications.png","notifications-sheet")
        compose.onNodeWithTag("notification-row-preview-notification-entry-comment").performScrollTo().performClick()
        waitForPage(Screen.DETAIL)
        assertEquals("preview-entry-1",compose.activity.navigator?.state?.value?.id)
        compose.onNodeWithTag("sites-page-backdrop-OURS").assertExists()
        compose.onNodeWithTag("notifications-back").assertIsDisplayed()
        compose.onNodeWithTag("detail-body").assertExists()
        capture("offline-preview-notification-entry.png","notifications-sheet")
        compose.onNodeWithTag("notifications-back").performClick()
        waitForPage(Screen.NOTIFICATIONS)
        compose.onNodeWithTag("notifications-all").assertIsSelected()
        compose.onNodeWithTag("notification-row-preview-notification-note").performScrollTo().performClick()
        waitForPage(Screen.NOTE_EDITOR)
        assertEquals("note:ping:preview-1",compose.activity.navigator?.state?.value?.id)
        compose.onNodeWithTag("sites-page-backdrop-OURS").assertExists()
        compose.waitForIdle()
        assertEquals("Read-only targets stay visible after loading",Screen.NOTE_EDITOR,compose.activity.navigator?.state?.value?.screen)
        capture("offline-preview-notification-note.png","notifications-sheet")
        // X closes the whole notification layer directly, not just its selected target.
        compose.onNodeWithTag("notifications-sheet-close").performClick()
        waitForPage(Screen.OURS)

        compose.onNodeWithTag("nav-home").performClick()
        waitForPage(Screen.HOME)
        assertDestinationSelected("nav-home")
        compose.onNodeWithTag("nav-create").performClick()
        waitForPage(Screen.EDITOR)
        compose.onNodeWithTag("sites-entry-sheet").assertIsDisplayed()
        compose.onNodeWithTag("sites-bottom-navigation").assertDoesNotExist()
        val entryId = checkNotNull(compose.activity.navigator?.state?.value?.id)
        val text = "这是通过实际编辑器保存的单机测试文字。"
        compose.onNodeWithTag("editor-text").performTextInput(text)
        // Close immediately after typing: the real navigator must flush pending local input.
        // Do not wait for formPending=false first, which would bypass the dismissal risk.
        compose.onNodeWithTag("editor-close").performClick()
        compose.waitUntil(10_000){compose.onAllNodesWithTag("sites-draft-close-dialog").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("sites-draft-close-dialog").assertIsDisplayed()
        compose.onNodeWithTag("sites-draft-continue").performClick()
        compose.onNodeWithTag("editor-text").assertTextEquals(text)
        compose.onNodeWithTag("editor-close").performClick()
        compose.waitUntil(10_000){compose.onAllNodesWithTag("sites-draft-later").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("sites-draft-later").assertTextEquals("保留草稿并退出").performClick()
        waitForPage(Screen.HOME)
        assertEquals("Closing a draft must not publish it", 404,
            OfflinePreviewBackend(compose.activity).request("GET", "/api/v2/entries/$entryId").status)
        compose.waitUntil(10_000) {
            compose.activity.navigator?.state?.value?.homeDrafts?.any {
                it.optString("id") == entryId && it.optString("text") == text
            } == true
        }
        // Cached Home drafts can appear before the previous close decision finishes.
        compose.waitUntil(10_000) {
            compose.activity.navigator?.state?.value?.busy == false &&
                compose.onAllNodesWithTag("sites-draft-close-dialog").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("nav-create").performClick()
        compose.waitUntil(10_000){compose.onAllNodesWithTag("sites-draft-restart").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("sites-draft-restart").assertTextEquals("丢弃草稿并新建")
        compose.onNodeWithTag("sites-draft-cancel").performClick()
        compose.onNodeWithTag("home-continue").performScrollTo().performClick()
        waitForPage(Screen.EDITOR)
        assertEquals("Resume must reopen the same private draft", entryId, compose.activity.navigator?.state?.value?.id)
        compose.waitUntil(10_000) { compose.activity.navigator?.state?.value?.let { !it.formPending && it.editor?.fields?.optString("text") == text } == true }
        compose.onNodeWithTag("editor-text").assertTextEquals(text)
        compose.onNodeWithTag("editor-close").assertIsDisplayed()
        compose.onNodeWithTag("submit").assertIsDisplayed()
        capture("offline-preview-editor.png", "sites-entry-sheet")
        compose.onNodeWithTag("submit").assertIsEnabled().performClick()
        try {
            waitForPage(Screen.HOME, 15_000)
        } catch (timeout: ComposeTimeoutException) {
            val page = compose.activity.navigator?.state?.value
            println("Preview submit diagnostic: screen=${page?.screen}, phase=${page?.phase}, busy=${page?.busy}, pending=${page?.formPending}, notice=${page?.notice}, operation=${page?.editor?.operation}, localRevision=${page?.editor?.row?.localRevision}, lastAck=${page?.editor?.row?.lastAckRevision}")
            println("Preview backend record status: " + OfflinePreviewBackend(compose.activity).request("GET", "/api/v2/entries/$entryId").status)
            println(compose.onRoot().printToString())
            runCatching { capture("offline-preview-submit-failure.png") }
            throw timeout
        }
        val persisted = OfflinePreviewBackend(compose.activity)
        assertEquals(text, persisted.request("GET", "/api/v2/entries/$entryId").body.getString("text"))
        val entries = persisted.request("GET", "/api/v2/home").body.getJSONArray("entries")
        assertEquals(1, (0 until entries.length()).count { entries.getJSONObject(it).getString("id") == entryId })
        compose.activityRule.scenario.recreate()
        waitForPage(Screen.HOME, 15_000)
        assertEquals(text, OfflinePreviewBackend(compose.activity).request("GET", "/api/v2/entries/$entryId").body.getString("text"))
        // The preview Application installs a process-wide URL handler exactly once.
        // Exercise this second real-UI regression in the same Application lifecycle,
        // after Activity recreation, without weakening the offline transport guard.
        val activity = compose.activity
        val navigator = checkNotNull(activity.navigator)
        compose.onNodeWithTag("home-greeting").assertIsDisplayed()
        drawCurrentFrame()
        val navigationFailure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        compose.runOnIdle {
            assertTrue(navigator.navigationOrigins().isEmpty())
            activity.lifecycleScope.launch(AndroidUiDispatcher.Main) {
                try {
                    navigator.go(checkNotNull(navigator.state.value.stamp), Screen.DETAIL, "preview-missing-entry", push = false)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    navigationFailure.set(failure)
                }
            }
        }
        try {
            compose.waitUntil(10_000) {
                ShadowLooper.idleMainLooper()
                navigationFailure.get() != null || navigator.state.value.let { it.screen == Screen.DETAIL && it.phase == "NOT_FOUND" }
            }
        } catch (timeout: ComposeTimeoutException) {
            val page = navigator.state.value
            throw AssertionError("Missing diary expected DETAIL/NOT_FOUND, actual ${page.screen}/${page.phase}", timeout)
        }
        navigationFailure.get()?.let { throw AssertionError("Could not open the missing preview diary", it) }
        drawCurrentFrame()
        compose.onNodeWithText("找不到这篇日记。").assertIsDisplayed()
        compose.onNodeWithTag("page-error-retry").assertDoesNotExist()
        compose.onNodeWithTag("page-error-back").assertTextEquals("返回").performClick()
        waitForPage(Screen.HOME)
        verifyNewEntryWaitsForLastInlineCommentInputAndDoesNotPublishIt()
        verifyExistingDiaryEditReturnsToStories()
        verifySitesFeatureReturns(compose)
        verifySitesQuestionHistoryReturn(compose)
        verifySitesNoteMoodReturns(compose)
        verifySitesCalendarReadOnly(compose)
        capture("offline-preview-calendar-answers.png", "calendar-question-answer-0")
        verifyStoriesRestoreTheirViewportAfterCalendarAndReselectInPlace()
        assertTrue(compose.activity.packageName.endsWith(".uipreview"))
        val permissions = compose.activity.packageManager.getPackageInfo(compose.activity.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse("An offline preview must not have Internet permission", "android.permission.INTERNET" in permissions)
        assertFalse("It must never replace/install another APK", "android.permission.REQUEST_INSTALL_PACKAGES" in permissions)
        for (permission in listOf("POST_NOTIFICATIONS", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION"))
            assertFalse("No real notification/location permission: $permission", "android.permission.$permission" in permissions)
    }

    private fun verifyExistingDiaryEditReturnsToStories(){
        waitForPage(Screen.HOME)
        compose.onNodeWithTag("nav-stories").performClick()
        waitForReading(calendar=false)
        if(checkNotNull(compose.activity.navigator).state.value.reading.favoritesOnly){
            compose.onNodeWithTag("story-favorites").performClick()
            compose.waitUntil(10_000){compose.activity.navigator?.state?.value?.reading?.favoritesOnly==false}
        }
        waitForStoryRows()
        val entry="preview-entry-1"
        val repo=checkNotNull(compose.activity.navigator)
        val month=repo.state.value.reading.month
        compose.onNodeWithTag("story-edit-$entry").performScrollTo()
        drawCurrentFrame()
        compose.onNodeWithTag("story-edit-$entry").performClick()
        waitForPage(Screen.EDITOR)
        compose.onNodeWithTag("sites-page-backdrop-STORIES").assertExists()
        assertEquals(entry,repo.state.value.id)
        val text="【单机交互回归】编辑已发表日记后回到故事原位置。"
        compose.onNodeWithTag("editor-text").performTextReplacement(text)
        // The existing exact-revision save gate stays disabled while local input
        // is durable-but-not-yet-presented. Click the actual enabled save action.
        compose.waitUntil(10_000){!repo.state.value.formPending&&repo.state.value.editor?.fields?.optString("text")==text&&compose.onAllNodes(hasTestTag("submit") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("submit").assertIsEnabled().performClick()
        waitForReading(calendar=false,month=month)
        waitForStoryRows()
        assertEquals("Existing edits must preserve the Stories destination",Screen.STORIES,repo.state.value.screen)
        assertEquals(text,OfflinePreviewBackend(compose.activity).request("GET","/api/v2/entries/$entry").body.getString("text"))
        compose.onNodeWithTag("nav-home").performClick()
        waitForPage(Screen.HOME)
    }

    private fun previewRows(path:String,key:String):List<JSONObject> {
        val body=OfflinePreviewBackend(compose.activity).request("GET",path).body
        val rows=body.getJSONArray(key)
        return (0 until rows.length()).map{rows.getJSONObject(it)}
    }

    private fun waitForPage(screen: Screen, timeout: Long = 10_000) {
        try {
            compose.waitUntil(timeout) {
                compose.activity.navigator?.state?.value?.let { it.screen == screen && it.phase == "READY" } == true
            }
        } catch(failed:androidx.compose.ui.test.ComposeTimeoutException) {
            val page=compose.activity.navigator?.state?.value
            throw AssertionError("Expected $screen READY; actual=${page?.screen}/${page?.phase}; notice=${page?.notice}; busy=${page?.busy}; route=${page?.filter}",failed)
        }
        drawCurrentFrame()
    }

    private fun drawCurrentFrame(){
        // Native-graphics Robolectric lays out a window but does not schedule its
        // actual drawing. Paint the real tree before testing a screenshot-backed
        // transition; this neither injects a frame nor relaxes the ownership guard.
        compose.waitForIdle()
        compose.runOnIdle {
            val view=compose.activity.window.decorView
            assertTrue(view.width>0&&view.height>0)
            val bitmap=android.graphics.Bitmap.createBitmap(view.width,view.height,android.graphics.Bitmap.Config.ARGB_8888)
            try{view.draw(android.graphics.Canvas(bitmap))}finally{bitmap.recycle()}
        }
    }

    private fun waitForReading(calendar: Boolean, month: String? = null) {
        try { compose.waitUntil(10_000) {
            compose.activity.navigator?.state?.value?.let {
                it.screen == Screen.STORIES && it.phase == "READY" && it.reading.calendar == calendar &&
                    (month == null || it.reading.month == month)
            } == true
        } } catch(failed:androidx.compose.ui.test.ComposeTimeoutException){
            val page=compose.activity.navigator?.state?.value
            throw AssertionError("Expected STORIES/$calendar/$month; actual=${page?.screen}/${page?.phase}/${page?.reading}; notice=${page?.notice}; operation=${page?.editor?.operation}; pending=${page?.formPending}",failed)
        }
        drawCurrentFrame()
    }

    private fun waitForStoryRows() {
        compose.waitUntil(10_000) {
            val repo = compose.activity.navigator
            val rows = repo?.diaryReads?.story?.value
            repo != null && rows != null && rows.nonce == repo.state.value.stamp?.nonce &&
                !rows.dated.loading && !rows.dated.failed && rows.dated.window != null
        }
    }

    private fun waitForCalendarMarks(month: YearMonth) {
        compose.waitUntil(10_000) {
            compose.activity.navigator?.diaryReads?.marks?.value?.get(month)?.let {
                !it.loading && !it.failed && it.marks != null
            } == true
        }
    }

    private fun assertDestinationSelected(selected: String) {
        for (tag in destinations.keys) {
            if (tag == selected) compose.onNodeWithTag(tag).assertIsSelected()
            else compose.onNodeWithTag(tag).assertIsNotSelected()
        }
    }

    private fun resetCaptures() {
        captureRecords.clear()
        val folder = java.io.File("build/outputs/offline-ui-preview")
        // A failed run must not leave old later-stage images looking like this run's evidence.
        for (name in listOf("offline-preview-home.png", "offline-preview-home-lower.png",
            "offline-preview-story.png", "offline-preview-calendar.png", "offline-preview-calendar-answers.png", "offline-preview-ours.png",
            "offline-preview-editor.png", "offline-preview-inline-comments.png", "offline-preview-wishes.png",
            "offline-preview-profile.png", "offline-preview-question-history.png", "offline-preview-notifications.png",
            "offline-preview-notification-entry.png", "offline-preview-notification-note.png",
            "offline-preview-submit-failure.png", "render-manifest.json")) {
            val file = java.io.File(folder, name)
            check(!file.exists() || file.delete()) { "Cannot retire previous host-render evidence: $name" }
        }
    }

    /** Full running Activity under Robolectric native graphics, not an emulator/physical-device screenshot. */
    private fun capture(name: String, expectedTag: String? = null) {
        if (expectedTag != null) compose.onNodeWithTag(expectedTag).assertIsDisplayed()
        compose.waitForIdle()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            assertTrue("The real Activity must have a measured window", view.width > 0 && view.height > 0)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue("Preview root render cannot be blank", pixels.distinct().size > 20)
            val folder = java.io.File("build/outputs/offline-ui-preview")
            check(folder.isDirectory || folder.mkdirs())
            java.io.File(folder, name).outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            val state = compose.activity.navigator?.state?.value
            captureRecords += JSONObject().put("file", name)
                .put("renderType", "Robolectric native Canvas — complete OfflinePreviewActivity decorView")
                .put("physicalDeviceScreenshot", false).put("data", "synthetic offline preview")
                .put("screen", state?.screen?.name).put("calendar", state?.reading?.calendar)
                .put("month", state?.reading?.month).put("selectedDay", state?.reading?.day)
                .put("expectedVisibleTag", expectedTag ?: JSONObject.NULL)
                .put("widthPixels", bitmap.width).put("heightPixels", bitmap.height)
            java.io.File(folder, "render-manifest.json").writeText(JSONArray(captureRecords).toString(2))
            bitmap.recycle()
        }
    }
}
