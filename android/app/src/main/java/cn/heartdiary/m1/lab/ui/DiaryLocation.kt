package cn.heartdiary.m1.lab.ui

import android.Manifest
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.location.amapWgs84Marker
import cn.heartdiary.m1.lab.media.AlbumCoordinates
import cn.heartdiary.m1.lab.media.canLocateAlbumUpload
import cn.heartdiary.m1.lab.media.geocodeCoordinates
import cn.heartdiary.m1.lab.media.hasPreciseLocationPermission
import cn.heartdiary.m1.lab.media.readForegroundLocationFix
import cn.heartdiary.m1.lab.media.toAlbumAddress
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

private enum class DiaryFixState { IDLE, LOCATING, LOOKING_UP, DENIED, DISABLED, FAILED, NO_ADDRESS }

private fun diaryLocationPlace(location: JSONObject): String {
    val city = location.optJSONObject("city")?.let { fieldText(it, "name") }.orEmpty()
    val address = fieldText(location, "address")
    return when {
        location.optBoolean("approximate") -> city
        city.isBlank() || city.removeSuffix("市") in address -> address
        else -> listOf(city, address).filter(String::isNotBlank).joinToString(" · ")
    }
}

internal fun diaryLocationLabel(location: JSONObject): String {
    val place = diaryLocationPlace(location)
    return if (location.optBoolean("approximate")) {
        if (place.isBlank()) "大致位置" else "$place · 大致位置"
    } else place.ifBlank { "查看位置" }
}

internal fun diaryLocationMapLink(location: JSONObject): String? {
    if (location.optString("coordinateSystem") != "WGS84") return null
    val point = AlbumCoordinates(location.optDouble("latitude"), location.optDouble("longitude"))
    return if (point.valid) amapWgs84Marker(point.latitude, point.longitude) else null
}

