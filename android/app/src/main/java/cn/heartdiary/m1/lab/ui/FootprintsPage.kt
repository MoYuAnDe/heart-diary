package cn.heartdiary.m1.lab.ui

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.AlbumCityPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal class FootprintRequestFailure(val status: Int) : Exception()

internal suspend fun DiaryScreenModel.footprintRequest(
    page: PageStamp, visible: () -> Boolean, path: String, method: String="GET", body: JSONObject?=null,
): JSONObject {
    fun current() = visible() && this.current(page)
    if (!current()) throw CancellationException("STALE_FOOTPRINTS_PAGE")
    val token = engine.pageSession(page.scope).token
    val response = engine.api.call(method,path,token,body?.toString(),current=::current)
    if (!current()) throw CancellationException("STALE_FOOTPRINTS_PAGE")
    if (response.status==401) engine.applyUnauthorized(CapturedResponse(page.scope,401,response.body),current=::current)
    if (response.status!=200) throw FootprintRequestFailure(response.status)
    return response.body
}

internal fun footprintErrorText(error: Exception) = when ((error as? FootprintRequestFailure)?.status) {
    400 -> "请检查填写内容后再试。"
    401,403 -> "请确认设备已正常绑定。"
    404 -> "这条记录暂时无法查看。"
    409 -> "记录已更新，请重新加载。"
    426 -> "请更新后再使用足迹功能。"
    else -> "暂时无法连接，请重试。"
}
private fun nullable(value: String?) = value ?: JSONObject.NULL
private fun revision(value: JSONObject?) = value?.takeIf { !it.isNull("revision") }?.getLong("revision") ?: JSONObject.NULL

internal class FootprintOverviewState {
    val map = FootprintMapState()
    val scroll = LazyListState()
    var data by mutableStateOf<JSONObject?>(null)
    var selected by mutableStateOf<String?>(null)
    var cityAlbum by mutableStateOf<FootprintCityAlbum?>(null)

    fun update(row: JSONObject) {
        val current = data ?: return
        val code = row.getString("code")
        val rows = current.optJSONArray("visited").objects()
        val previous = rows.firstOrNull { it.getString("code") == code }
        val revised = JSONObject(row.toString())
        for (key in listOf("photoCount", "coverAssetId", "mapPhotos")) {
            if (!revised.has(key) && previous?.has(key) == true) revised.put(key, previous.get(key))
        }
        replace(current, (rows.filterNot { it.getString("code") == code } + revised).sortedBy { it.getString("code") })
    }

    fun remove(city: FootprintCity) {
        val current = data ?: return
        val rows = current.optJSONArray("visited").objects()
        if (rows.none { it.getString("code") == city.code }) return
        replace(current, rows.filterNot { it.getString("code") == city.code })
        if (selected == city.code && current.optJSONArray("diaryCities").objects().none { it.getString("code") == city.code }) {
            selected = null
        }
        map.removedCity = city
    }

    private fun replace(current: JSONObject, rows: List<JSONObject>) {
        data = JSONObject(current.toString()).put("visited", org.json.JSONArray(rows)).put("visitedCount", rows.size)
    }
}

@Composable private fun useFootprintListPreview(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        BuildConfig.DEBUG && generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()?.intent
            ?.getStringExtra("heartdiary.footprints.layout") == "a"
    }
}

