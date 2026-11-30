package cn.heartdiary.m1.lab.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.IntSize
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.PageMotion
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.PageTransition
import cn.heartdiary.m1.lab.data.Screen
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlbumPhotoTransitionTest {
    private fun photo(id: String, revision: Long = 1) = JSONObject()
        .put("id", id).put("assetId", "same-asset").put("revision", revision)

    @Test fun matchingAssetCannotSubstituteAnotherPhotoOrRevision() {
        val identity = AlbumPhotoKey.read(photo("middle"))
        assertNotEquals(identity, AlbumPhotoKey.read(photo("last")))
        assertNotEquals(identity, AlbumPhotoKey.read(photo("middle", 2)))
    }

    @Test fun onlyMatchingNavigationCommitCanUseThePhoto() {
        val key = checkNotNull(AlbumPhotoKey.read(photo("last")))
        val detail = DiaryPage(
            screen = Screen.ALBUM_DETAIL, id = "last", phase = "READY", entry = photo("last"),
            transition = PageTransition(PageMotion.FORWARD, "grid"),
        )
        assertTrue(albumPhotoArrival(detail, "grid", Screen.ALBUM_DETAIL, key))
        assertFalse(albumPhotoArrival(detail, "different-route", Screen.ALBUM_DETAIL, key))
        assertFalse(albumPhotoArrival(detail.copy(filter = "delete"), "grid", Screen.ALBUM_DETAIL, key))
        assertFalse(albumPhotoArrival(detail.copy(phase = "FORBIDDEN"), "grid", Screen.ALBUM_DETAIL, key))
        assertFalse(albumPhotoArrival(detail.copy(transition = null), "grid", Screen.ALBUM_DETAIL, key))
        val album = DiaryPage(screen = Screen.ALBUM, transition = PageTransition(PageMotion.BACK, "detail"))
        assertTrue(albumPhotoArrival(album, "detail", Screen.ALBUM, key))
        assertTrue(albumPhotoArrival(album.copy(phase = "READY", rows = listOf(photo("last"))),
            "detail", Screen.ALBUM, key))
        assertFalse(albumPhotoArrival(album.copy(phase = "READY", rows = listOf(photo("middle"))),
            "detail", Screen.ALBUM, key))
        assertFalse(albumPhotoArrival(album.copy(phase = "READY", rows = emptyList()),
            "detail", Screen.ALBUM, key))
    }

    @Test fun capturedPreviewOwnsPixelsAndCannotBorrowFromAnotherPage() {
        val motion = AlbumPhotoTransition()
        val page = PageStamp(RequestStamp("peng", "device", 1, "scope", "epoch"))
        val key = checkNotNull(AlbumPhotoKey.read(photo("last")))
        val endpoint = AlbumPhotoTransition.Endpoint()
        val thumbnail = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        motion.endpoints[page to key] = endpoint
        endpoint.bounds = AlbumPhotoTransition.Bounds(Rect(0f, 0f, 12f, 12f), IntSize(100, 100))
        endpoint.bitmap = thumbnail
        assertNull(motion.begin(page.copy(nonce = "different"), key, Screen.ALBUM_DETAIL) { true })
        assertNull(motion.begin(page, key, Screen.ALBUM_DETAIL) { false })
        endpoint.positionReady = false
        assertNull(motion.begin(page, key, Screen.ALBUM_DETAIL) { true })
        endpoint.positionReady = true
        val captured = checkNotNull(motion.begin(page, key, Screen.ALBUM_DETAIL) { true })
        val destination = DiaryPage(
            stamp = page.copy(nonce = "detail"), screen = Screen.ALBUM_DETAIL, id = key.photoId, phase = "READY",
            entry = photo("last"), transition = PageTransition(PageMotion.FORWARD, page.nonce),
        )
        assertTrue(motion.arrives(destination))
        assertFalse(motion.arrives(destination.copy(stamp = page.copy(scope = page.scope.copy(accountKey = "ping")))))
        thumbnail.recycle()
        assertEquals(Color.RED, captured.image.asAndroidBitmap().getPixel(1, 1))
        motion.discard(captured)
        assertNull(motion.pending)
    }
}
