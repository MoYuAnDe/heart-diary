package cn.heartdiary.m1.lab.location

fun main() {
    check(!canShareLocation(LocalLocationChoice.UNSET, true, true, true))
    check(!canShareLocation(LocalLocationChoice.OFF, true, true, true))
    check(!canShareLocation(LocalLocationChoice.ON, false, true, true))
    check(!canShareLocation(LocalLocationChoice.ON, true, false, true))
    check(!canShareLocation(LocalLocationChoice.ON, true, true, false))
    check(canShareLocation(LocalLocationChoice.ON, true, true, true))

    check(locationAdminViewConsentChange(true, true, true, true, false) == true)
    check(locationAdminViewConsentChange(true, true, true, true, true) == false)
    check(locationAdminViewConsentChange(true, true, true, true, null) == null)
    check(locationAdminViewConsentChange(false, true, true, true, true) == null)
    check(locationAdminViewConsentChange(true, false, true, true, true) == null)
    check(locationAdminViewConsentChange(true, true, false, true, false) == null)
    check(locationAdminViewConsentChange(true, true, true, false, false) == null)

    check(locationIntervalSeconds(viewer = true, moving = false, lowPower = false) == 15)
    check(locationIntervalSeconds(viewer = false, moving = true, lowPower = false) == 45)
    check(locationIntervalSeconds(viewer = false, moving = false, lowPower = false) == 180)
    check(locationIntervalSeconds(viewer = true, moving = true, lowPower = true) == 180)
    check(locationRetrySeconds(15, Int.MAX_VALUE) == 300)

    val wall = 1_800_000_000_000L
    val elapsed = 90_000L
    check(validLocationCapture(89_500, elapsed, 89_000, wall - 500, wall))
    check(!validLocationCapture(88_999, elapsed, 89_000, wall - 1_001, wall))
    check(!validLocationCapture(90_001, elapsed, 89_000, wall, wall))
    check(!validLocationCapture(89_500, elapsed, 89_000, wall + 60_000, wall))
    check(!validLocationCapture(45_000, elapsed, 44_000, wall - 45_000, wall))

    val motion = LocationMotion()
    repeat(8) { check(!motion.update(30.0, 65.0, null, 1_000L + it * 15_000L)) }
    check(!motion.update(120.0, 20.0, null, 130_000L))
    check(motion.update(120.0, 20.0, null, 145_000L))
    check(motion.update(2.0, 20.0, 0.0, 160_000L))
    check(motion.update(2.0, 20.0, 0.0, 175_000L))
    check(!motion.update(2.0, 20.0, 0.0, 190_000L))
    check(LocationMotion().update(null, 10.0, 4.0, 10_000L))
    check(!locationPointStale(59_999, 15))
    check(locationPointStale(60_001, 15))
    check(!locationPointStale(539_999, 180))
    check(locationPointStale(540_001, 180))
    println("Location sharing policy passed")
}
