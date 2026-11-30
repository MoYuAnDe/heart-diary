package cn.heartdiary.m1.lab.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import org.json.JSONObject

/** Only records this app's update session. It is never part of the diary's backup. */
internal class UpdateInstallJournal(context: Context) {
    private val storage = AtomicFile(File(context.noBackupFilesDir, "android-update-install.json"))

    fun read(): UpdateInstallRecord? {
        val bytes = try { storage.readFully() } catch (_: java.io.FileNotFoundException) { return null }
        if (bytes.size > 2048) throw IOException("INVALID_UPDATE_JOURNAL")
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        return UpdateInstallRecord(
            json.getInt("sessionId"),
            json.getString("nonce"),
            json.getLong("versionCode"),
            InstallStage.valueOf(json.getString("stage")),
            if (json.isNull("failureStatus")) null else json.getInt("failureStatus")
        ).also {
            check(it.sessionId >= 0 && it.versionCode > 0 &&
                it.nonce.matches(Regex("[0-9a-f-]{36}"))) { "INVALID_UPDATE_JOURNAL" }
        }
    }

    fun write(record: UpdateInstallRecord) {
        val data = JSONObject()
            .put("sessionId", record.sessionId)
            .put("nonce", record.nonce)
            .put("versionCode", record.versionCode)
            .put("stage", record.stage.name)
            .put("failureStatus", record.failureStatus ?: JSONObject.NULL)
        val output = storage.startWrite()
        try {
            output.write(data.toString().toByteArray(Charsets.UTF_8))
            storage.finishWrite(output)
        } catch (exception: Exception) {
            storage.failWrite(output)
            throw exception
        }
    }

    fun clear() = storage.delete()
}

internal class AndroidUpdateInstaller(private val context: Context) {
    private val installer get() = context.packageManager.packageInstaller

    fun canRequestInstall(): Boolean = try {
        context.packageManager.canRequestPackageInstalls()
    } catch (_: RuntimeException) {
        false
    }

    fun installedVersion(): Long {
        @Suppress("DEPRECATION")
        return context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    }

    fun isActive(sessionId: Int): Boolean = installer.getSessionInfo(sessionId) != null

    fun create(size: Long): Int {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(size)
        params.setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        return installer.createSession(params)
    }

    fun open(sessionId: Int): PackageInstaller.Session = installer.openSession(sessionId)

    fun abandon(sessionId: Int) {
        if (isActive(sessionId)) installer.abandonSession(sessionId)
    }

    fun commit(session: PackageInstaller.Session, record: UpdateInstallRecord) {
        val callback = Intent(context, UpdateInstallReceiver::class.java)
            .setAction(statusAction(context))
            .setData(Uri.Builder().scheme("heartdiary-update").authority("installer").appendPath(record.nonce).build())
        // PackageInstaller fills in status and confirmation extras. The mutable PendingIntent
        // still names a private component and is scoped to this installation's random token.
        val token = PendingIntent.getBroadcast(
            context, record.sessionId, callback, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        session.commit(token.intentSender)
    }

    companion object {
        fun statusAction(context: Context) = context.packageName + ".ANDROID_UPDATE_STATUS"
    }
}

/** Intentionally non-exported. This callback never launches an Activity. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AndroidUpdateInstaller.statusAction(context)) return
        val data = intent.data ?: return
        if (data.scheme != "heartdiary-update" || data.authority != "installer" || data.pathSegments.size != 1) return
        val nonce = data.lastPathSegment ?: return
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (id < 0) return
        val raw = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        val stage = when (raw) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> InstallStage.NEEDS_USER
            PackageInstaller.STATUS_SUCCESS -> InstallStage.ACKNOWLEDGED
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallStage.CANCELED
            PackageInstaller.STATUS_FAILURE, PackageInstaller.STATUS_FAILURE_BLOCKED,
            PackageInstaller.STATUS_FAILURE_INVALID, PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_STORAGE, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
            PackageInstaller.STATUS_FAILURE_TIMEOUT -> InstallStage.FAILED
            else -> return
        }
        val confirmation = if (stage == InstallStage.NEEDS_USER) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            }
        } else null
        val receiver = goAsync()
        UpdateController.get(context).onInstallerResult(id, nonce, stage, raw, confirmation) { receiver.finish() }
    }
}