@Composable internal fun FootprintsPage(
    repo: DiaryScreenModel,
    page: PageStamp,
    cityCode: String?,
    act: PageAction,
    overview: FootprintOverviewState,
) {
    val context = LocalContext.current
    val visible = LocalPrivateUiVisible.current
    val visibleNow = LocalPrivateUiVisibleNow.current
    val jobs = rememberCoroutineScope()
    val path = if (cityCode == null) footprintsPath else visitedCityPath(cityCode)
    val base by rememberFootprintMap()
    val plainList = useFootprintListPreview()
    val cityAlbum = remember(overview, cityCode) {
        cityCode?.let { code -> overview.cityAlbum?.takeIf { it.code == code } ?: FootprintCityAlbum(code) }
    }
    var error by remember(page) { mutableStateOf("") }
    var busy by remember(page) { mutableStateOf(false) }
    var refresh by remember(page) { mutableIntStateOf(0) }
    var editing by remember(page) { mutableStateOf(false) }
    var removing by remember(page) { mutableStateOf(false) }
    var writeConflict by remember(page) { mutableStateOf(false) }

    LaunchedEffect(page, visible, refresh) {
        if (!visible) return@LaunchedEffect
        if (cityAlbum != null) overview.cityAlbum = cityAlbum
        val generation = refresh
        error = ""
        try {
            val response = repo.footprintRequest(page, visibleNow, path)
            if (generation != refresh) return@LaunchedEffect
            if (cityCode == null) {
                if (response.optJSONArray("visited").objects().any {
                    !it.has("photoCount") || !it.has("coverAssetId") || !it.has("mapPhotos")
                }) android.util.Log.w("FootprintCover", "summary_fields_missing: photoCount/coverAssetId/mapPhotos")
                overview.data = response
                val cities = response.optJSONArray("visited").objects() + response.optJSONArray("diaryCities").objects()
                if (cities.none { it.getString("code") == overview.selected }) {
                    overview.selected = null
                }
            } else {
                checkNotNull(cityAlbum).refresh(response)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if ((e as? FootprintRequestFailure)?.status in setOf(401, 403, 404, 426)) {
                if (cityAlbum == null) overview.data = null else cityAlbum.clear()
            }
            error = footprintErrorText(e)
        }
    }
    if (cityCode == null && visible) {
        DisposableEffect(overview) {
            onDispose { overview.map.addedCity = null }
        }
    }

    val loaded = if (cityCode == null) overview.data else cityAlbum?.detail
    val entryCount = loaded?.optInt("entryCount") ?: 0
    val photoCount = loaded?.optInt("photoCount") ?: 0
    val showCityTabs = cityCode != null && loaded?.has("entryCount") == true
    val showDiaries = showCityTabs && (cityAlbum?.showDiaries ?: (entryCount > 0 && photoCount == 0))
    val scroll = if (showDiaries) checkNotNull(cityAlbum).diaries.scroll else cityAlbum?.scroll ?: overview.scroll
    suspend fun loadDiaries(cursor: String?) {
        val album = checkNotNull(cityAlbum)
        album.diaries.load(cursor) { next ->
            repo.footprintRequest(page, visibleNow, visitedCityEntriesPath(album.code, next))
        }
    }
    LaunchedEffect(page, visible, showDiaries, refresh) {
        if (visible && showDiaries) loadDiaries(null)
    }

    if (!visible) return
    val assets = base
    val visited = if (cityCode == null) null else loaded?.optJSONObject("visited")
    val city = if (cityCode == null) null else loaded?.optJSONObject("city")?.let(FootprintCity::decode)
    fun launchWrite(block: suspend () -> Unit) {
        if (busy || !visibleNow()) return
        busy = true
        error = ""
        jobs.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = footprintErrorText(e)
                writeConflict = (e as? FootprintRequestFailure)?.status == 409
            } finally {
                busy = false
            }
        }
    }
    fun openCity(code: String) {
        overview.selected = code
        overview.cityAlbum = FootprintCityAlbum(code)
        act { repo.go(page, Screen.FOOTPRINT_CITY, code) }
    }
    suspend fun moreCityPhotos(cursor: String): AlbumCityPage {
        val album = checkNotNull(cityAlbum)
        return try {
            album.loadMore(repo, page, visibleNow, cursor)
        } catch (e: FootprintRequestFailure) {
            if (e.status in setOf(401, 403, 404, 426) && repo.current(page)) {
                error = footprintErrorText(e)
            }
            throw e
        }
    }
    fun dismissWrite() {
        editing = false
        removing = false
        error = ""
        if (writeConflict) {
            writeConflict = false
            refresh++
        }
    }
    val mapPhotos = remember(loaded, assets) {
        if (cityCode != null || loaded == null) emptyList() else loaded.optJSONArray("visited").objects().mapNotNull { row ->
            val city = FootprintCity.decode(row)
            val photos = row.optJSONArray("mapPhotos").objects().map { photo ->
                val latitude = photo.optDouble("latitude", Double.NaN)
                val longitude = photo.optDouble("longitude", Double.NaN)
                FootprintMapPhoto(photo.getString("id"), photo.getString("assetId"),
                    if (latitude.isFinite() && latitude in -90.0..90.0 &&
                        longitude.isFinite() && longitude in -180.0..180.0)
                        Offset(longitude.toFloat(), -latitude.toFloat()) else null)
            }
            photos.takeIf { it.isNotEmpty() }?.let {
                FootprintPhotoGroup(city, it, row.optInt("photoCount", it.size))
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().testTag("footprints-page"), state = scroll,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (loaded == null || assets == null) {
            item { if (error.isBlank()) Text("正在加载足迹…", color = DiaryMeta) }
        } else if (cityCode == null) {
            val rows = loaded.getJSONArray("visited").objects()
            val visitedCodes = rows.map { it.getString("code") }.toSet()
            val diaryCities = loaded.optJSONArray("diaryCities").objects()
            val diaryCounts = diaryCities.associate { it.getString("code") to it.getInt("entryCount") }
            val diaryOnly = diaryCities.filter { it.getString("code") !in visitedCodes }
            item(key = "footprints-overview") {
                Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FootprintStats(loaded, Modifier.weight(1f),
                            (loaded.getInt("visitedCount") - if (overview.map.addedCity != null) 1 else 0).coerceAtLeast(0),
                            diaryCounts.values.sum().takeIf { loaded.has("diaryCities") })
                        Button(
                            onClick = { error = ""; editing = true }, enabled = !busy,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("footprints-add"),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            DiaryIcon("plus", size = 17.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("添加城市")
                        }
                    }
                    FootprintMap(
                        assets, visitedCodes, ::openCity, diaryCities = diaryCounts.keys - visitedCodes,
                        selected = overview.selected, state = overview.map, photoGroups = mapPhotos,
                        repo = repo, page = page,
                        onArrivalComplete = {},
                    )
                }
            }
            item(key = "footprints-city-heading") {
                Text("一路走来的回忆", style = MaterialTheme.typography.titleLarge, color = DiaryInk)
            }
            if (rows.isEmpty() && diaryOnly.isEmpty()) item(key = "footprints-empty") {
                Surface(color = DiaryWhite, shape = RoundedCornerShape(17.dp), border = BorderStroke(1.dp, DiaryLine)) {
                    Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("还没有共同足迹", style = MaterialTheme.typography.titleSmall, color = DiaryInk)
                        Text("从我们一起去过的第一座城市开始", style = MaterialTheme.typography.bodyMedium, color = DiaryMeta)
                    }
                }
            }
            items(rows, key = { it.getString("code") }) { row ->
                FootprintVisitCard(repo, page, row, overview.selected, showCover = !plainList,
                    entryCount = diaryCounts[row.getString("code")], onCity = ::openCity)
            }
            if (diaryOnly.isNotEmpty()) {
                item(key = "footprints-diary-heading") {
                    Text("日记足迹", style = MaterialTheme.typography.titleMedium, color = DiaryInk)
                }
                items(diaryOnly, key = { it.getString("code") }) { row ->
                    FootprintVisitCard(repo, page, row, overview.selected, showCover = false,
                        entryCount = row.getInt("entryCount"), onCity = ::openCity)
                }
            }
        } else if (city != null && cityAlbum != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(city.name, style = MaterialTheme.typography.headlineSmall)
                    if (city.name != city.province) Text(city.province, color = DiaryMeta)
                    visited?.let { visit ->
                        albumString(visit, "firstVisitDate")?.let { Text("首次到访 · $it") }
                        albumString(visit, "note")?.takeIf(String::isNotBlank)?.let { Text(it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { error = ""; editing = true }, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text("编辑足迹") }
                            TextButton(onClick = { error = ""; removing = true }, enabled = !busy, colors = ButtonDefaults.textButtonColors(contentColor = DiaryMeta)) { Text("移除足迹") }
                        }
                    }
                    if (showCityTabs) {
                        val displayedEntryCount = cityAlbum.diaries.count?.takeIf { showDiaries } ?: entryCount
                        FootprintCityTabs(photoCount, displayedEntryCount, showDiaries) {
                            cityAlbum.showDiaries = it
                        }
                    } else {
                        Text("纪念照片 · $photoCount", style = MaterialTheme.typography.titleMedium)
                    }
                    if (!showDiaries && cityAlbum.page.photos.isEmpty()) {
                        TextButton(onClick = { act { repo.go(page, Screen.ALBUM) } }, contentPadding = PaddingValues(0.dp)) { Text("去纪念册为照片添加地点") }
                    }
                }
            }
            if (showDiaries) {
                cityDiaryItems(repo, page, cityAlbum.diaries, open = { id ->
                    act { repo.go(page, Screen.DETAIL, id) }
                }, load = { cursor ->
                    jobs.launch { loadDiaries(cursor) }
                })
            } else {
                cityPhotoItems(repo, page, cityAlbum, open = { photo, thumbnail ->
                    if (visibleNow() && repo.current(page)) {
                        cityAlbum.openViewer(repo, page, visibleNow, photo, thumbnail)
                    }
                }, loadMore = { cursor ->
                    jobs.launch {
                        try {
                            moreCityPhotos(cursor)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            cityAlbum.moreError = footprintErrorText(e)
                        }
                    }
                })
            }
        }
        if (error.isNotBlank() && !editing && !removing) item {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { refresh++ }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("重新加载") }
            }
        }
    }

    if (editing && assets != null) {
        val recorded = loaded?.optJSONArray("visited").objects().map { it.getString("code") }.toSet()
        CityVisitEditor(assets, visited, recorded, busy, error, ::dismissWrite) { picked, date, note ->
            launchWrite {
                val saved = repo.footprintRequest(page, visibleNow, visitedCityPath(picked.code), "PUT",
                    JSONObject().put("expectedRevision", revision(visited)).put("firstVisitDate", nullable(date)).put("note", note))
                if (cityCode == null) {
                    val current = try {
                        repo.footprintRequest(page, visibleNow, footprintsPath)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (current != null) overview.data = current else overview.update(saved)
                    overview.selected = picked.code
                    overview.map.addedCity = picked
                    if (current == null) refresh++
                } else {
                    overview.update(saved)
                    refresh++
                }
                editing = false
                if (cityCode == null) {
                    scroll.scrollToItem(0)
                }
            }
        }
    }
    if (removing && visited != null && city != null) AlertDialog(
        onDismissRequest = { if (!busy) dismissWrite() },
        title = { Text("移除这座城市的足迹？") },
        text = { Text(error.ifBlank { if (showCityTabs) "照片、日记和位置会保留。" else "纪念册照片和拍摄地点会保留。" }) },
        confirmButton = { TextButton(enabled = !busy, onClick = { launchWrite {
            repo.footprintRequest(page, visibleNow, path, "DELETE",
                JSONObject().put("expectedRevision", revision(visited)).put("remove", true).put("confirm", true))
            overview.remove(city)
            removing = false
            act { repo.back(page) }
        } }) { Text("确认移除") } },
        dismissButton = { TextButton(enabled = !busy, onClick = ::dismissWrite) { Text("取消") } },
    )
}

