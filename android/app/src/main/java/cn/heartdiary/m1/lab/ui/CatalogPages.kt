package cn.heartdiary.m1.lab.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.MediaHttpException
import cn.heartdiary.m1.lab.media.stickerImageMimeTypes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean


@Composable internal fun CatalogStickerReference(repo:DiaryScreenModel,p:PageStamp,id:String,modifier:Modifier=Modifier.size(88.dp)){
 val page by repo.state.collectAsState();val catalogs=if(page.stamp?.nonce==p.nonce)page.catalogs else null
 val row=CatalogReferenceOption(repo,p,catalogs,"sticker",id)
 val asset=row?.let(CatalogRules::asset).orEmpty()
 if(asset.isNotBlank())EntryThumbnail(repo,p,asset,null,modifier=modifier,description="表情包",sticker=true)
 else Text(if(catalogs==null)"表情包资料读取失败，请重试"else"历史表情包暂不可用",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
}

/** A shared selector keeps historical references visible while only offering enabled items. */
@Composable internal fun CatalogChoices(repo:DiaryScreenModel,p:PageStamp,collection:String,selected:String,enabled:Boolean,tagPrefix:String,onSelect:(String)->Unit,act:PageAction){
 if(collection=="stickers"){
  if(selected.isNotBlank())Box(Modifier.testTag("$tagPrefix-selected")){
   CatalogStickerReference(repo,p,selected)
  }
  StickerGrid(repo,p,selected,enabled,tagPrefix,act,onSelect)
  return
 }
 val page by repo.state.collectAsState();if(page.stamp?.nonce!=p.nonce)return
 LaunchedEffect(p.nonce,collection){repo.refreshCatalogs(p,announce=false)}
 val catalogs=page.catalogs
 val loading=page.catalogPhase=="LOADING"||catalogs==null&&page.catalogPhase=="IDLE"
 val failed=!loading&&(catalogs==null||page.catalogPhase !in listOf("IDLE","READY"))
 val activeOptions=CatalogRules.rows(catalogs,"mood").filter{CatalogRules.selectable(it,"mood")}
 if(selected.isNotBlank()&&activeOptions.none{it.optString("id")==selected})Column(verticalArrangement=Arrangement.spacedBy(6.dp),modifier=Modifier.testTag("$tagPrefix-selected")){
  Text("已选："+MoodReferenceLabel(repo,p,catalogs,selected),style=MaterialTheme.typography.bodySmall,color=DiarySage)
 }
 if(loading)Text("正在读取资料…",color=DiarySecondary)
 if(failed)TextButton(onClick={act{repo.retryCatalogs(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("$tagPrefix-retry")){Text("加载失败 · 重试")}
 if(catalogs!=null){
  val options=activeOptions
  if(options.isEmpty())Text("暂无可选心情",color=DiarySecondary)
  SitesMoodChoices(options.map{it.getString("id") to it.getString("label")},selected,enabled,tagPrefix,onSelect)
 }
}

@Composable private fun StickerGrid(repo:DiaryScreenModel,p:PageStamp,selectedId:String,enabled:Boolean,tagPrefix:String,act:PageAction,onSelect:(String)->Unit){
 val page by repo.state.collectAsState()
 if(page.stamp?.nonce!=p.nonce)return
 LaunchedEffect(p.nonce){repo.retryCatalogs(p)}
 val options=remember(page.catalogs){CatalogRules.rows(page.catalogs,"sticker").filter{CatalogRules.selectable(it,"sticker")}}
 val gap=6.dp
 LazyVerticalGrid(columns=GridCells.Fixed(3),
  modifier=Modifier.fillMaxWidth().heightIn(max=500.dp).selectableGroup().testTag("$tagPrefix-grid"),
  horizontalArrangement=Arrangement.spacedBy(gap),verticalArrangement=Arrangement.spacedBy(gap)){
  item(span={GridItemSpan(maxLineSpan)}){
   Column {
    if(selectedId.isNotBlank())TextButton(enabled=enabled,onClick={onSelect("")},modifier=Modifier.heightIn(min=48.dp).testTag("$tagPrefix-none")){Text("移除已选表情包")}
    CatalogPickerStatus(repo,p,"stickers","$tagPrefix-retry",act)
   }
  }
  itemsIndexed(options,key={_,item->item.getString("id")}){index,item->
   val id=item.getString("id")
   val asset=CatalogRules.asset(item)
   val selected=id==selectedId
   Surface(shape=RoundedCornerShape(12.dp),color=if(selected)DiaryRoseSoft else DiaryCanvas,
    border=if(selected)BorderStroke(1.dp,DiaryRose)else null,
    modifier=Modifier.aspectRatio(1f).testTag("$tagPrefix-$id")
     .selectable(selected=selected,enabled=enabled&&asset.isNotBlank(),role=Role.RadioButton,onClick={onSelect(id)})
     .semantics{contentDescription="表情包，第${index+1}项"}){
    Box(Modifier.fillMaxSize().padding(horizontal=4.dp,vertical=6.dp),contentAlignment=Alignment.Center){
     if(asset.isNotBlank())EntryThumbnail(repo,p,asset,null,modifier=Modifier.fillMaxSize().padding(5.dp),description=null,sticker=true,contentScale=ContentScale.Inside)
     else Text("暂不可用",style=MaterialTheme.typography.bodySmall)
    }
   }
  }
 }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun StickerPickerDialog(repo:DiaryScreenModel,p:PageStamp,selected:String,tagPrefix:String,act:PageAction,onClose:()->Unit,onSelect:(String)->Unit){
 val add=if(p.scope.accountKey in setOf("peng","ping"))key(p.nonce,tagPrefix){rememberSharedStickerAdd(repo,p,tagPrefix)}else null
 if(!LocalPrivateUiVisible.current)return
 ModalBottomSheet(onDismissRequest=onClose,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
  containerColor=DiaryPaper,contentColor=DiaryInk,shape=RoundedCornerShape(topStart=24.dp,topEnd=24.dp)){
  Column(Modifier.fillMaxWidth().padding(start=20.dp,end=20.dp,bottom=20.dp).semantics{testTagsAsResourceId=true}.testTag("review-dialog")){
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
    Text("我们的表情包",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
    IconButton(onClick=onClose,modifier=Modifier.size(48.dp)){DiaryIcon("close","关闭表情包")}
   }
   add?.invoke()
   Spacer(Modifier.height(8.dp))
   StickerGrid(repo,p,selected,true,tagPrefix,act,onSelect)
  }
 }
}

@Composable
private fun rememberSharedStickerAdd(repo: DiaryScreenModel, p: PageStamp, tagPrefix: String): @Composable () -> Unit {
    val jobs = rememberCoroutineScope()
    val visible by rememberUpdatedState(LocalPrivateUiVisible.current)
    val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
    val alive = remember { AtomicBoolean(true) }
    var choosing by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Uri?>(null) }
    var candidate by remember { mutableStateOf<SharedStickerCandidate?>(null) }
    var sending by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun current() = alive.get() && visible && repo.current(p) && visibleNow()
    fun discard() {
        val old = candidate ?: return
        candidate = null
        runCatching { old.discard() }
    }
    DisposableEffect(alive) {
        onDispose { alive.set(false); discard() }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        choosing = false
        if (alive.get() && repo.current(p)) picked = uri
    }
    LaunchedEffect(picked) {
        val uri = picked ?: return@LaunchedEffect
        // The file picker may deliver its result before the Activity resumes.
        snapshotFlow { visible && visibleNow() }.first { it }
        if (!current()) return@LaunchedEffect
        try {
            candidate = repo.catalogs.prepareSharedSticker(p, uri, ::current)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (current()) feedback = "无法预览这张图片，请选择静态 PNG、JPEG 或 WebP（不超过 12 MB）。"
        } finally {
            picked = null
        }
    }
    return {
        TextButton(
            enabled = !choosing && picked == null && candidate == null,
            onClick = {
                if (!current()) return@TextButton
                error = null
                feedback = ""
                choosing = true
                try {
                    picker.launch(stickerImageMimeTypes.toTypedArray())
                } catch (_: android.content.ActivityNotFoundException) {
                    choosing = false
                    feedback = "找不到系统文件选择器。"
                }
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("$tagPrefix-add"),
        ) {
            DiaryIcon("plus", size = 16.dp)
            Spacer(Modifier.width(6.dp))
            Text("添加表情包")
        }
        if (picked != null && candidate == null) Text("正在读取图片…", color = DiarySecondary)
        if (feedback.isNotBlank()) Text(feedback, color = DiarySecondary, modifier = Modifier
            .semantics { liveRegion = LiveRegionMode.Polite }.testTag("$tagPrefix-upload-feedback"))
        candidate?.let { draft ->
            StickerUploadConfirmation(draft.preview, sending, error, tagPrefix, onConfirm = confirm@{
                if (!current() || sending) return@confirm
                sending = true
                error = null
                jobs.launch {
                    try {
                        repo.catalogs.registerSharedSticker(p, draft, ::current)
                        if (!current()) return@launch
                        repo.retryCatalogs(p)
                        if (!current()) return@launch
                        val row = repo.catalogOption(p, "sticker", draft.id)
                        if (repo.state.value.catalogPhase != "READY" || row == null ||
                            !CatalogRules.selectable(row, "sticker") || CatalogRules.asset(row) != draft.original.assetId) {
                            error = "添加失败，请重试。"
                            return@launch
                        }
                        discard()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (current()) error = when ((e as? MediaHttpException)?.status) {
                            401, 403 -> "当前登录状态无法添加表情包，请重试。"
                            400, 413, 415, 422 -> "这张图片不支持上传，请换一张。"
                            else -> "暂时无法确认，请重试。"
                        }
                    } finally {
                        sending = false
                    }
                }
            }, onCancel = ::discard)
        }
    }
}

@Composable
internal fun StickerUploadConfirmation(
    preview: Bitmap,
    sending: Boolean,
    error: String?,
    tagPrefix: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!sending) onCancel() },
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag("$tagPrefix-upload-dialog"),
        title = { Text("添加表情包") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(preview.asImageBitmap(), contentDescription = "待添加的表情包预览",
                    modifier = Modifier.fillMaxWidth().height(128.dp).testTag("$tagPrefix-upload-preview"),
                    contentScale = ContentScale.Fit)
                if (sending) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("正在上传并校验…", modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !sending,
                modifier = Modifier.heightIn(min = 48.dp).testTag("$tagPrefix-upload-confirm")) {
                Text(if (error == null) "确认上传" else "重试")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !sending,
                modifier = Modifier.heightIn(min = 48.dp).testTag("$tagPrefix-upload-cancel")) { Text("取消") }
        },
    )
}

@Composable internal fun CatalogPickerStatus(repo:DiaryScreenModel,p:PageStamp,collection:String,retryTag:String="catalog-picker-refresh",act:PageAction){
 val page by repo.state.collectAsState();if(page.stamp?.nonce!=p.nonce)return
 val catalog=page.catalogs;val kind=if(collection=="moods")"mood"else"sticker"
 val loading=page.catalogPhase=="LOADING"||catalog==null&&page.catalogPhase=="IDLE"
 val failed=!loading&&(catalog==null||page.catalogPhase !in listOf("IDLE","READY"))
 if(loading)Text("正在读取资料…",color=DiarySecondary)
 else if(failed)TextButton(onClick={act{repo.retryCatalogs(p)}},modifier=Modifier.heightIn(min=48.dp).testTag(retryTag)){Text("加载失败 · 重试")}
 else if(CatalogRules.rows(catalog,kind).none{CatalogRules.selectable(it,kind)})Text(if(kind=="mood")"暂无可选心情"else"暂无可选表情包",color=DiarySecondary)

}
