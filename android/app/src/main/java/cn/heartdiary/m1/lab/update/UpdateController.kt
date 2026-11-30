package cn.heartdiary.m1.lab.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.RequestStamp
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class CheckPhase { IDLE, CHECKING, AVAILABLE, CURRENT, NO_RELEASE, FAILED }
internal enum class TransferPhase { IDLE, DOWNLOADING, CANCELING, VERIFYING, READY, CANCELED, FAILED }
private enum class CheckTrigger { FOREGROUND, RECONNECT, MANUAL }

internal data class UpdateViewState(
    val checkPhase: CheckPhase = CheckPhase.IDLE,
    val lastSuccessfulCheck: SuccessfulUpdateCheck? = null,
    val checkError: UpdateError? = null,
    val offer: UpdateManifest? = null,
    val automaticOfferVersion: Long? = null,
    val deferredVersion: Long? = null,
    val transferPhase: TransferPhase = TransferPhase.IDLE,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val transferError: UpdateError? = null,
    val installStage: InstallStage = InstallStage.IDLE,
    val canRequestInstall: Boolean = false,
    val installMessage: String? = null,
    val installCheckAgain: Boolean = false,
    val installedVersion: Long? = null
) {
    val requiresUpdate: Boolean get() = offer?.minSupportedVersionCode?.let {
        BuildConfig.VERSION_CODE.toLong() < it
    } == true
    val showStartupOffer: Boolean get() = requiresUpdate || offer?.versionCode?.let {
        it == automaticOfferVersion && it != deferredVersion
    } == true
    val transferBusy: Boolean get() = transferPhase in listOf(
        TransferPhase.DOWNLOADING, TransferPhase.CANCELING, TransferPhase.VERIFYING
    )
    val installBusy: Boolean get() = installStage in listOf(
        InstallStage.WRITING, InstallStage.SUBMITTED, InstallStage.NEEDS_USER, InstallStage.CONFIRMING
    )
}