@Composable private fun FootprintCityTabs(
    photoCount: Int, entryCount: Int, showDiaries: Boolean, select: (Boolean) -> Unit,
) {
    TabRow(selectedTabIndex = if (showDiaries) 1 else 0, containerColor = DiaryWhite, contentColor = DiaryRose) {
        Tab(selected = !showDiaries, onClick = { select(false) }, modifier = Modifier.testTag("city-tab-photos"),
            text = { Text("纪念照片（$photoCount）") })
        Tab(selected = showDiaries, onClick = { select(true) }, modifier = Modifier.testTag("city-tab-diaries"),
            text = { Text("心动日记（$entryCount）") })
    }
}

@Composable private fun FootprintStats(data: JSONObject, modifier: Modifier, cityCount: Int, entryCount: Int?) {
    Surface(modifier, color = DiaryRoseSurface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, DiaryLine)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FootprintCount("城市", cityCount, Modifier.weight(1f))
            VerticalDivider(Modifier.height(28.dp).padding(horizontal = 4.dp), color = DiaryLine)
            FootprintCount("照片", data.optInt("associatedPhotoCount", data.getInt("photoCount")), Modifier.weight(1f))
            if (entryCount != null) {
                VerticalDivider(Modifier.height(28.dp).padding(horizontal = 4.dp), color = DiaryLine)
                FootprintCount("日记", entryCount, Modifier.weight(1f))
            }
        }
    }
}

