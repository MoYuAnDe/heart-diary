package cn.heartdiary.m1.lab.update

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.ui.DiaryIcon
import cn.heartdiary.m1.lab.ui.DiaryLine
import cn.heartdiary.m1.lab.ui.DiaryPaper
import cn.heartdiary.m1.lab.ui.DiaryRose
import cn.heartdiary.m1.lab.ui.DiarySecondary
import cn.heartdiary.m1.lab.ui.LocalPrivateUiVisible
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@Composable
internal fun StartupUpdateDialog(controller: UpdateController) {
    val state by controller.state.collectAsState()
    val required = state.requiresUpdate
    AlertDialog(
        onDismissRequest = controller::defer,
        properties = DialogProperties(dismissOnBackPress = !required, dismissOnClickOutside = !required),
        modifier = Modifier.testTag("startup-update-dialog").semantics { testTagsAsResourceId = true },
        title = { Text(if (required) "需要更新" else "发现新版本") },
        text = { UpdatePanel(controller, visible = true, startup = true) { controller.state.value.showStartupOffer } },
        confirmButton = {
            if (!required) {
                TextButton(onClick = controller::defer, modifier = Modifier.heightIn(min = 48.dp).testTag("startup-update-later")) {
                    Text("稍后")
                }
            }
        },
    )
}

@Composable
internal fun UpdateAboutPage(controller: UpdateController, canShowPrivateUi: () -> Boolean) {
    UpdatePanel(controller, LocalPrivateUiVisible.current, startup = false, canShowUi = canShowPrivateUi)
}