/** Process-scoped installer with device-bound network access. */
internal class UpdateController private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val transport = UpdateTransport(context, BuildConfig.UPDATE_BASE, BuildConfig.API_BASE)
    private val installer = AndroidUpdateInstaller(context)
    private val journal = UpdateInstallJournal(context)
    private val recordLock = Mutex()
    private val mutableState = MutableStateFlow(UpdateViewState())
    val state = mutableState.asStateFlow()
    private var record: UpdateInstallRecord? = null
    private var pendingAction: Intent? = null
    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var installJob: Job? = null
    private var lastCheckElapsed: Long? = null
    private class Binding(val stamp: RequestStamp, val token: suspend () -> String, val current: () -> Boolean) {
        suspend fun authorize(): String {
            if (!current()) throw UpdateFailure(UpdateError.DEVICE_AUTH)
            return token().also { if (!current()) throw UpdateFailure(UpdateError.DEVICE_AUTH) }
        }
    }
    @Volatile private var binding: Binding? = null
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var foregroundActivity: Activity? = null
    private var watchingNetwork = false
    private var lastNetwork: Pair<Network?, Boolean>? = null
    private var networkGeneration = 0L
    private var automaticCheckNetwork: Long? = null
    private var recoveryCheckStarted = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = networkChanged()
        override fun onLost(network: Network) {
            scope.launch {
                if (foregroundActivity != null && lastNetwork?.first == network) lastNetwork = null to false
            }
        }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = networkChanged()
    }

    private val restoreJob = scope.launch {
        recordLock.withLock {
            val (saved, lastCheck) = withContext(Dispatchers.IO) {
                val stored = try { journal.read() } catch (_: Exception) {
                    safeLog("journal_read_failed")
                    null
                }
                stored to runCatching {
                    val pref = preferences()
                    val time = pref.getLong("lastSuccessfulCheckAt", 0)
                    val version = pref.getLong("lastSuccessfulCheckVersion", 0)
                    if (time > 0 && version > 0) SuccessfulUpdateCheck(time, version) else null
                }.getOrNull()
            }
            record = saved
            mutableState.update { it.copy(lastSuccessfulCheck = lastCheck) }
            reflectInstallerStatus()
        }
    }

    fun enterForeground(activity: Activity) {
        foregroundActivity = activity
        if (!watchingNetwork) watchingNetwork = runCatching {
            connectivity?.registerDefaultNetworkCallback(networkCallback) != null
        }.getOrDefault(false)
        observeNetwork()
        check(CheckTrigger.FOREGROUND)
    }

    fun leaveForeground(activity: Activity) {
        if (foregroundActivity !== activity) return
        foregroundActivity = null
        if (watchingNetwork) runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        watchingNetwork = false
    }

    fun bindDevice(stamp: RequestStamp, token: suspend () -> String, current: () -> Boolean) {
        val old = binding?.stamp
        if (old?.accountKey == stamp.accountKey && old.deviceId == stamp.deviceId &&
            old.sessionGeneration == stamp.sessionGeneration && old.scopeNonce == stamp.scopeNonce && old.datasetEpoch == stamp.datasetEpoch) return
        unbindDevice()
        binding = Binding(stamp, token, current)
        if (foregroundActivity != null) check(CheckTrigger.FOREGROUND)
    }

    fun unbindDevice() {
        if (binding == null) return
        binding = null
        checkJob?.cancel()
        downloadJob?.cancel()
        checkJob = null
        downloadJob = null
        lastCheckElapsed = null
        mutableState.update { it.copy(checkPhase = CheckPhase.IDLE, checkError = null, offer = null,
            automaticOfferVersion = null, transferPhase = TransferPhase.IDLE, transferError = null,
            bytesDone = 0, bytesTotal = 0) }
    }

    private fun networkChanged() {
        scope.launch { if (foregroundActivity != null) observeNetwork() }
    }

    private fun observeNetwork() {
        val manager = connectivity ?: return
        val (network, validated) = runCatching {
            val active = manager.activeNetwork
            active to (manager.getNetworkCapabilities(active)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
        }.getOrNull() ?: return
        val previous = lastNetwork
        lastNetwork = network to validated
        if (previous != null && network != null && (network != previous.first || validated && !previous.second)) {
            networkGeneration++
            retryAfterNetworkChange()
        }
    }

    private fun retryAfterNetworkChange() {
        val failed = state.value
        if (foregroundActivity == null || recoveryCheckStarted || failed.checkPhase != CheckPhase.FAILED ||
            failed.checkError != UpdateError.NETWORK || automaticCheckNetwork?.let { networkGeneration > it } != true) return
        check(CheckTrigger.RECONNECT)
    }

    fun checkNow() = check(CheckTrigger.MANUAL)

    private fun check(trigger: CheckTrigger) {
        val device = binding ?: return
        if (checkJob?.isCompleted == false || downloadJob?.isCompleted == false ||
            installJob?.isCompleted == false || state.value.installBusy) return
        val elapsed = SystemClock.elapsedRealtime()
        if (trigger == CheckTrigger.FOREGROUND && lastCheckElapsed?.let { elapsed - it < AUTO_INTERVAL } == true) return
        lastCheckElapsed = elapsed
        automaticCheckNetwork = networkGeneration.takeIf { trigger == CheckTrigger.FOREGROUND }
        if (trigger == CheckTrigger.RECONNECT) recoveryCheckStarted = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                restoreJob.join()
                mutableState.update { it.copy(checkPhase = CheckPhase.CHECKING, checkError = null) }
                val result = transport.check(device.authorize())
                if (binding !== device || !device.current()) return@launch
                val available = (result as? UpdateCheck.Available)?.manifest
                val phase = when (result) {
                    is UpdateCheck.Available -> CheckPhase.AVAILABLE
                    UpdateCheck.Current -> CheckPhase.CURRENT
                    UpdateCheck.NoRelease -> CheckPhase.NO_RELEASE
                }
                val checked = SuccessfulUpdateCheck(System.currentTimeMillis(), BuildConfig.VERSION_CODE.toLong())
                withContext(Dispatchers.IO) {
                    runCatching { preferences().edit()
                        .putLong("lastSuccessfulCheckAt", checked.at)
                        .putLong("lastSuccessfulCheckVersion", checked.versionCode).apply() }
                }
                mutableState.update { old ->
                    val same = available != null && old.offer == available
                    val installStage = UpdateInstallPolicy.forOffer(record, old.installStage, available?.versionCode)
                    val previousInstall = installStage != old.installStage
                    old.copy(
                        offer = available, checkPhase = phase, lastSuccessfulCheck = checked,
                        automaticOfferVersion = available?.versionCode?.takeIf {
                            trigger != CheckTrigger.MANUAL || old.automaticOfferVersion == it
                        },
                        transferPhase = if (same) old.transferPhase else TransferPhase.IDLE,
                        bytesDone = if (same) old.bytesDone else 0,
                        bytesTotal = available?.apkSizeBytes ?: 0,
                        transferError = if (same) old.transferError else null,
                        installStage = installStage,
                        installMessage = if (previousInstall) null else old.installMessage,
                        installCheckAgain = if (previousInstall) false else old.installCheckAgain,
                        installedVersion = if (previousInstall) null else old.installedVersion
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                val code = (exception as? UpdateFailure)?.code ?: UpdateError.NETWORK
                safeLog("check_${code.name}")
                if (binding === device) mutableState.update { it.copy(checkPhase = CheckPhase.FAILED, checkError = code) }
            } finally {
                if (binding === device) {
                    checkJob = null
                    retryAfterNetworkChange()
                }
            }
        }
        checkJob = job
        job.start()
    }

    fun defer() {
        val update = state.value
        if (update.requiresUpdate) return
        val offer = update.offer ?: return
        mutableState.update { it.copy(deferredVersion = offer.versionCode) }
    }

    fun download() {
        val device = binding ?: return
        val start = state.value
        val offer = start.offer ?: return
        if (checkJob?.isCompleted == false || downloadJob?.isCompleted == false ||
            installJob?.isCompleted == false || start.transferBusy || start.installBusy) return
        mutableState.update {
            it.copy(transferPhase = TransferPhase.DOWNLOADING, bytesTotal = offer.apkSizeBytes, transferError = null)
        }
        downloadJob = scope.launch {
            try {
                transport.download(
                    offer,
                    onProgress = { done, total ->
                        mutableState.update { old ->
                            if (binding !== device || old.transferPhase != TransferPhase.DOWNLOADING) old
                            else old.copy(bytesDone = done, bytesTotal = total)
                        }
                    },
                    onVerifying = {
                        mutableState.update { old ->
                            if (binding !== device || old.transferPhase != TransferPhase.DOWNLOADING) old
                            else old.copy(transferPhase = TransferPhase.VERIFYING)
                        }
                    },
                    token = device.authorize(),
                )
                coroutineContext.ensureActive()
                if (binding !== device || !device.current()) return@launch
                mutableState.update {
                    it.copy(transferPhase = TransferPhase.READY, bytesDone = offer.apkSizeBytes, bytesTotal = offer.apkSizeBytes)
                }
            } catch (exception: CancellationException) {
                if (binding === device) mutableState.update { it.copy(transferPhase = TransferPhase.CANCELED) }
                throw exception
            } catch (exception: Exception) {
                val code = (exception as? UpdateFailure)?.code ?: UpdateError.NETWORK
                safeLog("download_${code.name}")
                if (binding === device) mutableState.update { it.copy(transferPhase = TransferPhase.FAILED, transferError = code) }
            }
        }
    }

    fun cancelDownload() {
        if (!state.value.transferBusy || downloadJob?.isCompleted != false) return
        mutableState.update { it.copy(transferPhase = TransferPhase.CANCELING) }
        downloadJob?.cancel()
    }

    fun refreshInstaller() {
        scope.launch {
            restoreJob.join()
            recordLock.withLock { reflectInstallerStatus() }
        }
    }

    fun openInstallSettings(activity: Activity, visible: () -> Boolean) {
        if (!canLaunch(activity, visible) || state.value.transferPhase != TransferPhase.READY) return
        if (installer.canRequestInstall()) {
            mutableState.update { it.copy(canRequestInstall = true, installMessage = null) }
            return
        }
        try {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null)))
        } catch (_: RuntimeException) {
            mutableState.update {
                it.copy(installMessage = "请在系统设置中找到「安装未知应用」，允许心动日记安装应用，再返回这里。")
            }
        }
    }

    /** Returns true only when this visible interaction owns the forthcoming system confirmation. */
    fun beginInstall(activity: Activity, visible: () -> Boolean): Boolean {
        val start = state.value
        val offer = start.offer ?: return false
        if (!canLaunch(activity, visible) || start.transferPhase != TransferPhase.READY || start.installBusy ||
            start.installStage in listOf(InstallStage.RESTART_REQUIRED, InstallStage.VERIFY_ON_REOPEN) ||
            checkJob?.isCompleted == false || downloadJob?.isCompleted == false || installJob?.isCompleted == false) return false
        if (!installer.canRequestInstall()) {
            mutableState.update { it.copy(canRequestInstall = false, installMessage = null) }
            return false
        }
        mutableState.update { it.copy(installStage = InstallStage.WRITING, installMessage = null, installCheckAgain = false) }
        installJob = scope.launch {
            var created: UpdateInstallRecord? = null
            try {
                restoreJob.join()
                val file = transport.validateReady(offer)
                if (!canLaunch(activity, visible)) throw InstallPaused()
                if (!installer.canRequestInstall()) throw InstallPermissionMissing()
                val id = withContext(Dispatchers.IO) { installer.create(offer.apkSizeBytes) }
                val writing = UpdateInstallRecord(id, UUID.randomUUID().toString(), offer.versionCode, InstallStage.WRITING)
                created = writing
                recordLock.withLock { save(writing) }
                withContext(Dispatchers.IO) {
                    installer.open(id).use { session ->
                        session.openWrite("base.apk", 0, offer.apkSizeBytes).use { output ->
                            val digest = MessageDigest.getInstance("SHA-256")
                            val count = DigestInputStream(file.inputStream(), digest).use { it.copyTo(output, 128 * 1024) }
                            if (count != offer.apkSizeBytes) throw UpdateFailure(UpdateError.INCOMPLETE)
                            val written = digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
                            if (written != offer.sha256) throw UpdateFailure(UpdateError.HASH)
                            session.fsync(output)
                        }
                    }
                }
                recordLock.withLock {
                    val submitted = writing.copy(stage = InstallStage.SUBMITTED)
                    save(submitted)
                    // Scope can change while the file is written or journal reaches disk.
                    // Recheck the active update panel before committing an installation.
                    if (!canLaunch(activity, visible)) throw InstallPaused()
                    if (!installer.canRequestInstall()) throw InstallPermissionMissing()
                    installer.open(id).use { installer.commit(it, submitted) }
                    mutableState.update { it.copy(installStage = InstallStage.SUBMITTED) }
                }
            } catch (exception: Exception) {
                withContext(NonCancellable) {
                    created?.let { item ->
                        runCatching { withContext(Dispatchers.IO) { installer.abandon(item.sessionId) } }
                        recordLock.withLock {
                            if (record?.sessionId == item.sessionId) {
                                runCatching { save(item.copy(stage = InstallStage.FAILED)) }
                            }
                        }
                    }
                    val code = (exception as? UpdateFailure)?.code
                    val message = when (exception) {
                        is InstallPaused -> "尚未开始安装。返回后可重试安装。"
                        is InstallPermissionMissing -> null // The authorization control already explains what to do.
                        is UpdateFailure -> null // The transfer error and re-download action explain this together.
                        else -> "系统未能开始安装，可重试安装。"
                    }
                    safeLog("install_prepare_${code?.name ?: when (exception) {
                        is InstallPaused -> "paused"
                        is InstallPermissionMissing -> "permission"
                        else -> "system"
                    }}")
                    mutableState.update {
                        it.copy(
                            installStage = InstallStage.FAILED, installMessage = message,
                            canRequestInstall = installer.canRequestInstall(),
                            transferPhase = if (code != null) TransferPhase.FAILED else it.transferPhase,
                            transferError = code
                        )
                    }
                }
                if (exception is CancellationException) throw exception
            }
        }
        return true
    }

    fun showSystemConfirmation(activity: Activity, visible: () -> Boolean) {
        if (!canLaunch(activity, visible)) return
        scope.launch {
            recordLock.withLock {
                val current = record ?: return@withLock
                val action = pendingAction ?: return@withLock
                if (current.stage != InstallStage.NEEDS_USER || !canLaunch(activity, visible)) return@withLock
                try {
                    save(current.copy(stage = InstallStage.CONFIRMING))
                    if (!canLaunch(activity, visible)) {
                        save(current)
                        return@withLock
                    }
                    activity.startActivity(Intent(action))
                    pendingAction = null
                    mutableState.update { it.copy(installStage = InstallStage.CONFIRMING, installMessage = null) }
                } catch (_: Exception) {
                    runCatching { save(current) }
                    mutableState.update {
                        it.copy(installMessage = "暂时无法打开系统安装确认。请重试，或检查系统是否允许心动日记安装应用。")
                    }
                }
            }
        }
    }

    fun abandonInstall() {
        if (installJob?.isCompleted == false || state.value.installStage !in listOf(
            InstallStage.SUBMITTED, InstallStage.NEEDS_USER, InstallStage.CONFIRMING,
            InstallStage.RESTART_REQUIRED, InstallStage.VERIFY_ON_REOPEN
        )) return
        installJob = scope.launch {
            recordLock.withLock {
                val previous = record ?: return@withLock
                try {
                    val installed = withContext(Dispatchers.IO) { installer.installedVersion() }
                    if (installed >= previous.versionCode) {
                        reflectInstallerStatus()
                        return@withLock
                    }
                    withContext(Dispatchers.IO) { installer.abandon(previous.sessionId) }
                    save(previous.copy(stage = InstallStage.CANCELED))
                    pendingAction = null
                    reflectInstallerStatus()
                } catch (_: Exception) {
                    mutableState.update { it.copy(installMessage = "系统还在处理该安装。请稍后回来核对。") }
                }
            }
        }
    }

    fun onInstallerResult(id: Int, nonce: String, stage: InstallStage, raw: Int, action: Intent?, done: () -> Unit) {
        scope.launch {
            try {
                restoreJob.join()
                recordLock.withLock {
                    val current = record ?: return@withLock
                    val result = UpdateInstallPolicy.accept(current, id, nonce, stage, raw.takeIf { stage == InstallStage.FAILED })
                        ?: return@withLock
                    save(result)
                    pendingAction = action
                    reflectInstallerStatus()
                }
            } catch (_: Exception) {
                safeLog("install_callback_unavailable")
                mutableState.update { it.copy(installMessage = "暂时无法核对系统安装状态。请重新打开应用后检查当前版本。") }
            } finally {
                done()
            }
        }
    }

    private suspend fun save(value: UpdateInstallRecord) {
        withContext(Dispatchers.IO) { journal.write(value) }
        record = value
    }

    private suspend fun reflectInstallerStatus() {
        val previous = record
        val (permission, version, active) = withContext(Dispatchers.IO) {
            Triple(
                installer.canRequestInstall(),
                runCatching { installer.installedVersion() }.getOrNull(),
                previous != null && runCatching { installer.isActive(previous.sessionId) }.getOrDefault(false)
            )
        }
        mutableState.update { old ->
            val effective = when {
                old.installStage == InstallStage.WRITING && installJob?.isCompleted == false -> InstallStage.WRITING
                previous == null -> old.installStage
                else -> UpdateInstallPolicy.visibleStage(previous, version ?: 0, active, pendingAction != null)
            }
            val stage = UpdateInstallPolicy.forOffer(previous, effective, old.offer?.versionCode)
            val message = when (stage) {
                InstallStage.FAILED -> previous?.failureStatus?.let(::installErrorMessage) ?: old.installMessage
                InstallStage.RESTART_REQUIRED -> "安装确认未完成。点「取消安装」后可重新安装。"
                InstallStage.CANCELED, InstallStage.INSTALLED, InstallStage.IDLE -> null
                else -> old.installMessage
            }
            old.copy(
                canRequestInstall = permission, installStage = stage, installMessage = message,
                installCheckAgain = stage == InstallStage.FAILED && previous?.failureStatus in setOf(
                    PackageInstaller.STATUS_FAILURE_INVALID, PackageInstaller.STATUS_FAILURE_CONFLICT,
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE
                ),
                installedVersion = version.takeIf { stage == InstallStage.INSTALLED }
            )
        }
    }

    private fun preferences() = context.getSharedPreferences("android-update-ui", Context.MODE_PRIVATE)

    private fun canLaunch(activity: Activity, visible: () -> Boolean): Boolean {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle ?: return false
        return !activity.isFinishing && !activity.isDestroyed &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && visible()
    }

    private fun installErrorMessage(status: Int) = when (status) {
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "系统阻止了安装。请检查设备的安装限制。"
        PackageInstaller.STATUS_FAILURE_INVALID -> "系统拒绝了此安装包，请重新检查更新。"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "系统发现安装包与当前应用冲突，请重新检查更新。"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "设备空间不足。腾出空间后可重试安装。"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "此更新不适用于这台设备，可继续使用当前版本。"
        PackageInstaller.STATUS_FAILURE_TIMEOUT -> "系统安装超时，可重试安装。"
        else -> "安装未完成，可重试安装。"
    }

    private class InstallPaused : Exception()
    private class InstallPermissionMissing : Exception()

    companion object {
        private const val AUTO_INTERVAL = 6L * 60L * 60L * 1000L
        @Volatile private var instance: UpdateController? = null
        fun get(context: Context): UpdateController = instance ?: synchronized(this) {
            instance ?: UpdateController(context.applicationContext).also { instance = it }
        }

        private fun safeLog(code: String) {
            // Finite codes only. Never log manifest text, download paths, or OS error payloads.
            Log.w("HeartDiaryUpdate", code)
        }
    }
}