@Composable private fun FootprintCount(label: String, value: Int, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), style = MaterialTheme.typography.headlineSmall, color = DiaryRose, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = DiaryMeta, maxLines = 1)
    }
}

@Composable private fun FootprintVisitCard(
    repo: DiaryScreenModel, page: PageStamp, row: JSONObject, selected: String?,
    showCover: Boolean, entryCount: Int?, onCity: (String) -> Unit,
) {
    val city = remember(row) { FootprintCity.decode(row) }
    val cover = if (showCover) albumString(row, "coverAssetId") else null
    val count = row.optInt("photoCount", -1)
    val date = albumString(row, "firstVisitDate")
    Surface(
        onClick = { onCity(city.code) }, color = DiaryWhite, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (selected == city.code) DiaryRose else DiaryLine),
        modifier = Modifier.fillMaxWidth().testTag("footprint-city-${city.code}"),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp).heightIn(min = 53.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            if (showCover) {
                val frame = Modifier.size(94.dp, 70.dp).clip(RoundedCornerShape(9.dp)).testTag("footprint-cover-${city.code}")
                if (cover == null) Box(frame) { FootprintCoverPlaceholder() }
                else EntryThumbnail(repo, page, cover, null, modifier = frame,
                    description = "${city.name}纪念册照片", coverPlaceholder = { FootprintCoverPlaceholder() })
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(city.name, style = MaterialTheme.typography.titleMedium, color = DiaryInk)
                val metadata = listOfNotNull(city.province.takeUnless { it == city.name }, date,
                    if (count >= 0) "${count} 张照片" else null,
                    entryCount?.let { "$it 篇日记" }).joinToString(" · ")
                if (metadata.isNotBlank()) Text(metadata, style = MaterialTheme.typography.bodySmall, color = DiaryMeta)
                val note = albumString(row, "note")?.takeIf(String::isNotBlank)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = DiarySecondary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else if (showCover && count == 0 && entryCount == null) {
                    Text("待添加照片位置", style = MaterialTheme.typography.bodySmall, color = DiaryMeta)
                }
            }
            DiaryIcon("next", tint = DiaryMeta, size = 18.dp)
        }
    }
}

