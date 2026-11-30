package cn.heartdiary.m1.lab.ui

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.AlbumRules
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.albumString
import cn.heartdiary.m1.lab.data.visitedCityPath
import cn.heartdiary.m1.lab.media.AlbumCityPage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.OffsetDateTime

internal fun cityAlbumDate(takenAt: String?, albumDate: String?, precision: String): String? {
    val timestamp = takenAt?.trim()?.replace(' ', 'T')
    val day = timestamp?.let {
        runCatching { OffsetDateTime.parse(it).toLocalDate() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(it).toLocalDate() }.getOrNull()
    }?.toString()
    return day?.takeIf { AlbumRules.validDate(it, "day") }
        ?: albumDate?.takeIf { precision != "unknown" && AlbumRules.validDate(it, precision) }
}

internal class FootprintCityAlbum(val code: String) {
    val scroll = LazyListState()
    val diaries = FootprintCityDiaries()
    var showDiaries by mutableStateOf<Boolean?>(null)
    var detail by mutableStateOf<JSONObject?>(null)
        private set
    var page by mutableStateOf(AlbumCityPage(emptyList(), null))
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var moreError by mutableStateOf("")
    private val paging = Mutex()
    val groups by derivedStateOf {
        page.photos.groupBy { photo ->
            cityAlbumDate(albumString(photo, "originalTakenAt"), albumString(photo, "photoDate"),
                photo.optString("datePrecision", "unknown"))
        }.entries.sortedByDescending { it.key.orEmpty() }
    }

    private fun decode(response: JSONObject, after: String?): AlbumCityPage {
        check(response.getJSONObject("city").getString("code") == code)
        val photos = response.getJSONArray("photos").objects()
        check(photos.size <= 36)
        val next = albumString(response, "next")
        check(next == null || (photos.size == 36 && next == ((after?.toLong() ?: 0) + photos.size).toString()))
        return AlbumCityPage(photos.distinctBy { it.getString("id") }, next)
    }

    suspend fun refresh(response: JSONObject) = paging.withLock {
        val first = decode(response, null)
        val previous = page
        // Preserve the loaded range on return when the first page and total still agree.
        val samePrefix = first.photos.map(JSONObject::toString) ==
            previous.photos.take(first.photos.size).map(JSONObject::toString)
        if (!samePrefix || first.next == null || previous.photos.size <= first.photos.size ||
            detail?.optInt("photoCount") != response.getInt("photoCount")) {
            page = first
        }
        detail = response
        moreError = ""
    }

    fun openViewer(repo: DiaryScreenModel, stamp: PageStamp, visible: () -> Boolean, photo: JSONObject, thumbnail: Bitmap?) {
        if (!visible() || !repo.current(stamp)) return
        repo.album.openCityViewer(stamp, photo, thumbnail, viewerPage()) { cursor ->
            loadMore(repo, stamp, visible, cursor)
            viewerPage()
        }
    }

    private fun viewerPage() = AlbumCityPage(groups.flatMap { it.value }, page.next)

    suspend fun loadMore(
        repo: DiaryScreenModel, stamp: PageStamp, visible: () -> Boolean, after: String,
    ): AlbumCityPage = paging.withLock {
        if (!visible() || !repo.current(stamp)) throw kotlinx.coroutines.CancellationException("STALE_CITY_ALBUM")
        if (after != page.next) return@withLock page
        loadingMore = true
        moreError = ""
        try {
            val response = repo.footprintRequest(stamp, visible, "${visitedCityPath(code)}?after=$after")
            val next = decode(response, after)
            // Keep existing rows and IDs stable if records move across the offset.
            page = AlbumCityPage((page.photos + next.photos).distinctBy { it.getString("id") }, next.next)
            detail = response
            page
        } catch (e: FootprintRequestFailure) {
            if (e.status in setOf(401, 403, 404, 426) && repo.current(stamp)) {
                clear()
                repo.album.closeViewer()
            }
            throw e
        } finally {
            loadingMore = false
        }
    }

    fun clear() {
        detail = null
        page = AlbumCityPage(emptyList(), null)
        moreError = ""
        diaries.clear()
    }
}

internal fun LazyListScope.cityPhotoItems(
    repo: DiaryScreenModel,
    stamp: PageStamp,
    album: FootprintCityAlbum,
    open: (JSONObject, Bitmap?) -> Unit,
    loadMore: (String) -> Unit,
) {
    for ((date, photos) in album.groups) {
        val dateKey = date ?: "unknown"
        val label = date?.let {
            AlbumRules.dateLabel(it, when (it.length) { 4 -> "year"; 7 -> "month"; else -> "day" })
        } ?: "日期待确认"
        item(key = "city-date:$dateKey") {
            Row(Modifier.fillMaxWidth().testTag("city-album-date-$dateKey"),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = MaterialTheme.typography.titleMedium, color = DiaryInk)
                Text("${photos.size} 张照片", style = MaterialTheme.typography.bodySmall, color = DiaryMeta)
            }
        }
        items(albumGridRows(photos), key = { "city-photo-row:${it.first().getString("id")}" }) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (photo in row) key(photo.getString("id")) {
                    val id = photo.getString("id")
                    val asset = photo.getString("assetId")
                    val preview = remember(stamp, id, asset) { ViewerThumbnail(stamp, asset) }
                    val description = albumString(photo, "caption")?.takeIf(String::isNotBlank) ?: "纪念册照片"
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(9.dp))
                        .clickable { open(photo, preview.pixelsFor(stamp, asset)) }.testTag("city-album-photo-$id")) {
                        EntryThumbnail(repo, stamp, asset, null, modifier = Modifier.fillMaxSize(),
                            description = description, onPreview = { preview.bitmap = it })
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    album.page.next?.let { cursor ->
        item(key = "city-photo-more") {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("已加载 ${album.page.photos.size} / ${album.detail?.optInt("photoCount") ?: 0} 张",
                    style = MaterialTheme.typography.bodySmall, color = DiaryMeta)
                if (album.moreError.isNotBlank()) Text(album.moreError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { loadMore(cursor) }, enabled = !album.loadingMore,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("city-album-more")) {
                    Text(when {
                        album.loadingMore -> "正在加载更多照片…"
                        album.moreError.isNotBlank() -> "重试加载"
                        else -> "加载更多照片"
                    })
                }
            }
        }
    }
}
