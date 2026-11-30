package cn.heartdiary.m1.lab.location

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal enum class LocationConnection { CHECKING, READY, OFFLINE, UNAVAILABLE }
internal enum class LocationPermission { NONE, APPROXIMATE, PRECISE }
internal enum class LocationCaptureState { STOPPED, WAITING, SENT, NO_FIX, START_FAILED }

internal data class LocationSharingUi(
    val account: String? = null,
    val choice: LocalLocationChoice = LocalLocationChoice.UNSET,
    val closePending: Boolean = false,
    val server: LocationServerState? = null,
    val connection: LocationConnection = LocationConnection.CHECKING,
    val permission: LocationPermission = LocationPermission.NONE,
    val systemLocationOn: Boolean = false,
    val lowPower: Boolean = false,
    val capture: LocationCaptureState = LocationCaptureState.STOPPED,
    val running: Boolean = false,
    val busy: Boolean = false,
    val notice: String? = null,
    val adminViewNotice: String? = null,
) {
    val adminViewConsentChange: LocationAdminViewConsentChange?
        get() {
            if (closePending || connection != LocationConnection.READY) return null
            val current = server ?: return null
            val source = current.source ?: return null
            val enabled = locationAdminViewConsentChange(current.primary, current.enabled, current.consented, true, current.adminViewAllowed)
                ?: return null
            return LocationAdminViewConsentChange(enabled, current.revision, source)
        }
}

internal data class LocationSampling(val source: LocationSource, val intervalSeconds: Int)