@Composable private fun FootprintCoverPlaceholder() {
    Box(Modifier.fillMaxSize().background(DiaryRoseSurface), contentAlignment = Alignment.Center) {
        DiaryIcon("couple-heart", tint = DiaryRose, size = 20.dp)
    }
}

@Composable private fun ChooseFootprintCity(base: FootprintMapData, selection: FootprintCity?, onPick: (FootprintCity)->Unit) {
    var query by remember { mutableStateOf("") }
    val matches=remember(base,query) {
        if (query.isBlank()) emptyList() else base.cities.filter { it.label.contains(query.trim())||it.code.contains(query.trim()) }
    }
    OutlinedTextField(query,{query=it.take(40)},singleLine=true,modifier=Modifier.fillMaxWidth(),
        label={Text("搜索城市或省份")})
    selection?.let { Text(it.label,style=MaterialTheme.typography.titleSmall,color=DiaryRose) }
    if (query.isNotBlank()) {
        if(matches.isEmpty()) Text("没有匹配城市。",color=DiaryMeta)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max=160.dp)) {
            items(matches,key={it.code}) { city ->
                Text(city.label,Modifier.fillMaxWidth().clickable { onPick(city);query="" }.padding(12.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun CityVisitEditor(
    base: FootprintMapData, previous: JSONObject?, recorded: Set<String>, busy: Boolean,
    error: String, onCancel: () -> Unit, onSave: (FootprintCity, String?, String) -> Unit,
) {
    var city by remember { mutableStateOf(previous?.let(FootprintCity::decode)) }
    var date by remember { mutableStateOf(previous?.let { albumString(it, "firstVisitDate") }.orEmpty()) }
    var note by remember { mutableStateOf(previous?.optString("note").orEmpty()) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !busy })
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onCancel() }, sheetState = sheet,
        containerColor = DiaryWhite,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp)
            .semantics { testTagsAsResourceId = true }.testTag("footprint-visit-editor"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (previous == null) "添加共同城市" else "编辑足迹", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, color = DiaryInk)
                IconButton(onClick = onCancel, enabled = !busy) { DiaryIcon("close", "关闭") }
            }
            if (city == null) {
                FootprintCityBrowser(base, recorded) { picked ->
                    focus.clearFocus()
                    keyboard?.hide()
                    city = picked
                }
            } else {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(city?.label.orEmpty(), Modifier.weight(1f), color = DiaryInk,
                            style = MaterialTheme.typography.titleMedium)
                        if (previous == null) TextButton(onClick = { city = null }, enabled = !busy) { Text("更换城市") }
                    }
                    SitesFeatureDateField(date, { date = it }, "首次共同到访日期", "footprint-first-date",
                        enabled = !busy, nullable = true, emptyLabel = "选择日期（可选）")
                    OutlinedTextField(note, { note = it.take(280) }, singleLine = false, maxLines = 4, enabled = !busy,
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().testTag("footprint-note"), label = { Text("备注（选填）") })
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    enabled = !busy, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("footprint-confirm-visit"),
                    onClick = {
                        focus.clearFocus()
                        keyboard?.hide()
                        city?.let { onSave(it, date.ifBlank { null }, note) }
                    },
                ) { Text(if (previous == null) "确认共同去过" else "保存") }
            }
        }
    }
}

