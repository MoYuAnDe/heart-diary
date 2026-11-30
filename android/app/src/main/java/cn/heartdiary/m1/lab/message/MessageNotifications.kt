package cn.heartdiary.m1.lab.message

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.MainThread
import cn.heartdiary.m1.lab.MainActivity
import cn.heartdiary.m1.lab.LabEngine
import cn.heartdiary.m1.lab.R
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.DeviceAuthController
import cn.heartdiary.m1.lab.sync.LabApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

internal data class MessageOpenRequest(
    val id: String,
    val revision: Long,
    private val role: String,
    private val deviceId: String,
    private val datasetEpoch: String,
) {
    fun matches(stamp: RequestStamp): Boolean =
        role == stamp.accountKey && deviceId == stamp.deviceId && datasetEpoch == stamp.datasetEpoch
}

internal class MessageSessionExpired : IOException("MESSAGE_SESSION_EXPIRED")

private fun RequestStamp.messageScope() = "$accountKey/$deviceId/$datasetEpoch"

internal fun RequestStamp.sameMessageSession(other:RequestStamp) =
    messageScope() == other.messageScope() && scopeNonce == other.scopeNonce &&
        sessionGeneration == other.sessionGeneration

internal suspend fun recoverMessageSession(stream:suspend ()->Unit, renew:suspend ()->Boolean):Boolean =
    try {
        stream()
        false
    } catch (_: MessageSessionExpired) {
        renew()
    }

internal fun checkMessageStreamStatus(status:Int, once:Boolean) {
    if (status == HttpURLConnection.HTTP_UNAUTHORIZED) throw MessageSessionExpired()
    if (once && status >= 500) throw IOException("MESSAGE_CATCHUP_UNAVAILABLE")
}

private const val CARD_SCOPE = "cn.heartdiary.m1.lab.message.CARD_SCOPE"
private const val CARD_IDS = "cn.heartdiary.m1.lab.message.CARD_IDS"
private const val CARD_REVISIONS = "cn.heartdiary.m1.lab.message.CARD_REVISIONS"

internal fun newMessageNotification(
    context: Context, tap: PendingIntent, count: Int, cardScope: ByteArray,
    refs: List<MessageRef> = emptyList(), alert: Boolean = true,
): Notification =
    Notification.Builder(context, MessageNotifications.CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_hd_system_message)
        .setContentTitle(if (count == 1) "收到一条新消息" else "收到 $count 条新消息")
        .setNumber(count)
        .setCategory(Notification.CATEGORY_MESSAGE)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentIntent(tap)
        .setAutoCancel(false)
        .addExtras(Bundle().apply {
            putByteArray(CARD_SCOPE, cardScope)
            putStringArray(CARD_IDS, refs.map { it.id }.toTypedArray())
            putLongArray(CARD_REVISIONS, refs.map { it.revision }.toLongArray())
        })
        .setOnlyAlertOnce(!alert)
        .build()

