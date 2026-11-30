package cn.heartdiary.m1.lab.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.PageMotion
import cn.heartdiary.m1.lab.data.PageTransition
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pixel ownership/privacy checks on the actual renderer, using only generated two-colour media. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesBackdropTest {
    @get:Rule val compose = createComposeRule()
    private val owner = PageStamp(RequestStamp("peng", "fixture-device", 1, "fixture-scope", "fixture-epoch"))
    private val drawnSource = mutableStateOf<PageStamp?>(owner)
    private val visible = mutableStateOf(true)
    private val identity = mutableStateOf("peng|fixture-scope")
    private val sourceShown = mutableStateOf(true)
    private val width = mutableStateOf(200)
    private val height = mutableStateOf(300)
    private lateinit var backdrop: SitesBackdropController
    private lateinit var nativeView: View
    private lateinit var jobs: CoroutineScope
    private lateinit var sourceBitmap: Bitmap
    private var sourceMounts = 0
    private var sourceDisposals = 0
    private var sourceClicks = 0
    private var sourceProgress = 0f
    private val transition = mutableStateOf<PageTransition?>(null)

    private fun showFixture() {
        sourceBitmap = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.BLUE)
            Canvas(this).drawRect(0f, 0f, 40f, 40f, android.graphics.Paint().apply { color = android.graphics.Color.RED })
        }
        compose.setContent {
            nativeView = LocalView.current
            jobs = rememberCoroutineScope()
            backdrop = rememberSitesBackdrop(identity.value) { visible.value }
            Box(Modifier.size(width.value.dp, height.value.dp).testTag("backdrop-fixture")) {
                if (sourceShown.value) {
                    DisposableEffect(Unit) {
                        sourceMounts++
                        onDispose { sourceDisposals++; sourceBitmap.recycle() }
                    }
                    Box(Modifier.fillMaxSize().then(backdrop.recordFor(drawnSource.value) { sourceProgress }).clickable { sourceClicks++ }) {
                        Image(sourceBitmap.asImageBitmap(), "合成父页照片", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        Text("源页控件", Modifier.testTag("source-page-action"))
                    }
                } else backdrop.Draw()
            }
        }
        compose.waitForIdle()
        // Force the actual Compose draw pass; this host has no hardware Window/PixelCopy redraw.
        pixels().recycle()
    }

    private fun pixels(): Bitmap {
        val bounds = compose.onNodeWithTag("backdrop-fixture").fetchSemanticsNode().boundsInRoot
        val bitmap = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
        compose.runOnIdle {
            val canvas = Canvas(bitmap)
            canvas.translate(-bounds.left, -bounds.top)
            nativeView.draw(canvas)
        }
        return bitmap
    }

    private fun capture(source: PageStamp = owner, current: () -> Boolean = { true }): Boolean {
        val completed = CompletableDeferred<Boolean>()
        compose.runOnIdle { jobs.launch { completed.complete(backdrop.capture(source, Screen.HOME, current)) } }
        compose.waitUntil(10_000) { completed.isCompleted }
        return runBlocking { completed.await() }
    }

    private fun prepare(source: PageStamp, screen: Screen): PreparedPageFrame {
        val ready = CompletableDeferred<PreparedPageFrame?>()
        compose.runOnIdle { jobs.launch { ready.complete(backdrop.prepareFrame(source, screen, 5_000_000) { true }) } }
        compose.waitUntil(10_000) { ready.isCompleted }
        return checkNotNull(runBlocking { ready.await() })
    }

    private fun showSnapshot() {
        assertTrue("A laid-out, authorised source must produce actual pixels", capture())
        compose.runOnIdle { sourceShown.value = false }
        compose.waitForIdle()
    }

    private fun assertColour(expected: Int, xFraction: Float = .9f, yFraction: Float) {
        val bitmap = pixels()
        try { assertEquals(expected, bitmap.getPixel((bitmap.width * xFraction).toInt(), (bitmap.height * yFraction).toInt())) }
        finally { bitmap.recycle() }
    }

    private fun showMotionFixture() {
        compose.setContent {
            nativeView = LocalView.current
            jobs = rememberCoroutineScope()
            backdrop = rememberSitesBackdrop(identity.value) { visible.value }
            val current = checkNotNull(drawnSource.value)
            SitesPageMotion(
                Modifier.size(200.dp, 300.dp).testTag("backdrop-fixture"),
                current, transition.value, backdrop, visible.value, { visible.value },
            ) {
                Box(Modifier.fillMaxSize()
                    .background(if (current == owner) Color.Red else Color.Blue)
                    .clickable { if (current == owner) sourceClicks++ }
                    .testTag(current.nonce))
            }
        }
        compose.waitForIdle()
        assertColour(Color.Red.toArgb(), yFraction = .5f)
    }

    private fun advanceUntilCurrent(nonce: String) {
        val node = compose.onAllNodesWithTag(nonce)
        repeat(4) {
            if (node.fetchSemanticsNodes().isNotEmpty()) return
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.onNodeWithTag(nonce).assertExists()
    }

    @Test fun tabFadeUsesOnlyAVisualSourceAndLockReleasesItsPixels() {
        showMotionFixture()
        assertTrue(capture())
        val destination = owner.copy(nonce = "destination")
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            drawnSource.value = destination
            transition.value = PageTransition(PageMotion.TAB, owner.nonce)
        }
        advanceUntilCurrent(destination.nonce)
        compose.onNodeWithTag(owner.nonce).assertDoesNotExist()
        compose.onNodeWithTag(destination.nonce).assertHasClickAction()
        compose.mainClock.advanceTimeBy(MotionTokens.PageMillis / 2L)
        val mixed = pixels()
        try {
            val color = mixed.getPixel(mixed.width / 2, mixed.height / 2)
            assertTrue(android.graphics.Color.red(color) > 0 && android.graphics.Color.blue(color) > 0)
        } finally { mixed.recycle() }
        val prepared = prepare(destination,Screen.STORIES)
        compose.runOnIdle {
            assertTrue(backdrop.hasSnapshot)
            assertEquals(owner,backdrop.metadata?.source)
            assertEquals(0, sourceClicks)
            visible.value = false
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        assertColour(Color.Blue.toArgb(), yFraction = .5f)
        compose.runOnIdle { assertFalse(prepared.publish());assertFalse(backdrop.hasSnapshot) }
    }

    @Test fun delayedCommitDoesNotBringBackAnEarlierMotionFrame() {
        sourceProgress = .4f
        showFixture()
        val held = prepare(owner, Screen.HOME)
        compose.runOnIdle {
            sourceProgress = 1f
            assertFalse(held.publish())
            assertFalse(backdrop.hasSnapshot)
        }
    }

    @Test fun zeroSystemAnimationScaleShowsTheDestinationWithoutWaitingForMotion() {
        showMotionFixture()
        assertTrue(capture())
        val setScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", java.lang.Float.TYPE)
        val originalScale = ValueAnimator.getDurationScale()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle {
                setScale.invoke(null, 0f)
                assertFalse(ValueAnimator.areAnimatorsEnabled())
                drawnSource.value = owner.copy(nonce = "reduced-motion")
                transition.value = PageTransition(PageMotion.FORWARD, owner.nonce)
            }
            advanceUntilCurrent("reduced-motion")
            assertColour(Color.Blue.toArgb(), yFraction = .5f)
            compose.onNodeWithTag("reduced-motion").assertHasClickAction()
            compose.runOnIdle { assertFalse(backdrop.hasSnapshot) }
        } finally {
            compose.runOnIdle { setScale.invoke(null, originalScale) }
        }
    }

    @Test fun capturesActualPixelsBeforeSourceMediaIsReleasedAndNeverRecreatesParentControls() {
        showFixture()
        showSnapshot()
        assertTrue(sourceBitmap.isRecycled)
        assertColour(android.graphics.Color.RED, yFraction = .2f)
        assertColour(android.graphics.Color.BLUE, yFraction = .8f)
        compose.onNodeWithTag("source-page-action").assertDoesNotExist()
        compose.onNodeWithContentDescription("合成父页照片").assertDoesNotExist()
        compose.onNodeWithTag("backdrop-fixture").performTouchInput { click(center) }
        compose.runOnIdle {
            assertEquals(1, sourceMounts)
            assertEquals(1, sourceDisposals)
            assertEquals(0, sourceClicks)
            assertEquals(owner, backdrop.metadata?.source)
            assertEquals(Screen.HOME, backdrop.metadata?.sourceScreen)
        }
    }

    @Test fun temporaryPrivacyGateHidesPixelsAndRejectsCaptureButKeepsSameOwnerFrame() {
        showFixture()
        showSnapshot()
        compose.runOnIdle { visible.value = false }
        assertFalse(capture())
        assertColour(DiaryCanvas.toArgb(), yFraction = .2f)
        compose.runOnIdle { assertTrue(backdrop.hasSnapshot); visible.value = true }
        assertColour(android.graphics.Color.RED, yFraction = .2f)
    }

    @Test fun aNewIdentityCannotReuseThePreviousAccountsPixels() {
        showFixture()
        showSnapshot()
        val retired = backdrop
        compose.runOnIdle { identity.value = "ping|another-scope" }
        compose.waitForIdle()
        assertColour(DiaryCanvas.toArgb(), yFraction = .2f)
        compose.runOnIdle {
            assertFalse(backdrop.hasSnapshot)
            assertFalse(retired.hasSnapshot)
        }
    }

    @Test fun pageInvalidatedDuringRasterizationCannotPublishASnapshot() {
        showFixture()
        var observations = 0
        assertFalse(capture { ++observations == 1 })
        compose.runOnIdle {
            assertTrue("Recheck the live page after the suspending rasterization", observations >= 2)
            assertFalse(backdrop.hasSnapshot)
        }
    }

    @Test fun keyboardHeightChangeCropsTheTopInsteadOfCompressingTheWholePage() {
        showFixture()
        showSnapshot()
        compose.runOnIdle { height.value = 80 }
        assertColour(android.graphics.Color.RED, yFraction = .9f)
        compose.runOnIdle { width.value = 100; height.value = 100 }
        assertColour(android.graphics.Color.RED, yFraction = .3f)
        assertColour(android.graphics.Color.BLUE, yFraction = .9f)
    }

    @Test fun clearDropsTheFrameAndItsSourceMetadata() {
        showFixture()
        assertTrue(capture())
        compose.runOnIdle { backdrop.clear() }
        assertFalse("Clearing must also retire the last recording until the actual page draws again", capture())
        compose.runOnIdle { sourceShown.value = false }
        assertColour(DiaryCanvas.toArgb(), yFraction = .2f)
        compose.runOnIdle { assertFalse(backdrop.hasSnapshot); assertNull(backdrop.metadata) }
    }

    @Test fun clearAfterInitialAuthorizationPreventsPublishingTheCapturedFrame() {
        showFixture()
        var checks = 0
        assertFalse(capture {
            // The native host may rasterize synchronously. Revoke at the caller boundary so
            // the test still proves a result cannot publish after its generation is retired.
            checks++
            backdrop.clear()
            true
        })
        compose.runOnIdle { assertTrue(checks > 0); assertFalse(backdrop.hasSnapshot) }
    }

    @Test fun privacyClosingAfterInitialAuthorizationPreventsPublishingTheCapturedFrame() {
        showFixture()
        assertFalse(capture {
            visible.value = false
            true
        })
        compose.runOnIdle { assertFalse(backdrop.hasSnapshot) }
    }

    @Test fun aNewPageWithoutADrawCannotClaimThePreviousPagesPixels() {
        showFixture()
        assertFalse(capture(owner.copy(nonce = "not-yet-drawn")))
        compose.runOnIdle { assertFalse(backdrop.hasSnapshot) }
    }

    @Test fun actualDrawMustBelongToTheSameAuthenticatedOwnerEvenIfPageNonceMatches() {
        showFixture()
        for (scope in listOf(
            owner.scope.copy(accountKey = "ping"),
            owner.scope.copy(deviceId = "another-device"),
            owner.scope.copy(datasetEpoch = "another-dataset"),
            owner.scope.copy(sessionGeneration = 2),
            owner.scope.copy(scopeNonce = "another-scope"),
        )) assertFalse(capture(owner.copy(scope = scope)))
        compose.runOnIdle { assertFalse(backdrop.hasSnapshot) }
    }

    @Test fun creatingADraftMayAdoptMediaOwnershipWithoutChangingTheDrawnPage() {
        showFixture()
        val adopted = owner.copy(scope = owner.scope.copy(entityId = "new-local-draft", mediaGeneration = "renewed-media", draftRevision = 1))
        assertTrue(capture(adopted))
        compose.runOnIdle { sourceShown.value = false }
        assertColour(android.graphics.Color.RED, yFraction = .2f)
        compose.runOnIdle { assertEquals(adopted, backdrop.metadata?.source) }
    }

    @Test fun aDrawWithoutAPageStampCannotAuthorizeAPrivateSnapshot() {
        drawnSource.value = null
        showFixture()
        assertFalse(capture())
        compose.runOnIdle { assertFalse(backdrop.hasSnapshot) }
    }
}
