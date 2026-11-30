package cn.heartdiary.m1.lab.preview

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import cn.heartdiary.m1.lab.LabEngine
import cn.heartdiary.m1.lab.ui.AppNavigator
import cn.heartdiary.m1.lab.ui.DiaryCanvas
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.ui.DiaryTheme
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.util.UUID

class OfflinePreviewActivity : ComponentActivity() {
    internal var navigator: DiaryScreenModel? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = DiaryCanvas.toArgb()
        val preferences = getSharedPreferences("offline-ui-preview", MODE_PRIVATE)
        setContent {
            var engine by remember { mutableStateOf<LabEngine?>(null) }
            var failed by remember { mutableStateOf((application as OfflinePreviewApplication).startupFailure) }
            var intro by remember { mutableStateOf(!preferences.getBoolean("intro-seen", false)) }
            LaunchedEffect(Unit) {
                if (failed) return@LaunchedEffect
                try {
                    val local = LabEngine.get(applicationContext, restoreQueue = false)
                    if (local.state.value.accountKey == null) {
                        val installation = preferences.getString("installation-id", null) ?: UUID.randomUUID().toString().also {
                            check(preferences.edit().putString("installation-id", it).commit())
                        }
                        val session = JSONObject().put("role", "peng").put("state", "bound")
                            .put("installationId", installation).put("bindingGeneration", 1)
                            .put("deviceId", "ui-preview-device").put("sessionId", "ui-preview-session")
                            .put("datasetEpoch", "ui-preview-epoch").put("authGeneration", "ui-preview-auth")
                            .put("sessionGeneration", 1).put("token", "c".repeat(64))
                        check(local.acceptDeviceSession(local.captureDeviceAuthNonce(), installation, session))
                    }
                    engine = local
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                }
            }
            DiaryTheme {
                Surface(Modifier.fillMaxSize(), color = DiaryCanvas) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        engine?.let { AppNavigator(it, onRepository = { model -> navigator = model }) }
                            ?: Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                                Text(if (failed) "离线预览未能打开。本机测试数据仍保留；请退出重开，不会连接正式服务。" else "正在准备离线预览")
                            }
                    }
                    if (intro && engine != null) AlertDialog(
                        onDismissRequest = {},
                        title = { Text("离线 UI 预览") },
                        text = { Text("这是独立的界面对照包，所有内容都是示例。文字保存只在本机模拟，不会同步或通知对方。\n\n不连接 Sites、NAS 或正式服务；图片上传、定位和系统通知不在本次测试范围。可以截图对照，请勿用来保存正式日记。") },
                        confirmButton = { TextButton(onClick = {
                            preferences.edit().putBoolean("intro-seen", true).apply()
                            intro = false
                        }) { Text("开始对照") } }
                    )
                }
            }
        }
    }
}
