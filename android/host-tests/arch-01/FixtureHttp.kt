package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.sync.ApiReply
import cn.heartdiary.m1.lab.sync.LabApi
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLStreamHandler

/** In-process transport for the real LabApi. Any unregistered HTTP call fails. */
internal object FixtureHttp {
    val token = "a".repeat(64)
    private val api = LabApi()
    @Volatile private var exchange: Exchange? = null

    private data class Exchange(
        val path: String,
        val status: Int?,
        val body: String,
        val requestTag: String?,
        val responseTag: String?
    )

    fun install() {
        URL.setURLStreamHandlerFactory { protocol ->
            if (protocol != "http") null else object : URLStreamHandler() {
                override fun openConnection(url: URL): HttpURLConnection {
                    val current = checkNotNull(exchange) { "Unexpected host-test network access" }
                    check(url.host == "127.0.0.1" && url.port == 47831 && url.file == current.path)
                    return object : HttpURLConnection(url) {
                        override fun connect() = Unit
                        override fun disconnect() = Unit
                        override fun usingProxy() = false
                        override fun getResponseCode(): Int {
                            check(requestMethod == "GET")
                            check(getRequestProperty("Authorization") == "Bearer $token")
                            check(getRequestProperty("If-None-Match") == current.requestTag)
                            check(!instanceFollowRedirects)
                            return current.status ?: throw IOException("synthetic transport failure")
                        }

                        override fun getHeaderField(name: String?): String? =
                            if (name.equals("ETag", ignoreCase = true)) current.responseTag else null

                        override fun getInputStream(): ByteArrayInputStream {
                            check(current.status == 200) { "The 304 branch must leave the body unread" }
                            return stream()
                        }

                        override fun getErrorStream(): ByteArrayInputStream {
                            check((current.status ?: 0) >= 400)
                            return stream()
                        }

                        private fun stream() = ByteArrayInputStream(current.body.toByteArray(Charsets.UTF_8))
                    }
                }
            }
        }
    }

    suspend fun read(
        path: String, status: Int?, body: String,
        requestTag: String? = null, responseTag: String? = null
    ): ApiReply {
        check(exchange == null)
        exchange = Exchange(path, status, body, requestTag, responseTag)
        return try {
            api.call("GET", path, token, ifNoneMatch = requestTag?.removeSurrounding("\""))
        } finally {
            exchange = null
        }
    }
}
