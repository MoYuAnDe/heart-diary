package cn.heartdiary.m1.lab.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import kotlin.math.abs

data class AlbumCoordinates(val latitude: Double, val longitude: Double) {
    internal val valid get() = latitude in -90.0..90.0 && longitude in -180.0..180.0

    // Android EXIF returns floats. Allow its rounding against the server's double-precision values.
    internal fun matches(other: AlbumCoordinates) = valid && other.valid &&
        abs(latitude - other.latitude) <= 0.00001 && abs(longitude - other.longitude) <= 0.00001

    override fun toString() = "AlbumCoordinates(redacted)"
}

internal fun Context.canReadAlbumPhotoLocation() =
    checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun Context.albumOriginalUri(picked: Uri): Uri? {
    if (!canReadAlbumPhotoLocation()) return null
    val media = when (picked.authority) {
        MediaStore.AUTHORITY -> picked.takeIf { it.pathSegments.getOrNull(1) == "images" }
        "com.android.externalstorage.documents" -> runCatching { MediaStore.getMediaUri(this, picked) }.getOrNull()
        "com.android.providers.media.documents" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { MediaStore.getMediaUri(this, picked) }.getOrNull()
        } else null
        else -> null
    }
    return media?.let(MediaStore::setRequireOriginal)
}

internal data class AlbumPhotoMetadata(
    val takenAt: String? = null, val coordinates: AlbumCoordinates? = null, val locationReadable: Boolean = false,
)

private val exifClock = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

internal fun readAlbumPhotoMetadata(file: File, readLocation: Boolean): AlbumPhotoMetadata {
    val exif = runCatching { ExifInterface(file) }.getOrNull() ?: return AlbumPhotoMetadata()
    val clock = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { date ->
        runCatching { LocalDateTime.parse(date, exifClock) }.getOrNull()?.takeIf { it.year in 1..9999 }
    }
    val offset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)?.let {
        runCatching { ZoneOffset.of(it) }.getOrNull()
    }
    val takenAt = clock?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)?.plus(offset?.id.orEmpty())
    if (!readLocation) return AlbumPhotoMetadata(takenAt)
    val datum = exif.getAttribute(ExifInterface.TAG_GPS_MAP_DATUM).orEmpty().uppercase(Locale.ROOT)
        .replace(Regex("[\\s_-]"), "")
    val values = FloatArray(2)
    val coordinates = if (datum in setOf("", "WGS84", "WGS1984") &&
        runCatching { exif.getLatLong(values) }.getOrDefault(false)
    ) AlbumCoordinates(values[0].toDouble(), values[1].toDouble()).takeIf(AlbumCoordinates::valid) else null
    return AlbumPhotoMetadata(takenAt, coordinates, locationReadable = true)
}
