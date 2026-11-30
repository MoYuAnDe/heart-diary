package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class SitesBackdropMetadata(val identity: String, val source: PageStamp, val sourceScreen: Screen?, val widthPixels: Int, val heightPixels: Int)

/** The live guard must include both privacy visibility and the owning authenticated identity.
 * A page nonce may expire after capture; the account/session owner may not change.
 */
@Composable internal fun rememberSitesBackdrop(identity: String, visibleNow: () -> Boolean): SitesBackdropController = key(identity) {
    val visibility by rememberUpdatedState(visibleNow)
    val layer = rememberGraphicsLayer()
    val controller = remember(identity, layer) { SitesBackdropController(identity, layer) { visibility() } }
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    controller
}

/** Owns one in-memory raster of an actually drawn page, never a second page composition.
 * All entry points are used on the UI thread. The composition owns/releases the recording layer.
 * clear/dispose drop pixel references; Android manages their lifetime because RenderNodes may
 * still reference a prior frame. Explicit Bitmap.recycle here would race the rendering pipeline.
 */
internal class SitesBackdropController internal constructor(
    private val identity: String,
    private val layer: GraphicsLayer,
    private val visibleNow: () -> Boolean,
) {
    private data class Frame(val metadata: SitesBackdropMetadata, val image: ImageBitmap)
    private var frame by mutableStateOf<Frame?>(null)
    private var preparedFrame: Frame? = null
    private var lastRecorded: PageStamp? = null
    private var recordedProgress: (() -> Float)? = null
    private var disposed = false
    private var generation = 0L

    /** Apply once around the real navigator content, including its actual header and bottom bar.
     * The owner is bound when pixels are drawn, not when a new route first enters composition.
     */
    fun recordFor(source: PageStamp?, progress: (() -> Float)? = null): Modifier = Modifier.drawWithContent {
        if (!disposed && visibleNow() && size.width > 0f && size.height > 0f) {
            layer.record { this@drawWithContent.drawContent() }
            lastRecorded = source
            recordedProgress = progress
            drawLayer(layer)
        } else {
            lastRecorded = null
            recordedProgress = null
            drawRect(DiaryCanvas)
        }
    }

    @Deprecated("Use recordFor(pageStamp); an unbound drawing cannot authorize capture")
    val record: Modifier get() = recordFor(null)

    private fun recordedMatches(source: PageStamp): Boolean {
        val drawn = lastRecorded ?: return false
        val a = drawn.scope
        val b = source.scope
        // Creating/selecting a draft can renew media ownership on the same visible page.
        // It must not allow a different page, account, device, dataset or login session.
        return drawn.nonce == source.nonce && a.accountKey == b.accountKey && a.deviceId == b.deviceId &&
            a.datasetEpoch == b.datasetEpoch && a.scopeNonce == b.scopeNonce && a.sessionGeneration == b.sessionGeneration
    }

    val metadata: SitesBackdropMetadata? get() = frame?.metadata
    val sourceScreen: Screen? get() = metadata?.sourceScreen
    val hasSnapshot: Boolean get() = frame != null

    /** Await before rotating the page nonce or disposing source thumbnails. The returned bitmap
     * owns raster pixels, so disposing the source page cannot invalidate this background.
     */
    suspend fun capture(source: PageStamp, sourceScreen: Screen? = null, isCurrent: () -> Boolean): Boolean {
        val prepared = prepareFrame(source, sourceScreen, Long.MAX_VALUE, isCurrent) ?: return false
        return prepared.publish()
    }

    /** A superseding navigation can prepare its source while the current frame is still drawing. */
    suspend fun prepareFrame(source: PageStamp, sourceScreen: Screen?, maxPixels: Long, isCurrent: () -> Boolean): PreparedPageFrame? =
        withContext(Dispatchers.Main.immediate) {
            val ticket = ++generation
            preparedFrame = null
            if (disposed || !recordedMatches(source) || !visibleNow() || !isCurrent()) return@withContext null
            if (layer.size.width.toLong() * layer.size.height > maxPixels) return@withContext null
            val sourceProgress = recordedProgress
            val capturedProgress = sourceProgress?.invoke() ?: 1f
            val image = try { layer.toImageBitmap() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { return@withContext null }
            currentCoroutineContext().ensureActive()
            if (disposed || ticket != generation || !recordedMatches(source) || !visibleNow() || !isCurrent() || image.width <= 0 || image.height <= 0)
                return@withContext null
            preparedFrame = Frame(SitesBackdropMetadata(identity, source, sourceScreen, image.width, image.height), image)
            PreparedPageFrame(
                publish = {
                    val prepared = preparedFrame.takeIf { ticket == generation }
                    if (ticket == generation) preparedFrame = null
                    val progressed = sourceProgress != null &&
                        abs(sourceProgress() - capturedProgress) > MotionTokens.MaxSnapshotProgressChange
                    if (prepared == null || disposed || !visibleNow() || progressed) false
                    else {
                        frame = prepared
                        true
                    }
                },
                discard = { if (ticket == generation) preparedFrame = null },
            )
        }

    fun clear() {
        generation++
        lastRecorded = null
        recordedProgress = null
        frame = null
        preparedFrame = null
    }

    fun releaseFrame(sourceNonce: String?) {
        if (frame?.metadata?.source?.nonce == sourceNonce) frame = null
    }

    fun dispose() {
        disposed = true
        clear()
    }

    /** Width-preserving scale and top crop keep a shrinking IME viewport from squashing the page.
     * This canvas contributes no source-page controls, descriptions, focus targets or read effects.
     */
    @Composable fun Draw(modifier: Modifier = Modifier, paintCanvas: Boolean = true) {
        Canvas(modifier.fillMaxSize().clearAndSetSemantics { }) {
            if (paintCanvas) drawRect(DiaryCanvas)
            val shown = frame
            if (!disposed && visibleNow() && shown != null && size.width > 0f && size.height > 0f) {
                val image = shown.image
                val scaledHeight = (image.height * size.width / image.width).roundToInt().coerceAtLeast(1)
                clipRect {
                    drawImage(image, dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), scaledHeight))
                }
            }
        }
    }
}
