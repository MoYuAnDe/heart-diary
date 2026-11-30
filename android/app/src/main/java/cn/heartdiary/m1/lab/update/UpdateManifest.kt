package cn.heartdiary.m1.lab.update

import android.util.JsonReader
import android.util.JsonToken
import cn.heartdiary.m1.lab.BuildConfig
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.net.URL
import java.time.Instant
import java.util.Locale

internal const val UPDATE_PACKAGE = BuildConfig.APPLICATION_ID
internal const val RELEASE_CERT_SHA256 = BuildConfig.UPDATE_SIGNER_SHA256
internal const val MAX_APK_BYTES = 256L * 1024 * 1024
internal const val MAX_UPDATE_VERSION = 2_100_000_000L

internal enum class UpdateError {
    NETWORK, TLS, HTTP, REDIRECT, HOST, MANIFEST, PACKAGE, CHANNEL, VERSION, SIZE,
    HASH, SIGNER, ANDROID_VERSION, APK, STORAGE, INCOMPLETE, RANGE, DEVICE_AUTH,
}

internal class UpdateFailure(val code: UpdateError, val httpStatus: Int? = null) : IOException(code.name)

internal data class UpdateManifest(
    val schemaVersion: Int,
    val packageName: String,
    val channel: String,
    val versionCode: Long,
    val versionName: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val sha256: String,
    val signerCertSha256: String,
    val publishedAt: String,
    val minSupportedVersionCode: Long?,
)

internal sealed interface UpdateCheck {
    data class Available(val manifest: UpdateManifest) : UpdateCheck
    data object Current : UpdateCheck
    data object NoRelease : UpdateCheck
}

internal class UpdateOrigin(baseUrl: String) {
    private val base = parse(baseUrl).also {
        if (it.rawPath !in listOf("", "/")) throw UpdateFailure(UpdateError.HOST)
    }

    val latestUrl: URL get() = base.resolve("/updates/android/stable/latest.json").toURL()

    fun ticketUrl(versionCode: Long): URL =
        base.resolve("/updates/android/stable/ticket/heart-diary-$versionCode.apk").toURL()

    fun requireBusinessOrigin(value: String) {
        val api = parse(value)
        if (api.rawPath !in listOf("", "/") || !base.host.equals(api.host, ignoreCase = true) || port(base) != port(api)) {
            throw UpdateFailure(UpdateError.HOST)
        }
    }

    fun apkUrl(value: String, versionCode: Long): URL {
        val url = parse(value)
        val expectedPath = "/updates/android/stable/heart-diary-$versionCode.apk"
        if (!base.host.equals(url.host, ignoreCase = true) || port(base) != port(url) ||
            url.rawPath != expectedPath
        ) throw UpdateFailure(UpdateError.HOST)
        return base.resolve(expectedPath).toURL()
    }

    private fun parse(value: String): URI {
        val uri = try { URI(value) } catch (_: Exception) { throw UpdateFailure(UpdateError.HOST) }
        if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
            uri.rawQuery != null || uri.rawFragment != null || uri.port !in -1..65535 || uri.port == 0 ||
            uri.rawAuthority.endsWith(':')
        ) throw UpdateFailure(UpdateError.HOST)
        return uri
    }

    private fun port(uri: URI): Int = if (uri.port == -1) 443 else uri.port
}

internal fun readUpdateManifest(body: String, origin: UpdateOrigin): UpdateManifest {
    try {
        val values = readUpdateFields(body)
        fun str(key: String, max: Int, multiline: Boolean = false, allowEmpty: Boolean = false): String =
            (values[key] as? String)?.takeIf { s ->
                (allowEmpty || s.isNotBlank()) && s.length <= max && s.none { c ->
                    (c <= '\u001f' || c == '\u007f') && !(multiline && c in "\n\r\t")
                }
            } ?: throw UpdateFailure(UpdateError.MANIFEST)

        val schema = values["schemaVersion"] as? Long
        if (schema != 1L) throw UpdateFailure(UpdateError.MANIFEST)
        val pkg = str("packageName", 200)
        if (pkg != UPDATE_PACKAGE) throw UpdateFailure(UpdateError.PACKAGE)
        val channel = str("channel", 30)
        if (channel != "stable") throw UpdateFailure(UpdateError.CHANNEL)
        val version = (values["versionCode"] as? Long)?.takeIf { it in 1..MAX_UPDATE_VERSION }
            ?: throw UpdateFailure(UpdateError.VERSION)
        val minimum = values["minSupportedVersionCode"]?.let {
            (it as? Long)?.takeIf { n -> n in 1..version } ?: throw UpdateFailure(UpdateError.VERSION)
        }
        val size = (values["apkSizeBytes"] as? Long)?.takeIf { it in 1..MAX_APK_BYTES }
            ?: throw UpdateFailure(UpdateError.SIZE)
        val hash = (values["sha256"] as? String)?.lowercase(Locale.ROOT) ?: throw UpdateFailure(UpdateError.HASH)
        if (!hash.matches(HEX_SHA256)) throw UpdateFailure(UpdateError.HASH)
        val signer = (values["signerCertSha256"] as? String)?.lowercase(Locale.ROOT)
            ?: throw UpdateFailure(UpdateError.SIGNER)
        if (!signer.matches(HEX_SHA256) || signer != RELEASE_CERT_SHA256) throw UpdateFailure(UpdateError.SIGNER)
        val publishedAt = str("publishedAt", 40)
        Instant.parse(publishedAt)
        return UpdateManifest(
            schema.toInt(), pkg, channel, version, str("versionName", 80), str("releaseTitle", 120),
            str("releaseNotes", 4000, multiline = true, allowEmpty = true),
            origin.apkUrl(str("apkUrl", 512), version).toString(),
            size, hash, signer, publishedAt, minimum,
        )
    } catch (e: UpdateFailure) {
        throw e
    } catch (_: Exception) {
        throw UpdateFailure(UpdateError.MANIFEST)
    }
}

internal val HEX_SHA256 = Regex("[0-9a-f]{64}")

// Strict tokens prevent accepting a numeric string as a version or choosing between duplicate fields.
private fun readUpdateFields(body: String): Map<String, Any?> = JsonReader(StringReader(body)).use { reader ->
    buildMap {
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            if (containsKey(name)) throw UpdateFailure(UpdateError.MANIFEST)
            val value = when (reader.peek()) {
                JsonToken.STRING -> reader.nextString()
                JsonToken.NUMBER -> reader.nextString().let { raw ->
                    if (!raw.matches(Regex("[0-9]+"))) throw UpdateFailure(UpdateError.MANIFEST)
                    raw.toLong()
                }
                JsonToken.NULL -> reader.nextNull().let { null }
                else -> throw UpdateFailure(UpdateError.MANIFEST)
            }
            put(name, value)
        }
        reader.endObject()
        if (reader.peek() != JsonToken.END_DOCUMENT) throw UpdateFailure(UpdateError.MANIFEST)
    }
}

internal fun isEmptyUpdateChannel(body: String): Boolean = try {
    readUpdateFields(body)["code"] == "NO_STABLE_RELEASE"
} catch (_: Exception) {
    false
}
