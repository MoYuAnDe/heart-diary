package cn.heartdiary.m1.lab.permissions

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class NotificationPermissionOfferTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("notification-permission-test", Context.MODE_PRIVATE)

    @Test fun automaticRuntimeRequestIsConsumedOnceAcrossRecreation() {
        val offer = PermissionOffer(prefs)
        assertFalse(offer.takeRequest(runtimeRequired = false, automatic = true))
        assertTrue(offer.takeRequest(runtimeRequired = true, automatic = true))
        assertFalse(PermissionOffer(prefs).takeRequest(runtimeRequired = true, automatic = true))
        assertFalse(PermissionOffer(prefs).takeRequest(runtimeRequired = true))
    }

    @Test fun previouslyDeferredOfferAllowsOnlyAnExplicitRequest() {
        val offer = PermissionOffer(prefs)
        prefs.edit().putBoolean("deferred", true).apply()
        assertFalse(offer.takeRequest(runtimeRequired = true, automatic = true))
        assertTrue(offer.takeRequest(runtimeRequired = true))
    }

    @Test fun aPreviouslyGrantedPermissionUsesSettingsAfterRevocation() {
        val offer = PermissionOffer(prefs)
        offer.markGranted()
        assertFalse(PermissionOffer(prefs).takeRequest(runtimeRequired = true, automatic = true))
        assertFalse(PermissionOffer(prefs).takeRequest(runtimeRequired = true))
    }
}
