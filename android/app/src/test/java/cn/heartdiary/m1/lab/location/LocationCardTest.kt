package cn.heartdiary.m1.lab.location

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.ui.DiaryTheme
import cn.heartdiary.m1.lab.ui.LocalSitesProfiles
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocationCardTest {
    @get:Rule val compose = createComposeRule()

    private val time = 1_800_000_000_000L
    private val peng = SharedPoint(31.1, 121.1, 12.0, time, 15)
    private val ping = SharedPoint(30.2, 120.2, 1_500.0, time - 1_000, 15)

    private fun locationState(account: String, own: SharedPoint?, peer: SharedPoint?, offline: Boolean = false,
                              persistent: Boolean = true, permission: LocationPermission = LocationPermission.PRECISE): LocationSharingUi {
        val server = LocationServerState(
            primary = true, primaryDeviceName = null, enabled = true, consented = true,
            adminViewAllowed = null, revision = 1, source = null, lastSequence = 1, viewerActive = false,
            ownPointState = if (own == null) SharedPointState.WAITING else SharedPointState.FRESH, ownPoint = own,
            peerPointState = if (peer == null) SharedPointState.WAITING else SharedPointState.FRESH, peerPoint = peer,
            serverTime = time, receivedElapsed = 0, retentionMillis = 300_000, persistentLastPoint = persistent,
        )
        return LocationSharingUi(account = account, server = server, permission = permission,
            connection = if (offline) LocationConnection.OFFLINE else LocationConnection.READY)
    }

    private fun show(account: String, own: SharedPoint?, peer: SharedPoint?, offline: Boolean = false,
                     persistent: Boolean = true, elapsed: Long = 0, permission: LocationPermission = LocationPermission.PRECISE) {
        val state = locationState(account, own, peer, offline, persistent, permission)
        compose.setContent {
            DiaryTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CoupleLocationContent(account, state, elapsed, visibleNow = { true })
                }
            }
        }
    }

    @Test fun compactEntryKeepsRoleLinksSeparateFromOpeningDetails() {
        val opened = mutableListOf<String>()
        compose.setContent {
            DiaryTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                    CoupleLocationSummaryContent(
                        account = "ping", state = locationState("ping", ping, peng), elapsed = 0,
                        onOpenDetails = { opened += "details" },
                        onOpenMap = { role, point -> opened += "$role:${point.latitude},${point.longitude}" },
                        modifier = Modifier.width(320.dp),
                    )
                }
            }
        }

        compose.onNodeWithText("成员一：在高德地图查看位置").performTouchInput { click() }
        compose.onNodeWithText("成员二：在高德地图查看位置").performTouchInput { click() }
        compose.onNodeWithText("位置共享", useUnmergedTree = true).performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf("peng:31.1,121.1", "ping:30.2,120.2", "details"), opened) }
        compose.onNodeWithTag("location-point-peng").assertDoesNotExist()
        val bounds = compose.onNodeWithTag("ours-location-card").getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top <= 156.dp)
    }

    @Test fun compactEntryLeavesUnavailableRoleWithoutAMapAction() {
        compose.setContent {
            DiaryTheme {
                CoupleLocationSummaryContent(
                    account = "peng", state = locationState("peng", peng, null), elapsed = 0,
                    onOpenDetails = {}, onOpenMap = { _, _ -> },
                )
            }
        }
        compose.onNodeWithText("成员一：在高德地图查看位置").assertIsDisplayed()
        compose.onNodeWithText("成员二：暂无可用位置", useUnmergedTree = true).assertHasNoClickAction()
    }

    @Test fun profileNamesReachSummaryDetailsAndMapActions() {
        val profiles = JSONArray().put(JSONObject().put("role", "ping").put("name", "云朵"))
            .put(JSONObject().put("role", "peng").put("name", "小禾"))
        val state = locationState("peng", peng, ping)
        compose.setContent {
            DiaryTheme {
                CompositionLocalProvider(LocalSitesProfiles provides profiles) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        CoupleLocationSummaryContent("peng", state, 0, onOpenDetails = {}, onOpenMap = { _, _ -> })
                        CoupleLocationContent("peng", state, 0, visibleNow = { true })
                    }
                }
            }
        }
        compose.onNodeWithText("小禾：在高德地图查看位置").assertExists()
        compose.onNodeWithText("云朵：在高德地图查看位置").assertExists()
        compose.onNodeWithText("小禾").assertExists()
        compose.onNodeWithText("云朵").assertExists()
        compose.onNodeWithText("在高德地图查看小禾的位置").assertExists()
        compose.onNodeWithText("在高德地图查看云朵的位置").assertExists()
    }

    @Test fun bothPeopleAreNamedBeforeFirstFix() {
        show("peng", null, null)
        compose.onNodeWithText("成员一").assertIsDisplayed()
        compose.onNodeWithText("成员二").assertIsDisplayed()
        compose.onNodeWithTag("location-point-peng").assertDoesNotExist()
        compose.onNodeWithTag("location-point-ping").assertDoesNotExist()
    }

    @Test fun peerOnlyPointIsShownUnderItsRealRole() {
        show("ping", null, peng)
        compose.onNodeWithTag("location-point-peng").assertIsDisplayed()
        compose.onNodeWithTag("location-point-ping").assertDoesNotExist()
    }

    @Test fun retainedOfflinePointsUseCaptureTimeAndIdentifyApproximateLocation() {
        show("peng", peng, ping, offline = true)
        compose.onNodeWithText("纬度 31.1000  经度 121.1000").assertIsDisplayed()
        compose.onNodeWithText("纬度 30.20  经度 120.20").assertIsDisplayed()
        compose.onNodeWithText("近似位置 · 精度约 1500 米 · WGS84").assertIsDisplayed()
        compose.onNodeWithText("采集于 2027-01-15 15:59:59 · 北京时间").assertIsDisplayed()
        compose.onNodeWithText("暂时无法连接位置服务，以下是上次确认的位置。").assertIsDisplayed()
    }

    @Test fun expiredLegacyPointCannotOpenTheMap() {
        show("peng", peng, null, persistent = false, elapsed = 301_000)
        compose.onNodeWithText("最后位置已过期。").assertIsDisplayed()
        compose.onNodeWithTag("location-point-peng").assertDoesNotExist()
    }

    @Test fun revokedPermissionOffersSettingsAndKeepsAuthorizedPeerPoint() {
        show("ping", null, peng, permission = LocationPermission.NONE)
        compose.onNodeWithTag("location-point-peng").assertIsDisplayed()
        compose.onNodeWithText("定位权限不足，已停止采集。").assertIsDisplayed()
    }
}
