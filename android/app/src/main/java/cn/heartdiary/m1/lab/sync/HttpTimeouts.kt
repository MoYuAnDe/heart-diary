package cn.heartdiary.m1.lab.sync

/** NAS requests need room for mobile-network latency while remaining bounded.
 * Read timeout limits a wait with no incoming bytes, not the whole transfer.
 * This policy does not retry requests or change their cancellation/identity rules. */
internal object HttpTimeouts {
 const val CONNECT_MILLIS = 10_000
 const val READ_IDLE_MILLIS = 30_000
}
