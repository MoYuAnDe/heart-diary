package cn.heartdiary.m1.lab.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class AlbumPhotoKey(val photoId: String, val assetId: String, val revision: Long) {
    companion object {
        fun read(photo: JSONObject?): AlbumPhotoKey? {
            val id = photo?.optString("id").orEmpty()
            val asset = photo?.optString("assetId").orEmpty()
            val revision = photo?.optLong("revision", -1) ?: -1
            return if (id.isBlank() || asset.isBlank() || revision < 0) null else AlbumPhotoKey(id, asset, revision)
        }
    }
}

internal fun albumPhotoArrival(page: DiaryPage, fromNonce: String, target: Screen, key: AlbumPhotoKey): Boolean {
    val motion = if (target == Screen.ALBUM_DETAIL) PageMotion.FORWARD else PageMotion.BACK
    if (page.transition != PageTransition(motion, fromNonce) || page.screen != target) return false
    if (target == Screen.ALBUM) {
        return page.phase == "LOADING" || page.phase == "READY" &&
            (page.busy || page.rows.any { key == AlbumPhotoKey.read(it) })
    }
    return page.filter.isBlank() && page.id == key.photoId &&
        (page.phase == "LOADING" && page.entry == null ||
            page.phase == "READY" && key == AlbumPhotoKey.read(page.entry))
}

internal class AlbumPhotoTransition {
    data class Bounds(val rect: Rect, val window: IntSize)
    class Endpoint {
        var positionReady by mutableStateOf(true)
        var bounds by mutableStateOf<Bounds?>(null)
        var readBounds: (() -> Bounds?)? = null
        var bitmap by mutableStateOf<Bitmap?>(null)
    }
    // The transition owns a copy because leaving the source recycles its thumbnail.
    class Pending(val from: PageStamp, val key: AlbumPhotoKey, val target: Screen, val source: Bounds, val image: ImageBitmap,
    )
    class Flight(val page: PageStamp, val end: Endpoint, val bounds: Bounds,
        val request: Pending, val progress: () -> Float,
    ) {
        fun visible() = end.positionReady && end.bounds == bounds
    }

    val endpoints = mutableStateMapOf<Pair<PageStamp, AlbumPhotoKey>, Endpoint>()
    var pending by mutableStateOf<Pending?>(null)
        private set
    var flight by mutableStateOf<Flight?>(null)

    fun begin(page: PageStamp, key: AlbumPhotoKey?, target: Screen, visible: () -> Boolean): Pending? {
        if (key == null || !visible()) return null
        if (!ValueAnimator.areAnimatorsEnabled()) return null
        if (pending != null) return null
        val endpoint = endpoints[page to key] ?: return null
        if (!endpoint.positionReady) return null
        val bounds = (endpoint.readBounds?.let { read -> read() ?: return null } ?: endpoint.bounds)
            ?: return null
        val bitmap = endpoint.bitmap?.takeUnless { it.isRecycled || it.width.toLong() * it.height > 400_000 }
            ?: return null
        val owned = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        return Pending(page, key, target, bounds, owned.asImageBitmap()).also { pending = it }
    }

    fun arrives(page: DiaryPage): Boolean {
        val request = pending ?: return false
        val destination = page.stamp?.scope ?: return false
        val source = request.from.scope
        return source.accountKey == destination.accountKey && source.scopeNonce == destination.scopeNonce &&
            source.datasetEpoch == destination.datasetEpoch && source.deviceId == destination.deviceId &&
            source.sessionGeneration == destination.sessionGeneration &&
            albumPhotoArrival(page, request.from.nonce, request.target, request.key)
    }

    fun discard(request: Pending?) {
        if (pending === request) pending = null
        if (flight?.request === request) flight = null
    }

    fun chromeProgress(page: PageStamp, key: AlbumPhotoKey?): Float {
        val request = pending ?: return 1f
        if (request.from == page || request.key != key || request.target != Screen.ALBUM_DETAIL) return 1f
        return flight?.progress?.invoke() ?: 0f
    }
}

@Composable internal fun AlbumMotionThumbnail(
    photos: AlbumPhotoTransition?, repo: DiaryScreenModel, page: PageStamp, photo: JSONObject, description: String,
    positionReady: Boolean = true,
    onPreview: ((Bitmap?) -> Unit)? = null,
) {
    val key = AlbumPhotoKey.read(photo)
    val endpoint = remember(page, key) { AlbumPhotoTransition.Endpoint() }
    val view = LocalView.current
    val visibleNow = LocalPrivateUiVisibleNow.current
    SideEffect { endpoint.positionReady = positionReady }
    DisposableEffect(photos, page, key, endpoint) {
        if (photos != null && key != null) photos.endpoints[page to key] = endpoint
        onDispose {
            if (photos != null && key != null && photos.endpoints[page to key] === endpoint) {
                photos.endpoints.remove(page to key)
            }
        }
    }
    val receivePreview: (Bitmap?) -> Unit = { bitmap ->
        endpoint.bitmap = bitmap
        onPreview?.invoke(bitmap)
    }
    EntryThumbnail(repo, page, photo.getString("assetId"), null, description = description,
        modifier = Modifier.fillAlbumPhoto(photos, endpoint, view).graphicsLayer {
            val flight = photos?.flight
            val hidden = if (flight != null) flight.page == page && flight.request.key == key &&
                flight.bounds.window == IntSize(view.width, view.height) && flight.visible()
                else photos?.pending?.let {
                    it.from != page && it.key == key && endpoint.bounds?.window == it.source.window &&
                        repo.state.value.transition?.fromNonce == it.from.nonce && photos.arrives(repo.state.value)
                } == true
            alpha = if (hidden && visibleNow() && repo.current(page) && photos?.arrives(repo.state.value) == true) 0f else 1f
        },
        onPreview = if (photos == null) onPreview else receivePreview)
}

