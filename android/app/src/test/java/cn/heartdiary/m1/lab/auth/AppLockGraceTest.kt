package cn.heartdiary.m1.lab.auth

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppLockGraceTest {
    @Test fun theOldPolicyDefaultsToFiveMinutesAndAllChoicesRoundTrip() {
        assertEquals(AppLockDelay.FIVE_MINUTES, AppLockDelay.read(JSONObject().put("version", 1)))
        for (choice in AppLockDelay.entries) {
            assertEquals(choice, AppLockDelay.read(JSONObject().put("autoLockDelay", choice.name)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AppLockDelay.read(JSONObject().put("autoLockDelay", "never"))
        }
    }

    @Test fun graceIsInclusiveAtExpiryAndCannotSurviveAProcessRestart() {
        for (delay in AppLockDelay.entries.filter { it.millis > 0 }) {
            val grace = AppLockGrace()
            grace.leave(500)
            assertTrue(grace.returnWithin(500 + delay.millis - 1, delay))
            assertFalse(grace.returnWithin(500 + delay.millis - 1, delay))
            grace.leave(500)
            assertFalse(grace.returnWithin(500 + delay.millis, delay))
            grace.leave(500)
            assertFalse(AppLockGrace().returnWithin(501, delay))
        }
        val immediate = AppLockGrace()
        immediate.leave(500)
        assertFalse(immediate.returnWithin(500, AppLockDelay.IMMEDIATE))
    }
}
