package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp
import org.junit.Assert.*
import org.junit.Test

class AlbumViewerReturnTest {
    private val parent = PageStamp(RequestStamp("peng", "device-one", 3, "bound-session", "dataset-one"), "album-page")
    private val child = parent.copy(scope = parent.scope.copy(mediaGeneration = "editor-media"), nonce = "album-edit")
    private val intent = AlbumViewerReturn(parent.scope, "photo-one", "2026-11-18", "day", Screen.ALBUM, null, "month:2026-11")
    private fun page(stamp: PageStamp = child, screen: Screen = Screen.ALBUM_EDITOR, id: String = "photo-one") =
        DiaryPage(stamp = stamp, screen = screen, id = id, phase = "READY")
    private fun edit(date: String = intent.date, precision: String = "day", method: String = "PATCH") =
        AlbumForm("photo-one", "photo-one", date = date, precision = precision, caption = "已修改说明", revision = 4, method = method)

    @Test fun cancelEditAndCancelDeleteReturnToTheSamePhotoOnlyOnce() {
        for (screen in listOf(Screen.ALBUM_EDITOR, Screen.ALBUM_DETAIL)) {
            val returns = AlbumViewerReturns()
            val childPage = page(screen = screen)
            returns.bind(childPage, intent)
            assertEquals(intent, returns.take(childPage))
            assertNull("A consumed return must not reopen a later viewer", returns.take(childPage))
        }
    }

    @Test fun sameDayAcknowledgementKeepsTheViewerButMovedOrDeletedPhotosCloseIt() {
        val sameDay = AlbumViewerReturns().apply { bind(page(), intent); acknowledged(page(), edit()) }
        assertEquals(intent, sameDay.take(page()))

        for (accepted in listOf(edit(date = "2026-11-19"), edit(date = "2026-11", precision = "month"), edit(method = "DELETE"))) {
            val returns = AlbumViewerReturns().apply { bind(page(), intent); acknowledged(page(), accepted) }
            assertNull("A moved date or accepted deletion returns to the list", returns.take(page()))
        }
    }

    @Test fun anOldChildReceiptCannotChangeANewChildReturnDestination() {
        val returns = AlbumViewerReturns()
        val current = page(child.copy(nonce = "a-later-edit"))
        returns.bind(current, intent)
        returns.acknowledged(page(), edit(method = "DELETE"))
        assertNull("Old pages cannot consume this child return", returns.take(page()))
        assertEquals(intent, returns.take(current))
    }

    @Test fun anotherPhotoOrAnotherIdentityCannotBindTheReturn() {
        assertTrue(runCatching { AlbumViewerReturns().bind(page(id = "photo-two"), intent) }.isFailure)
        assertTrue(runCatching { AlbumViewerReturns().bind(page(screen = Screen.WISHES), intent) }.isFailure)
        val foreign = listOf(
            child.scope.copy(accountKey = "ping"), child.scope.copy(deviceId = "device-two"),
            child.scope.copy(datasetEpoch = "dataset-two"), child.scope.copy(scopeNonce = "another-binding"),
            child.scope.copy(sessionGeneration = 4),
        )
        for (scope in foreign) {
            assertTrue(runCatching { AlbumViewerReturns().bind(page(child.copy(scope = scope)), intent) }.isFailure)
        }
    }

    @Test fun restoringRequiresTheSameParentRouteAndAuthenticatedDataset() {
        val reopened = parent.copy(scope = parent.scope.copy(requestId = "new-read", mediaGeneration = "new-media"), nonce = "new-parent")
        val sameParent = DiaryPage(stamp = reopened, screen = Screen.ALBUM, filter = "month:2026-11")
        assertTrue("A new page nonce and media session are required on return", intent.matchesOrigin(sameParent))
        assertFalse(intent.matchesOrigin(sameParent.copy(filter = "day:2026-11-18")))
        assertFalse(intent.matchesOrigin(sameParent.copy(screen = Screen.ALBUM_DETAIL, id = "photo-one")))
        assertFalse(intent.matchesOrigin(sameParent.copy(stamp = reopened.copy(scope = reopened.scope.copy(accountKey = "ping")))))
    }

    @Test fun aReceiptForAnotherPhotoCannotCloseTheSelectedViewer() {
        val returns = AlbumViewerReturns().apply { bind(page(), intent) }
        returns.acknowledged(page(), edit(method = "DELETE").copy(id = "photo-two"))
        assertEquals(intent, returns.take(page()))
    }
}
