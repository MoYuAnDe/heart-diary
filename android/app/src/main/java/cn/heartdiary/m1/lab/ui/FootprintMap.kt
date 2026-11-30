package cn.heartdiary.m1.lab.ui

import android.content.Context
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Region
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import android.os.Trace
import androidx.compose.animation.core.animate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import cn.heartdiary.m1.lab.data.PageStamp

internal data class FootprintCity(val code: String, val name: String, val province: String, val point: Offset) {
    val label get() = if (province == name) name else "$province · $name"

    companion object {
        fun decode(json: JSONObject) = FootprintCity(
            json.getString("code"), json.getString("name"), json.getString("province"),
            Offset(json.getDouble("longitude").toFloat(), -json.getDouble("latitude").toFloat()),
        )
    }
}

internal fun JSONArray?.objects() = if (this == null) emptyList() else List(length()) { getJSONObject(it) }

internal class FootprintShape(val path: Path) {
    val bounds = path.getBounds()
    private val hitRegion = Region().apply {
        val resolution = 100f
        val scaled = android.graphics.Path(path.asAndroidPath())
        scaled.transform(Matrix().apply { setScale(resolution, resolution) })
        setPath(scaled, Region(
            floor(bounds.left * resolution).toInt(), floor(bounds.top * resolution).toInt(),
            ceil(bounds.right * resolution).toInt(), ceil(bounds.bottom * resolution).toInt(),
        ))
    }

    fun contains(point: Offset) = hitRegion.contains((point.x * 100).roundToInt(), (point.y * 100).roundToInt())
}

internal class FootprintMapData(val provinces: List<Pair<String, Path>>, val cities: List<FootprintCity>) {
    val outlines = provinces.map { it.second }
    val provinceLabels = provinces.filter { it.first.endsWith("省") || it.first.endsWith("自治区") }
        .map { (name, outline) -> name to outline.getBounds().center }
    val bounds = outlines.map(Path::getBounds).reduce { first, other ->
        Rect(minOf(first.left, other.left), minOf(first.top, other.top),
            maxOf(first.right, other.right), maxOf(first.bottom, other.bottom))
    }
    private val regions = ConcurrentHashMap<String, Map<String, FootprintShape>>()

    fun cachedRegions(prefixes: Set<String>): Map<String, Map<String, FootprintShape>> =
        prefixes.mapNotNull { prefix -> regions[prefix]?.let { prefix to it } }.toMap()

    suspend fun loadRegions(context: Context, prefixes: Set<String>) = withContext(Dispatchers.IO) {
        for (prefix in prefixes) regions.computeIfAbsent(prefix) {
            Trace.beginSection("FootprintRegionDecode")
            try {
                JSONObject(context.readFootprintAsset("regions/$prefix.geojson"))
                    .getJSONArray("features").objects().associate { feature ->
                        feature.getJSONObject("properties").getString("code") to FootprintShape(footprintPath(feature))
                    }
            } catch (_: IOException) {
                emptyMap()
            } catch (_: JSONException) {
                emptyMap()
            } finally {
                Trace.endSection()
            }
        }
        cachedRegions(prefixes)
    }

    companion object {
        private val mutex = Mutex()
        @Volatile var cached: FootprintMapData? = null
            private set

        suspend fun load(context: Context): FootprintMapData = cached ?: withContext(Dispatchers.IO) {
            mutex.withLock {
                cached ?: FootprintMapData(
                    JSONObject(context.readFootprintAsset("overview.geojson"))
                        .getJSONArray("features").objects().map { feature ->
                            feature.getJSONObject("properties").getString("name") to footprintPath(feature)
                        },
                    JSONArray(context.readFootprintAsset("cities.json")).objects().map(FootprintCity::decode),
                ).also { cached = it }
            }
        }
    }
}

private fun Context.readFootprintAsset(name: String) = assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }

