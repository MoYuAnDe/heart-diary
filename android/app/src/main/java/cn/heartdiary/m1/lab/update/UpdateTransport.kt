package cn.heartdiary.m1.lab.update

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import org.json.JSONObject

private const val MAX_MANIFEST_BYTES = 64 * 1024
private const val DISK_RESERVE_BYTES = 16L * 1024 * 1024
private val STAGED_NAME = Regex("stable-[0-9]+-[a-f0-9]{64}(?:\\.part)?\\.apk")

internal class UpdateTransport(context: Context, baseUrl: String, private val apiBaseUrl: String) {
    private val app = context.applicationContext
    private val origin = UpdateOrigin(baseUrl)
    private val verifier = UpdateApkVerifier(app)
    private val work = Mutex()

    suspend fun check(token: String): UpdateCheck = operation("check") {
        origin.requireBusinessOrigin(apiBaseUrl)
        val installed = verifier.installed()
        val active = currentCoroutineContext()
        request(origin.latestUrl, token = token) { connection, status ->
            when (status) {
                200 -> {
                    val body = readSmall(connection.inputStream) { active.ensureActive() }
                    val manifest = readUpdateManifest(body, origin)
                    if (manifest.versionCode > installed.versionCode) UpdateCheck.Available(manifest) else UpdateCheck.Current
                }
                404 -> {
                    val empty = connection.errorStream?.let { stream ->
                        isEmptyUpdateChannel(readSmall(stream) { active.ensureActive() })
                    } ?: false
                    if (empty) UpdateCheck.NoRelease else throw UpdateFailure(UpdateError.HTTP, status)
                }
                else -> throw UpdateFailure(UpdateError.HTTP, status)
            }
        }
    }

