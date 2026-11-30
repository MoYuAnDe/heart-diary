package cn.heartdiary.m1.lab

import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.location.LocationSharingApi
import cn.heartdiary.m1.lab.location.SharedPointState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocationAdminConsentTest {
    @Test
    fun legacySnapshotKeepsActivePartnerSharingWithoutAdminConsent() {
        val state = LocationSharingApi().parse(snapshot())
        assertNull(state.adminViewAllowed)
        assertTrue(state.primary)
        assertTrue(state.enabled)
        assertTrue(state.consented)
        assertEquals(SharedPointState.WAITING, state.peerPointState)
    }

    @Test
    fun adminConsentRequiresAnExplicitServerBoolean() {
        val body = snapshot()
        val own = body.getJSONObject("own")
        val api = LocationSharingApi()
        assertNull(api.parse(body).adminViewAllowed)
        own.put("adminViewAllowed", "true")
        assertNull(api.parse(body).adminViewAllowed)
        own.put("adminViewAllowed", false)
        assertEquals(false, api.parse(body).adminViewAllowed)
        own.put("adminViewAllowed", true)
        assertEquals(true, api.parse(body).adminViewAllowed)
    }

    private fun snapshot() = JSONObject(
        """{
            "serverTime": 1800000000000,
            "pointRetentionSeconds": 86400,
            "own": {
                "primary": true, "primaryDeviceName": "Fixture",
                "enabled": true, "consented": true, "revision": 4, "generation": 1,
                "sessionId": "source-fixture", "lastSequence": 0, "viewerActive": false,
                "pointState": "waiting", "point": null
            },
            "peer": {"state": "waiting", "point": null}
        }""",
    )
}
