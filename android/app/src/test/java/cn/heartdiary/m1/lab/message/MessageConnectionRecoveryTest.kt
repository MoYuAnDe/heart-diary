package cn.heartdiary.m1.lab.message

import cn.heartdiary.m1.lab.RequestStamp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import org.junit.Assert.*
import org.junit.Test

class MessageConnectionRecoveryTest {
    @Test fun aStream401RenewsOnceBeforeTheOwnerReconnectsWithTheNewSession() = runBlocking {
        var generation = 1
        var renewals = 0
        val used = mutableListOf<Int>()
        suspend fun attempt() = recoverMessageSession(stream = {
            used += generation
            if (generation == 1) checkMessageStreamStatus(401, once = false)
        }, renew = { renewals++; generation++; true })
        assertTrue(attempt())
        assertFalse(attempt())
        assertEquals(listOf(1, 2), used)
        assertEquals(1, renewals)
    }

    @Test fun aBindingChangeStopsDeliveryAndRepeatedForegroundEventsKeepOneSession() {
        val stamp = RequestStamp("peng", "device", 1, "scope", "dataset")
        assertNotNull(messageServiceIdentity(stamp, bound = true, notificationsAllowed = true))
        assertNull(messageServiceIdentity(stamp, bound = false, notificationsAllowed = true))
        assertNull(messageServiceIdentity(stamp, bound = true, notificationsAllowed = false))
        assertNull(messageServiceIdentity(stamp.copy(accountKey = "admin"), bound = true, notificationsAllowed = true))
        assertTrue(stamp.sameMessageSession(stamp.copy(requestId = "new-page", mediaGeneration = "media")))
        assertFalse(stamp.sameMessageSession(stamp.copy(sessionGeneration = 2)))
        assertFalse(stamp.sameMessageSession(stamp.copy(scopeNonce = "after-logout")))
    }

    @Test fun theServiceBindingFlowStartsOnceAndStopsWhenTheAuthorizedScopeIsRemoved() = runBlocking {
        val stamp = RequestStamp("ping", "device", 1, "scope", "dataset")
        val expired = stamp.copy(sessionGeneration = 0)
        val received = flowOf(expired, stamp, stamp.copy(requestId = "another-page", mediaGeneration = "photos"), null)
            .messageBindings(confirmed = { true }, current = { it.sessionGeneration != 0L }, notificationsAllowed = { true })
            .toList()
        assertEquals(listOf(stamp.messageIdentity(), null), received)
    }
}