    suspend fun download(
        manifest: UpdateManifest,
        onProgress: (Long, Long) -> Unit,
        onVerifying: () -> Unit = {},
        token: String,
    ): File = operation("download") {
        origin.requireBusinessOrigin(apiBaseUrl)
        val installed = verifyCandidate(manifest)
        val url = origin.apkUrl(manifest.apkUrl, manifest.versionCode)
        val files = staging(manifest)
        val active = currentCoroutineContext()
        if (files.ready.isFile) {
            onProgress(manifest.apkSizeBytes, manifest.apkSizeBytes)
            onVerifying()
            return@operation verifyStaged(files.ready, manifest, installed) { active.ensureActive() }
        }
        storage {
            files.directory.listFiles()?.filter {
                it != files.partial && it != files.ready && it.name.matches(STAGED_NAME)
            }?.forEach { it.delete() }
        }
        if (files.partial.length() > manifest.apkSizeBytes) remove(files.partial)
        val initial = files.partial.length()
        onProgress(initial, manifest.apkSizeBytes)
        if (initial < manifest.apkSizeBytes) {
            if (files.directory.usableSpace < manifest.apkSizeBytes - initial + DISK_RESERVE_BYTES) {
                throw UpdateFailure(UpdateError.STORAGE)
            }
            try {
                val ticket = request(origin.ticketUrl(manifest.versionCode), method = "POST", token = token) { connection, status ->
                    if (status != 200) throw UpdateFailure(UpdateError.HTTP, status)
                    val body = readSmall(connection.inputStream) { active.ensureActive() }
                    val value = runCatching { JSONObject(body).getString("ticket") }.getOrNull()
                    value?.takeIf(HEX_SHA256::matches) ?: throw UpdateFailure(UpdateError.MANIFEST)
                }
                request(url, initial, token = token, ticket = ticket) { connection, status ->
                    active.ensureActive()
                    val start = downloadResponseOffset(
                        status, initial, manifest.apkSizeBytes,
                        connection.singleHeader("Content-Range", UpdateError.RANGE),
                        connection.singleHeader("Content-Length", UpdateError.SIZE),
                        connection.singleHeader("Content-Encoding", UpdateError.SIZE),
                    )
                    transfer(files.partial, connection, start, manifest.apkSizeBytes, onProgress) { active.ensureActive() }
                }
            } catch (failure: UpdateFailure) {
                // Transport failures can be resumed. Invalid response framing cannot be trusted.
                if (failure.code in listOf(UpdateError.SIZE, UpdateError.RANGE)) remove(files.partial)
                throw failure
            }
        }
        active.ensureActive()
        onVerifying()
        verifyStaged(files.partial, manifest, installed) { active.ensureActive() }
        active.ensureActive()
        storage {
            Files.move(files.partial.toPath(), files.ready.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        files.ready
    }

    // The installer calls this immediately before opening an install session; never use a cached
    // validation result, or promote a partial file on the install path.
    suspend fun validateReady(manifest: UpdateManifest): File = operation("verify-before-install") {
        val installed = verifyCandidate(manifest)
        val active = currentCoroutineContext()
        verifyStaged(staging(manifest).ready, manifest, installed) { active.ensureActive() }
    }

    private fun verifyCandidate(manifest: UpdateManifest): InstalledUpdateApp {
        val installed = verifier.installed()
        if (manifest.packageName != installed.packageName) throw UpdateFailure(UpdateError.PACKAGE)
        if (manifest.channel != "stable") throw UpdateFailure(UpdateError.CHANNEL)
        if (manifest.versionCode <= installed.versionCode || manifest.versionCode > MAX_UPDATE_VERSION) {
            throw UpdateFailure(UpdateError.VERSION)
        }
        if (manifest.signerCertSha256 != installed.signerSha256) throw UpdateFailure(UpdateError.SIGNER)
        if (!manifest.sha256.matches(HEX_SHA256)) throw UpdateFailure(UpdateError.HASH)
        if (manifest.apkSizeBytes !in 1..MAX_APK_BYTES) throw UpdateFailure(UpdateError.SIZE)
        origin.apkUrl(manifest.apkUrl, manifest.versionCode)
        return installed
    }

    private fun verifyStaged(
        file: File,
        manifest: UpdateManifest,
        installed: InstalledUpdateApp,
        checkActive: () -> Unit,
    ): File {
        try {
            verifier.verify(file, manifest, installed, checkActive)
        } catch (failure: UpdateFailure) {
            if (failure.code != UpdateError.STORAGE) remove(file)
            throw failure
        }
        return file
    }

    private data class Staging(val directory: File, val partial: File, val ready: File)

    private fun staging(manifest: UpdateManifest): Staging = storage {
        val directory = File(app.noBackupFilesDir, "android-updates-v1")
        if (!directory.isDirectory && !directory.mkdirs()) throw UpdateFailure(UpdateError.STORAGE)
        val stem = "stable-${manifest.versionCode}-${manifest.sha256}"
        Staging(directory, File(directory, "$stem.part.apk"), File(directory, "$stem.apk"))
    }

    private fun transfer(
        partial: File,
        connection: HttpsURLConnection,
        start: Long,
        total: Long,
        onProgress: (Long, Long) -> Unit,
        checkActive: () -> Unit,
    ) {
        if (start != 0L && partial.length() != start) throw UpdateFailure(UpdateError.STORAGE)
        connection.inputStream.use { input ->
            storage { FileOutputStream(partial, start != 0L) }.use { output ->
                var count = start
                var lastProgress = SystemClock.elapsedRealtime()
                val buffer = ByteArray(128 * 1024)
                onProgress(count, total)
                while (true) {
                    checkActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (count + read > total) throw UpdateFailure(UpdateError.SIZE)
                    storage { output.write(buffer, 0, read) }
                    count += read
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastProgress >= 100) {
                        onProgress(count, total)
                        lastProgress = now
                    }
                }
                if (count != total) throw UpdateFailure(UpdateError.INCOMPLETE)
                storage { output.fd.sync() }
                onProgress(count, total)
            }
        }
    }

    private fun readSmall(input: InputStream, checkActive: () -> Unit): String = input.use {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            checkActive()
            val count = it.read(buffer)
            if (count == -1) break
            if (bytes.size() + count > MAX_MANIFEST_BYTES) throw UpdateFailure(UpdateError.MANIFEST)
            bytes.write(buffer, 0, count)
        }
        try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        } catch (_: IOException) {
            throw UpdateFailure(UpdateError.MANIFEST)
        }
    }

    private fun <T> request(
        url: URL, offset: Long = 0, method: String = "GET", token: String, ticket: String? = null,
        handle: (HttpsURLConnection, Int) -> T,
    ): T {
        try {
            val connection = url.openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = method
                connection.useCaches = false
                connection.connectTimeout = 10_000
                connection.readTimeout = 12_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("Cache-Control", "no-cache")
                if (!HEX_SHA256.matches(token)) throw UpdateFailure(UpdateError.DEVICE_AUTH)
                connection.setRequestProperty("Authorization", "Bearer $token")
                connection.setRequestProperty("X-Android-Signer-Sha256", RELEASE_CERT_SHA256)
                ticket?.let { connection.setRequestProperty("X-APK-Download-Ticket", it) }
                if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
                val status = connection.responseCode
                if (status in 300..399) throw UpdateFailure(UpdateError.REDIRECT, status)
                if (status == 401 || status == 403) throw UpdateFailure(UpdateError.DEVICE_AUTH, status)
                if (status < 100) throw UpdateFailure(UpdateError.NETWORK)
                return handle(connection, status)
            } finally {
                connection.disconnect()
            }
        } catch (failure: UpdateFailure) {
            throw failure
        } catch (_: SSLException) {
            throw UpdateFailure(UpdateError.TLS)
        } catch (_: IOException) {
            throw UpdateFailure(UpdateError.NETWORK)
        }
    }

    private suspend fun <T> operation(name: String, block: suspend () -> T): T = withContext(Dispatchers.IO) {
        work.withLock {
            try {
                block()
            } catch (failure: UpdateFailure) {
                Log.w("DiaryUpdate", "$name ${failure.code} ${failure.httpStatus ?: ""}")
                throw failure
            }
        }
    }

    private fun remove(file: File) = storage {
        if (file.exists() && !file.delete()) throw UpdateFailure(UpdateError.STORAGE)
    }

    private inline fun <T> storage(block: () -> T): T = try {
        block()
    } catch (failure: UpdateFailure) {
        throw failure
    } catch (_: IOException) {
        throw UpdateFailure(UpdateError.STORAGE)
    } catch (_: SecurityException) {
        throw UpdateFailure(UpdateError.STORAGE)
    }
}

