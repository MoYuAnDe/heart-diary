package cn.heartdiary.m1.lab.hybrid

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.MainActivity
import java.net.URI
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HybridValidationManifestTest {
    @Test fun networkPreflightUsesAnIsolatedPackageAndRealNativeLauncher() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertEquals(BuildConfig.APPLICATION_ID, app.packageName)
        assertTrue(app.packageName.endsWith(".hybridvalidation"))
        assertEquals("心动日记·云端预检", app.packageManager.getApplicationLabel(app.applicationInfo).toString())
        val launch = requireNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName))
        assertEquals(ComponentName(app, MainActivity::class.java), launch.component)
        assertFalse(BuildConfig.LEGACY_FIXTURE_LOGIN)
    }

    @Test fun onlyTheExplicitCloudOriginIsUsedForApiAndUpdateChecks() {
        val api = URI(BuildConfig.API_BASE)
        assertEquals("https", api.scheme)
        assertTrue(api.rawPath.isNullOrEmpty())
        assertFalse(api.host.lowercase().trimEnd('.').endsWith(".invalid"))
        assertEquals(BuildConfig.API_BASE, BuildConfig.UPDATE_BASE)
    }

    @Test fun mergedManifestAllowsRealNetworkingButHasNoInstallerOrLocationService() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES)
        val permissions = info.requestedPermissions.orEmpty().toSet()
        assertTrue(Manifest.permission.INTERNET in permissions)
        assertTrue(Manifest.permission.POST_NOTIFICATIONS in permissions)
        assertFalse(Manifest.permission.REQUEST_INSTALL_PACKAGES in permissions)
        assertFalse(info.receivers.orEmpty().any { it.name.endsWith("UpdateInstallReceiver") })
        assertFalse(info.services.orEmpty().any { it.name.endsWith("LocationSharingService") })
    }
}
