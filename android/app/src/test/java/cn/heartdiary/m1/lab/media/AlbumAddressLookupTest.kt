package cn.heartdiary.m1.lab.media

import android.location.Address
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AlbumAddressLookupTest {
    private val exifPoint = AlbumCoordinates(31.24037, 121.49012)
    private val roundedExifPoint = AlbumCoordinates(exifPoint.latitude.toFloat().toDouble(), exifPoint.longitude.toFloat().toDouble())

    private fun addressFor(point: AlbumCoordinates) = Address(Locale.SIMPLIFIED_CHINESE).apply {
        locality = if (point.matches(exifPoint)) "上海市" else "苏州市"
        thoroughfare = if (point.matches(exifPoint)) "合成路" else "核对路"
    }

    @Test fun roundedExifCoordinatesReuseThePreviewWithTheConfirmedCity() = runBlocking {
        val calls = mutableListOf<AlbumCoordinates>()
        val lookup = AlbumAddressLookup { point -> calls.add(point); addressFor(point) }

        assertEquals("上海市 · 合成路", lookup.preview(roundedExifPoint)?.address)
        assertEquals("合成路", lookup.confirmedAddress(exifPoint, "上海市", roundedExifPoint)?.address)
        assertEquals(listOf(roundedExifPoint), calls)
    }

    @Test fun differentServerCoordinatesNeverReuseThePreviewAddress() = runBlocking {
        val verifiedPoint = AlbumCoordinates(31.304, 120.621)
        val calls = mutableListOf<AlbumCoordinates>()
        val lookup = AlbumAddressLookup { point -> calls.add(point); addressFor(point) }

        assertEquals("上海市 · 合成路", lookup.preview(exifPoint)?.address)
        assertEquals("苏州市 · 核对路", lookup.preview(verifiedPoint)?.address)
        assertEquals("核对路", lookup.confirmedAddress(verifiedPoint, "苏州市", exifPoint)?.address)
        assertEquals(listOf(exifPoint, verifiedPoint, verifiedPoint), calls)
    }

    @Test fun missingPreviewAddressGetsAnotherAttemptAfterSave() = runBlocking {
        var calls = 0
        val lookup = AlbumAddressLookup { point -> if (++calls == 1) null else addressFor(point) }

        assertNull(lookup.preview(exifPoint))
        assertEquals("合成路", lookup.confirmedAddress(exifPoint, "上海市", exifPoint)?.address)
        assertEquals(2, calls)
    }

    @Test fun cancelledPreviewCannotSupplyALateResultOrHoldTheNextQuery() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val delayed = CompletableDeferred<Address>()
        var calls = 0
        val lookup = AlbumAddressLookup { point ->
            if (++calls == 1) {
                started.complete(Unit)
                delayed.await()
            } else addressFor(point)
        }

        val pending = launch { lookup.preview(exifPoint) }
        started.await()
        pending.cancelAndJoin()
        delayed.complete(Address(Locale.SIMPLIFIED_CHINESE).apply { thoroughfare = "过期地址" })
        assertEquals("合成路", lookup.confirmedAddress(exifPoint, "上海市", exifPoint)?.address)
        assertEquals(2, calls)
    }

    @Test fun countryAloneStillProvidesAPreview() {
        val address = Address(Locale.SIMPLIFIED_CHINESE).apply { countryName = "中国" }

        assertEquals(AlbumAddress(null, "中国"), address.toAlbumAddress(null))
    }

    @Test fun municipalityUsesDistrictAndStreetWithoutRepeatingCity() {
        val result = Address(Locale.SIMPLIFIED_CHINESE).apply {
            adminArea = "上海市"
            locality = "上海"
            subAdminArea = "上海市"
            subLocality = "浦东新区"
            thoroughfare = "测试路"
            subThoroughfare = "88号"
            featureName = "88号"
        }.toAlbumAddress("上海市")

        assertEquals(AlbumAddress(null, "浦东新区 · 测试路 88号"), result)
    }

    @Test fun partialAddressKeepsKnownDistrictAndNoUnattachedNumber() {
        val address = Address(Locale.SIMPLIFIED_CHINESE).apply {
            adminArea = "上海市"
            locality = "浦东新区"
            subThoroughfare = "88"
            thoroughfare = " null "
        }

        assertEquals(AlbumAddress(null, "浦东新区"), address.toAlbumAddress("上海市"))
        assertNull(address.toAlbumAddress("苏州市"))
    }

    @Test fun unmatchedCatalogCityKeepsReturnedProvinceCityAndDistrict() {
        val address = Address(Locale.SIMPLIFIED_CHINESE).apply {
            adminArea = "江苏省"
            locality = "苏州市"
            subLocality = "姑苏区"
        }

        assertEquals(AlbumAddress(null, "江苏省 · 苏州市 · 姑苏区"), address.toAlbumAddress(null))
        assertNull(Address(Locale.SIMPLIFIED_CHINESE).toAlbumAddress(null))
    }
}
