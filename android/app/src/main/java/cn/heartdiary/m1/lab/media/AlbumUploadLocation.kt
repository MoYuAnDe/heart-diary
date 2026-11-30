package cn.heartdiary.m1.lab.media

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.coroutines.resume

internal fun Context.hasPreciseLocationPermission() =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun Context.canLocateAlbumUpload() = hasPreciseLocationPermission() ||
    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
    PackageManager.PERMISSION_GRANTED

internal fun albumCaptureMatchesDay(takenAt: String?, instant: Instant, zone: ZoneId): Boolean {
    if (takenAt == null) return false
    val withOffset = runCatching { OffsetDateTime.parse(takenAt) }.getOrNull()
    if (withOffset != null) return withOffset.toLocalDate() == instant.atOffset(withOffset.offset).toLocalDate()
    val local = runCatching { LocalDateTime.parse(takenAt) }.getOrNull() ?: return false
    return local.toLocalDate() == instant.atZone(zone).toLocalDate()
}

private fun Location.freshForegroundFix(maxAgeNanos: Long): Boolean =
    SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos in 0L..maxAgeNanos &&
        time > 0 && hasAccuracy() && accuracy.isFinite() && accuracy > 0 &&
        latitude in -90.0..90.0 && longitude in -180.0..180.0

/** The caller owns this foreground request. All providers are cancelled after the first usable fix. */
@SuppressLint("MissingPermission")
internal suspend fun Context.readForegroundLocationFix(maxAgeNanos: Long, current: () -> Boolean): Location? {
    if (!current() || !canLocateAlbumUpload()) return null
    val manager = getSystemService(LocationManager::class.java) ?: return null
    val precise = hasPreciseLocationPermission()
    val providers = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (precise) add(LocationManager.GPS_PROVIDER)
    }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
    if (providers.isEmpty()) return null
    return withTimeoutOrNull(15_000) {
        suspendCancellableCoroutine<Location?> { continuation ->
            val signals = providers.map { CancellationSignal() }
            continuation.invokeOnCancellation { signals.forEach(CancellationSignal::cancel) }
            var remaining = providers.size
            fun receive(location: Location?) {
                if (!continuation.isActive) return
                remaining--
                if (!current() || remaining == 0 || location?.freshForegroundFix(maxAgeNanos) == true) {
                    continuation.resume(location?.takeIf { current() && it.freshForegroundFix(maxAgeNanos) })
                    signals.forEach(CancellationSignal::cancel)
                }
            }
            for ((index,provider) in providers.withIndex()) {
                if (!continuation.isActive) break
                try {
                    LocationManagerCompat.getCurrentLocation(manager,provider,signals[index],mainExecutor,::receive)
                } catch (_: SecurityException) { receive(null) }
                  catch (_: IllegalArgumentException) { receive(null) }
            }
        }
    }
}

internal suspend fun Context.readAlbumUploadLocation(current: () -> Boolean): JSONObject? {
    val fix = readForegroundLocationFix(60_000_000_000L, current) ?: return null
    val offset=ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(fix.time)).totalSeconds/60
    return JSONObject().put("latitude",fix.latitude).put("longitude",fix.longitude).put("locatedAt",fix.time)
        .put("accuracyMeters",fix.accuracy.toDouble()).put("utcOffsetMinutes",offset)
}
