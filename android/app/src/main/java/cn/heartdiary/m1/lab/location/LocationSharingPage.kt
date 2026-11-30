package cn.heartdiary.m1.lab.location

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.ui.DiaryIcon
import cn.heartdiary.m1.lab.ui.DiaryLine
import cn.heartdiary.m1.lab.ui.DiaryPaper
import cn.heartdiary.m1.lab.ui.DiarySecondary
import cn.heartdiary.m1.lab.ui.Notice
import cn.heartdiary.m1.lab.ui.SitesOursMenuItem
import cn.heartdiary.m1.lab.ui.sitesFeatureRoleName
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

@Composable
internal fun LocationSharingPage(
    coordinator: LocationSharingCoordinator,
    visible: Boolean,
    visibleNow: () -> Boolean,
    onBack: () -> Unit,
    onLocationPermission: () -> Unit,
    expectedScope: RequestStamp,
) {
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().testTag("location-sharing-page")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("location-back")) {
                DiaryIcon("back", "返回")
            }
            Text("位置详情", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            WithLocationView(coordinator, visible, visibleNow, expectedScope) { state, elapsed, canView, modifier ->
                Surface(
                    modifier = modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = DiaryPaper,
                    border = BorderStroke(1.dp, DiaryLine),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CoupleLocationContent(
                            expectedScope.accountKey, state, elapsed, canView,
                            onLocationPermission = onLocationPermission, onRetry = coordinator::retryFromPage,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CoupleLocationSummary(
    coordinator: LocationSharingCoordinator,
    visible: Boolean,
    visibleNow: () -> Boolean,
    expectedScope: RequestStamp,
    onOpenDetails: () -> Unit,
) {
    val context = LocalContext.current
    val account = expectedScope.accountKey
    WithLocationView(coordinator, visible, visibleNow, expectedScope) { state, elapsed, canView, modifier ->
        CoupleLocationSummaryContent(
            account, state, elapsed,
            onOpenDetails = onOpenDetails,
            onOpenMap = { role, _ ->
                if (canView()) {
                    coordinator.state.value.availablePoint(account, role, SystemClock.elapsedRealtime())
                        ?.let(context::openLocationMap)
                }
            },
            modifier = modifier,
        )
    }
}

@Composable
internal fun CoupleLocationSummaryContent(
    account: String,
    state: LocationSharingUi,
    elapsed: Long,
    onOpenDetails: () -> Unit,
    onOpenMap: (role: String, point: SharedPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    SitesOursMenuItem("位置共享", "location", onOpenDetails, modifier.testTag("ours-location-card"), 8.dp) {
        for (role in listOf("peng", "ping")) {
            val name = sitesFeatureRoleName(role)
            val point = state.availablePoint(account, role, elapsed)
            if (point != null) {
                TextButton(
                    onClick = { onOpenMap(role, point) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text("$name：在高德地图查看位置", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    Text("$name：暂无可用位置", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
                }
            }
        }
    }
}

@Composable
private fun WithLocationView(
    coordinator: LocationSharingCoordinator,
    visible: Boolean,
    visibleNow: () -> Boolean,
    expectedScope: RequestStamp,
    content: @Composable (LocationSharingUi, Long, () -> Boolean, Modifier) -> Unit,
) {
    val observed by coordinator.state.collectAsState()
    var onScreen by remember(expectedScope) { mutableStateOf(false) }
    val latestVisible by rememberUpdatedState(visibleNow)
    val canView = {
        onScreen && latestVisible() && coordinator.isBoundTo(expectedScope)
    }
    val viewing = visible && onScreen && coordinator.isBoundTo(expectedScope)
    val state = if (viewing) observed else LocationSharingUi()
    var elapsed by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    DisposableEffect(coordinator, expectedScope, viewing) {
        val release = if (viewing) coordinator.showPage(canView) else null
        onDispose { release?.invoke() }
    }
    LaunchedEffect(viewing) {
        if (viewing) while (true) {
            elapsed = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val modifier = Modifier.onGloballyPositioned {
        val bounds = it.boundsInWindow()
        onScreen = bounds.width > 0 && bounds.height > 0
    }
    content(state, elapsed, canView, modifier)
}

private fun LocationSharingUi.availablePoint(account: String, role: String, elapsed: Long): SharedPoint? {
    val current = server ?: return null
    if (connection == LocationConnection.UNAVAILABLE || connection == LocationConnection.OFFLINE && !current.persistentLastPoint) return null
    return if (account == role) {
        if (closePending || choice == LocalLocationChoice.OFF && !current.enabled) null
        else current.availablePoint(current.ownPointState, current.ownPoint, elapsed)
    } else {
        current.availablePoint(current.peerPointState, current.peerPoint, elapsed)
    }
}

private fun LocationServerState.availablePoint(status: SharedPointState, point: SharedPoint?, elapsed: Long) =
    point?.takeIf { status != SharedPointState.DISABLED && (persistentLastPoint || age(it, elapsed) < retentionMillis) }

private fun Context.openLocationMap(point: SharedPoint) {
    val marker = Uri.parse(amapWgs84Marker(point.latitude, point.longitude))
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, marker)) }
}

@Composable
internal fun CoupleLocationContent(
    account: String,
    state: LocationSharingUi,
    elapsed: Long,
    visibleNow: () -> Boolean,
    onLocationPermission: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
) {
    val server = state.server
    val context = LocalContext.current
    val offline = state.connection == LocationConnection.OFFLINE
    if (offline) {
        val retained = server?.persistentLastPoint == true && (server.ownPoint != null || server.peerPoint != null)
        Text(
            if (retained) "暂时无法连接位置服务，以下是上次确认的位置。" else "暂时无法连接位置服务。",
            style = MaterialTheme.typography.bodySmall, color = DiarySecondary,
        )
    }
    for (role in listOf("peng", "ping")) {
        val mine = account == role
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(sitesFeatureRoleName(role), style = MaterialTheme.typography.titleSmall)
            when {
                mine && state.closePending -> Text("本机已停止，正在等待同步关闭状态。")
                mine && state.choice == LocalLocationChoice.OFF && server?.enabled != true -> Text("共享已关闭。")
                state.connection == LocationConnection.UNAVAILABLE -> Text("位置服务暂不可用。")
                server == null -> Text(if (offline) "暂无已确认的位置。" else "正在确认位置…")
                else -> {
                    val point = if (mine) server.ownPoint else server.peerPoint
                    val status = if (mine) server.ownPointState else server.peerPointState
                    PositionDetails(server, status, point, elapsed, role, offline, visibleNow)
                }
            }
        }
    }
    state.notice?.let { Notice(it, warning = true) }
    if (state.account != null && state.permission == LocationPermission.NONE) {
        Text("定位权限不足，已停止采集。", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
        if (onLocationPermission != null) {
            TextButton(onClick = { if (visibleNow()) onLocationPermission() }, modifier = Modifier.testTag("location-permission")) {
                Text("设置定位权限")
            }
        }
    } else if (state.account != null && state.choice != LocalLocationChoice.OFF) {
        Text("在系统设置中可调整定位权限。有效共享的位置可由双方和管理员查看。", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
        if (!state.systemLocationOn) {
            TextButton(onClick = {
                if (visibleNow()) context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }) { Text("打开系统定位设置") }
        }
    }
    if (onRetry != null && (offline || state.capture == LocationCaptureState.START_FAILED)) {
        TextButton(onClick = { if (visibleNow()) onRetry() }) { Text("重试位置服务") }
    }
    val notifications = context.getSystemService(NotificationManager::class.java)
    if (state.running && !LocationSharingService.canShowNotification(notifications)) {
        TextButton(onClick = { if (visibleNow()) context.openLocationNotificationSettings(notifications) }) {
            Text("设置位置共享通知")
        }
    }
}

@Composable
private fun PositionDetails(
    server: LocationServerState, status: SharedPointState, point: SharedPoint?, elapsed: Long,
    role: String, offline: Boolean, visibleNow: () -> Boolean,
) {
    if (status == SharedPointState.DISABLED) {
        Text("共享已关闭。")
        return
    }
    val available = server.availablePoint(status, point, elapsed)
    if (available == null) {
        Text(if (status == SharedPointState.STALE || point != null) "最后位置已过期。" else "尚未获得位置。")
        return
    }
    val stale = offline || status == SharedPointState.STALE || locationPointStale(server.age(available, elapsed), available.intervalSeconds)
    Text(if (stale) "最后已知位置" else "最近一次采集", style = MaterialTheme.typography.bodyMedium)
    val decimals = when {
        available.accuracy >= 1_000 -> 2
        available.accuracy >= 100 -> 3
        available.accuracy >= 10 -> 4
        else -> 5
    }
    val coordinates = String.format(Locale.ROOT, "纬度 %.${decimals}f  经度 %.${decimals}f", available.latitude, available.longitude)
    Text(coordinates, Modifier.testTag("location-point-$role"), style = MaterialTheme.typography.bodyLarge)
    Text("采集于 ${positionTime.format(Instant.ofEpochMilli(available.capturedAt))} · 北京时间",
        style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
    val precision = if (available.accuracy >= 1_000) "近似位置 · " else ""
    Text("${precision}精度约 ${ceil(available.accuracy).toInt()} 米 · WGS84",
        style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
    val context = LocalContext.current
    TextButton(onClick = {
        if (visibleNow()) context.openLocationMap(available)
    }) { Text("在高德地图查看${sitesFeatureRoleName(role)}的位置") }
}

private fun Context.openLocationNotificationSettings(notifications: NotificationManager) {
    val intent = if (notifications.areNotificationsEnabled()) {
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, LocationSharingService.CHANNEL_ID)
    } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
}

private val positionTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT).withZone(ZoneId.of("Asia/Shanghai"))