@Composable
private fun UpdatePanel(controller: UpdateController, visible: Boolean, startup: Boolean, canShowUi: () -> Boolean) {
    val state by controller.state.collectAsState()
    val activity = LocalContext.current.findActivity()
    val view = LocalView.current
    val gate by rememberUpdatedState(visible to canShowUi)
    val mounted = remember { AtomicBoolean(false) }
    val visibleNow = remember(view) { { mounted.get() && view.hasWindowFocus() && gate.first && gate.second() } }
    var expectConfirmation by remember { mutableStateOf(false) }

    DisposableEffect(activity, controller) {
        mounted.set(true)
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.refreshInstaller()
                Lifecycle.Event.ON_PAUSE -> expectConfirmation = false
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            mounted.set(false)
            lifecycle?.removeObserver(observer)
        }
    }
    LaunchedEffect(visible) { if (!visible) expectConfirmation = false }
    LaunchedEffect(state.installStage, visible, expectConfirmation) {
        // The preceding visible Install click may lead straight to the OS prompt. A later result
        // arriving while hidden is only retained as a button; the receiver never opens any UI.
        if (expectConfirmation && state.installStage == InstallStage.NEEDS_USER && activity != null && visibleNow()) {
            expectConfirmation = false
            controller.showSystemConfirmation(activity, visibleNow)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .then(if (startup) Modifier else Modifier.padding(horizontal = 20.dp, vertical = 16.dp).testTag("update-about")),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!startup) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = DiaryPaper,
                border = BorderStroke(1.dp, DiaryLine),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.padding(18.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DiaryIcon("heart", size = 32.dp, tint = DiaryRose)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("心动日记", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "版本 ${BuildConfig.VERSION_NAME}",
                            Modifier.testTag("update-current-version"),
                            style = MaterialTheme.typography.bodySmall,
                            color = DiarySecondary
                        )
                    }
                }
            }
            val checkStatus = when (state.checkPhase) {
                CheckPhase.IDLE -> null
                CheckPhase.CHECKING -> "正在检查更新…"
                CheckPhase.AVAILABLE -> "发现新版本"
                CheckPhase.CURRENT -> "已是最新版本"
                CheckPhase.NO_RELEASE -> "已是最新版本"
                CheckPhase.FAILED -> errorText(state.checkError, downloading = false)
            }
            checkStatus?.let { UpdateStatus(it, "update-check-status", state.checkPhase == CheckPhase.FAILED) }
            state.lastSuccessfulCheck?.let {
                Text(
                    "${it.label(BuildConfig.VERSION_CODE.toLong())}：${formatCheckTime(it.at)}",
                    modifier = Modifier.testTag("update-last-success"),
                    style = MaterialTheme.typography.bodySmall,
                    color = DiarySecondary
                )
            }
            Button(
                onClick = controller::checkNow,
                enabled = visible && state.checkPhase != CheckPhase.CHECKING && !state.transferBusy && !state.installBusy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("update-check")
            ) { Text(if (state.checkPhase == CheckPhase.CHECKING) "正在检查…" else "检查更新") }
        } else {
            Text(
                "当前版本 ${BuildConfig.VERSION_NAME}",
                Modifier.testTag("update-current-version"),
                style = MaterialTheme.typography.bodySmall,
                color = DiarySecondary
            )
        }

        state.offer?.let { offer ->
            HorizontalDivider(color = DiaryLine)
            Text(offer.releaseTitle, style = MaterialTheme.typography.titleMedium)
            Text("新版本 ${offer.versionName} · ${formatBytes(offer.apkSizeBytes)}", color = DiarySecondary, style = MaterialTheme.typography.bodySmall)
            if (offer.releaseNotes.isNotBlank()) Text(offer.releaseNotes, style = MaterialTheme.typography.bodyMedium)
            if (offer.minSupportedVersionCode?.let { BuildConfig.VERSION_CODE.toLong() < it } == true) {
                Text("当前版本需要更新后才能继续使用。", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            when (state.transferPhase) {
                TransferPhase.DOWNLOADING, TransferPhase.CANCELING -> {
                    val progress = if (state.bytesTotal <= 0) 0f else
                        (state.bytesDone.toDouble() / state.bytesTotal).coerceIn(0.0, 1.0).toFloat()
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().testTag("update-progress"))
                    Text("${formatBytes(state.bytesDone)} / ${formatBytes(state.bytesTotal)}", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
                    UpdateStatus(if (state.transferPhase == TransferPhase.CANCELING) "正在取消下载…" else "正在下载更新…", "update-transfer-status")
                }
                TransferPhase.VERIFYING -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("update-progress"))
                    UpdateStatus("正在校验安装包…", "update-transfer-status")
                }
                TransferPhase.READY -> Unit
                TransferPhase.CANCELED -> UpdateStatus("已取消下载", "update-transfer-status")
                TransferPhase.FAILED -> UpdateStatus(errorText(state.transferError, downloading = true), "update-transfer-status", true)
                TransferPhase.IDLE -> Unit
            }
            if (state.transferPhase == TransferPhase.DOWNLOADING || state.transferPhase == TransferPhase.VERIFYING) {
                TextButton(onClick = controller::cancelDownload, enabled = visible, modifier = Modifier.heightIn(min = 48.dp).testTag("update-cancel-download")) {
                    Text("取消下载")
                }
            }
            if (!state.transferBusy && state.transferPhase != TransferPhase.READY && !state.installBusy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = controller::download,
                        enabled = visible && state.checkPhase != CheckPhase.CHECKING,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("update-download")
                    ) { Text(when (state.transferPhase) {
                        TransferPhase.IDLE -> "下载更新"
                        TransferPhase.FAILED -> if (state.transferError in setOf(UpdateError.HASH, UpdateError.APK, UpdateError.SIGNER, UpdateError.INCOMPLETE)) "重新下载" else "重试下载"
                        else -> "继续下载"
                    }) }
                    if (!startup) TextButton(onClick = controller::defer, enabled = visible, modifier = Modifier.heightIn(min = 48.dp).testTag("update-later")) {
                        Text("稍后更新")
                    }
                }
            }
        }

        if (state.installStage == InstallStage.WRITING) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        val installStatus = state.installMessage ?: when (state.installStage) {
            InstallStage.IDLE -> null
            InstallStage.WRITING -> "正在准备安装…"
            InstallStage.SUBMITTED -> "正在等待系统确认安装…"
            InstallStage.NEEDS_USER -> "请在系统提示中确认安装。"
            InstallStage.CONFIRMING -> "正在完成安装…"
            InstallStage.CANCELED -> "已取消安装"
            InstallStage.FAILED -> if (state.transferPhase == TransferPhase.FAILED || !state.canRequestInstall) null else "安装未完成，请重试。"
            InstallStage.RESTART_REQUIRED -> "安装尚未完成，可以取消后重试。"
            InstallStage.ACKNOWLEDGED, InstallStage.VERIFY_ON_REOPEN -> "请重新打开应用以完成更新。"
            InstallStage.INSTALLED -> "已更新到最新版本。"
        }
        installStatus?.let { UpdateStatus(it, "update-install-status", state.installStage == InstallStage.FAILED) }
        if (state.installStage == InstallStage.NEEDS_USER && activity != null) {
            Button(
                onClick = { controller.showSystemConfirmation(activity, visibleNow) },
                enabled = visible,
                modifier = Modifier.heightIn(min = 48.dp).testTag("update-system-confirm")
            ) { Text("打开安装界面") }
        }
        if (state.installStage in listOf(InstallStage.SUBMITTED, InstallStage.NEEDS_USER, InstallStage.CONFIRMING, InstallStage.RESTART_REQUIRED, InstallStage.VERIFY_ON_REOPEN)) {
            TextButton(onClick = controller::abandonInstall, enabled = visible, modifier = Modifier.heightIn(min = 48.dp).testTag("update-cancel-install")) {
                Text("取消安装")
            }
        }
        val installButton = installButton(state.installStage, state.transferPhase == TransferPhase.READY,
            state.installBusy, state.canRequestInstall, state.installCheckAgain)
        if (activity != null && installButton != null) {
            if (installButton == InstallButton.AUTHORIZE) {
                Text("请先在系统设置中允许心动日记安装应用，再返回这里继续。", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
                Button(
                    onClick = { controller.openInstallSettings(activity, visibleNow) },
                    enabled = visible,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("update-enable-source")
                ) { Text("前往安装权限设置") }
            } else {
                Button(
                    onClick = { expectConfirmation = controller.beginInstall(activity, visibleNow) },
                    enabled = visible,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("update-install")
                ) { Text(if (installButton == InstallButton.RETRY_INSTALL) "重试安装" else "安装更新") }
            }
        }
    }
}