internal class MessageNotifications private constructor(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val preferences = context.getSharedPreferences("system-message-delivery", Context.MODE_PRIVATE)
    private val api = LabApi()
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val readerDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "HeartDiaryMessageStream")
    }.asCoroutineDispatcher()
    private val _deliveries = MutableStateFlow(0L)
    val deliveries = _deliveries.asStateFlow()
    private var binding: Binding? = null
    private var job: Job? = null
    private val deliveryLock = Mutex()
    private var confirmedScope: String? = null
    private var confirmedRefs = emptyList<MessageRef>()

    private class Binding(
        val stamp: RequestStamp,
        val token: suspend () -> String,
        val current: () -> Boolean,
        val renew: suspend () -> Boolean = { false },
        val owner: Any? = null,
    ) {
        @Volatile var connection: HttpURLConnection? = null
    }

    init {
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "新消息", NotificationManager.IMPORTANCE_DEFAULT))
    }

    @MainThread
    fun bind(owner: Any, engine: LabEngine, stamp: RequestStamp, enabled: () -> Boolean) {
        require(stamp.accountKey in setOf("peng", "ping"))
        val previous = binding
        if (previous != null && previous.owner === owner && previous.stamp.sameMessageSession(stamp) && job?.isActive == true) return
        if (previous != null && previous.stamp.messageScope() != stamp.messageScope()) manager.cancel(NOTIFICATION_ID)
        stop()
        val auth = DeviceAuthController.get(context)
        val next = Binding(stamp,
            token = { engine.pageSession(stamp).token },
            current = { engine.isCurrentOperation(stamp) && enabled() },
            renew = {
                val renewed = auth.renewBoundSession(engine.deviceSessions, stamp)
                if (renewed == null) auth.rejectMessageSession(engine.deviceSessions, stamp)
                renewed != null
            },
            owner = owner,
        )
        binding = next
        job = worker.launch { reconnect(next) }
        refreshReadCards()
    }

    @MainThread
    fun unbind(owner: Any) {
        MessageSyncWorker.cancel(context)
        detach(owner)
        manager.cancel(NOTIFICATION_ID)
    }

    @MainThread
    fun detach(owner: Any) {
        if (binding?.owner === owner) stop()
    }

    private fun stop() {
        val oldConnection = binding?.connection
        binding = null
        job?.cancel()
        job = null
        if (oldConnection != null) worker.launch(Dispatchers.IO) {
            runCatching { oldConnection.disconnect() }
        }
    }

    private suspend fun reconnect(active: Binding) {
        var backoff = 1_000L
        while (currentCoroutineContext().isActive && binding === active && active.current()) {
            val startedAt = SystemClock.elapsedRealtime()
            try {
                if (recoverMessageSession(stream = {
                    val token = active.token()
                    withContext(readerDispatcher) { stream(active, token) }
                }, renew = { binding === active && active.current() && active.renew() })) return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Transient failures retry within the current binding.
            }
            if (SystemClock.elapsedRealtime() - startedAt >= 10_000) backoff = 1_000
            delay(Random.nextLong(backoff / 2, backoff + 1))
            backoff = (backoff * 2).coerceAtMost(30_000)
        }
    }

    internal suspend fun catchUp(stamp: RequestStamp, token: String, current: () -> Boolean) = withContext(Dispatchers.IO) {
        val active = Binding(stamp, { token }, current)
        stream(active, token, once = true)
        reconcileCard(active, token)
    }

    private suspend fun stream(active: Binding, token: String, once: Boolean = false) {
        if (!active.current()) return
        require(token.matches(Regex("[a-f0-9]{64}")))
        val key = "cursor/${active.stamp.messageScope()}"
        var cursor = MessageCursor.parse(preferences.getString(key, null))
        val connection = api.messageStreamConnection(once)
        active.connection = connection
        try {
            currentCoroutineContext().ensureActive()
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4_000
            connection.readTimeout = 25_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "text/event-stream")
            connection.setRequestProperty("Cache-Control", "no-store")
            connection.setRequestProperty("Connection", "close")
            cursor?.let { connection.setRequestProperty("Last-Event-ID", it.toString()) }
            val status = connection.responseCode
            checkMessageStreamStatus(status, once)
            if (status != 200 || connection.contentType?.substringBefore(';') != "text/event-stream") return
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                readMessageEvents(reader, cursor) { progress ->
                    deliveryLock.withLock {
                        fun current() = (once || binding === active) && active.current()
                        if (!withContext(Dispatchers.Main.immediate) { current() } ||
                            MessageCursor.parse(preferences.getString(key, null)) != cursor) return@withLock false
                        val tapNonce = progress.latest?.let { openNonce() }
                        // Both transports share this watermark before posting a system notification.
                        check(preferences.edit().putString(key, progress.cursor.toString()).commit())
                        cursor = progress.cursor
                        withContext(Dispatchers.Main.immediate) {
                            if (!current()) return@withContext false
                            progress.latest?.let {
                                postNewMessages(active.stamp, progress.references, checkNotNull(tapNonce))
                                _deliveries.value++
                            }
                            true
                        }
                    }
                }
            }
        } finally {
            active.connection = null
            connection.disconnect()
        }
    }

    private fun openNonce(): String =
        preferences.getString(OPEN_NONCE, null) ?: UUID.randomUUID().toString().also {
            check(preferences.edit().putString(OPEN_NONCE, it).commit())
        }

    fun runtimePermissionMissing(): Boolean = Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun channelBlocked(): Boolean = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE

    fun canPost(): Boolean = !runtimePermissionMissing() && manager.areNotificationsEnabled() && !channelBlocked()

    private fun cardScope(stamp: RequestStamp, tapNonce: String) = MessageDigest.getInstance("SHA-256")
        .digest("$tapNonce/${stamp.messageScope()}".toByteArray(Charsets.UTF_8))

    private fun card(stamp: RequestStamp, tapNonce: String): Notification? = try {
        val scope = cardScope(stamp, tapNonce)
        manager.activeNotifications.firstOrNull { card ->
            card.id == NOTIFICATION_ID && card.tag == null &&
                card.notification.extras.getByteArray(CARD_SCOPE).contentEquals(scope)
        }?.notification
    } catch (_: SecurityException) { null }

    private fun Notification.references(): List<MessageRef> {
        val ids = extras.getStringArray(CARD_IDS) ?: return emptyList()
        val revisions = extras.getLongArray(CARD_REVISIONS) ?: return emptyList()
        if (ids.size != revisions.size || ids.size > MAX_SYSTEM_MESSAGE_REFS) return emptyList()
        return runCatching { ids.indices.map { MessageRef(ids[it], revisions[it]) } }.getOrDefault(emptyList())
    }

    fun confirmReads(stamp: RequestStamp, refs: List<MessageRef>) {
        if (refs.isEmpty()) return
        worker.launch {
            if (binding?.stamp?.messageScope() != stamp.messageScope()) return@launch
            applyConfirmedReads(stamp, refs)
            val nonce = preferences.getString(OPEN_NONCE, null) ?: return@launch
            if (card(stamp, nonce)?.references()?.isEmpty() == true) refreshReadCards()
        }
    }

    private fun applyConfirmedReads(stamp: RequestStamp, refs: List<MessageRef>) {
        if (confirmedScope != stamp.messageScope()) confirmedRefs = emptyList()
        confirmedScope = stamp.messageScope()
        confirmedRefs = mergeSystemMessageRefs(confirmedRefs, refs)
        val nonce = preferences.getString(OPEN_NONCE, null) ?: return
        val previous = card(stamp, nonce)?.references().orEmpty()
        val remaining = remainingSystemMessages(previous, refs)
        if (remaining == previous) return
        if (remaining.isEmpty()) manager.cancel(NOTIFICATION_ID)
        else postCard(stamp, remaining, nonce, alert = false)
    }

    fun refreshReadCards() {
        val active = binding ?: return
        worker.launch {
            try {
                if (binding === active && active.current()) reconcileCard(active, active.token())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The next authenticated refresh can reconcile the current card.
            }
        }
    }

    private suspend fun reconcileCard(active: Binding, token: String) {
        val nonce = preferences.getString(OPEN_NONCE, null) ?: return
        val refs = withContext(Dispatchers.Main.immediate) {
            if (active.current()) card(active.stamp, nonce)?.references() else null
        } ?: return
        val entries = JSONArray().apply { refs.forEach { put(JSONObject().put("id", it.id).put("revision", it.revision)) } }
        val reply = api.call("POST", "/api/v2/message-events/read-state", token, JSONObject().put("refs", entries).toString(),
            current = active.current)
        if (reply.status != 200) return
        fun parse(field: String): List<MessageRef> = reply.body.optJSONArray(field)?.let { array ->
            check(array.length() <= MAX_SYSTEM_MESSAGE_REFS)
            List(array.length()) { index -> array.getJSONObject(index).let { MessageRef(it.getString("id"), it.getLong("revision")) } }
        }.orEmpty()
        withContext(Dispatchers.Main.immediate) {
            if (!active.current()) return@withContext
            if (refs.isEmpty()) {
                if (card(active.stamp, nonce)?.references()?.isEmpty() != true || !reply.body.has("unread")) return@withContext
                val unread = parse("unread")
                if (unread.isEmpty()) manager.cancel(NOTIFICATION_ID)
                else postCard(active.stamp, unread, nonce, alert = false)
            } else applyConfirmedReads(active.stamp, parse("cleared"))
        }
    }

    private fun postNewMessages(stamp: RequestStamp, incoming: List<MessageRef>, tapNonce: String) {
        val refs = if (confirmedScope == stamp.messageScope()) remainingSystemMessages(incoming, confirmedRefs) else incoming
        if (refs.isEmpty()) return
        val previous = card(stamp, tapNonce)?.references().orEmpty()
        postCard(stamp, mergeSystemMessageRefs(previous, refs), tapNonce, alert = true)
    }

    private fun postCard(stamp: RequestStamp, refs: List<MessageRef>, tapNonce: String, alert: Boolean) {
        if (!canPost()) return
        val message = refs.last()
        val launch = Intent(context, MainActivity::class.java)
            .setAction(OPEN_MESSAGE)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(OPEN_NONCE, tapNonce)
            .putExtra("id", message.id)
            .putExtra("revision", message.revision)
            .putExtra("role", stamp.accountKey)
            .putExtra("deviceId", stamp.deviceId)
            .putExtra("datasetEpoch", stamp.datasetEpoch)
        val tap = PendingIntent.getActivity(context, NOTIFICATION_ID, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // The system settings can change between the permission check and notify.
        try {
            manager.notify(NOTIFICATION_ID, newMessageNotification(context, tap, refs.size, cardScope(stamp, tapNonce), refs, alert))
        } catch (_: SecurityException) {}
    }

    private fun decode(intent: Intent): MessageOpenRequest? = runCatching {
        if (intent.action != OPEN_MESSAGE) return null
        val tapNonce = preferences.getString(OPEN_NONCE, null) ?: return null
        if (intent.getStringExtra(OPEN_NONCE) != tapNonce) return null
        val ref = MessageRef(intent.getStringExtra("id").orEmpty(), intent.getLongExtra("revision", 0))
        val role = requireNotNull(intent.getStringExtra("role"))
        require(role in setOf("peng", "ping"))
        val deviceId = requireNotNull(intent.getStringExtra("deviceId"))
        val datasetEpoch = requireNotNull(intent.getStringExtra("datasetEpoch"))
        MessageOpenRequest(ref.id, ref.revision, role, deviceId, datasetEpoch)
    }.getOrNull()

    companion object {
        const val CHANNEL_ID = "new_messages"
        private const val NOTIFICATION_ID = 15101
        private const val OPEN_MESSAGE = "cn.heartdiary.m1.lab.OPEN_SYSTEM_MESSAGE"
        private const val OPEN_NONCE = "open_nonce"
        @Volatile private var instance: MessageNotifications? = null

        fun get(context: Context): MessageNotifications = instance ?: synchronized(this) {
            instance ?: MessageNotifications(context.applicationContext).also { instance = it }
        }

        fun openRequest(intent: Intent?): MessageOpenRequest? = intent?.let { instance?.decode(it) }
    }
}
