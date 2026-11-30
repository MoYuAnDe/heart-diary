package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.DiaryEntryQuery
import cn.heartdiary.m1.lab.data.DiaryReadWindow
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.albumString
import cn.heartdiary.m1.lab.data.readDiaryEntries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal class FootprintCityDiaries {
    val scroll = LazyListState()
    var window by mutableStateOf<DiaryReadWindow?>(null)
        private set
    var count by mutableStateOf<Int?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set
    private val paging = Mutex()
    private var generation = 0

    suspend fun load(cursor: String?, fetch: suspend (String?) -> JSONObject) = paging.withLock {
        val current = window
        if (cursor != null && cursor != current?.nextCursor) return@withLock
        val request = generation
        loading = true
        error = ""
        try {
            var appendFrom = cursor
            val body = try {
                fetch(cursor)
            } catch (e: FootprintRequestFailure) {
                if (cursor == null || e.status !in setOf(400, 409)) throw e
                appendFrom = null
                fetch(null)
            }
            if (request != generation) return@withLock
            val loaded = readDiaryEntries(body, DiaryEntryQuery())
            val total = body.getInt("entryCount")
            val appended = appendFrom?.let { checkNotNull(current).append(it, loaded, "id") } ?: loaded
            check(total >= appended.rows.size)
            window = if (appendFrom == null && count == total) current?.resumed(loaded) ?: loaded else appended
            count = total
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (request == generation) {
                if ((e as? FootprintRequestFailure)?.status in setOf(401, 403, 404, 426)) clear()
                error = footprintErrorText(e)
            }
        } finally {
            loading = false
        }
    }

    fun clear() {
        generation++
        window = null
        count = null
        error = ""
    }
}

internal fun LazyListScope.cityDiaryItems(
    repo: DiaryScreenModel,
    stamp: PageStamp,
    diaries: FootprintCityDiaries,
    open: (String) -> Unit,
    load: (String?) -> Unit,
) {
    val window = diaries.window
    val rows = window?.rows.orEmpty()
    val next = window?.nextCursor
    items(rows, key = { "city-diary:${it.getString("id")}" }) {
        CityDiaryCard(repo, stamp, it, open)
    }
    item(key = "city-diary-page-status") {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (diaries.error.isNotBlank()) {
                Text(diaries.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { load(next) }, enabled = !diaries.loading, modifier = Modifier.heightIn(min = 48.dp)) { Text("重新加载") }
            } else when {
                window == null -> Text("正在加载日记…", style = MaterialTheme.typography.bodySmall, color = DiaryMeta)
                rows.isEmpty() -> Text("暂无日记", style = MaterialTheme.typography.bodySmall, color = DiaryMeta)
                next != null -> TextButton(
                    onClick = { load(next) },
                    enabled = !diaries.loading,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("city-diary-more"),
                ) { Text(if (diaries.loading) "正在加载更多…" else "加载更多日记") }
                else -> Unit
            }
        }
    }
}

@Composable private fun CityDiaryCard(repo: DiaryScreenModel, stamp: PageStamp, row: JSONObject, open: (String) -> Unit) {
    val id = row.getString("id")
    val role = row.getString("authorRole")
    val date = albumString(row, "date") ?: "无日期"
    val time = albumString(row, "time")
    val cover = row.optJSONArray("photos")?.optJSONObject(0)?.let { albumString(it, "assetId") }
        ?: albumString(row, "assetId")
    SitesStoryCardFrame(
        modifier = Modifier.testTag("city-diary-$id"),
        onOpen = { open(id) },
        header = {
            SitesAuthorAvatar(repo, stamp, role, 32)
            Column(Modifier.weight(1f)) {
                Text(sitesAuthorName(role), style = MaterialTheme.typography.bodySmall, color = DiaryInk)
                Text(listOfNotNull(date, time).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = DiaryMeta)
            }
            DiaryIcon("next", "打开日记", tint = DiaryMeta, size = 18.dp)
        },
        body = row.getString("textPreview"),
        bodyTag = "city-diary-body-$id",
        maxLines = 4,
    ) {
        cover?.let {
            Box(Modifier.size(86.dp).clip(RoundedCornerShape(9.dp))) {
                EntryThumbnail(repo, stamp, it, null, modifier = Modifier.fillMaxSize(), description = "日记照片")
            }
        }
    }
}
