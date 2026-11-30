package cn.heartdiary.m1.lab.message

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cn.heartdiary.m1.lab.LabEngine
import cn.heartdiary.m1.lab.R
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.DeviceAuthController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch

internal fun messageServiceIdentity(stamp:RequestStamp?,bound:Boolean,notificationsAllowed:Boolean):RequestStamp? =
    stamp?.takeIf { bound && notificationsAllowed && it.accountKey in setOf("peng", "ping") }?.messageIdentity()

internal fun Flow<RequestStamp?>.messageBindings(
    confirmed: suspend (RequestStamp)->Boolean,
    current: (RequestStamp)->Boolean,
    notificationsAllowed: ()->Boolean,
):Flow<RequestStamp?> = map { it?.messageIdentity() }.distinctUntilChanged().transform { stamp ->
    val bound = stamp != null && confirmed(stamp)
    // A concurrent renewal can supersede the snapshot while the local binding is checked.
    if (stamp == null || current(stamp)) emit(messageServiceIdentity(stamp, bound, notificationsAllowed()))
}

/** Owns the single live message stream, including when no Activity is present. */
class MessageSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications by lazy { MessageNotifications.get(applicationContext) }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var collector: Job? = null
    private var started = false
    private var hasBinding = false
    private val permissionChanges = object : BroadcastReceiver() {
        override fun onReceive(context:Context,intent:Intent) {
            if (!notifications.canPost()) stopDelivery()
        }
    }
    private val networkChanges = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network:Network) {
            scope.launch {
                if (hasBinding && notifications.canPost()) MessageSyncWorker.catchUpNow(applicationContext)
            }
        }
    }

    override fun onBind(intent:Intent?): IBinder? = null

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if (!notifications.canPost()) {
            stopDelivery()
            return START_NOT_STICKY
        }
        if (started) return START_STICKY
        try {
            ServiceCompat.startForeground(this, FOREGROUND_ID, connectionNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        } catch (_: IllegalStateException) {
            scheduleFallback(applicationContext)
            stopSelf()
            return START_NOT_STICKY
        } catch (_: SecurityException) {
            scheduleFallback(applicationContext)
            stopSelf()
            return START_NOT_STICKY
        }
        started = true
        ContextCompat.registerReceiver(this, permissionChanges, IntentFilter().apply {
            addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
            addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        connectivity.registerDefaultNetworkCallback(networkChanges)
        collector = scope.launch { followBinding() }
        return START_STICKY
    }

    private suspend fun followBinding() {
        try {
            val engine = LabEngine.get(applicationContext, restoreQueue = false)
            val auth = DeviceAuthController.get(applicationContext)
            engine.state.map { it.stamp }.messageBindings(
                confirmed = { auth.hasBoundSession(engine.deviceSessions, it) },
                current = engine::isCurrentOperation,
                notificationsAllowed = notifications::canPost,
            ).collect { identity ->
                if (identity == null) {
                    stopDelivery()
                    return@collect
                }
                if (!hasBinding) {
                    hasBinding = true
                    MessageSyncWorker.schedule(applicationContext)
                    MessageSyncWorker.catchUpNow(applicationContext)
                }
                notifications.bind(this, engine, identity, notifications::canPost)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            stopDelivery()
        }
    }

    override fun onTaskRemoved(rootIntent:Intent?) {
        // The service already owns the stream. A swipe neither starts another service nor stops this one.
        if (!notifications.canPost()) stopDelivery()
        super.onTaskRemoved(rootIntent)
    }

    private fun stopDelivery() {
        hasBinding = false
        collector?.cancel()
        notifications.unbind(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (started) {
            unregisterReceiver(permissionChanges)
            connectivity.unregisterNetworkCallback(networkChanges)
            notifications.detach(this)
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        super.onDestroy()
    }

    private fun connectionNotification():Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "消息连接", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_hd_system_message)
            .setContentTitle("心动日记消息连接中")
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    internal companion object {
        const val CHANNEL_ID = "message_connection"
        private const val FOREGROUND_ID = 15102

        fun start(context:Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, MessageSyncService::class.java))
            } catch (_: IllegalStateException) {
                // The Activity may have left the foreground while Android handled the start.
                scheduleFallback(context)
            } catch (_: SecurityException) {
                scheduleFallback(context)
            }
        }

        private fun scheduleFallback(context:Context) {
            MessageSyncWorker.schedule(context)
            MessageSyncWorker.catchUpNow(context)
        }

        fun stop(context:Context) {
            context.stopService(Intent(context, MessageSyncService::class.java))
            MessageSyncWorker.cancel(context)
        }
    }
}