@Composable
private fun UpdateStatus(text: String, tag: String, warning: Boolean = false) {
    Text(
        text,
        modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
        color = if (warning) MaterialTheme.colorScheme.error else DiarySecondary,
        style = MaterialTheme.typography.bodyMedium
    )
}

private fun errorText(error: UpdateError?, downloading: Boolean) = when (error) {
    UpdateError.DEVICE_AUTH -> "无法验证这台设备的更新授权，请重新检查设备绑定后重试。"
    UpdateError.NETWORK -> if (downloading) "下载中断，请检查网络后重试。" else "暂时无法连接更新服务，请检查网络后重试。"
    UpdateError.HTTP, null -> if (downloading) "暂时无法下载更新，请重试。" else "暂时无法检查更新，请重试。"
    UpdateError.TLS -> "无法验证更新服务的安全证书，已停止更新。"
    UpdateError.HOST, UpdateError.REDIRECT -> "更新来源不可信，已停止更新。"
    UpdateError.MANIFEST, UpdateError.CHANNEL -> "更新信息无效，已停止更新。"
    UpdateError.PACKAGE -> "安装包与心动日记不匹配，已停止更新。"
    UpdateError.VERSION -> "安装包版本不匹配，已停止更新。"
    UpdateError.SIZE, UpdateError.INCOMPLETE -> "安装包大小不符或下载不完整，请重试。"
    UpdateError.HASH -> "安装包校验失败，请重新下载。"
    UpdateError.SIGNER -> "安装包签名与当前应用不一致，不能安装。"
    UpdateError.ANDROID_VERSION -> "此更新需要更高版本的系统，当前版本仍可使用。"
    UpdateError.APK -> "无法验证安装包，请重新下载。"
    UpdateError.STORAGE -> "设备存储空间不足，或无法保存安装包。请处理后重试。"
    UpdateError.RANGE -> "未能继续下载，请重试。"
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.SIMPLIFIED_CHINESE, "%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1024 -> String.format(Locale.SIMPLIFIED_CHINESE, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatCheckTime(value: Long): String = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.SIMPLIFIED_CHINESE)
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(value))

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext == this) null else baseContext.findActivity()
    else -> null
}
