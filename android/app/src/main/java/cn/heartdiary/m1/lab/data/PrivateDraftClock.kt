package cn.heartdiary.m1.lab.data

internal data class PrivateDraftClock(val serverTime: Long, val boot: Int, val elapsed: Long) {
    fun editedAt(currentBoot: Int?, now: Long): Long? {
        val age = now - elapsed
        return if (currentBoot == boot && age in 0..MAX_AGE_MS) serverTime + age else null
    }

    companion object {
        private const val MAX_AGE_MS = 14L * 24 * 60 * 60 * 1_000
        private const val MAX_SAMPLE_RTT_MS = 2_000L

        fun sample(serverTime: Long, boot: Int?, before: Long, after: Long): PrivateDraftClock? {
            if (boot == null || serverTime !in 1_000_000_000_000L..4_102_444_800_000L) return null
            val rtt = after - before
            if (before < 0 || rtt !in 0..MAX_SAMPLE_RTT_MS) return null
            return PrivateDraftClock(serverTime, boot, before + rtt / 2)
        }
    }
}
