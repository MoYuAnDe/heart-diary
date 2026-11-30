package cn.heartdiary.m1.lab.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DiaryLocationTest {
    @Test fun savedCoordinatesOpenTheExistingWgs84MapMarker() {
        val location = JSONObject().put("coordinateSystem", "WGS84")
            .put("latitude", 31.25).put("longitude", 121.49)
        assertEquals("https://uri.amap.com/marker?position=121.490000,31.250000&coordinate=wgs84",
            diaryLocationMapLink(location))
        assertNull(diaryLocationMapLink(location.put("latitude", 92)))
        assertNull(diaryLocationMapLink(location.put("latitude", 31.25).put("coordinateSystem", "GCJ02")))
    }

    @Test fun approximateLocationsShowCityWithoutStreetPrecision() {
        val location = JSONObject().put("approximate", true).put("accuracyMeters", 1500)
            .put("city", JSONObject().put("name", "上海市")).put("address", "合成路 10 号")
        assertEquals("上海市 · 大致位置", diaryLocationLabel(location))
        assertEquals("上海市 · 合成路 10 号", diaryLocationLabel(location.put("approximate", false)))
    }
}