internal fun downloadResponseOffset(
    status: Int,
    requestedOffset: Long,
    size: Long,
    range: String?,
    length: String?,
    encoding: String?,
): Long {
    if (status == 416) throw UpdateFailure(UpdateError.RANGE, status)
    if (status != 200 && status != 206) throw UpdateFailure(UpdateError.HTTP, status)
    if (encoding != null && !encoding.equals("identity", ignoreCase = true)) throw UpdateFailure(UpdateError.SIZE)
    val start = if (status == 206) {
        if (requestedOffset !in 1 until size || range != "bytes $requestedOffset-${size - 1}/$size") {
            throw UpdateFailure(UpdateError.RANGE, status)
        }
        requestedOffset
    } else {
        if (range != null) throw UpdateFailure(UpdateError.RANGE, status)
        0L // A valid whole response to a range request restarts rather than appends.
    }
    if (length == null || length.any { it !in '0'..'9' } || length.toLongOrNull() != size - start) {
        throw UpdateFailure(UpdateError.SIZE)
    }
    return start
}

private fun HttpsURLConnection.singleHeader(name: String, error: UpdateError): String? {
    val matching = headerFields.entries.filter { it.key?.equals(name, ignoreCase = true) == true }
    if (matching.isEmpty()) return null
    if (matching.size != 1 || matching.single().value.size != 1) throw UpdateFailure(error)
    return matching.single().value.single()
}
