package cn.heartdiary.m1.lab.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal data class InstalledUpdateApp(val packageName: String, val versionCode: Long, val signerSha256: String)

@Suppress("DEPRECATION")
internal class UpdateApkVerifier(private val context: Context) {
    fun installed(): InstalledUpdateApp {
        val info = try {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) {
            throw UpdateFailure(UpdateError.PACKAGE)
        }
        if (info.packageName != UPDATE_PACKAGE) throw UpdateFailure(UpdateError.PACKAGE)
        val signer = signerFingerprint(info)
        if (signer != RELEASE_CERT_SHA256) throw UpdateFailure(UpdateError.SIGNER)
        return InstalledUpdateApp(info.packageName, info.longVersionCode, signer)
    }

    fun verify(file: File, manifest: UpdateManifest, installed: InstalledUpdateApp, checkActive: () -> Unit) {
        if (manifest.packageName != installed.packageName || installed.packageName != UPDATE_PACKAGE) {
            throw UpdateFailure(UpdateError.PACKAGE)
        }
        if (manifest.versionCode <= installed.versionCode) throw UpdateFailure(UpdateError.VERSION)
        if (installed.signerSha256 != RELEASE_CERT_SHA256 || manifest.signerCertSha256 != installed.signerSha256) {
            throw UpdateFailure(UpdateError.SIGNER)
        }
        if (!file.isFile || file.length() != manifest.apkSizeBytes) throw UpdateFailure(UpdateError.SIZE)
        val actualHash = try {
            file.inputStream().use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    digest.update(buffer, 0, count)
                }
                digest.digest().hex()
            }
        } catch (_: IOException) {
            throw UpdateFailure(UpdateError.STORAGE)
        }
        if (actualHash != manifest.sha256) throw UpdateFailure(UpdateError.HASH)
        checkActive()
        // Android 10's archive parser collects and verifies certificates only when GET_SIGNATURES
        // is present. Newer Android uses GET_SIGNING_CERTIFICATES. Read the modern signer result
        // from both, with no rotation history or legacy-signature fallback.
        val archive = try {
            context.packageManager.getPackageArchiveInfo(
                file.absolutePath, PackageManager.GET_SIGNATURES or PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } catch (_: RuntimeException) {
            null
        } ?: throw UpdateFailure(UpdateError.APK)
        checkActive()
        if (archive.packageName != installed.packageName) throw UpdateFailure(UpdateError.PACKAGE)
        if (archive.longVersionCode != manifest.versionCode || archive.versionName != manifest.versionName) {
            throw UpdateFailure(UpdateError.VERSION)
        }
        val minSdk = archive.applicationInfo?.minSdkVersion ?: throw UpdateFailure(UpdateError.APK)
        if (minSdk < 1 || minSdk > Build.VERSION.SDK_INT) throw UpdateFailure(UpdateError.ANDROID_VERSION)
        if (signerFingerprint(archive) != installed.signerSha256) throw UpdateFailure(UpdateError.SIGNER)
    }

    private fun signerFingerprint(info: PackageInfo): String {
        val signing = info.signingInfo ?: throw UpdateFailure(UpdateError.SIGNER)
        val signers = signing.apkContentsSigners
        if (signing.hasMultipleSigners() || signers == null || signers.size != 1) throw UpdateFailure(UpdateError.SIGNER)
        return MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray()).hex()
    }
}

private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
