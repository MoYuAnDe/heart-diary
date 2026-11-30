package cn.heartdiary.m1.lab.location

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Looper
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.message.MessageNotifications
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocationSharingNotificationTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @Test fun showsOnlyTheLocationEntryEvenWithoutAnAvailableFix() = withService { service, coordinator ->
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(LocationCaptureState.NO_FIX, coordinator.state.value.capture)
        val foreground = shadowOf(service)
        val notification = foreground.lastForegroundNotification
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION, service.foregroundServiceType)
        assertEquals("位置共享", notification.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("轻触查看双方最后位置", notification.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        val channel = manager.getNotificationChannel(notification.channelId)
        assertEquals(LocationSharingService.CHANNEL_ID, channel.id)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        assertFalse(channel.shouldShowLights())
        assertFalse(channel.canShowBadge())
    }

    @Test fun keepsTheRequiredForegroundNotificationWhenTheDrawerIsBlockedAndRefreshesAfterGrant() {
        val notifications = shadowOf(manager)
        notifications.setNotificationsEnabled(false)
        withService { service, _ ->
            val foreground = shadowOf(service)
            val initial = foreground.lastForegroundNotification
            assertEquals(LocationSharingService.CHANNEL_ID, initial.channelId)
            service.refreshNotificationPermission()
            assertSame(initial, foreground.lastForegroundNotification)

            notifications.setNotificationsEnabled(true)
            service.refreshNotificationPermission()
            val restored = foreground.lastForegroundNotification
            assertFalse(initial === restored)
            assertEquals(initial.channelId, restored.channelId)
            service.refreshNotificationPermission()
            assertSame(restored, foreground.lastForegroundNotification)
        }
    }

    @Test fun blockingTheLocationChannelKeepsTheMessageChannelOpen() {
        MessageNotifications.get(context)
        manager.createNotificationChannel(NotificationChannel(LocationSharingService.CHANNEL_ID, "位置共享", NotificationManager.IMPORTANCE_NONE))
        withService { service, _ ->
            val foreground = shadowOf(service)
            val initial = foreground.lastForegroundNotification
            assertEquals(NotificationManager.IMPORTANCE_NONE, manager.getNotificationChannel(initial.channelId).importance)
            assertEquals(NotificationManager.IMPORTANCE_DEFAULT, manager.getNotificationChannel(MessageNotifications.CHANNEL_ID).importance)
            val notifications = shadowOf(manager)
            notifications.setNotificationsEnabled(false)
            service.refreshNotificationPermission()
            notifications.setNotificationsEnabled(true)
            service.refreshNotificationPermission()
            assertSame(initial, foreground.lastForegroundNotification)
        }
    }

    @Test fun stoppingTheServiceRemovesTheNotificationAndPreventsRepublishingIt() = withService { service, coordinator ->
        val notifications = shadowOf(manager)
        notifications.setNotificationsEnabled(false)
        service.refreshNotificationPermission()
        coordinator.unbind()
        val foreground = shadowOf(service)
        assertTrue(foreground.isForegroundStopped)
        assertTrue(foreground.notificationShouldRemoved)
        assertNull(notifications.getNotification(foreground.lastForegroundNotificationId))

        notifications.setNotificationsEnabled(true)
        service.refreshNotificationPermission()
        assertNull(notifications.getNotification(foreground.lastForegroundNotificationId))
    }

    private fun withService(check: (LocationSharingService, LocationSharingCoordinator) -> Unit) {
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        val location = shadowOf(context.getSystemService(LocationManager::class.java))
        location.setLocationEnabled(true)
        context.getSystemService(LocationManager::class.java).allProviders.forEach { location.setProviderEnabled(it, false) }
        val coordinator = LocationSharingCoordinator.get(context)
        val stamp = RequestStamp("peng", "fixture", 1, "session", "dataset")
        coordinator.bind(stamp, token = { awaitCancellation() }, current = { true })
        coordinator.setForeground(true)
        // Seed an already authorized sampler without any backend or GPS dependency.
        val state = ReflectionHelpers.getField<MutableStateFlow<LocationSharingUi>>(coordinator, "mutableState")
        state.value = state.value.copy(
            choice = LocalLocationChoice.ON,
            connection = LocationConnection.READY,
            server = LocationServerState(
                primary = true, primaryDeviceName = null, enabled = true, consented = true,
                adminViewAllowed = null, revision = 1, source = LocationSource(1, "fixture"), lastSequence = 0,
                viewerActive = false, ownPointState = SharedPointState.WAITING, ownPoint = null,
                peerPointState = SharedPointState.DISABLED, peerPoint = null,
                serverTime = 0, receivedElapsed = 0, retentionMillis = 300_000,
            ),
        )
        val nonce = "test-start"
        ReflectionHelpers.setField(coordinator, "startNonce", nonce)
        val controller = Robolectric.buildService(LocationSharingService::class.java).create()
        try {
            val service = controller.get()
            service.onStartCommand(LocationSharingService.startIntent(context, nonce, stamp), 0, 1)
            check(service, coordinator)
        } finally {
            coordinator.setForeground(false)
            coordinator.unbind()
            controller.destroy()
        }
    }
}
