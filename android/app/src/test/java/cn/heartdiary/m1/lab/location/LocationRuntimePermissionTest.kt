package cn.heartdiary.m1.lab.location

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocationRuntimePermissionTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test fun sendsOriginalWgs84CoordinatesToTheOfficialMapExactlyOnce() {
        assertEquals("https://uri.amap.com/marker?position=116.397128,39.916527&coordinate=wgs84",
            amapWgs84Marker(39.916527,116.397128))
    }

    @Test fun pausedLocationSharingKeepsItsPrivateServiceDormant() {
        val pm = context.packageManager
        val packageInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val requested = packageInfo.requestedPermissions.orEmpty().toSet()
        val locationPermissions = setOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.FOREGROUND_SERVICE_LOCATION)
        assertFalse(Manifest.permission.ACCESS_BACKGROUND_LOCATION in requested)
        assertNull(pm.resolveService(Intent(context, LocationSharingService::class.java), 0))
        if (listOf(".uipreview", ".hybridvalidation").any(context.packageName::endsWith)) {
            assertTrue(locationPermissions.intersect(requested).isEmpty())
        } else {
            assertTrue(requested.containsAll(locationPermissions))
            val service = pm.getServiceInfo(ComponentName(context, LocationSharingService::class.java),
                PackageManager.MATCH_DISABLED_COMPONENTS)
            assertFalse(service.enabled)
            assertFalse(service.exported)
        }
    }

    @Test fun recheckUpdatesRuntimeLocationWithoutRequiringNotifications() {
        val app = shadowOf(context)
        val coordinator = LocationSharingCoordinator.get(context)
        app.denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        app.grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        coordinator.recheck()
        assertEquals(LocationPermission.APPROXIMATE, coordinator.state.value.permission)
        assertEquals(LocalLocationChoice.UNSET, coordinator.state.value.choice)
        assertFalse(coordinator.state.value.running)

        app.denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        coordinator.recheck()
        assertEquals(LocationPermission.NONE, coordinator.state.value.permission)
        assertFalse(coordinator.state.value.running)
    }
}