@Composable private fun FootprintCityBrowser(
    base: FootprintMapData, recorded: Set<String>, onPick: (FootprintCity) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var province by remember { mutableStateOf<String?>(null) }
    val provinces = remember(base) { base.cities.groupBy(FootprintCity::province) }
    val search = query.trim()
    val matches = remember(base, search, province) {
        if (search.isNotEmpty()) base.cities.filter { it.label.contains(search) || it.code.contains(search) }
        else provinces[province].orEmpty()
    }
    val list = remember(search, province) { LazyListState() }
    OutlinedTextField(
        value = query, onValueChange = { query = it.take(40) }, singleLine = true,
        label = { Text("搜索城市或省份") }, leadingIcon = { DiaryIcon("search", size = 18.dp) },
        trailingIcon = if (query.isNotBlank()) {
            { IconButton(onClick = { query = "" }) { DiaryIcon("close", "清除搜索", size = 18.dp) } }
        } else null,
        modifier = Modifier.fillMaxWidth().testTag("footprint-city-search"),
    )
    if (search.isEmpty() && province != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { province = null }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                DiaryIcon("back", size = 16.dp)
                Spacer(Modifier.width(5.dp))
                Text("所有省份")
            }
            Spacer(Modifier.width(8.dp))
            Text(province.orEmpty(), style = MaterialTheme.typography.titleSmall, color = DiaryInk)
        }
    } else if (search.isEmpty()) {
        Text("按省份浏览", style = MaterialTheme.typography.titleSmall, color = DiaryMeta)
    }
    if (search.isNotEmpty() && matches.isEmpty()) {
        Text("没有匹配的城市。", color = DiaryMeta, modifier = Modifier.padding(vertical = 12.dp))
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).testTag("footprint-city-options"), state = list) {
        if (search.isEmpty() && province == null) {
            items(provinces.keys.toList(), key = { it }) { name ->
                Row(Modifier.fillMaxWidth().clickable { province = name }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), color = DiaryInk)
                    DiaryIcon("next", tint = DiaryMeta, size = 18.dp)
                }
                HorizontalDivider(color = DiaryLine)
            }
        } else {
            items(matches, key = { it.code }) { city ->
                val visited = city.code in recorded
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !visited) { onPick(city) }
                        .heightIn(min = 48.dp).padding(horizontal = 4.dp).testTag("footprint-pick-${city.code}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (search.isEmpty()) city.name else city.label, Modifier.weight(1f), color = DiaryInk)
                    if (visited) Text("已去过", color = DiaryRose, style = MaterialTheme.typography.labelMedium)
                    else DiaryIcon("next", tint = DiaryMeta, size = 18.dp)
                }
                HorizontalDivider(color = DiaryLine)
            }
        }
    }
}

