package cn.heartdiary.m1.lab.location

import kotlin.math.abs
import java.util.Locale

internal fun amapWgs84Marker(latitude: Double, longitude: Double): String {
    require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    val position = String.format(Locale.ROOT, "%.6f,%.6f", longitude, latitude)
    return "https://uri.amap.com/marker?position=$position&coordinate=wgs84"
}

internal enum class LocalLocationChoice { UNSET, ON, OFF }

internal fun canShareLocation(choice: LocalLocationChoice, primary: Boolean, enabled: Boolean, consented: Boolean) =
    choice == LocalLocationChoice.ON && primary && enabled && consented

internal fun locationAdminViewConsentChange(
    primary: Boolean,
    enabled: Boolean,
    consented: Boolean,
    activeSource: Boolean,
    adminViewAllowed: Boolean?,
): Boolean? = if (primary && enabled && consented && activeSource) adminViewAllowed?.not() else null

internal fun locationIntervalSeconds(viewer: Boolean, moving: Boolean, lowPower: Boolean): Int = when {
    lowPower -> 180
    viewer -> 15
    moving -> 45
    else -> 180
}

internal fun locationRetrySeconds(interval: Int, failures: Int) =
    (interval * (1 shl failures.coerceIn(0, 5))).coerceAtMost(300)

internal fun validLocationCapture(fixElapsed: Long, nowElapsed: Long, requestedElapsed: Long, capturedAt: Long, nowWall: Long): Boolean {
    val age = nowElapsed - fixElapsed
    return fixElapsed >= requestedElapsed && age in 0..40_000 && capturedAt > 0 &&
        abs(capturedAt - (nowWall - age)) <= 20_000
}

internal fun locationPointStale(ageMillis: Long, intervalSeconds: Int) =
    ageMillis < 0 || ageMillis > maxOf(60, intervalSeconds * 3) * 1_000L

internal class LocationMotion {
    private var movementCount = 0
    private var stillCount = 0
    private var lastMovement = 0L
    private var moving = false

    fun update(distance: Double?, uncertainty: Double, speed: Double?, elapsed: Long): Boolean {
        val movement = (speed != null && speed >= 2.0) || (distance != null && distance > uncertainty + 18)
        val still = (speed != null && speed < 0.7) || (distance != null && distance < 8 && uncertainty <= 60)
        if (movement) {
            movementCount++
            stillCount = 0
            lastMovement = elapsed
            if (movementCount >= 2 || (speed != null && speed >= 3.5 && uncertainty <= 50)) moving = true
        } else {
            movementCount = 0
            stillCount = if (still) stillCount + 1 else 0
            if (stillCount >= 3 || elapsed - lastMovement > 180_000) moving = false
        }
        return moving
    }
}
