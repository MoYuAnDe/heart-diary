package cn.heartdiary.m1.lab.sync

import java.net.URI

internal fun apiOriginAllowed(value: String, allowTestLoopback: Boolean): Boolean {
    if (allowTestLoopback && value == "http://127.0.0.1:47831") return true
    return runCatching {
        val uri = URI(value)
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null &&
            (uri.port == -1 || uri.port in 1..65535) && !uri.rawAuthority.endsWith(':')
    }.getOrDefault(false)
}
