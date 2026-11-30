package cn.heartdiary.m1.lab.data

fun main() {
    val sample = checkNotNull(PrivateDraftClock.sample(1_800_000_000_000L, 23, 800L, 1_000L))
    check(sample.editedAt(23, 1_200L) == 1_800_000_000_300L)
    check(sample.editedAt(24, 1_200L) == null)
    check(sample.editedAt(null, 1_200L) == null)
    check(sample.editedAt(23, 799L) == null)
    check(sample.editedAt(23, 15L * 24 * 60 * 60 * 1_000) == null)
    check(PrivateDraftClock.sample(1_800_000_000_000L, 23, 0L, 5_001L) == null)
    println("Private draft clock checks passed")
}
