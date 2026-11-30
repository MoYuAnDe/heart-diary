package cn.heartdiary.m1.lab.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FootprintPhotoLayoutTest {
    @Test fun firstViewFitsFullXuchangAndShanghaiRegions() {
        val frame = Size(984f, 758f)
        val bounds = Rect(70f, -55f, 136f, -18f)
        val targets = listOf(
            FootprintFitTarget(Offset(113.9f, -34f), 1,
                Rect(113.058f, -34.408f, 114.321f, -33.69f)),
            FootprintFitTarget(Offset(121.5f, -31.2f), 1,
                Rect(120.851f, -31.872f, 123.226f, -30.671f)),
        )
        val camera = footprintInitialCamera(targets, frame, bounds, 47f, 115f, 2.625f)
        val factor = minOf((frame.width - 94f) / bounds.width,
            (frame.height - 94f - 115f) / bounds.height) * camera.zoom
        for (target in targets) {
            val region = target.region!!
            assertTrue(frame.width / 2 + (region.left - camera.center.x) * factor >= 42f)
            assertTrue(frame.width / 2 + (region.right - camera.center.x) * factor <= frame.width - 42f)
            assertTrue((frame.height - 115f) / 2 + (region.top - camera.center.y) * factor >= 42f)
            assertTrue((frame.height - 115f) / 2 + (region.bottom - camera.center.y) * factor <= frame.height - 42f)
        }
        assertTrue(camera.zoom > 3f)
    }

    @Test fun firstViewSpreadsTwoPhotoCitiesWithoutStretchingTheMap() {
        val frame = Size(984f, 758f)
        val bounds = Rect(70f, -55f, 136f, -18f)
        val targets = listOf(FootprintFitTarget(Offset(113.9f, -34f), 1),
            FootprintFitTarget(Offset(121.5f, -31.2f), 1))
        val camera = footprintInitialCamera(targets, frame, bounds, 47f, 115f, 2.625f)
        val factor = minOf((frame.width - 94f) / bounds.width,
            (frame.height - 94f - 115f) / bounds.height) * camera.zoom
        val positions = targets.map { frame.width / 2 + (it.point.x - camera.center.x) * factor }
        assertTrue(positions.min() / frame.width in 0.14f..0.20f)
        assertTrue(positions.max() / frame.width in 0.80f..0.86f)
        assertTrue(camera.zoom <= 6.4f)
    }

    @Test fun firstViewHasNationalEmptyStateAndBoundedRegionalZoom() {
        val frame = Size(984f, 758f)
        val bounds = Rect(70f, -55f, 136f, -18f)
        val national = footprintInitialCamera(emptyList(), frame, bounds, 47f, 115f, 2.625f)
        assertEquals(FootprintCamera(bounds.center), national)
        val single = footprintInitialCamera(listOf(FootprintFitTarget(Offset(121.5f, -31.2f), 1)),
            frame, bounds, 47f, 115f, 2.625f)
        assertEquals(4.2f, single.zoom)
        val close = footprintInitialCamera(listOf(FootprintFitTarget(Offset(121.5f, -31.2f), 1),
            FootprintFitTarget(Offset(120.6f, -31.3f), 1)), frame, bounds, 47f, 115f, 2.625f)
        assertEquals(6.4f, close.zoom)
        val noPhotos = footprintInitialCamera(listOf(FootprintFitTarget(Offset(113.9f, -34f), 0)),
            frame, bounds, 47f, 115f, 2.625f)
        assertEquals(4.2f, noPhotos.zoom)
    }

    @Test fun zoomBandsAndDensityLimitsMatchMapContract() {
        assertEquals(FootprintPhotoTile(22.dp, 1.5.dp, 6.dp, 4.dp), footprintPhotoTile(3.6f))
        assertEquals(FootprintPhotoTile(28.dp, 2.dp, 7.dp, 5.dp), footprintPhotoTile(4.5f))
        assertEquals(FootprintPhotoTile(34.dp, 2.dp, 8.dp, 6.dp), footprintPhotoTile(5.5f))
        assertEquals(FootprintPhotoTile(42.dp, 2.5.dp, 10.dp, 7.dp), footprintPhotoTile(6.5f))
        assertEquals(FootprintPhotoTile(52.dp, 3.dp, 12.dp, 8.dp), footprintPhotoTile(7.5f))
        assertEquals(12, footprintPhotoLimit(1f))
        assertEquals(20, footprintPhotoLimit(4.8f))
        assertEquals(36, footprintPhotoLimit(8f))
    }

    @Test fun selectedThenRecentThenMorePhotosWin() {
        val groups = listOf("a" to 2, "b" to 6, "c" to 1, "d" to 4).map { (code, count) ->
            FootprintPhotoGroup(FootprintCity(code, code, "省", Offset.Zero),
                listOf(FootprintMapPhoto(code, code, null)), count)
        }
        assertEquals(listOf("c", "a", "b", "d"),
            rankFootprintPhotos(groups, "c", "a").map { it.city.code })
    }

    @Test fun nationalMarkersYieldToSelectedAndPhotographedCities() {
        val cities = listOf("plain", "photo", "selected", "far").map { code ->
            FootprintCity(code, code, "省", Offset.Zero)
        }
        val positions = mapOf("plain" to Offset(100f, 100f), "photo" to Offset(108f, 100f),
            "selected" to Offset(104f, 100f), "far" to Offset(180f, 100f))
        assertEquals(listOf("selected", "far"),
            visibleFootprintMarkers(cities, positions, 1f, "selected", setOf("photo"), 16f).map { it.code })
        assertEquals(listOf("photo", "far"),
            visibleFootprintMarkers(cities, positions, 1f, null, setOf("photo"), 16f).map { it.code })
        assertEquals(cities, visibleFootprintMarkers(cities, positions, 3f, null, emptySet(), 16f))
    }

    @Test fun denseGroupsMoveOrYieldWithoutMoreThanThirtyFivePercentOcclusion() {
        val anchors = List(36) { FootprintPhotoAnchor(it.toString(), Offset(100f, 100f), 3) }
        val placed = placeFootprintPhotos(anchors, 52f, 8f, Size(220f, 220f),
            Rect(190f, 190f, 220f, 220f), 36, 2f)
        assertTrue(placed.size < anchors.size)
        assertEquals("0", placed.first().code)
        for (a in placed.indices) for (b in a + 1 until placed.size) {
            val left = placed[a].bounds
            val right = placed[b].bounds
            val width = (minOf(left.right, right.right) - maxOf(left.left, right.left)).coerceAtLeast(0f)
            val height = (minOf(left.bottom, right.bottom) - maxOf(left.top, right.top)).coerceAtLeast(0f)
            assertTrue(width * height <= .35f * minOf(left.width * left.height, right.width * right.height))
        }
        val spread = List(36) { index ->
            FootprintPhotoAnchor(index.toString(), Offset(50f + index % 6 * 80, 50f + index / 6 * 80), 1)
        }
        assertEquals(12, placeFootprintPhotos(spread, 22f, 4f, Size(520f, 520f),
            Rect(490f, 490f, 520f, 520f), footprintPhotoLimit(1f), 2f).size)
    }
}
