package cn.heartdiary.m1.lab.message

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cn.heartdiary.m1.lab.LabEngine
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.DeviceAuthController
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

internal fun RequestStamp.messageIdentity() =
    copy(requestId = scopeNonce, entityId = null, draftRevision = null, submitRevision = null, mediaGeneration = null)

class MessageSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            val notifications = MessageNotifications.get(applicationContext)
            if (!notifications.canPost()) return Result.success()
            val engine = LabEngine.get(applicationContext, restoreQueue = false)
            val stamp = engine.state.value.stamp?.takeIf { it.accountKey in setOf("peng", "ping") }
                ?.messageIdentity()
                ?: return Result.success()
            val auth = DeviceAuthController.get(applicationContext)
            if (!auth.hasBoundSession(engine.deviceSessions, stamp)) return Result.success()
            suspend fun pull(identity: RequestStamp) =
                notifications.catchUp(identity, engine.pageSession(identity).token) {
                    engine.isCurrentOperation(identity) && notifications.canPost()
                }
            try {
                pull(stamp)
            } catch (_: MessageSessionExpired) {
                val renewed = auth.renewBoundSession(engine.deviceSessions, stamp)
                if (renewed == null) {
                    auth.rejectMessageSession(engine.deviceSessions, stamp)
                    return Result.success()
                }
                pull(renewed.messageIdentity())
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            if (runAttemptCount == 0) Result.retry() else Result.success()
        } catch (_: IllegalStateException) {
            Result.success()
        }
    }

    companion object {
        private const val WORK_NAME = "diary-message-catchup"
        private const val IMMEDIATE_WORK = "diary-message-catchup-now"
        private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        internal fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MessageSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(connected)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        internal fun catchUpNow(context:Context) {
            val request = OneTimeWorkRequestBuilder<MessageSyncWorker>().setConstraints(connected).build()
            WorkManager.getInstance(context).enqueueUniqueWork(IMMEDIATE_WORK, ExistingWorkPolicy.KEEP, request)
        }

        internal fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(IMMEDIATE_WORK)
        }
    }
}
