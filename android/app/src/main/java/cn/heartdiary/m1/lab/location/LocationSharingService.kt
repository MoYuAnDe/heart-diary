package cn.heartdiary.m1.lab.location

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import cn.heartdiary.m1.lab.MainActivity
import cn.heartdiary.m1.lab.R
import cn.heartdiary.m1.lab.RequestStamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class LocationSharingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var coordinator: LocationSharingCoordinator
    private lateinit var manager: LocationManager
    private var promoted = false
    private var notificationIdentity: String? = null
    private var drawerAllowed = false
    private var source: LocationSource? = null
    private var lastAttempt: Long? = null
    private var lastFix: CapturedLocation? = null
    private var failedFixes = 0
    private var motion = LocationMotion()

    override fun onCreate() {
        super.onCreate()
        coordinator = LocationSharingCoordinator.get(this)
        manager = getSystemService(LocationManager::class.java)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (promoted) return START_NOT_STICKY
        val nonce = intent?.getStringExtra(START_NONCE)
        val identity = intent?.getStringExtra(OPEN_PAGE_SCOPE_EXTRA)
        if (identity == null || !coordinator.permitsServiceStart(nonce)) {
            coordinator.serviceStartFailed(nonce)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification(identity), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (_: RuntimeException) {
            coordinator.serviceStartFailed(nonce)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        promoted = true
        notificationIdentity = identity
        drawerAllowed = notificationsAllowed()
        coordinator.serviceStarted(this)
        scope.launch {
            coordinator.sampling.collectLatest { sampling ->
                if (sampling != null) sample(sampling)
                else lastFix = null
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun sample(sampling: LocationSampling) {
        if (source != sampling.source) {
            source = sampling.source
            lastAttempt = null
            lastFix = null
            failedFixes = 0
            motion = LocationMotion()
        }
        while (scope.isActive) {
            val interval = locationRetrySeconds(sampling.intervalSeconds, failedFixes)
            lastAttempt?.let { delay((it + interval * 1_000L - SystemClock.elapsedRealtime()).coerceAtLeast(0L)) }
            val started = SystemClock.elapsedRealtime()
            val previous = lastFix?.takeIf { started - it.elapsed <= 600_000L }
            lastFix = previous
            lastAttempt = started
            val fix = freshLocation(sampling.intervalSeconds)
            if (fix == null || (previous != null && fix.elapsed <= previous.elapsed)) {
                failedFixes = (failedFixes + 1).coerceAtMost(5)
                coordinator.sampleFailed(this, sampling)
                coordinator.movement(this, motion.update(null, 0.0, null, SystemClock.elapsedRealtime()))
                continue
            }
            lastFix = fix
            val distance = previous?.let {
                val result = FloatArray(1)
                Location.distanceBetween(it.latitude, it.longitude, fix.latitude, fix.longitude, result)
                result[0].toDouble()
            }
            val moving = motion.update(distance, fix.accuracy + (previous?.accuracy ?: 0.0), fix.speed, fix.elapsed)
            val sent = coordinator.publish(this, sampling, fix, sampling.intervalSeconds)
            if (sent) {
                failedFixes = 0
            } else {
                failedFixes = (failedFixes + 1).coerceAtMost(5)
                coordinator.sampleFailed(this, sampling)
            }
            coordinator.movement(this, moving)
        }
    }

    @SuppressLint("MissingPermission") // Both registration and publication recheck the runtime grant.
    private suspend fun freshLocation(interval: Int): CapturedLocation? {
        val permission = coordinator.permission()
        if (permission == LocationPermission.NONE || !manager.isLocationEnabled) return null
        val providers = manager.getProviders(true).filter { provider ->
            provider == LocationManager.NETWORK_PROVIDER || (Build.VERSION.SDK_INT >= 31 && provider == LocationManager.FUSED_PROVIDER) ||
                (permission == LocationPermission.PRECISE && provider == LocationManager.GPS_PROVIDER)
        }
        if (providers.isEmpty()) return null
        val startNanos = SystemClock.elapsedRealtimeNanos()
        val wait = when {
            interval <= 15 -> 12_000L
            interval <= 45 -> 25_000L
            else -> 38_000L
        }
        var best: CapturedLocation? = null
        var listener: LocationListener? = null
        try {
            return withTimeoutOrNull(wait) {
                suspendCancellableCoroutine<CapturedLocation?> { continuation ->
                    val callback = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            if (!continuation.isActive) return
                            val candidate = capture(location, startNanos) ?: return
                            if (candidate.accuracy < (best?.accuracy ?: Double.POSITIVE_INFINITY)) best = candidate
                            if (permission == LocationPermission.APPROXIMATE || candidate.accuracy <= 100.0 ||
                                LocationManager.GPS_PROVIDER !in providers
                            ) continuation.resume(best)
                        }

                        override fun onProviderEnabled(provider: String) = Unit
                        override fun onProviderDisabled(provider: String) = Unit
                        @Suppress("OVERRIDE_DEPRECATION") // API 29 still calls this method.
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    }
                    listener = callback
                    val registered = providers.count { provider ->
                        try {
                            manager.requestLocationUpdates(provider, 1_000L, 0f, callback, Looper.getMainLooper())
                            true
                        } catch (_: SecurityException) {
                            false
                        } catch (_: IllegalArgumentException) {
                            false
                        }
                    }
                    if (registered == 0 && continuation.isActive) continuation.resume(null)
                }
            } ?: best
        } finally {
            listener?.let { callback -> runCatching { manager.removeUpdates(callback) } }
        }
    }

    private fun capture(location: Location, startNanos: Long): CapturedLocation? {
        val fixNanos = location.elapsedRealtimeNanos
        val elapsed = fixNanos / 1_000_000
        if (fixNanos < startNanos || !validLocationCapture(
                elapsed, SystemClock.elapsedRealtime(), startNanos / 1_000_000, location.time, System.currentTimeMillis(),
            ) || !location.hasAccuracy() || location.accuracy !in 0f..100_000f ||
            location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0
        ) return null
        val speed = location.speed.toDouble().takeIf {
            location.accuracy <= 50 && location.hasSpeed() && it.isFinite() && it >= 0 &&
                (!location.hasSpeedAccuracy() || location.speedAccuracyMetersPerSecond <= 1.2f)
        }
        return CapturedLocation(location.latitude, location.longitude, location.accuracy.toDouble(), location.time, elapsed, speed)
    }

    internal fun stopSharing() {
        scope.cancel()
        lastFix = null
        removeForegroundNotification()
        stopSelf()
    }

    internal fun refreshNotificationPermission() {
        val identity = notificationIdentity ?: return
        val allowed = notificationsAllowed()
        val becameAllowed = allowed && !drawerAllowed
        drawerAllowed = allowed
        if (becameAllowed) {
            // Android can suppress the initial notification when permission was denied.
            // Republish the same foreground notification when the user grants permission.
            runCatching { startForeground(NOTIFICATION_ID, notification(identity), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }
        }
    }

    private fun notificationsAllowed() = canShowNotification(getSystemService(NotificationManager::class.java))

    private fun removeForegroundNotification() {
        if (notificationIdentity == null) return
        notificationIdentity = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        scope.cancel()
        lastFix = null
        removeForegroundNotification()
        coordinator.serviceDestroyed(this)
        super.onDestroy()
    }

    private fun notification(identity: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "位置共享", NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        val open = Intent(this, MainActivity::class.java)
            .setAction(OPEN_PAGE_ACTION)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(OPEN_PAGE_EXTRA, true)
            .putExtra(OPEN_PAGE_SCOPE_EXTRA, identity)
        val content = PendingIntent.getActivity(this, NOTIFICATION_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_location)
            .setContentTitle("位置共享")
            .setContentText("轻触查看双方最后位置")
            .setContentIntent(content)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .build()
    }

    companion object {
        const val OPEN_PAGE_EXTRA = "cn.heartdiary.m1.lab.location.OPEN_PAGE"
        const val OPEN_PAGE_SCOPE_EXTRA = "cn.heartdiary.m1.lab.location.OPEN_PAGE_SCOPE"
        internal const val CHANNEL_ID = "location_sharing"
        private const val OPEN_PAGE_ACTION = "cn.heartdiary.m1.lab.location.OPEN_NOTIFICATION"
        private const val START_NONCE = "cn.heartdiary.m1.lab.location.START_NONCE"
        private const val NOTIFICATION_ID = 105501

        internal fun canShowNotification(manager: NotificationManager): Boolean {
            val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return false
            return manager.areNotificationsEnabled() && channel.importance != NotificationManager.IMPORTANCE_NONE
        }

        internal fun pageScope(stamp: RequestStamp) = "${stamp.accountKey}|${stamp.deviceId}|${stamp.datasetEpoch}"

        internal fun startIntent(context: Context, nonce: String, stamp: RequestStamp) =
            Intent(context, LocationSharingService::class.java)
                .putExtra(START_NONCE, nonce)
                .putExtra(OPEN_PAGE_SCOPE_EXTRA, pageScope(stamp))
    }
}
