package cn.heartdiary.m1.lab.preview

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException

/** Compile-time preview-only transport; never shipped in debug/release builds. */
internal object OfflinePreviewTransport {
    /** Installed before the real navigation/repositories start. No sockets exist. */
    fun install(backend: OfflinePreviewBackend) {
        URL.setURLStreamHandlerFactory { protocol ->
            if (protocol != "http" && protocol != "https") null else object : URLStreamHandler() {
                override fun openConnection(url: URL): URLConnection = connection(url, backend)
                override fun openConnection(url: URL, proxy: Proxy): URLConnection = connection(url, backend)
            }
        }
    }

    fun connection(url: URL, backend: OfflinePreviewBackend): HttpURLConnection {
        val allowed = url.host == "127.0.0.1" && url.userInfo == null &&
            ((url.protocol == "http" && url.port == 47831) || (url.protocol == "https" && url.port == 47832))
        if (!allowed) throw IOException("UI_PREVIEW_EXTERNAL_ORIGIN_BLOCKED")
        return LocalConnection(url, backend)
    }

    // Also satisfies UpdateTransport's HttpsURLConnection type check. It does
    // not claim a TLS handshake/certificate: every byte comes from local state.
    private class LocalConnection(url: URL, private val backend: OfflinePreviewBackend) : HttpsURLConnection(url) {
        private val request = ByteArrayOutputStream()
        private var reply: OfflinePreviewBackend.Reply? = null
        private fun response(): OfflinePreviewBackend.Reply = reply ?: backend.request(requestMethod, url.file, request.toString("UTF-8"))
            .also { reply = it; responseCode = it.status; connected = true }
        private fun bytes() = response().body.toString().toByteArray(Charsets.UTF_8)

        override fun setRequestMethod(value: String) {
            if (connected) throw java.net.ProtocolException("Already connected")
            if (value !in setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"))
                throw java.net.ProtocolException("Unsupported local method")
            method = value
        }
        override fun connect() { response() }
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getOutputStream(): OutputStream {
            if (connected) throw IOException("Already responded")
            return request
        }
        override fun getResponseCode() = response().status
        override fun getResponseMessage() = if (getResponseCode() == 200) "OK" else "Offline preview operation unavailable"
        override fun getInputStream(): InputStream {
            if (getResponseCode() >= 400) throw IOException("UI_PREVIEW_HTTP_${getResponseCode()}")
            return ByteArrayInputStream(bytes())
        }
        override fun getErrorStream(): InputStream? = if (getResponseCode() >= 400) ByteArrayInputStream(bytes()) else null
        override fun getContentType() = "application/json"
        override fun getContentLength() = bytes().size
        override fun getContentLengthLong() = bytes().size.toLong()
        override fun getHeaderFields(): Map<String, List<String>> = mapOf(
            "Content-Type" to listOf(contentType), "Content-Length" to listOf(contentLength.toString()),
            "Cache-Control" to listOf("no-store")
        )
        override fun getHeaderField(name: String?): String? = headerFields.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
        override fun getCipherSuite() = "OFFLINE_PREVIEW_NO_TLS"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = throw SSLPeerUnverifiedException("Offline preview has no remote peer")
    }
}
