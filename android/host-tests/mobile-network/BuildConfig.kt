package cn.heartdiary.m1.lab

/** Host-only origin accepted by the real endpoint policy; the test JVM routes it
 * exclusively to its random-port synthetic HTTP server through ProxySelector. */
object BuildConfig {
 const val API_BASE = "http://127.0.0.1:47831"
 const val DEBUG = true
}