/** All state changes run on Main. Session and visibility predicates also fence network writes. */
internal class LocationSharingCoordinator private constructor(private val context: Context) {
    private class Binding(
        val stamp: RequestStamp,
        var token: suspend () -> String,
        @Volatile var current: () -> Boolean,
    ) {
        val choiceKey = "choice|${stamp.accountKey}|${stamp.deviceId}"
        val closeKey = "close|${LocationSharingService.pageScope(stamp)}"
        val adminViewKey = "admin-view|${LocationSharingService.pageScope(stamp)}"
        var registered = false
        @Volatile var pendingCloseId: String? = null
        var pendingAdminView: LocationAdminViewConsentRequest? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val requests = Mutex()
    private val api = LocationSharingApi()
    private val preferences = context.getSharedPreferences("location_sharing", Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(LocationSharingUi())
    val state = mutableState.asStateFlow()
    private val mutableSampling = MutableStateFlow<LocationSampling?>(null)
    val sampling = mutableSampling.asStateFlow()

    @Volatile private var binding: Binding? = null
    @Volatile private var foreground = false
    @Volatile private var foregroundExit = 0L
    private var refreshNeeded = false
    @Volatile private var page: (() -> Boolean)? = null
    private var advertisedView: Binding? = null
    @Volatile private var service: LocationSharingService? = null
    private var closingService: LocationSharingService? = null
    private var startNonce: String? = null
    private var startAttempted = false
    private var moving = false
    private var failures = 0

    init {
        scope.launch { poll() }
    }

    fun bind(stamp: RequestStamp, token: suspend () -> String, current: () -> Boolean) {
        if (stamp.accountKey !in setOf("peng", "ping")) {
            unbind()
            return
        }
        val active = binding
        if (active != null && sameSession(active.stamp, stamp)) {
            active.token = token
            active.current = current
            return
        }
        unbind()
        val next = Binding(stamp, token, current)
        binding = next
        val stored = preferences.getString(next.choiceKey, null)
        next.pendingCloseId = preferences.getString(next.closeKey, null)
        next.pendingAdminView = LocationAdminViewConsentRequest.decode(preferences.getString(next.adminViewKey, null))
        mutableState.value = LocationSharingUi(
            account = stamp.accountKey,
            choice = LocalLocationChoice.entries.firstOrNull { it.name == stored } ?: LocalLocationChoice.UNSET,
            closePending = next.pendingCloseId != null,
            permission = permission(),
        )
        refreshNeeded = true
        wake.trySend(Unit)
    }

    fun unbind() {
        binding = null
        advertisedView = null
        startAttempted = false
        failures = 0
        stopService()
        mutableState.value = LocationSharingUi()
        wake.trySend(Unit)
    }

    fun setForeground(eligible: Boolean) {
        refreshPermission()
        if (foreground == eligible) return
        foreground = eligible
        if (eligible) {
            startAttempted = false
            refreshNeeded = true
        } else {
            foregroundExit++
            clearPoints()
            mutableState.value = mutableState.value.copy(adminViewNotice = null)
        }
        wake.trySend(Unit)
    }

    fun showPage(visibleNow: () -> Boolean): () -> Unit {
        page = visibleNow
        refreshNeeded = true
        wake.trySend(Unit)
        return {
            if (page === visibleNow) {
                page = null
                clearPoints()
                mutableState.value = mutableState.value.copy(adminViewNotice = null)
                wake.trySend(Unit)
            }
        }
    }

    fun recheck() {
        refreshPermission()
        refreshNeeded = true
        wake.trySend(Unit)
    }

    fun retryFromPage() {
        if (!isPageVisible()) return
        startAttempted = false
        recheck()
    }

    fun permission(): LocationPermission = when {
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED -> LocationPermission.PRECISE
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED -> LocationPermission.APPROXIMATE
        else -> LocationPermission.NONE
    }

    private fun refreshPermission() {
        val permission = permission()
        val current = mutableState.value
        if (current.permission != permission) mutableState.value = current.copy(permission = permission)
        if (permission == LocationPermission.NONE && (service != null || startNonce != null)) {
            stopService()
            startAttempted = false
        }
    }

    fun isBoundTo(stamp: RequestStamp): Boolean = binding?.let { valid(it) && sameSession(it.stamp, stamp) } == true

    fun enable(visibleNow: () -> Boolean) {
        val active = binding ?: return
        val current = mutableState.value
        val server = current.server ?: return
        if (!valid(active) || !foreground || !visibleNow() || current.busy || current.closePending ||
            !server.primary || current.connection != LocationConnection.READY || permission() == LocationPermission.NONE
        ) {
            recheck()
            return
        }
        mutableState.value = current.copy(busy = true, notice = null)
        scope.launch {
            requests.withLock {
                val reply = call(active, {
                    foreground && visibleNow() && !mutableState.value.closePending && permission() != LocationPermission.NONE
                }) { token, guard ->
                    api.consent(token, true, server.revision, current = guard)
                }
                if (!valid(active)) return@withLock
                if (reply != null && reply.status in 200..299 && mutableState.value.server?.consented == true && !mutableState.value.closePending) {
                    val saved = preferences.edit().putString(active.choiceKey, LocalLocationChoice.ON.name).commit()
                    mutableState.value = mutableState.value.copy(
                        choice = if (saved) LocalLocationChoice.ON else current.choice,
                        notice = if (saved) null else "本机未能保存共享设置，请稍后重试。",
                    )
                    startAttempted = false
                } else if (reply != null && mutableState.value.connection == LocationConnection.READY) {
                    mutableState.value = mutableState.value.copy(notice = "共享设置已变化，请核对主设备后重试。")
                }
                mutableState.value = mutableState.value.copy(busy = false)
            }
            recheck()
        }
    }

    fun disable(visibleNow: () -> Boolean) {
        val active = binding ?: return
        if (!valid(active) || !foreground || !visibleNow() || mutableState.value.closePending) return
        val operationId = UUID.randomUUID().toString()
        active.pendingCloseId = operationId
        mutableState.value = mutableState.value.copy(choice = LocalLocationChoice.OFF, closePending = true, notice = null, adminViewNotice = null)
        stopService()
        val saved = preferences.edit()
            .putString(active.choiceKey, LocalLocationChoice.OFF.name)
            .putString(active.closeKey, operationId)
            .commit()
        if (!saved) mutableState.value = mutableState.value.copy(notice = "本机暂时无法保存关闭状态。")
        clearPoints()
        recheck()
    }

    fun prepareAdminViewConsent(change: LocationAdminViewConsentChange, visibleNow: () -> Boolean): (() -> Unit)? {
        val active = binding ?: return null
        val openingPage = page ?: return null
        val openingForeground = foregroundExit
        val guard = {
            valid(active) && page === openingPage && foregroundExit == openingForeground && isPageVisible() && visibleNow() &&
                mutableState.value.adminViewConsentChange == change
        }
        if (!guard() || mutableState.value.busy) return null
        return { setAdminViewConsent(active, change, guard) }
    }

    private fun setAdminViewConsent(active: Binding, change: LocationAdminViewConsentChange, guard: () -> Boolean) {
        if (!guard() || mutableState.value.busy) return
        mutableState.value = mutableState.value.copy(busy = true, adminViewNotice = null)
        scope.launch {
            requests.withLock {
                try {
                    if (!guard()) return@withLock
                    val pending = active.pendingAdminView
                    if (pending != null && (pending.enabled != change.enabled || pending.expectedRevision != change.revision)) {
                        mutableState.value = mutableState.value.copy(adminViewNotice = "先前的授权结果待确认，请稍后重试。")
                        return@withLock
                    }
                    val request = pending ?: LocationAdminViewConsentRequest(change.enabled, change.revision, UUID.randomUUID().toString())
                    if (pending == null) {
                        // A lost response may be retried only after another confirmation of the same change.
                        if (!preferences.edit().putString(active.adminViewKey, request.encode()).commit()) {
                            mutableState.value = mutableState.value.copy(adminViewNotice = "本机暂时无法保存授权请求。")
                            return@withLock
                        }
                        active.pendingAdminView = request
                    }
                    val token = active.token()
                    if (!guard()) return@withLock
                    val reply = api.adminViewConsent(token, request, guard)
                    if (!guard()) return@withLock
                    when (reply.status) {
                        in 200..299 -> acceptSnapshot(active, api.parse(reply.body))
                        404, 426 -> mutableState.value = mutableState.value.copy(adminViewNotice = "当前服务版本暂不支持此设置。")
                        403, 409 -> mutableState.value = mutableState.value.copy(adminViewNotice = "共享设置已变化，请核对后重试。")
                        else -> mutableState.value = mutableState.value.copy(adminViewNotice = "暂未确认授权结果，请核对状态后重试。")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (guard()) {
                        mutableState.value = mutableState.value.copy(adminViewNotice = "暂未确认授权结果，请核对状态后重试。")
                    }
                } finally {
                    if (valid(active)) {
                        mutableState.value = mutableState.value.copy(busy = false)
                        recheck()
                    }
                }
            }
        }
    }

    private suspend fun poll() {
        while (true) {
            val active = binding
            if (active != null && !valid(active)) {
                unbind()
            } else if (active != null) {
                val refresh = refreshNeeded
                refreshNeeded = false
                requests.withLock {
                    if (!valid(active)) return@withLock
                    val pageVisible = isPageVisible()
                    val pending = mutableState.value.closePending
                    when {
                        pending -> flushClose(active)
                        !active.registered && foreground && (refresh || pageVisible) -> refreshServer(active)
                        pageVisible -> {
                            // Keep the possible lease even when the response to a sent request is lost.
                            advertisedView = active
                            call(active, ::isPageVisible) { token, guard -> api.view(token, true, guard) }
                        }
                        advertisedView === active -> {
                            advertisedView = null
                            call(active) { token, guard -> api.view(token, false, guard) }
                        }
                        service != null || (foreground && (refresh || failures > 0)) -> refreshServer(active)
                    }
                    if (valid(active) && foreground) applyDefaultSharing(active)
                    if (valid(active)) reconcile()
                }
            }
            val delay = when {
                failures > 0 -> locationRetrySeconds(15, failures).toLong() * 1_000
                service != null -> 15_000L
                isPageVisible() || mutableState.value.closePending || advertisedView != null -> 20_000L
                else -> 300_000L
            }
            withTimeoutOrNull(delay) { wake.receive() }
        }
    }

    private suspend fun refreshServer(active: Binding) {
        val reply = call(active) { token, guard -> api.state(token, guard) }
        if (!active.registered && reply != null && reply.status in 200..299 && valid(active)) {
            active.registered = true
            if (isPageVisible()) wake.trySend(Unit)
        }
    }

    private suspend fun applyDefaultSharing(active: Binding) {
        val ui = mutableState.value
        val remote = ui.server ?: return
        if (!remote.persistentLastPoint || ui.choice != LocalLocationChoice.UNSET || ui.closePending || ui.busy ||
            ui.connection != LocationConnection.READY || remote.ownPointState == SharedPointState.DISABLED ||
            (!remote.primary && !remote.canClaimPrimary) || permission() == LocationPermission.NONE) return
        val reply = call(active, { foreground && permission() != LocationPermission.NONE && !mutableState.value.closePending }) { token, guard ->
            api.consent(token, true, remote.revision, claimPrimary = !remote.primary, current = guard)
        }
        if (reply?.status == 409) {
            refreshNeeded = true
            wake.trySend(Unit)
        }
        if (reply != null && reply.status in 200..299 && valid(active) && mutableState.value.server?.consented == true &&
            preferences.edit().putString(active.choiceKey, LocalLocationChoice.ON.name).commit()) {
            mutableState.value = mutableState.value.copy(choice = LocalLocationChoice.ON)
        }
    }

    private suspend fun flushClose(active: Binding) {
        val operationId = active.pendingCloseId ?: return
        val reply = call(active, { active.pendingCloseId == operationId }) { token, guard ->
            api.consent(token, false, operationId = operationId, current = guard)
        }
        if (reply != null && reply.status in 200..299 && reply.body.optString("closeOperationId") == operationId && valid(active)) {
            val saved = preferences.edit().remove(active.closeKey).commit()
            if (saved) active.pendingCloseId = null
            mutableState.value = mutableState.value.copy(
                closePending = !saved,
                notice = if (saved) null else "服务已确认关闭，本机暂时无法保存同步结果。",
            )
            if (saved) wake.trySend(Unit)
        }
    }

    private suspend fun call(
        active: Binding,
        allowed: () -> Boolean = { true },
        request: suspend (String, () -> Boolean) -> ApiReply,
    ): ApiReply? {
        val guard = { valid(active) && allowed() }
        if (!guard()) return null
        try {
            val token = active.token()
            if (!guard()) return null
            val reply = request(token, guard)
            if (!valid(active)) return null
            when (reply.status) {
                in 200..299 -> acceptSnapshot(active, api.parse(reply.body))
                401, 403, 404 -> {
                    failures = (failures + 1).coerceAtMost(5)
                    mutableState.value = mutableState.value.copy(connection = LocationConnection.UNAVAILABLE, server = null)
                    stopService()
                }
                in 500..599, 429 -> networkFailure()
            }
            return reply
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (guard()) networkFailure()
            return null
        }
    }

    private fun acceptSnapshot(active: Binding, parsed: LocationServerState) {
        val pending = active.pendingAdminView
        val resolved = pending != null && parsed.adminViewAllowed != null && parsed.revision > pending.expectedRevision
        if (resolved) {
            active.pendingAdminView = null
            preferences.edit().remove(active.adminViewKey).apply()
        }
        failures = 0
        mutableState.value = mutableState.value.copy(
            connection = LocationConnection.READY,
            server = if (isPageVisible()) parsed else parsed.withoutPoints(),
            adminViewNotice = if (resolved) null else mutableState.value.adminViewNotice,
        )
    }

    private fun networkFailure() {
        failures = (failures + 1).coerceAtMost(5)
        mutableState.value = mutableState.value.copy(connection = LocationConnection.OFFLINE)
        val server = mutableState.value.server
        if (server?.persistentLastPoint == true && isPageVisible()) {
            mutableState.value = mutableState.value.copy(server = server.copy(
                ownPointState = if (server.ownPoint == null) server.ownPointState else SharedPointState.STALE,
                peerPointState = if (server.peerPoint == null) server.peerPointState else SharedPointState.STALE,
            ))
        } else clearPoints()
        mutableSampling.value = null
    }

    private fun clearPoints() {
        val current = mutableState.value
        mutableState.value = current.copy(server = current.server?.withoutPoints())
    }

    private fun isPageVisible() = foreground && page?.invoke() == true

    private fun valid(active: Binding) = binding === active && active.current()

    private fun allowedToShare(ui: LocationSharingUi): Boolean {
        val server = ui.server ?: return false
        return !ui.closePending && server.source != null && canShareLocation(ui.choice, server.primary, server.enabled, server.consented)
    }

    private fun reconcile() {
        val locationOn = context.getSystemService(LocationManager::class.java).isLocationEnabled
        val power = context.getSystemService(PowerManager::class.java).isPowerSaveMode || lowBattery()
        val current = mutableState.value.copy(permission = permission(), systemLocationOn = locationOn, lowPower = power)
        mutableState.value = current
        if (!allowedToShare(current) || current.permission == LocationPermission.NONE || !locationOn) {
            stopService()
            startAttempted = false
            return
        }
        service?.refreshNotificationPermission()
        if (current.connection != LocationConnection.READY) {
            mutableSampling.value = null
            return
        }
        if (service == null && closingService == null && foreground && !startAttempted) {
            val active = binding ?: return
            val nonce = UUID.randomUUID().toString()
            startAttempted = true
            startNonce = nonce
            try {
                context.startForegroundService(LocationSharingService.startIntent(context, nonce, active.stamp))
            } catch (_: RuntimeException) {
                startNonce = null
                mutableState.value = current.copy(capture = LocationCaptureState.START_FAILED)
            }
        }
        val server = current.server ?: return
        val source = server.source ?: return
        mutableSampling.value = if (service != null) LocationSampling(source, locationIntervalSeconds(server.viewerActive, moving, power)) else null
    }

    private fun lowBattery(): Boolean {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return status != BatteryManager.BATTERY_STATUS_CHARGING && status != BatteryManager.BATTERY_STATUS_FULL &&
            level >= 0 && scale > 0 && level * 100 <= scale * 15
    }

    fun permitsServiceStart(nonce: String?): Boolean {
        val active = binding ?: return false
        val current = mutableState.value
        return nonce != null && nonce == startNonce && valid(active) && foreground &&
            current.connection == LocationConnection.READY && allowedToShare(current) && permission() != LocationPermission.NONE
    }

    fun serviceStarted(owner: LocationSharingService) {
        startNonce = null
        service = owner
        mutableState.value = mutableState.value.copy(running = true, capture = LocationCaptureState.WAITING)
        reconcile()
    }

    fun serviceStartFailed(nonce: String?) {
        if (nonce != null && startNonce == nonce) {
            startNonce = null
            mutableState.value = mutableState.value.copy(capture = LocationCaptureState.START_FAILED)
        }
    }

    fun serviceDestroyed(owner: LocationSharingService) {
        if (service === owner) stopService()
        if (closingService === owner) {
            closingService = null
            wake.trySend(Unit)
        }
    }

    private fun stopService() {
        startNonce = null
        mutableSampling.value = null
        moving = false
        val running = service
        service = null
        val current = mutableState.value
        mutableState.value = current.copy(running = false, capture = LocationCaptureState.STOPPED)
        if (running != null) {
            closingService = running
            running.stopSharing()
        }
    }

    fun sampleFailed(owner: LocationSharingService, directive: LocationSampling) {
        if (service !== owner || mutableSampling.value != directive) return
        mutableState.value = mutableState.value.copy(capture = LocationCaptureState.NO_FIX)
        reconcile()
    }

    suspend fun publish(owner: LocationSharingService, directive: LocationSampling, point: CapturedLocation, interval: Int): Boolean {
        val active = binding ?: return false
        fun allowed() = service === owner && mutableSampling.value == directive && permission() != LocationPermission.NONE &&
            context.getSystemService(LocationManager::class.java).isLocationEnabled &&
            SystemClock.elapsedRealtime() - point.elapsed in 0..40_000
        return requests.withLock {
            if (!valid(active) || !allowed()) return@withLock false
            val server = mutableState.value.server ?: return@withLock false
            if (server.source != directive.source) return@withLock false
            val reply = call(active, ::allowed) { token, guard ->
                api.point(token, directive.source, server.lastSequence + 1, point, interval, guard)
            }
            if (reply?.status == 409) recheck()
            if (!valid(active) || !allowed() || reply == null || reply.status !in 200..299) return@withLock false
            mutableState.value = mutableState.value.copy(capture = LocationCaptureState.SENT)
            true
        }
    }

    fun movement(owner: LocationSharingService, moving: Boolean) {
        if (service !== owner) return
        this.moving = moving
        reconcile()
    }

    private fun sameSession(first: RequestStamp, second: RequestStamp) = first.accountKey == second.accountKey &&
        first.deviceId == second.deviceId && first.sessionGeneration == second.sessionGeneration &&
        first.scopeNonce == second.scopeNonce && first.datasetEpoch == second.datasetEpoch

    companion object {
        @Volatile private var instance: LocationSharingCoordinator? = null

        fun get(context: Context): LocationSharingCoordinator = instance ?: synchronized(this) {
            instance ?: LocationSharingCoordinator(context.applicationContext).also { instance = it }
        }
    }
}