@Composable internal fun AlbumFootprint(repo: DiaryScreenModel, page: PageStamp, id: String) {
    if (page.scope.accountKey !in listOf("peng","ping")) return
    val visible=LocalPrivateUiVisible.current
    val visibleNow=LocalPrivateUiVisibleNow.current
    val jobs=rememberCoroutineScope()
    val path=photoLocationPath(id)
    var data by remember(page,id) { mutableStateOf<JSONObject?>(null) }
    var unavailable by remember(page,id) { mutableStateOf(false) }
    var status by remember(page,id) { mutableStateOf("") }
    var editor by remember(page,id) { mutableStateOf(false) }
    var mapOpen by remember(page,id) { mutableStateOf(false) }
    var clear by remember(page,id) { mutableStateOf(false) }
    var busy by remember(page,id) { mutableStateOf(false) }
    var refresh by remember(page,id) { mutableIntStateOf(0) }
    LaunchedEffect(page,id,visible,refresh) {
        if (!visible) return@LaunchedEffect
        try { data=repo.footprintRequest(page,visibleNow,path); status="" }
        catch (e: CancellationException) { throw e }
        catch (e: FootprintRequestFailure) {
            unavailable=e.status==426
            if(!unavailable) status=footprintErrorText(e)
        } catch (e: Exception) { status=footprintErrorText(e) }
    }
    if (!visible || unavailable) return
    val current=data
    val position=current?.optJSONObject("location")
    val city=position?.optJSONObject("city")?.let(FootprintCity::decode)
    val gps=position?.takeUnless { it.isNull("longitude")||it.isNull("latitude") }?.let {
        Offset(it.getDouble("longitude").toFloat(),-it.getDouble("latitude").toFloat())
    }
    val display=position?.let(::photoLocationLabel)
    fun update(method: String, url: String, body: JSONObject, after: (JSONObject) -> Unit) {
        if(busy||!visibleNow()) return
        busy=true
        status=""
        jobs.launch {
            try { after(repo.footprintRequest(page,visibleNow,url,method,body.put("expectedRevision",revision(current)))) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status=footprintErrorText(e) }
            finally { busy=false }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("album-footprint"),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("拍摄地点",style=MaterialTheme.typography.titleMedium)
        if (current!=null) {
            TextButton(enabled=!busy,onClick={if(gps!=null||city!=null) mapOpen=true else editor=true},contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=44.dp)) {
                DiaryIcon("location",size=16.dp,tint=DiaryRose)
                Spacer(Modifier.width(6.dp))
                Text(display ?: "添加拍摄地点",style=MaterialTheme.typography.bodyMedium)
            }
            position?.let {
                if(it.optString("status")=="pending") Text("待确认地点",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled=!busy,onClick={editor=true},shape=RoundedCornerShape(12.dp)) {
                        Text(if(it.optString("status")=="pending") "确认地点" else "编辑地点")
                    }
                    TextButton(enabled=!busy,onClick={clear=true},colors=ButtonDefaults.textButtonColors(contentColor=DiaryMeta)) { Text("清除") }
                }
            }
            if (position==null&&current.optBoolean("canScan")) TextButton(enabled=!busy,contentPadding=PaddingValues(0.dp),onClick={
                update("POST","$path/scan",JSONObject()) {
                    data=it
                    if(it.optJSONObject("location")==null) status="照片未包含地点信息，可手动选择城市。"
                }
            }) { Text("自动识别地点") }
        } else if (status.isBlank()) Text("正在加载拍摄地点…",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
        if(status.isNotBlank()) Text(status,style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
        if(current==null&&status.isNotBlank()) TextButton(onClick={refresh++},contentPadding=PaddingValues(0.dp)) { Text("重试") }
    }
    if (editor || mapOpen) {
        val base by rememberFootprintMap()
        if (base==null) AlertDialog(onDismissRequest={editor=false;mapOpen=false},
            title={Text("正在加载地图…")},confirmButton={TextButton(onClick={editor=false;mapOpen=false}) { Text("关闭") }})
        base?.let { assets ->
            if (editor) PhotoLocationEditor(assets,city,position,busy,status,{editor=false;status=""}) { edited,place,address ->
                update("PUT",path,JSONObject().put("cityCode",edited.code).put("place",nullable(place)).put("address",nullable(address))) {
                    editor=false
                    refresh++
                }
            }
            if (mapOpen) AlertDialog(onDismissRequest={mapOpen=false},title={Text(display.orEmpty())},
                text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    FootprintMap(assets,setOfNotNull(city?.code),{},gps ?: city?.point)
                }},confirmButton={TextButton(onClick={mapOpen=false}) { Text("关闭") }})
        }
    }
    if (clear) AlertDialog(onDismissRequest={if(!busy) clear=false},
        title={Text("清除拍摄地点？")},text={if(status.isNotBlank()) Text(status,color=MaterialTheme.colorScheme.error)},
        confirmButton={TextButton(enabled=!busy,onClick={update("PUT",path,JSONObject().put("clear",true)) {
            clear=false
            refresh++
        }},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error)) { Text("确认清除") }},
        dismissButton={TextButton(enabled=!busy,onClick={clear=false}) { Text("取消") }},
    )
}