private fun footprintPath(feature: JSONObject): Path {
    val geometry = feature.getJSONObject("geometry")
    val coordinates = geometry.getJSONArray("coordinates")
    val polygons = when (geometry.getString("type")) {
        "Polygon" -> JSONArray().put(coordinates)
        "MultiPolygon" -> coordinates
        else -> throw JSONException("Unsupported footprint geometry")
    }
    return Path().apply {
        fillType = PathFillType.EvenOdd
        for (part in 0 until polygons.length()) {
            val polygon = polygons.getJSONArray(part)
            for (index in 0 until polygon.length()) {
                val ring = polygon.getJSONArray(index)
                for (vertex in 0 until ring.length()) {
                    val point = ring.getJSONArray(vertex)
                    val x = point.getDouble(0).toFloat()
                    val y = -point.getDouble(1).toFloat()
                    if (vertex == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
        }
    }
}

@Composable internal fun rememberFootprintMap(): State<FootprintMapData?> {
    val app = LocalContext.current.applicationContext
    return produceState(FootprintMapData.cached, app) { value = FootprintMapData.load(app) }
}

private val overviewLabels = setOf("110000", "310000", "510100", "440100", "650100", "230100", "540100")
private val regionalLabels = ("110000 120000 130100 140100 150100 210100 220100 230100 310000 320100 330100 " +
    "340100 350100 360100 370100 410100 420100 430100 440100 450100 460100 500000 510100 520100 530100 " +
    "540100 610100 620100 630100 640100 650100").split(' ').toSet()
private val mapPaper = Color(0xfff0ebe5)
private val provincePaper = Color(0xfff7f1ec)
private val provinceEdge = Color(0xffd9c8bc)
private val mapLabel = Color(0xff75665f)
private val visitedPink = Color(0xffd98ca5)
private val selectedPink = Color(0xffc86f8d)
private val visitedEdge = Color(0xffb85c7b)
private val selectedEdge = Color(0xff9f4e69)
private val markerPink = Color(0xffa6536c)
private val selectedMarker = Color(0xff843a54)
private val cityCodePattern = Regex("[0-9]{6}")

internal data class FootprintCamera(val center: Offset, val zoom: Float = 1f)
internal data class FootprintMapPhoto(val id: String, val assetId: String, val point: Offset?)
internal data class FootprintPhotoGroup(val city: FootprintCity, val photos: List<FootprintMapPhoto>, val count: Int)
internal data class FootprintFitTarget(
    val point: Offset, val photoLayers: Int, val region: Rect? = null,
    val cityPoint: Offset = point, val labelWidth: Float = 0f,
)
internal data class FootprintPhotoTile(val size: Dp, val border: Dp, val corner: Dp, val offset: Dp)
internal fun footprintPhotoTile(zoom: Float) = when {
    zoom < 4.5f -> FootprintPhotoTile(22.dp, 1.5.dp, 6.dp, 4.dp)
    zoom < 5.5f -> FootprintPhotoTile(28.dp, 2.dp, 7.dp, 5.dp)
    zoom < 6.5f -> FootprintPhotoTile(34.dp, 2.dp, 8.dp, 6.dp)
    zoom < 7.5f -> FootprintPhotoTile(42.dp, 2.5.dp, 10.dp, 7.dp)
    else -> FootprintPhotoTile(52.dp, 3.dp, 12.dp, 8.dp)
}
internal fun footprintPhotoLimit(zoom: Float) = when {
    zoom < 2.5f -> 12
    zoom < 6.5f -> 20
    else -> 36
}
internal fun rankFootprintPhotos(groups: List<FootprintPhotoGroup>, selected: String?, recent: String?) =
    groups.sortedWith(compareByDescending<FootprintPhotoGroup> { it.city.code == selected }
        .thenByDescending { it.city.code == recent }
        .thenByDescending { it.count }.thenBy { it.city.code })
internal fun visibleFootprintMarkers(
    cities: List<FootprintCity>, positions: Map<String, Offset>, zoom: Float,
    selected: String?, photographed: Set<String>, minDistance: Float,
): List<FootprintCity> {
    if (zoom >= 2.3f) return cities
    val chosen = mutableListOf<FootprintCity>()
    val ordered = cities.sortedWith(compareByDescending<FootprintCity> { it.code == selected }
        .thenByDescending { it.code in photographed }.thenBy { it.code })
    for (city in ordered) {
        val point = positions.getValue(city.code)
        if (city.code == selected || chosen.none {
                (positions.getValue(it.code) - point).getDistanceSquared() < minDistance * minDistance
            }) chosen += city
    }
    return chosen
}
internal data class FootprintPhotoAnchor(val code: String, val point: Offset, val layers: Int)
internal data class FootprintPhotoPlacement(val code: String, val bounds: Rect)

internal fun placeFootprintPhotos(
    anchors: List<FootprintPhotoAnchor>, tile: Float, offset: Float,
    frame: Size, controls: Rect, limit: Int, gutter: Float,
): List<FootprintPhotoPlacement> {
    val placed = mutableListOf<FootprintPhotoPlacement>()
    for (anchor in anchors) {
        if (placed.size >= limit) break
        val stack = (anchor.layers - 1).coerceIn(0, 2) * offset
        val width = tile + stack
        val height = tile + stack
        val shifts = listOf(Offset.Zero, Offset(width, 0f), Offset(-width, 0f),
            Offset(0f, height), Offset(0f, -height), Offset(width, height),
            Offset(-width, height), Offset(width, -height), Offset(-width, -height))
        val bounds = shifts.asSequence().map { shift ->
            val x = anchor.point.x - width / 2 + shift.x
            val y = anchor.point.y - height - gutter * 2 + shift.y
            Rect(x, y, x + width, y + height)
        }.firstOrNull { candidate ->
            candidate.left >= gutter && candidate.top >= gutter &&
                candidate.right <= frame.width - gutter && candidate.bottom <= frame.height - gutter &&
                !candidate.overlaps(controls) && placed.none { previous ->
                    val commonWidth = (minOf(previous.bounds.right, candidate.right) -
                        maxOf(previous.bounds.left, candidate.left)).coerceAtLeast(0f)
                    val commonHeight = (minOf(previous.bounds.bottom, candidate.bottom) -
                        maxOf(previous.bounds.top, candidate.top)).coerceAtLeast(0f)
                    commonWidth * commonHeight > .35f * minOf(
                        previous.bounds.width * previous.bounds.height, candidate.width * candidate.height)
                }
        } ?: continue
        placed += FootprintPhotoPlacement(anchor.code, bounds)
    }
    return placed
}
internal class FootprintMapState {
    var camera by mutableStateOf<FootprintCamera?>(null)
    var addedCity by mutableStateOf<FootprintCity?>(null)
    var removedCity by mutableStateOf<FootprintCity?>(null)
}

private class FootprintViewport(
    frame: Size,
    bounds: Rect,
    camera: FootprintCamera,
    padding: Float,
    bottomSpace: Float,
) {
    val factor = minOf(
        (frame.width - padding * 2).coerceAtLeast(1f) / bounds.width,
        (frame.height - padding * 2 - bottomSpace).coerceAtLeast(1f) / bounds.height,
    ) * camera.zoom
    val origin = Offset(frame.width / 2, (frame.height - bottomSpace) / 2) - camera.center * factor

    fun project(point: Offset) = point * factor + origin
    fun unproject(point: Offset) = (point - origin) / factor
}

internal fun footprintInitialCamera(
    targets: List<FootprintFitTarget>, frame: Size, bounds: Rect,
    padding: Float, bottomSpace: Float, density: Float,
): FootprintCamera {
    if (targets.isEmpty()) return FootprintCamera(bounds.center)
    val baseFactor = FootprintViewport(frame, bounds, FootprintCamera(bounds.center), padding, bottomSpace).factor
    val tile = footprintPhotoTile(6.4f)
    val safe = 17f * density
    data class Extent(val start: Float, val end: Float, val before: Float, val after: Float)
    val horizontal = mutableListOf<Extent>()
    val vertical = mutableListOf<Extent>()
    for (target in targets) {
        val region = target.region ?: Rect(target.cityPoint, target.cityPoint)
        horizontal += Extent(region.left, region.right, safe, safe)
        vertical += Extent(region.top, region.bottom, safe, safe)
        horizontal += Extent(target.cityPoint.x, target.cityPoint.x, target.labelWidth / 2f + safe,
            target.labelWidth / 2f + safe)
        vertical += Extent(target.cityPoint.y, target.cityPoint.y, 27f * density, 27f * density)
        if (target.photoLayers > 0) {
            val stack = (target.photoLayers - 1).coerceIn(0, 2) * tile.offset.value * density
            val size = tile.size.value * density + stack
            val side = maxOf(frame.width * .15f, size / 2f + safe)
            horizontal += Extent(target.point.x, target.point.x, side, side)
            vertical += Extent(target.point.y, target.point.y,
                frame.height * .14f + size + 4f * density,
                maxOf(frame.height * .20f, bottomSpace + safe))
        }
    }
    fun limits(extents: List<Extent>, length: Float, origin: Float, factor: Float): Pair<Float, Float> =
        extents.maxOf { it.end - (length - it.after - origin) / factor } to
            extents.minOf { it.start - (it.before - origin) / factor }
    fun fit(zoom: Float): Pair<Pair<Float, Float>, Pair<Float, Float>> {
        val factor = baseFactor * zoom
        return limits(horizontal, frame.width, frame.width / 2f, factor) to
            limits(vertical, frame.height, (frame.height - bottomSpace) / 2f, factor)
    }
    var low = .1f
    var high = if (targets.size == 1) 4.2f else 6.4f
    val (maximumX, maximumY) = fit(high)
    if (maximumX.first <= maximumX.second && maximumY.first <= maximumY.second) {
        low = high
    } else {
        repeat(22) {
            val middle = (low + high) / 2f
            val (x, y) = fit(middle)
            if (x.first <= x.second && y.first <= y.second) low = middle else high = middle
        }
    }
    val (x, y) = fit(low)
    val anchor = Offset((targets.minOf { it.point.x } + targets.maxOf { it.point.x }) / 2f,
        (targets.minOf { it.point.y } + targets.maxOf { it.point.y }) / 2f)
    return FootprintCamera(Offset(anchor.x.coerceIn(x.first, x.second),
        anchor.y.coerceIn(y.first, y.second)), low)
}

private fun Offset.clampTo(bounds: Rect) = Offset(x.coerceIn(bounds.left, bounds.right), y.coerceIn(bounds.top, bounds.bottom))

private fun Float.phase(start: Float, end: Float) = ((this - start) / (end - start)).coerceIn(0f, 1f)

@Composable internal fun FootprintMap(
    base: FootprintMapData,
    visited: Set<String>,
    onCity: (String) -> Unit,
    point: Offset? = null,
    selected: String? = null,
    state: FootprintMapState = remember(point) { FootprintMapState() },
    photoGroups: List<FootprintPhotoGroup> = emptyList(),
    repo: DiaryScreenModel? = null,
    page: PageStamp? = null,
    onArrivalComplete: () -> Unit = {},
    diaryCities: Set<String> = emptySet(),
) {
    val app = LocalContext.current.applicationContext
    val uriHandler = LocalUriHandler.current
    val removed = state.removedCity
    val prefixes = remember(visited, removed?.code) {
        (visited + listOfNotNull(removed?.code)).filter(cityCodePattern::matches)
            .map { it.take(2) }.toSet()
    }
    val regions by key(base, prefixes) {
        produceState(base.cachedRegions(prefixes)) { value = base.loadRegions(app, prefixes) }
    }
    val shapes = remember(regions) { regions.values.flatMap { it.entries }.associate { it.toPair() } }
    val initialBounds = remember(base, point) {
        if (point == null) base.bounds else Rect(point.x - 3, point.y - 2, point.x + 3, point.y + 2)
    }
    val initial = remember(initialBounds) { FootprintCamera(initialBounds.center) }
    val markedCities = remember(visited, diaryCities) { visited + diaryCities }
    val cities = remember(base, markedCities, selected) {
        base.cities.sortedBy { city ->
            when (city.code) {
                selected -> 0
                in markedCities -> 1
                in overviewLabels -> 2
                else -> 3
            }
        }
    }
    val onOpenCity by rememberUpdatedState(onCity)
    val onArrived by rememberUpdatedState(onArrivalComplete)
    val hitShapes by rememberUpdatedState(shapes)
    val hitCities by rememberUpdatedState(cities.filter { it.code in markedCities })
    val hitRegions by rememberUpdatedState(visited)
    val labelPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val heart = remember {
        Path().apply {
            moveTo(0f, 4f)
            cubicTo(-1f, 3.4f, -5.5f, .6f, -5.5f, -2.2f)
            cubicTo(-5.5f, -5.4f, -1.7f, -6.1f, 0f, -3.5f)
            cubicTo(1.7f, -6.1f, 5.5f, -5.4f, 5.5f, -2.2f)
            cubicTo(5.5f, .6f, 1f, 3.4f, 0f, 4f)
            close()
        }
    }
    val added = state.addedCity
    var arrival by remember(added) { mutableFloatStateOf(if (added == null) 1f else 0f) }
    var departure by remember(removed) { mutableFloatStateOf(1f) }
    var cameraInput by remember { mutableIntStateOf(0) }
    val addReady = added != null && regions.containsKey(added.code.take(2))
    LaunchedEffect(added, addReady) {
        if (added == null || !addReady) return@LaunchedEffect
        val original = state.camera ?: initial
        val shapeBounds = shapes[added.code]?.bounds
        val regionalZoom = shapeBounds?.let { (5f / maxOf(it.width, it.height)).coerceIn(1.8f, 4.8f) } ?: 3.7f
        val target = FootprintCamera(added.point, original.zoom.coerceIn(regionalZoom, minOf(4.8f, regionalZoom * 1.15f)))
        val input = cameraInput
        var completed = false
        try {
            if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) {
                state.camera = target
                arrival = 1f
            } else {
                animate(0f, 1f, animationSpec = MotionTokens.footprintArrival<Float>()) { progress, _ ->
                    if (input == cameraInput) {
                        val focus = FastOutSlowInEasing.transform(progress.phase(0f, .70f))
                        state.camera = FootprintCamera(lerp(original.center, target.center, focus),
                            lerp(original.zoom, target.zoom, focus))
                    }
                    arrival = progress
                }
            }
            completed = true
        } finally {
            if (state.addedCity == added) {
                state.addedCity = null
                if (completed) onArrived()
            }
        }
    }
    LaunchedEffect(removed) {
        if (removed == null) return@LaunchedEffect
        try {
            if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor != 0f) {
                animate(0f, 1f, animationSpec = MotionTokens.page<Float>()) { progress, _ -> departure = 1f - progress }
            }
        } finally {
            if (state.removedCity == removed) state.removedCity = null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            color = mapPaper,
            shape = RoundedCornerShape(21.dp),
            border = BorderStroke(1.dp, DiaryLine),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val mapHeight = if (point == null) (maxWidth * .77f).coerceIn(244.dp, 440.dp) else 250.dp
                val bottom = 44.dp
                val margin = 18.dp
                val density = LocalDensity.current
                val mapSize = with(density) { Size(maxWidth.toPx(), mapHeight.toPx()) }
                val fitTargets = remember(point, visited, diaryCities, photoGroups, base, shapes, density) {
                    labelPaint.textSize = with(density) { 11.sp.toPx() }
                    if (point != null) return@remember emptyList()
                    val visitedTargets = if (photoGroups.isNotEmpty()) photoGroups.map { group ->
                        FootprintFitTarget(group.photos.firstOrNull { it.point != null }?.point ?: group.city.point,
                            group.photos.size, shapes[group.city.code]?.bounds, group.city.point,
                            labelPaint.measureText(group.city.name))
                    } else base.cities.filter { it.code in visited }.map {
                        FootprintFitTarget(it.point, 0, shapes[it.code]?.bounds, it.point,
                            labelPaint.measureText(it.name))
                    }
                    visitedTargets + base.cities.filter { it.code in diaryCities && it.code !in visited }.map {
                        FootprintFitTarget(it.point, 0, null, it.point, labelPaint.measureText(it.name))
                    }
                }
                val fitted = remember(fitTargets, mapSize, initialBounds, density) {
                    if (point != null) initial else footprintInitialCamera(fitTargets, mapSize, initialBounds,
                        with(density) { margin.toPx() }, with(density) { bottom.toPx() }, density.density)
                }
                val regionsReady = regions.keys.containsAll(prefixes)
                LaunchedEffect(state, fitted, regionsReady) {
                    if (regionsReady && state.camera == null) state.camera = fitted
                }
                val minimumZoom = minOf(1f, fitted.zoom)
                val camera = state.camera ?: fitted
                val photoTile = footprintPhotoTile(camera.zoom)
                val photoView = FootprintViewport(mapSize, initialBounds, camera,
                    with(density) { margin.toPx() }, with(density) { bottom.toPx() })
                val rankedPhotos = rankFootprintPhotos(
                    photoGroups.filter { it.city.code in visited && it.photos.isNotEmpty() },
                    selected, added?.code)
                val photographedCodes = rankedPhotos.mapTo(mutableSetOf()) { it.city.code }
                val photoAnchors = rankedPhotos.map { group ->
                        FootprintPhotoAnchor(group.city.code,
                            photoView.project(group.photos.firstOrNull { it.point != null }?.point ?: group.city.point),
                            group.photos.size)
                    }
                val placements = if (point == null && repo != null && page != null) {
                    placeFootprintPhotos(photoAnchors,
                        with(density) { photoTile.size.toPx() }, with(density) { photoTile.offset.toPx() },
                        mapSize, Rect(mapSize.width - with(density) { 158.dp.toPx() },
                            mapSize.height - with(density) { 53.dp.toPx() }, mapSize.width, mapSize.height),
                        footprintPhotoLimit(camera.zoom), with(density) { 2.dp.toPx() })
                } else emptyList()
                val photoBounds = placements.map { it.bounds }
                val photoByCode = placements.associateBy { it.code }
                fun changeZoom(scale: Float) {
                    val camera = state.camera ?: fitted
                    val zoom = (camera.zoom * scale).coerceIn(minimumZoom, 14f)
                    cameraInput++
                    state.camera = if (zoom == 1f) initial else camera.copy(zoom = zoom)
                }
                Canvas(
                    Modifier.fillMaxWidth().height(mapHeight)
                        .testTag("footprint-map")
                        .semantics { contentDescription = if (point == null) "全国城市地图" else "拍摄地点地图" }
                        .pointerInput(initialBounds, fitted) {
                            fun viewport() = FootprintViewport(
                                Size(size.width.toFloat(), size.height.toFloat()), initialBounds,
                                state.camera ?: fitted, margin.toPx(), bottom.toPx(),
                            )
                            detectTapGestures(
                                onDoubleTap = { tap ->
                                    val current = state.camera ?: fitted
                                    val view = viewport()
                                    val zoom = (current.zoom * 1.7f).coerceAtMost(14f)
                                    val anchor = view.unproject(tap)
                                    cameraInput++
                                    state.camera = FootprintCamera(
                                        (anchor - (anchor - current.center) * (current.zoom / zoom)).clampTo(initialBounds),
                                        zoom,
                                    )
                                },
                                onTap = { tap ->
                                    val view = viewport()
                                    val world = view.unproject(tap)
                                    val marker = hitCities.minByOrNull { (view.project(it.point) - tap).getDistanceSquared() }
                                        ?.takeIf { (view.project(it.point) - tap).getDistance() <= 24.dp.toPx() }
                                    val city = marker ?: hitCities.firstOrNull {
                                        it.code in hitRegions && hitShapes[it.code]?.contains(world) == true
                                    }
                                    city?.let { onOpenCity(it.code) }
                                },
                            )
                        }
                        .pointerInput(initialBounds, fitted) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var moved = Offset.Zero
                                var scaled = 1f
                                var dragging = false
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.any { it.isConsumed }) break
                                    val camera = state.camera ?: fitted
                                    val pan = event.calculatePan()
                                    val scale = event.calculateZoom()
                                    val twoFingers = event.changes.count { it.pressed } > 1
                                    if (!dragging) {
                                        moved += pan
                                        scaled *= scale
                                        val zoomDistance = abs(1 - scaled) * event.calculateCentroidSize(useCurrent = false)
                                        val mayPan = state.camera != null || twoFingers || abs(moved.x) > abs(moved.y)
                                        if (zoomDistance > viewConfiguration.touchSlop ||
                                            (mayPan && moved.getDistance() > viewConfiguration.touchSlop)) {
                                            dragging = true
                                            cameraInput++
                                        }
                                    }
                                    if (dragging && (pan != Offset.Zero || scale != 1f)) {
                                        val view = FootprintViewport(Size(size.width.toFloat(), size.height.toFloat()),
                                            initialBounds, camera, margin.toPx(), bottom.toPx())
                                        val zoom = (camera.zoom * scale).coerceIn(minimumZoom, 14f)
                                        val anchor = view.unproject(event.calculateCentroid(useCurrent = false))
                                        val center = anchor - (anchor - camera.center + pan / view.factor) * (camera.zoom / zoom)
                                        state.camera = FootprintCamera(center.clampTo(initialBounds), zoom)
                                        event.changes.forEach { change -> if (change.position != change.previousPosition) change.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        },
                ) {
                    val camera = state.camera ?: fitted
                    val view = FootprintViewport(size, initialBounds, camera, margin.toPx(), bottom.toPx())
                    val fill = FastOutSlowInEasing.transform(arrival.phase(.20f, .60f))
                    withTransform({
                        translate(view.origin.x, view.origin.y)
                        scale(view.factor, view.factor, Offset.Zero)
                    }) {
                        for (path in base.outlines) {
                            drawPath(path, provincePaper)
                            drawPath(path, provinceEdge, style = Stroke(.65.dp.toPx() / view.factor))
                        }
                        for (city in cities.asReversed()) {
                            val code = city.code
                            if (code !in visited && code != removed?.code) continue
                            val shape = shapes[code] ?: continue
                            val color = if (code == selected) selectedPink else visitedPink
                            val opacity = when (code) {
                                added?.code -> fill
                                removed?.code -> departure
                                else -> 1f
                            }
                            drawPath(shape.path, color, alpha = opacity)
                            drawPath(shape.path, if (code == selected) selectedEdge else visitedEdge, alpha = opacity,
                                style = Stroke((if (code == selected) 1.7.dp else 1.4.dp).toPx() / view.factor))
                        }
                    }
                    for (placement in placements) {
                        val anchor = photoAnchors.first { it.code == placement.code }.point
                        val edge = Offset(anchor.x.coerceIn(placement.bounds.left, placement.bounds.right),
                            anchor.y.coerceIn(placement.bounds.top, placement.bounds.bottom))
                        drawLine(visitedEdge, anchor, edge, alpha = .65f, strokeWidth = 1.dp.toPx())
                    }

                    val placed = mutableListOf<Rect>()
                    val controls = Rect(size.width - 158.dp.toPx(), size.height - 53.dp.toPx(), size.width, size.height)
                    labelPaint.textSize = 11.sp.toPx()
                    val markerCities = if (removed == null || removed.code in markedCities) hitCities else hitCities + removed
                    val allMarkerPositions = markerCities.associate { it.code to view.project(it.point) }
                    val visibleMarkers = visibleFootprintMarkers(markerCities, allMarkerPositions,
                        camera.zoom, selected, photoByCode.keys, 16.dp.toPx())
                    val markerPositions = visibleMarkers.associate { it.code to allMarkerPositions.getValue(it.code) }
                    val markerRadii = markerPositions.mapValues { (code, _) ->
                        when {
                            code in photographedCodes -> (if (code == selected) 3.5.dp else 3.dp).toPx()
                            code in diaryCities && code !in visited -> (if (code == selected) 5.5.dp else 4.5.dp).toPx()
                            code == selected -> 8.dp.toPx()
                            else -> 7.dp.toPx()
                        }
                    }
                    fun drawLabel(name: String, pos: Offset, cityCode: String? = null) {
                        if (pos.x !in 0f..size.width || pos.y !in 0f..size.height) return
                        val w = labelPaint.measureText(name)
                        val gutter = 3.dp.toPx()
                        val gap = (cityCode?.let(markerRadii::get) ?: 0f) + gutter
                        val h = labelPaint.descent() - labelPaint.ascent()
                        val left = pos.x - gap - w
                        val right = pos.x + gap
                        val above = pos.y - gap - h
                        val below = pos.y + gap
                        val middle = pos.y - h / 2
                        fun at(x: Float, y: Float) = Rect(x, y, x + w, y + h)
                        val candidates = listOf(at(right, middle), at(left, middle), at(pos.x - w / 2, above), at(pos.x - w / 2, below))
                            .let { if (cityCode == null) it else it + listOf(at(right, above), at(left, above), at(right, below), at(left, below)) }
                        val label = candidates.firstOrNull { candidate ->
                            candidate.left >= gutter && candidate.right <= size.width - gutter &&
                                candidate.top >= gutter && candidate.bottom <= size.height - gutter &&
                                !candidate.overlaps(controls) && placed.none { it.overlaps(candidate.inflate(gutter)) } &&
                                photoBounds.none { it.overlaps(candidate.inflate(gutter)) } &&
                                markerPositions.none { (code, marker) ->
                                    code != cityCode && candidate.inflate(markerRadii.getValue(code) + 1.dp.toPx()).contains(marker)
                                }
                        } ?: return
                        placed += label
                        val baseline = label.center.y - (labelPaint.ascent() + labelPaint.descent()) / 2
                        labelPaint.style = Paint.Style.STROKE
                        labelPaint.strokeWidth = 2.dp.toPx()
                        labelPaint.strokeJoin = Paint.Join.ROUND
                        labelPaint.color = provincePaper.toArgb()
                        drawContext.canvas.nativeCanvas.drawText(name, label.left, baseline, labelPaint)
                        labelPaint.style = Paint.Style.FILL
                        labelPaint.color = (if (cityCode != null) selectedMarker else mapLabel).toArgb()
                        drawContext.canvas.nativeCanvas.drawText(name, label.left, baseline, labelPaint)
                    }
                    for (city in cities) {
                        val active = city.code in markedCities
                        val context = city.code in overviewLabels || (camera.zoom >= 2.4f && city.code in regionalLabels)
                        if (active || context) drawLabel(city.name, view.project(city.point), city.code.takeIf { active })
                    }
                    if (camera.zoom >= 1.6f || point != null) {
                        labelPaint.textSize = 10.sp.toPx()
                        for ((name, center) in base.provinceLabels) drawLabel(name, view.project(center))
                    }

                    val halo = LinearOutSlowInEasing.transform(arrival.phase(.52f, .91f))
                    val reveal = LinearOutSlowInEasing.transform(arrival.phase(.68f, 1f))
                    for (city in visibleMarkers.asReversed()) {
                        val pos = markerPositions.getValue(city.code)
                        val isSelected = city.code == selected
                        val hasPhoto = city.code in photographedCodes
                        val diaryOnly = city.code in diaryCities && city.code !in visited
                        val color = if (isSelected) selectedMarker else markerPink
                        val opacity = when (city.code) {
                            removed?.code -> if (diaryOnly) 1f else departure
                            added?.code -> reveal
                            else -> 1f
                        }
                        val arriving = city.code == added?.code
                        if (arriving && halo > 0f && halo < 1f) {
                            drawCircle(color, lerp(7f, 21f, halo).dp.toPx(), pos,
                                alpha = .44f * (1f - halo), style = Stroke(1.25.dp.toPx()))
                        }
                        if (opacity == 0f) continue
                        val markerGrow = if (arriving && !hasPhoto) lerp(.72f, 1f, reveal) else 1f
                        val radius = markerRadii.getValue(city.code) * markerGrow
                        if (diaryOnly) {
                            drawCircle(if (isSelected) selectedMarker else DiarySage, radius, pos, alpha = opacity)
                            drawCircle(provincePaper, radius, pos, alpha = opacity, style = Stroke(1.dp.toPx()))
                        } else if (hasPhoto) {
                            drawCircle(color, radius, pos, alpha = opacity)
                            drawCircle(Color.White, radius, pos, alpha = opacity, style = Stroke(1.dp.toPx()))
                        } else {
                            val shaped = city.code in shapes
                            drawCircle(provincePaper, radius, pos, alpha = opacity)
                            drawCircle(color, radius, pos, alpha = opacity,
                                style = Stroke((if (shaped) .85.dp else 1.2.dp).toPx()))
                            val iconScale = (if (shaped) .8175.dp else .66.dp).toPx() * markerGrow
                            withTransform({
                                translate(pos.x, pos.y)
                                scale(iconScale, iconScale, Offset.Zero)
                            }) {
                                drawPath(heart, color, alpha = opacity)
                            }
                        }
                    }

                    point?.let {
                        val position = view.project(it)
                        drawCircle(provincePaper, 8.dp.toPx(), position)
                        drawCircle(markerPink, 5.dp.toPx(), position)
                    }
                }
                if (repo != null && page != null) {
                    val photoReveal = LinearOutSlowInEasing.transform(arrival.phase(.55f, .85f))
                    // Keep mounted thumbnail slots stable while placement priority changes.
                    for (group in photoGroups) {
                        val placement = photoByCode[group.city.code] ?: continue
                        key(group.city.code) {
                        val visiblePhotos = group.photos.take(3)
                        val last = visiblePhotos.lastIndex
                        Box(Modifier.offset { IntOffset(placement.bounds.left.roundToInt(),
                            placement.bounds.top.roundToInt()) }
                            .size(with(density) { placement.bounds.width.toDp() },
                                with(density) { placement.bounds.height.toDp() })
                            .graphicsLayer {
                                val reveal = if (group.city.code == added?.code) photoReveal else 1f
                                alpha = reveal
                                scaleX = .82f + .18f * reveal
                                scaleY = scaleX
                            }
                            .testTag("footprint-map-photo-group-${group.city.code}")) {
                            for (index in last downTo 0) {
                                val photo = visiblePhotos[index]
                                val corner = RoundedCornerShape(photoTile.corner)
                                Box(Modifier.offset(photoTile.offset * (last - index),
                                    photoTile.offset * (last - index))
                                    .size(photoTile.size).shadow(2.dp, corner)
                                    .background(Color.White, corner).padding(photoTile.border)
                                    .clip(RoundedCornerShape((photoTile.corner - photoTile.border).coerceAtLeast(0.dp)))
                                    .clickable { onCity(group.city.code) }
                                    .testTag("footprint-map-photo-${photo.id}")) {
                                    EntryThumbnail(repo, page, photo.assetId, null,
                                        modifier = Modifier.fillMaxSize(),
                                        description = "${group.city.name}纪念册照片",
                                        coverPlaceholder = { Box(Modifier.fillMaxSize().background(provincePaper)) })
                                }
                            }
                            if (group.count > 3) Surface(
                                modifier = Modifier.align(Alignment.BottomEnd),
                                color = selectedEdge, shape = RoundedCornerShape(6.dp),
                            ) {
                                Text("+${group.count - 3}", Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
                            }
                        }
                        }
                    }
                }
                Surface(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 5.dp),
                    color = provincePaper, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, DiaryLine),
                ) {
                    Row {
                        IconButton(onClick = { changeZoom(1.55f) },
                            modifier = Modifier.size(48.dp).testTag("footprint-map-zoom-in")) {
                            DiaryIcon("plus", "放大", tint = selectedMarker, size = 19.dp)
                        }
                        IconButton(onClick = { changeZoom(1f / 1.55f) },
                            modifier = Modifier.size(48.dp).testTag("footprint-map-zoom-out")
                                .semantics { contentDescription = "缩小" }) {
                            Canvas(Modifier.size(16.dp)) {
                                drawLine(selectedMarker, Offset(2.dp.toPx(), size.height / 2f),
                                    Offset(size.width - 2.dp.toPx(), size.height / 2f), strokeWidth = 1.8.dp.toPx())
                            }
                        }
                        IconButton(onClick = { cameraInput++; state.camera = if (state.camera == null) initial else null },
                            modifier = Modifier.size(48.dp).testTag("footprint-map-reset")) {
                            DiaryIcon("refresh", "重置地图", tint = selectedMarker, size = 18.dp)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall, color = DiaryMeta,
                modifier = Modifier.clickable(onClickLabel = "查看地图版权说明") {
                    uriHandler.openUri("https://www.openstreetmap.org/copyright")
                })
            if (point == null && diaryCities.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(7.dp).background(DiarySage, androidx.compose.foundation.shape.CircleShape))
                    Text("有日记记录", style = MaterialTheme.typography.labelSmall, color = DiaryMeta)
                }
            }
        }
    }
}