@Composable internal fun DiaryLocationLine(location: JSONObject?, tag: String) {
    if (location == null) return
    val context = LocalContext.current
    val link = diaryLocationMapLink(location)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag(tag).then(
            if (link != null) Modifier.clickable(role = Role.Button) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
                if (runCatching { context.startActivity(intent) }.isFailure)
                    Toast.makeText(context, "暂时无法打开地图", Toast.LENGTH_SHORT).show()
            } else Modifier
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DiaryIcon("location", size = 16.dp, tint = DiarySecondary)
        Text(diaryLocationLabel(location), style = MaterialTheme.typography.bodySmall, color = DiarySecondary,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun DiaryLocationEditor(
    page: PageStamp,
    checked: Boolean,
    location: JSONObject?,
    enabled: Boolean,
    confirmReplacement: Boolean,
    current: () -> Boolean,
    onChecked: (Boolean) -> Unit,
    onLocation: (JSONObject) -> Unit,
) = key(page.nonce, page.scope.scopeNonce) {
    val context = LocalContext.current
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    val privateVisible = LocalPrivateUiVisible.current
    val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
    val pageCurrent by rememberUpdatedState(current)
    val applyLocation by rememberUpdatedState(onLocation)
    val canApply by rememberUpdatedState(enabled && checked)
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true) }
    var request by remember { mutableStateOf<Any?>(null) }
    var awaitingPermission by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf(DiaryFixState.IDLE) }
    var approximatePreview by remember { mutableStateOf<String?>(null) }
    var showReplace by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (awaitingPermission && canApply && pageCurrent()) {
            if (context.canLocateAlbumUpload()) request = Any() else state = DiaryFixState.DENIED
        }
        awaitingPermission = false
    }
    fun requestFix() {
        if (!enabled || !pageCurrent() || !visibleNow() || request != null || awaitingPermission) return
        approximatePreview = null
        if (context.canLocateAlbumUpload()) request = Any()
        else {
            awaitingPermission = true
            permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    LaunchedEffect(request, resumed, privateVisible, enabled) {
        val captured = request ?: return@LaunchedEffect
        if (!resumed || !privateVisible) return@LaunchedEffect
        fun valid() = request === captured && canApply && pageCurrent() && visibleNow()
        if (!valid()) {
            request = null
            return@LaunchedEffect
        }
        try {
            if (!context.canLocateAlbumUpload()) {
                state = DiaryFixState.DENIED
                return@LaunchedEffect
            }
            val manager = context.getSystemService(LocationManager::class.java)
            if (manager == null || !LocationManagerCompat.isLocationEnabled(manager)) {
                state = DiaryFixState.DISABLED
                return@LaunchedEffect
            }
            state = DiaryFixState.LOCATING
            val fix = context.readForegroundLocationFix(10_000_000_000L, ::valid)
            ensureActive()
            if (!valid()) return@LaunchedEffect
            if (fix == null) {
                state = DiaryFixState.FAILED
                return@LaunchedEffect
            }

            val point = AlbumCoordinates(fix.latitude, fix.longitude)
            val approximate = !context.hasPreciseLocationPermission() || fix.accuracy > 1_000f
            val snapshot = JSONObject().put("latitude", point.latitude).put("longitude", point.longitude)
                .put("coordinateSystem", "WGS84").put("locatedAt", fix.time)
                .put("accuracyMeters", fix.accuracy.toDouble()).put("approximate", approximate)
                .put("address", JSONObject.NULL)
            applyLocation(snapshot)
            state = DiaryFixState.LOOKING_UP
            val resolved = context.geocodeCoordinates(point)
            ensureActive()
            if (!valid()) return@LaunchedEffect
            val hasLabel = if (approximate) {
                approximatePreview = listOfNotNull(resolved?.adminArea, resolved?.locality)
                    .map(String::trim).filter(String::isNotEmpty).distinct().joinToString(" · ").takeIf(String::isNotBlank)
                approximatePreview != null
            } else {
                val details = resolved?.toAlbumAddress(null)
                val address = listOfNotNull(details?.address, details?.place).distinct().joinToString(" · ")
                if (address.isNotBlank()) {
                    applyLocation(JSONObject(snapshot.toString()).put("address", address.take(280)))
                }
                address.isNotBlank()
            }
            state = if (hasLabel) DiaryFixState.IDLE else DiaryFixState.NO_ADDRESS
        } finally {
            if (request === captured) {
                request = null
                if (state == DiaryFixState.LOCATING) state = DiaryFixState.IDLE
                if (state == DiaryFixState.LOOKING_UP) state = DiaryFixState.NO_ADDRESS
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("editor-record-location")
                .toggleable(checked, enabled = enabled, role = Role.Checkbox) { wanted ->
                    onChecked(wanted)
                    if (wanted) requestFix() else {
                        request = null
                        awaitingPermission = false
                        approximatePreview = null
                        state = DiaryFixState.IDLE
                    }
                }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, onCheckedChange = null, enabled = enabled)
                Text("记录当前位置", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium,
                    color = DiarySecondary)
            }
            if (checked) IconButton(enabled = enabled && request == null && !awaitingPermission,
                onClick = { if (confirmReplacement && location != null) showReplace = true else requestFix() },
                modifier = Modifier.testTag("editor-refresh-location")) {
                DiaryIcon("refresh", if (location == null) "重试获取位置" else "重新获取当前位置", size = 20.dp)
            }
        }
        if (checked) {
            val label = when (state) {
                DiaryFixState.LOCATING -> "正在获取当前位置…"
                DiaryFixState.LOOKING_UP -> "正在识别当前位置…"
                DiaryFixState.DENIED -> "未获得定位权限"
                DiaryFixState.DISABLED -> "请开启手机定位"
                DiaryFixState.FAILED -> if (location == null) "定位失败" else "定位失败，保留原位置"
                DiaryFixState.NO_ADDRESS -> "暂未识别地址"
                DiaryFixState.IDLE -> if (location == null) "尚未获取位置"
                    else (approximatePreview ?: diaryLocationPlace(location)).ifBlank { "暂未识别地址" }
            }
            Text(label, Modifier.padding(start = 36.dp).testTag("editor-location-status"),
                style = MaterialTheme.typography.bodySmall, color = DiarySecondary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    if (showReplace) AlertDialog(
        onDismissRequest = { showReplace = false },
        title = { Text("替换原有位置？") },
        text = { Text("保存后，当前位置将替换原位置。") },
        confirmButton = { TextButton(onClick = { showReplace = false; requestFix() }) { Text("获取当前位置") } },
        dismissButton = { TextButton(onClick = { showReplace = false }) { Text("取消") } },
    )
}