@Composable private fun PhotoLocationEditor(
    map: FootprintMapData, initialCity: FootprintCity?, position: JSONObject?, busy: Boolean,
    error: String, onCancel: () -> Unit, onSave: (FootprintCity,String?,String?) -> Unit,
) {
    var city by remember { mutableStateOf(initialCity) }
    var place by remember { mutableStateOf(position?.let { albumString(it,"place") }.orEmpty()) }
    var address by remember { mutableStateOf(position?.let { albumString(it,"address") }.orEmpty()) }
    AlertDialog(onDismissRequest={if(!busy) onCancel()},title={Text("拍摄地点")},
        text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            ChooseFootprintCity(map,city) { city=it }
            OutlinedTextField(place,{place=it.take(120)},enabled=!busy,singleLine=true,shape=RoundedCornerShape(12.dp),label={Text("地点或景点（选填）")})
            OutlinedTextField(address,{address=it.take(280)},enabled=!busy,singleLine=false,maxLines=3,shape=RoundedCornerShape(12.dp),label={Text("详细地址（选填）")})
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        }},
        confirmButton={TextButton(enabled=!busy&&city!=null,onClick={city?.let {
            onSave(it,place.ifBlank { null },address.ifBlank { null })
        }}) { Text("保存") }},
        dismissButton={TextButton(enabled=!busy,onClick=onCancel) { Text("取消") }},
    )
}
