package cn.heartdiary.m1.lab.permissions

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LocationPermissionOfferTest {
    private fun offer(key: String) = PermissionOffer(RuntimeEnvironment.getApplication().getSharedPreferences(key, Context.MODE_PRIVATE))

    @Test fun notificationDenialAndLocationGrantHaveIndependentHistory() {
        val notifications = offer("notification-offer-independent")
        val location = offer("location-offer-independent")
        assertTrue(notifications.takeRequest(runtimeRequired = true, automatic = true))
        assertTrue(location.takeRequest(runtimeRequired = true))
        location.markGranted()
        assertFalse(location.takeRequest(runtimeRequired = true))
        assertFalse(notifications.takeRequest(runtimeRequired = true, automatic = true))
    }
}
