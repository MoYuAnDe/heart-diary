package cn.heartdiary.m1.lab.auth

import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class ForegroundIdentityCheckTest {
    private val stamp = RequestStamp("peng", "device", 1, "scope", "dataset")

    @Test fun onlyTheRecentVerifiedScopeUsesASilentCheck() {
        val check = ForegroundIdentityCheck()
        assertFalse(check.recent(stamp, 100))
        check.confirm(stamp, 100)
        assertTrue(check.recent(stamp.copy(requestId = "other-page"), 300_099))
        assertFalse(check.recent(stamp, 300_100))
        assertFalse(check.recent(stamp.copy(scopeNonce = "other-account"), 101))
        assertFalse(check.recent(stamp, 99))
    }

    @Test fun aSilentUnauthorizedReplyImmediatelyRevokesTheCurrentScope() = runBlocking {
        val check = ForegroundIdentityCheck()
        var current = true
        var rejectionCount = 0
        val revoked = check.recheck(stamp, { ApiReply(401, JSONObject()) }, { current }) {
            rejectionCount++
            current = false
        }
        assertEquals(ForegroundIdentityResult.REJECTED, revoked)
        assertFalse(current)
        assertEquals(1, rejectionCount)
        val stale = check.recheck(stamp, { ApiReply(401, JSONObject()) }, { current }) { rejectionCount++ }
        assertEquals(ForegroundIdentityResult.STALE, stale)
        assertEquals(1, rejectionCount)
    }

    @Test fun unavailableNetworkPreservesLocalAccessButUnreadableCredentialsRejectIt() = runBlocking {
        val check = ForegroundIdentityCheck()
        var denials = 0
        assertEquals(ForegroundIdentityResult.OFFLINE, check.recheck(stamp, { throw IOException() }, { true }) { denials++ })
        assertEquals(0, denials)
        assertEquals(ForegroundIdentityResult.REJECTED, check.recheck(stamp, { error("UNREADABLE_SESSION") }, { true }) { denials++ })
        assertEquals(1, denials)
    }
}
