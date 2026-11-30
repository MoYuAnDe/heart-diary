package cn.heartdiary.m1.lab.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

class UpdateTransport1041Test {
    private val base = "https://diary.example.org"
    private val path = "/updates/android/stable/heart-diary-1042.apk"
    private val origin = UpdateOrigin(base)

    @Test fun validatesStableManifestAndExactHttpsOrigin() {
        val manifest = parse(json())
        assertEquals(1042L, manifest.versionCode)
        assertEquals("$base$path", manifest.apkUrl)
        assertEquals(null, manifest.minSupportedVersionCode)
        assertTrue(isEmptyUpdateChannel("""{"code":"NO_STABLE_RELEASE"}"""))
        assertFalse(isEmptyUpdateChannel("""{"code":"NOT_FOUND"}"""))
        for (candidate in listOf(
            "http://diary.example.org$path", "https://other.test$path", "$path",
            "$base:444$path", "$base$path?token=invalid", "$base$path#anchor", "$base$path/",
            "$base/updates/android/stable/%68eart-diary-1042.apk", "$base/updates/android/stable/heart-diary-1041.apk",
            "https://user@diary.example.org$path",
        )) rejected(UpdateError.HOST) { parse(json().put("apkUrl", candidate)) }
    }

    @Test fun deviceCredentialsCannotCrossUpdateOrigins() {
        origin.requireBusinessOrigin(base)
        origin.requireBusinessOrigin("$base:443")
        for (other in listOf("http://diary.example.org", "$base:444", "https://other.test", "$base/api")) {
            rejected(UpdateError.HOST) { origin.requireBusinessOrigin(other) }
        }
        assertEquals("$base/updates/android/stable/ticket/heart-diary-1042.apk", origin.ticketUrl(1042).toString())
    }

    @Test fun refusesInvalidPackageChannelVersionSizeAndSigner() {
        rejected(UpdateError.PACKAGE) { parse(json().put("packageName", "invalid.pkg")) }
        rejected(UpdateError.CHANNEL) { parse(json().put("channel", "preview")) }
        rejected(UpdateError.VERSION) { parse(json().put("versionCode", "1042")) }
        rejected(UpdateError.VERSION) { parse(json().put("minSupportedVersionCode", 1043)) }
        rejected(UpdateError.SIZE) { parse(json().put("apkSizeBytes", MAX_APK_BYTES + 1)) }
        rejected(UpdateError.HASH) { parse(json().put("sha256", "x".repeat(64))) }
        val otherSigner = if (RELEASE_CERT_SHA256 == "a".repeat(64)) "b".repeat(64) else "a".repeat(64)
        rejected(UpdateError.SIGNER) { parse(json().put("signerCertSha256", otherSigner)) }
        rejected(UpdateError.SIGNER) { parse(json().put("signerCertSha256", "")) }
        rejected(UpdateError.MANIFEST) {
            readUpdateManifest(json().toString().dropLast(1) + ",\"versionCode\":1043}", origin)
        }
    }

    @Test fun partialContentCannotAppendAtWrongOffsetOrCrossSizeBoundary() {
        assertEquals(40L, downloadResponseOffset(206, 40, 100, "bytes 40-99/100", "60", null))
        assertEquals(0L, downloadResponseOffset(200, 40, 100, null, "100", "identity"))
        rejected(UpdateError.RANGE) { downloadResponseOffset(206, 40, 100, "bytes 39-99/100", "61", null) }
        rejected(UpdateError.RANGE) { downloadResponseOffset(206, 40, 100, "bytes 40-99/101", "60", null) }
        rejected(UpdateError.RANGE) { downloadResponseOffset(206, 0, 100, "bytes 0-99/100", "100", null) }
        rejected(UpdateError.RANGE) { downloadResponseOffset(416, 40, 100, "bytes */100", "0", null) }
        rejected(UpdateError.SIZE) { downloadResponseOffset(200, 0, 100, null, null, null) }
        rejected(UpdateError.SIZE) { downloadResponseOffset(200, 0, 100, null, "101", null) }
        rejected(UpdateError.SIZE) { downloadResponseOffset(206, 40, 100, "bytes 40-99/100", "60", "gzip") }
    }

    @Suppress("DEPRECATION")
    @Test fun platformVerifiesApkSignatureEvenWhenManifestHashMatchesTamperedArchive() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val verifier = UpdateApkVerifier(app)
        val installed = verifier.installed()
        val actual = File(app.applicationInfo.sourceDir)
        val prior = installed.copy(versionCode = installed.versionCode - 1)
        val manifest = parse(json()).copy(
            versionCode = installed.versionCode,
            versionName = app.packageManager.getPackageInfo(app.packageName, 0).versionName!!,
            apkSizeBytes = actual.length(),
            sha256 = digest(actual),
        )
        verifier.verify(actual, manifest, prior) {}
        rejected(UpdateError.VERSION) { verifier.verify(actual, manifest, installed) {} }
        rejected(UpdateError.VERSION) { verifier.verify(actual, manifest.copy(versionCode = installed.versionCode + 1), prior) {} }
        rejected(UpdateError.HASH) { verifier.verify(actual, manifest.copy(sha256 = "0".repeat(64)), prior) {} }

        val tampered = File.createTempFile("update-1041-tampered", ".apk", app.cacheDir)
        try {
            actual.copyTo(tampered, overwrite = true)
            appendZipComment(tampered)
            // Still parses the package metadata without requesting signature verification.
            assertNotNull(app.packageManager.getPackageArchiveInfo(tampered.absolutePath, 0))
            rejected(UpdateError.APK) {
                verifier.verify(tampered, manifest.copy(apkSizeBytes = tampered.length(), sha256 = digest(tampered)), prior) {}
            }
        } finally {
            tampered.delete()
        }
    }

    private fun appendZipComment(file: File) = RandomAccessFile(file, "rw").use {
        // The packaged app normally has no ZIP comment. Appending one leaves all ZIP entries
        // and the APK Signing Block intact, but changes the bytes covered by v2/v3 signatures.
        val eocd = it.length() - 22
        it.seek(eocd)
        assertEquals(0x504b0506, it.readInt())
        it.seek(eocd + 20)
        assertEquals(0, it.readUnsignedShort())
        it.seek(eocd + 20)
        it.write(byteArrayOf(1, 0, 65))
    }

    private fun digest(file: File): String = MessageDigest.getInstance("SHA-256").let { digest ->
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun json() = JSONObject()
        .put("schemaVersion", 1).put("packageName", UPDATE_PACKAGE).put("channel", "stable")
        .put("versionCode", 1042).put("versionName", "1042").put("releaseTitle", "新版心动日记")
        .put("releaseNotes", "更新说明\n第二行").put("apkUrl", "$base$path").put("apkSizeBytes", 4 * 1024 * 1024)
        .put("sha256", "a".repeat(64)).put("signerCertSha256", RELEASE_CERT_SHA256)
        .put("publishedAt", "2026-11-09T12:00:00Z").put("minSupportedVersionCode", JSONObject.NULL)

    private fun parse(json: JSONObject) = readUpdateManifest(json.toString(), origin)

    private fun rejected(code: UpdateError, operation: () -> Unit) {
        try {
            operation()
            fail("Expected $code")
        } catch (failure: UpdateFailure) {
            assertEquals(code, failure.code)
        }
    }
}
