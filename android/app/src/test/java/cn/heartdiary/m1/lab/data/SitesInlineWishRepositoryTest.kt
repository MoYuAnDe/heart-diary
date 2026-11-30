package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.sync.LabApi
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SitesInlineWishRepositoryTest {
    internal class Storage : PageData {
        override val api = LabApi()
        val cache = mutableMapOf<String, String>()
        var failWrites = false
        private fun key(stamp: RequestStamp, key: String) = "${stamp.accountKey}|${stamp.deviceId}|${stamp.datasetEpoch}|$key"
        override suspend fun pageSession(stamp: RequestStamp): MediaSession = error("TEST_TRANSPORT_UNAVAILABLE")
        override suspend fun applyUnauthorized(response: CapturedResponse, notice: String?, current: () -> Boolean) = false
        override suspend fun readPageCache(stamp: RequestStamp, key: String) = cache[key(stamp, key)]
        override suspend fun writePageCache(stamp: RequestStamp, key: String, value: String, immutable: Boolean,
            current: () -> Boolean, accept: (() -> Boolean)?): Boolean {
            if (failWrites || !current() || accept?.invoke() == false) return false
            cache[key(stamp, key)] = value
            return true
        }
        override suspend fun preparePrivateFormSubmission(stamp: RequestStamp, key: String, slot: String): PrivateDraftSubmission? = null
        override suspend fun pageDraftDeletion(stamp: RequestStamp, key: String, id: String, shape: String, current: () -> Boolean): LocalDraftDeletion = error("Unused")
        override suspend fun deletePageDraft(stamp: RequestStamp, key: String, id: String, shape: String, current: () -> Boolean) = false
    }
    private val stamp = PageStamp(RequestStamp("peng", "test-device", 1, "test-scope", "test-epoch"))
    private var page = DiaryPage(stamp = stamp, screen = Screen.WISHES, phase = "READY")
    private val access get() = PageAccess({ it == page.stamp }, { page }, { page = it }, { _, _ -> })

    @Test fun inlineInputFlushesAndRestoresWithoutReplacingTheStandaloneEditor() = runBlocking {
        val storage = Storage()
        val repository = WishesRepository(storage, access)
        repository.state.value = WishForm(id = "existing-editor", text = "另一份未提交内容")
        repository.enterInline(stamp)
        val id = repository.inlineComposer.value.id
        assertNotNull(repository.editInlineVisible(stamp, "离开前的最后输入"))
        repository.flushPending(stamp)
        assertFalse(repository.inlineComposer.value.pending)
        assertTrue(repository.inlineComposer.value.leaving)
        repository.cancelLeaving(stamp)
        assertFalse(repository.inlineComposer.value.leaving)
        assertEquals("existing-editor", repository.state.value.id)
        assertEquals("另一份未提交内容", repository.state.value.text)
        val next = stamp.copy(nonce = "reopened")
        page = page.copy(stamp = next)
        val restored = WishesRepository(storage, access)
        restored.enterInline(next)
        assertEquals(id, restored.inlineComposer.value.id)
        assertEquals("离开前的最后输入", restored.inlineComposer.value.text)
    }

    @Test fun failedDurableFlushRetainsPendingTextAndDoesNotLeave() = runBlocking {
        val storage = Storage()
        val repository = WishesRepository(storage, access)
        repository.enterInline(stamp)
        repository.editInlineVisible(stamp, "必须保留的输入")
        storage.failWrites = true
        assertTrue(runCatching { repository.flushInlinePending(stamp) }.isFailure)
        assertEquals("必须保留的输入", repository.inlineComposer.value.text)
        assertTrue(repository.inlineComposer.value.pending)
        assertFalse(repository.inlineComposer.value.leaving)
    }

    @Test fun unavailableTransportRetainsOneFrozenRequestForExplicitRetry() = runBlocking {
        val repository = WishesRepository(Storage(), access)
        repository.enterInline(stamp)
        repository.persistInlineEdit(stamp, checkNotNull(repository.editInlineVisible(stamp, "合成待提交愿望")))
        assertFalse(repository.submitInline(stamp))
        val request = repository.inlineComposer.value.frozen
        assertNotNull(request)
        assertEquals("PENDING", repository.inlineComposer.value.phase)
        assertFalse(repository.submitInline(stamp))
        assertEquals(request, repository.inlineComposer.value.frozen)
        assertEquals("合成待提交愿望", repository.inlineComposer.value.text)
    }

    @Test fun stalePageAndOtherAccountCannotReuseTheVisibleComposer() = runBlocking {
        val storage = Storage()
        val repository = WishesRepository(storage, access)
        repository.enterInline(stamp)
        repository.persistInlineEdit(stamp, checkNotNull(repository.editInlineVisible(stamp, "仅原账号可见")))
        val other = PageStamp(stamp.scope.copy(accountKey = "ping", scopeNonce = "another-account"))
        page = page.copy(stamp = other)
        assertNull(repository.editInlineVisible(stamp, "迟到的旧输入"))
        assertTrue(runCatching { repository.submitInline(stamp) }.isFailure)
        repository.enterInline(other)
        assertEquals("", repository.inlineComposer.value.text)
    }

    @Test fun remoteFalseDoesNotRestoreAnAlreadyCompletedForm() {
        assertTrue(PrivateDraftForms.blockedOn("wishes", "WISHES"))
        assertTrue(PrivateDraftForms.blockedOn("wishes", "WISH_EDITOR"))
        val row = JSONObject().put("id", "test-wish").put("text", "合成愿望").put("revision", 1)
            .put("done", false).put("deletedAt", JSONObject.NULL)
        assertFalse(remoteWishForm(row).done)
        assertEquals("", remoteWishForm(row).doneDate)
        row.put("done", "2026-02-30")
        assertFalse(remoteWishForm(row).done)
        row.put("done", "2026-11-18")
        assertTrue(remoteWishForm(row).done)
        assertEquals("2026-11-18", remoteWishForm(row).doneDate)
    }
}
