package cn.heartdiary.m1.lab.media

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal data class AlbumAddress(val place: String?, val address: String?)

/** One instance per editor. Preview misses get a fresh attempt after the server's scan. */
internal class AlbumAddressLookup(private val geocode: suspend (AlbumCoordinates) -> Address?) {
    constructor(context: Context) : this({ point -> context.geocodeCoordinates(point) })

    private val cacheLock = Mutex()
    private val previews = mutableMapOf<AlbumCoordinates, Address?>()
    private val verified = mutableMapOf<AlbumCoordinates, Address?>()

    suspend fun preview(point: AlbumCoordinates): AlbumAddress? {
        if (!point.valid) return null
        val cached = cacheLock.withLock { if (previews.containsKey(point)) true to previews[point] else false to null }
        if (cached.first) return cached.second?.toAlbumAddress(null)
        val result = geocode(point)
        cacheLock.withLock { previews[point] = result }
        return result?.toAlbumAddress(null)
    }

    suspend fun confirmedAddress(point: AlbumCoordinates, city: String?, previewPoint: AlbumCoordinates?): AlbumAddress? {
        if (!point.valid) return null
        val cachedPreview = cacheLock.withLock {
            previewPoint?.takeIf(point::matches)?.let(previews::get)
        }
        if (cachedPreview != null && cachedPreview.toAlbumAddress(null) != null && cachedPreview.matchesAlbumCity(city)) {
            return cachedPreview.toAlbumAddress(city)
        }
        val cachedVerified = cacheLock.withLock { if (verified.containsKey(point)) true to verified[point] else false to null }
        if (cachedVerified.first) return cachedVerified.second?.toAlbumAddress(city)
        val result = geocode(point)
        cacheLock.withLock { verified[point] = result }
        return result?.toAlbumAddress(city)
    }
}

// Old Android can keep the platform call running after the waiting coroutine times out.
@OptIn(ExperimentalCoroutinesApi::class)
private val albumGeocoderIo = Dispatchers.IO.limitedParallelism(3).asExecutor()

@Suppress("DEPRECATION")
internal suspend fun Context.geocodeCoordinates(point: AlbumCoordinates): Address? = withTimeoutOrNull(5_000) {
    suspendCancellableCoroutine { continuation ->
        albumGeocoderIo.execute {
            if (!continuation.isActive) return@execute
            fun complete(address: Address?) {
                if (continuation.isActive) continuation.resume(address)
            }
            try {
                if (!Geocoder.isPresent()) {
                    complete(null)
                    return@execute
                }
                val geocoder = Geocoder(this@geocodeCoordinates, Locale.SIMPLIFIED_CHINESE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    geocoder.getFromLocation(point.latitude, point.longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) = complete(addresses.firstOrNull())
                        override fun onError(errorMessage: String?) = complete(null)
                    })
                } else {
                    complete(geocoder.getFromLocation(point.latitude, point.longitude, 1)?.firstOrNull())
                }
            } catch (_: java.io.IOException) {
                complete(null)
            } catch (_: RuntimeException) {
                complete(null)
            }
        }
    }
}

internal fun Context.albumAddressNetworkUnavailable(): Boolean {
    val manager = getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return true
    return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private fun String?.addressPart(): String? = this?.trim()?.takeIf { value ->
    value.isNotEmpty() && !value.equals("null", ignoreCase = true) && value.none(Char::isISOControl)
}

private fun String.cityName() = removeSuffix("市辖区").removeSuffix("市")
private fun String.isDistrict() = !endsWith("自治区") && lastOrNull() in listOf('区', '县', '旗')

private fun Address.matchesAlbumCity(catalogCity: String?): Boolean {
    val cityKey = catalogCity?.cityName() ?: return true
    val reportedCity = locality.addressPart() ?: return true
    return reportedCity.cityName() == cityKey ||
        reportedCity.isDistrict() && adminArea.addressPart()?.cityName() == cityKey
}

internal fun Address.toAlbumAddress(catalogCity: String?): AlbumAddress? {
    val province = adminArea.addressPart()
    val reportedCity = locality.addressPart()
    val cityKey = catalogCity?.cityName()
    val localityIsDistrict = cityKey != null && reportedCity?.isDistrict() == true && province?.cityName() == cityKey
    if (!matchesAlbumCity(catalogCity)) return null

    val administrative = listOfNotNull(subAdminArea.addressPart(), subLocality.addressPart(), reportedCity.takeIf { localityIsDistrict })
        .filter { it.cityName() != cityKey && it != province && (it != reportedCity || localityIsDistrict) }
    val district = administrative.firstOrNull { it.isDistrict() } ?: administrative.firstOrNull()
    val road = thoroughfare.addressPart()?.takeUnless { it in listOf(province, catalogCity, reportedCity, district) }
    val number = subThoroughfare.addressPart()
    val street = road?.let { listOfNotNull(it, number?.takeUnless(road::endsWith)).joinToString(" ") }
    val parts = if (catalogCity == null) listOfNotNull(province, reportedCity, district, street) else listOfNotNull(district, street)
    val line = (0..maxAddressLineIndex).mapNotNull { getAddressLine(it).addressPart() }
        .distinct().joinToString(" · ").takeIf { it.length in 1..280 }
    val structured = parts.distinctBy(String::cityName).joinToString(" · ").takeIf { it.length in 1..280 }
    val address = when {
        catalogCity == null && street == null -> line ?: structured ?: countryName.addressPart()?.takeIf { it.length <= 280 }
        else -> structured
    }
    val place = featureName.addressPart()?.takeIf { name ->
        (street != null || district != null) && name.length <= 120 && name.any(Char::isLetter) &&
            name.cityName() != cityKey && name !in listOf(province, reportedCity, district, number) &&
            (road == null || !name.startsWith(road)) && name != getAddressLine(0)
    }
    return if (address == null && place == null) null else AlbumAddress(place, address)
}