private fun Modifier.fillAlbumPhoto(
    photos: AlbumPhotoTransition?, endpoint: AlbumPhotoTransition.Endpoint, view: android.view.View,
) = fillMaxSize().then(
    if (photos == null) Modifier else Modifier.onGloballyPositioned { coordinates ->
        val read = {
            if (!coordinates.isAttached) null
            else {
                val clipped = coordinates.boundsInRoot()
                val fullyVisible = abs(clipped.width - coordinates.size.width) < 1f &&
                    abs(clipped.height - coordinates.size.height) < 1f && clipped.width > 0 && clipped.height > 0
                if (fullyVisible) AlbumPhotoTransition.Bounds(clipped, IntSize(view.width, view.height)) else null
            }
        }
        endpoint.readBounds = read
        endpoint.bounds = read()
    },
)

@Composable internal fun AlbumPhotoLayer(
    photos: AlbumPhotoTransition, page: DiaryPage, enabled: Boolean, visible: () -> Boolean, modifier: Modifier,
) {
    val p = page.stamp
    val pending = photos.pending
    val current by rememberUpdatedState(page)
    val window = LocalView.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(p?.nonce, pending, enabled) {
        if (pending == null) return@LaunchedEffect
        if (!enabled) {
            photos.discard(pending)
            return@LaunchedEffect
        }
        if (p == null || p == pending.from) return@LaunchedEffect
        try {
            if (!photos.arrives(current) || !visible()) return@LaunchedEffect
            // The verified source pixels can fly as soon as target geometry is ready.
            val end = withTimeoutOrNull(500) {
                snapshotFlow {
                    photos.endpoints[p to pending.key]?.takeIf {
                        it.positionReady && it.bounds?.window == pending.source.window
                    }
                }.filterNotNull().first()
            }
            if (end == null) return@LaunchedEffect
            val bounds = end.bounds ?: return@LaunchedEffect
            if (!photos.arrives(current) || !visible()) return@LaunchedEffect
            val progress = Animatable(0f)
            val flight = AlbumPhotoTransition.Flight(p, end, bounds, pending) { progress.value }
            photos.flight = flight
            progress.animateTo(1f, MotionTokens.photo())
            withTimeoutOrNull(160) {
                snapshotFlow { end.bitmap?.takeIf { !it.isRecycled } }.filterNotNull().first()
            }
        } finally {
            photos.discard(pending)
        }
    }
    val flight = photos.flight
    if (pending == null || !photos.arrives(page) || flight != null && flight.page != p) return
    val forward = pending.target == Screen.ALBUM_DETAIL
    val gridRadius = with(LocalDensity.current) { 16.dp.toPx() }
    val detailRadius = with(LocalDensity.current) { 18.dp.toPx() }
    val outline = remember { Path() }
    Canvas(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        if (!enabled || photos.pending !== pending || !visible() || flight?.visible() == false ||
            IntSize(window.width, window.height) != pending.source.window) return@Canvas
        val fraction = flight?.progress?.invoke() ?: 0f
        val destination = flight?.bounds?.rect ?: pending.source.rect
        val lift = if (useLayeredMotion) {
            val distance = (destination.center - pending.source.rect.center).getDistance()
            -sin(fraction * Math.PI).toFloat() * distance * .08f
        } else 0f
        val rect = lerp(pending.source.rect, destination, fraction).translate(Offset(0f, lift) - origin)
        val corner = androidx.compose.ui.util.lerp(if (forward) gridRadius else detailRadius, if (forward) detailRadius else gridRadius, fraction)
        val image = pending.image
        val aspect = rect.width / rect.height
        val width = minOf(image.width, (image.height * aspect).roundToInt()).coerceAtLeast(1)
        val height = minOf(image.height, (image.width / aspect).roundToInt()).coerceAtLeast(1)
        outline.reset()
        outline.addRoundRect(RoundRect(rect, CornerRadius(corner)))
        clipPath(outline) {
            drawImage(image, IntOffset((image.width - width) / 2, (image.height - height) / 2), IntSize(width, height),
                IntOffset(rect.left.roundToInt(), rect.top.roundToInt()), IntSize(rect.width.roundToInt(), rect.height.roundToInt()))
        }
    }
}
