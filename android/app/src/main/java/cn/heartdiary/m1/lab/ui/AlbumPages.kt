package cn.heartdiary.m1.lab.ui

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import org.json.JSONObject

private fun albumDate(j:JSONObject)=AlbumRules.dateLabel(albumString(j,"photoDate"),j.optString("datePrecision","unknown"))
@Composable private fun albumUploader(j:JSONObject)=sitesFeatureRoleName(albumString(j,"uploaderRole").orEmpty())
private fun albumCreated(j:JSONObject)=albumString(j,"createdAt")?.let{raw->try{java.time.Instant.parse(raw).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}catch(_:Exception){raw}}.orEmpty()
private val precisionOptions=listOf("unknown" to "未知","year" to "年","month" to "年月","day" to "年月日")

/** All album exit controls, including the host Back action, share the same return intention. */
internal suspend fun closeAlbumFeature(repo:DiaryScreenModel,p:PageStamp){
 val intent=repo.album.takeViewerReturn(p)
 try{repo.back(p)}catch(e:Exception){if(intent!=null&&repo.current(p))repo.album.bindViewerReturn(p,intent);throw e}
 val parent=repo.state.value.stamp
 if(intent!=null&&parent!=null&&repo.current(parent))repo.album.restoreViewerReturn(parent,intent)
}

/** All three observed selectors use the existing, validated server-side range filter. */
@Composable internal fun AlbumFilterControls(filter:String,busy:Boolean,onApply:(String)->Unit,onClear:()->Unit,onRefresh:()->Unit){
 val kind=filter.substringBefore(':',"")
 val chosen=filter.substringAfter(':',"")
 var year by remember(filter){mutableStateOf(chosen.takeIf{kind=="year"}.orEmpty())}
 Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(16.dp)){
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
   Column(Modifier.weight(1f)){SitesFeatureTextField(year,{value->if(value.length<=4&&value.all(Char::isDigit)){year=value;if(value.isBlank())onClear()else if(value.length==4&&value.toInt() in 1900..9999)onApply("year:$value")}},"年份","album-filters",enabled=!busy,placeholder="全部年份",keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))}
   Column(Modifier.weight(1f)){SitesFeatureDateField(chosen.takeIf{kind=="month"}.orEmpty(),{onApply("month:$it")},"月份","album-month-filter",enabled=!busy,precision="month")}
  }
  SitesFeatureDateField(chosen.takeIf{kind=="day"}.orEmpty(),{onApply("day:$it")},"日期","album-day-filter",enabled=!busy)
  if(filter.isNotBlank())TextButton(onClick=onClear,enabled=!busy,contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=44.dp).testTag("album-all")){Text("查看全部日期")}
 }
}

private data class AlbumCell(val key:String,val label:String,val dateTag:String,val photos:List<JSONObject> = emptyList(),val yearHeading:String?=null,val monthHeading:String?=null,val count:Int=0)
internal fun albumGridRows(photos:List<JSONObject>)=photos.chunked(3)

/** Old single-photo bookmarks still resolve when that photo is now second in a grid row. */
internal fun albumPhotoAnchorIndex(keys:List<String>,photoRows:List<List<String>>,anchor:String?):Int {
 if(anchor==null)return -1
 val direct=keys.indexOf(anchor)
 if(direct>=0)return direct
 val rowKey=photoRows.firstOrNull{anchor in it}?.firstOrNull()?:return -1
 return keys.indexOf(rowKey)
}

@Composable private fun rememberAlbumPhotoPicker(
 repo:DiaryScreenModel,p:PageStamp,act:PageAction,existingCount:Int=0,onPicked:suspend (List<Uri>)->Unit,
):()->Unit {
 val context=LocalContext.current
 val focus=LocalFocusManager.current
 val keyboard=LocalSoftwareKeyboardController.current
 var requestPage by rememberSaveable { mutableStateOf<String?>(null) }
 var askedPermission by rememberSaveable(p.nonce){mutableStateOf(false)}
 var picked by remember(p.nonce){mutableStateOf<SitesPickedDocuments?>(null)}
 val types=arrayOf("image/jpeg","image/png")
 val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
  if(requestPage==p.nonce&&repo.current(p)&&uris.isNotEmpty())picked=SitesPickedDocuments(p,uris)
  requestPage=null
 }
 val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){
  if(requestPage==p.nonce&&repo.current(p))picker.launch(types) else requestPage=null
 }
 AcceptSitesPickedDocuments(picked,repo::current,{result->if(picked==result){picked=null;true}else false},act){result->
  if(AlbumRules.canAppend(existingCount,result.uris.size))onPicked(result.uris)
  else android.widget.Toast.makeText(context,"一次最多 12 张，还可以选 ${12-existingCount} 张",android.widget.Toast.LENGTH_SHORT).show()
 }
 return {
  if(requestPage!=p.nonce&&picked==null&&repo.current(p)){
   requestPage=p.nonce
   focus.clearFocus();keyboard?.hide()
   if(existingCount==0&&p.scope.accountKey in listOf("peng","ping")&&!askedPermission&&!context.canReadAlbumPhotoLocation()){
    askedPermission=true
    permission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
   }else picker.launch(types)
  }
 }
}

private suspend fun addPickedPhotos(repo:DiaryScreenModel,p:PageStamp,uris:List<Uri>,selectedDate:String?,defaultDate:String){
 repo.album.choose(p,uris)
 for(f in repo.album.state.value.forms.filter{it.phase=="EDIT"&&it.precision=="unknown"&&it.date.isBlank()}){
  val date=selectedDate?:f.originalTakenAt?.take(10)?.takeIf{AlbumRules.validDate(it,"day")}?:defaultDate
  repo.album.editVisible(p,f.id,date,"day")?.let{repo.album.persistEdit(p,it)}
 }
}

@Composable internal fun AlbumPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,photos:AlbumPhotoTransition?=null)=key(p.nonce){
 val cells=remember(s.rows,s.panel){
  buildList{
   var previousYear="";var previousMonth=""
   for((group,photos)in s.rows.groupBy(::albumDate)){
    val count=s.panel?.optJSONObject("dayCounts")?.optInt(photos.first().optString("photoDate"),0)?:0
    val day=albumString(photos.first(),"photoDate")?:"unknown"
    val year=day.take(4).takeIf{it.matches(Regex("[0-9]{4}"))}.orEmpty()
    val month=day.take(7).takeIf{runCatching{java.time.YearMonth.parse(it)}.isSuccess}.orEmpty()
    val actualDay=runCatching{java.time.LocalDate.parse(day)}.getOrNull()
    val label=actualDay?.let{"${it.monthValue} 月 ${it.dayOfMonth} 日"}?:group
    add(AlbumCell("group:$group",label,day,
     yearHeading=year.takeIf{it.isNotBlank()&&it!=previousYear},monthHeading=month.takeIf{it.isNotBlank()&&it!=previousMonth},count=count))
    previousYear=year;previousMonth=month
    for(row in albumGridRows(photos))add(AlbumCell("photo:"+row.first().getString("id"),day,day,row))
   }
  }
 }
 val keys=remember(cells){listOf("sites-brand-header","header")+cells.map{it.key}+"footer"}
 val list=rememberLazyListState()
 val initial=remember{Pair(s.albumAnchor,s.scroll)}
 var restored by remember{mutableStateOf(false)}
 var summary by remember{mutableStateOf(false)}
 var filterOpen by remember(p.nonce){mutableStateOf(s.filter.isNotBlank())}
 val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 val photoVisible=LocalPrivateUiVisibleNow.current
 val addPhotos=rememberAlbumPhotoPicker(repo,p,act){uris->
  val batch=repo.album.create(p)
  val date=s.filter.removePrefix("day:").takeIf{AlbumRules.validDate(it,"day")}
  repo.go(p,Screen.ALBUM_EDITOR,batch,filter=s.filter.takeIf{it.startsWith("day:")}.orEmpty())
  val editor=repo.state.value
  val target=editor.stamp
  if(target!=null&&editor.screen==Screen.ALBUM_EDITOR&&editor.id==batch&&repo.current(target)){
   val today=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
   addPickedPhotos(repo,target,uris,date,today)
  }
 }

 LaunchedEffect(p.nonce,keys,s.busy){
  if(!restored){
   val index=albumPhotoAnchorIndex(keys,cells.map{cell->cell.photos.map{"photo:"+it.optString("id")}},initial.first)
   if(index<0&&initial.first!=null&&s.busy)return@LaunchedEffect
   if(index>=0)list.scrollToItem(index,initial.second)
   restored=true
  }
 }
 LaunchedEffect(restored){
  if(restored)snapshotFlow{
   val index=list.firstVisibleItemIndex
   val anchor=list.layoutInfo.visibleItemsInfo.firstOrNull{it.index==index}?.key as? String
   anchor to list.firstVisibleItemScrollOffset
  }.collect{(anchor,offset)->if(anchor!=null)repo.albumPosition(p,anchor,offset)}
 }
 LaunchedEffect(s.panel?.optString("listReset")){
  if(restored&&s.albumAnchor==null&&s.scroll==0)list.scrollToItem(0)
 }
 LazyColumn(state=list,modifier=Modifier.fillMaxSize().imePadding().testTag("album-screen"),
  contentPadding=PaddingValues(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  item(key="sites-brand-header"){LocalSitesBrandHeader.current(20.dp)}
  item(key="header"){
   Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(top=8.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
    SitesOursSectionHeader("纪念册"){act{repo.go(p,Screen.OURS)}}
    Row(Modifier.fillMaxWidth().padding(top=4.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
     Text("一张一张，把日子慢慢存下来。",modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
     OutlinedButton(onClick={filterOpen=!filterOpen},shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,if(filterOpen||s.filter.isNotBlank())DiaryRose else DiaryLine),colors=ButtonDefaults.outlinedButtonColors(containerColor=DiaryWhite,contentColor=if(filterOpen||s.filter.isNotBlank())DiaryRose else DiarySecondary),contentPadding=PaddingValues(horizontal=10.dp),modifier=Modifier.heightIn(min=44.dp).testTag("album-filter-toggle")){
      DiaryIcon("filter",size=16.dp);Spacer(Modifier.width(4.dp));Text(if(s.filter.isNotBlank())"已筛选"else"筛选",style=MaterialTheme.typography.labelSmall)
     }
     Button(onClick=addPhotos,shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(horizontal=12.dp),modifier=Modifier.heightIn(min=44.dp).testTag("album-add")){DiaryIcon("image-plus",size=17.dp);Spacer(Modifier.width(5.dp));Text("添加照片",style=MaterialTheme.typography.labelMedium)}
    }
    val drafts=s.panel?.optJSONArray("drafts")
    if(drafts!=null&&drafts.length()>0){
     val batches=(0 until drafts.length()).map{drafts.getJSONObject(it)}.groupBy{it.getString("batchId")}
     val pending=(0 until drafts.length()).count{!drafts.getJSONObject(it).isNull("frozen")}
     TextButton(onClick={summary=!summary},modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).testTag("album-drafts-summary")){
      Text("未上传照片 · ${drafts.length()} 张",Modifier.weight(1f))
      DiaryIcon(if(summary)"up"else"down",size=16.dp)
     }
     if(pending>0)Notice("$pending 张照片结果待确认。",true,Modifier.testTag("album-drafts-attention"))
     if(summary)for((id,forms)in batches)Column{
      OutlinedButton(onClick={act{repo.go(p,Screen.ALBUM_EDITOR,id)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("album-draft-$id")){
       Text("继续整理 "+forms.size+" 张照片",maxLines=2,overflow=TextOverflow.Ellipsis)
      }
      for(local in forms)LocalDraftDeleteAction(repo,p,"album",local.getString("id"),act){repo.go(p,Screen.ALBUM_EDITOR,id)}
     }
    }
    if(filterOpen||s.filter.isNotBlank())AlbumFilterControls(s.filter,s.busy,{filter->act{repo.go(p,Screen.ALBUM,filter=filter,push=false)}},{filterOpen=false;act{repo.go(p,Screen.ALBUM,push=false)}},{act{repo.album.loadList(p)}})
    if(s.notice.isNotBlank())TextButton(onClick={act{repo.album.loadList(p,refresh=true);repo.album.comments.refresh(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("album-refresh")){Text("重新加载")}
    if(s.rows.isEmpty()&&!s.busy&&s.notice.isBlank()&&s.panel?.has("photos")==true)
     Text(if(s.filter.isBlank())"第一张照片，会从某一天开始。"else"这段日子，还可以慢慢放进来。",color=DiarySecondary)
   }
  }
  items(cells,key={it.key},contentType={it.photos.isNotEmpty()}){cell->
   if(cell.photos.isEmpty())Column(Modifier.fillMaxWidth().padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
    cell.yearHeading?.let{Text("$it 年",modifier=Modifier.padding(top=10.dp),style=MaterialTheme.typography.titleLarge)}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
     Row(Modifier.weight(1f).testTag("album-group-"+cell.dateTag),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){Text(cell.label,style=MaterialTheme.typography.titleMedium);if(cell.count>0)Text("· ${cell.count} 张",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)}
     if(runCatching{java.time.LocalDate.parse(cell.dateTag)}.isSuccess)TextButton(onClick={act{repo.openStoryDay(p,cell.dateTag)}},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=44.dp).testTag("album-story-"+cell.dateTag)){Text("那天的我们",style=MaterialTheme.typography.bodySmall);Spacer(Modifier.width(2.dp));DiaryIcon("next",size=14.dp)}
    }
   }else Row(Modifier.fillMaxWidth().padding(horizontal=20.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
    for(photo in cell.photos){
     val id=photo.getString("id")
     Box(Modifier.weight(1f).aspectRatio(1f).testTag("album-row-$id")){
      val hasComments=photo.optBoolean("hasComments")
      Box(Modifier.matchParentSize().clip(RoundedCornerShape(12.dp)).clickable{
       focus.clearFocus();keyboard?.hide()
       act{
        val request=photos?.begin(p,AlbumPhotoKey.read(photo),Screen.ALBUM_DETAIL,photoVisible)
        try{repo.go(p,Screen.ALBUM_DETAIL,id)}
        finally{if(repo.state.value.stamp==p)photos?.discard(request)}
       }
      }.testTag("album-photo-$id")){
       AlbumMotionThumbnail(photos,repo,p,photo,
        description=if(hasComments)"查看纪念册照片，有留言"else"查看纪念册照片",positionReady=restored)
      }
      if(hasComments)Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(8.dp)
       .border(1.5.dp,DiaryWhite,CircleShape)
       .background(DiaryRose,CircleShape).testTag("album-comment-dot-$id"))
     }
    }
    repeat(3-cell.photos.size){Spacer(Modifier.weight(1f))}
   }
  }
  item(key="footer"){
   Column(Modifier.fillMaxWidth().padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
    if(s.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    if(albumString(s.panel?:JSONObject(),"nextCursor")!=null)OutlinedButton(enabled=!s.busy,onClick={act{repo.album.loadList(p,more=true)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("album-more")){Text("再翻一些日子")}
   }
  }
 }
}

@Composable private fun AlbumDateFields(id:String,date:String,precision:String,editable:Boolean,onEdit:(String?,String?)->Unit){
 val effective=precision.takeIf{it in listOf("year","month","day")}?:"day"
 SitesFeatureDateField(date,{onEdit(it,effective)},"照片日期","album-date-$id",enabled=editable,precision=effective)
 // Preserve the precision of imported records without turning every new photo into a precision editor.
 if(precision in listOf("year","month"))Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
  for((value,label)in precisionOptions.filter{it.first!="unknown"})FilterChip(selected=precision==value,enabled=editable,onClick={onEdit(null,value)},label={Text(label)},modifier=Modifier.heightIn(min=44.dp).testTag("album-precision-$id-$value"))
 }
 if(date.isNotBlank()&&!AlbumRules.validDate(date,effective))Text("请选择有效的照片日期",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
}

@Composable internal fun AlbumEditor(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val editor by repo.album.state.collectAsState();val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 val context=LocalContext.current
 val visible=LocalPrivateUiVisible.current
 val visibleNow=LocalPrivateUiVisibleNow.current
 val addresses=remember(p,context){AlbumAddressLookup(context.applicationContext)}
 val supportsLocation=p.scope.accountKey in listOf("peng","ping")
 var review by remember(p.nonce){mutableStateOf<Pair<String,JSONObject>?>(null)};var refused by remember(p.nonce){mutableStateOf<AlbumForm?>(null)}
 var submitRequested by remember(p.nonce){mutableStateOf(false)}
 val selectedDate=remember(p.nonce){repo.state.value.filter.removePrefix("day:").takeIf{AlbumRules.validDate(it,"day")}}
 val defaultDate=remember(p.nonce){selectedDate?:java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()}
 var allDate by remember(p.nonce){mutableStateOf(defaultDate)}
 val choosePhotos=rememberAlbumPhotoPicker(repo,p,act,editor.forms.size){uris->addPickedPhotos(repo,p,uris,selectedDate,defaultDate)}
 fun edit(id:String,date:String?=null,precision:String?=null,caption:String?=null){val ticket=repo.album.editVisible(p,id,date,precision,caption)?:return;act{repo.album.persistEdit(p,ticket)}}
 val existingPhoto=editor.forms.size==1&&editor.forms.single().id==editor.batchId
  val remaining=editor.forms.filter{it.phase in listOf("EDIT","PENDING")&&(it.frozen!=null||repo.album.valid(it)&&repo.album.canEdit(p,it))}
 val blocked=editor.forms.any{it.phase=="EDIT"&&(!repo.album.valid(it)||it.revision==null&&it.date.isBlank())}
 val saved=editor.forms.count{it.phase=="SAVED"}
 LaunchedEffect(p,submitRequested,visible){
  if(!submitRequested||!visible||!visibleNow()||!repo.current(p))return@LaunchedEffect
  act{
   if(!repo.current(p)||!visibleNow()||!submitRequested)return@act
   submitRequested=false
   repo.album.submit(p,addresses)
   val done=repo.album.state.value.forms
   if(repo.current(p)&&done.isNotEmpty()&&done.all{it.phase=="SAVED"}&&done.none{it.locationPending})closeAlbumFeature(repo,p)
  }
 }
 SitesFeatureSurface(if(existingPhoto)"编辑照片"else"添加照片","",onClose={act{closeAlbumFeature(repo,p)}},interactive=!editor.busy&&!editor.leaving,tag="album-editor-surface",footer=if(editor.forms.isEmpty())null else {{
  Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
   if(!existingPhoto&&saved>0)Text("已上传 $saved / ${editor.forms.size} 张",style=MaterialTheme.typography.bodySmall,color=DiaryMeta,modifier=Modifier.testTag("album-batch-result"))
   if(editor.forms.any{it.phase !in listOf("SAVED","DELETED")})Button(enabled=remaining.isNotEmpty()&&!blocked&&!editor.pending&&!editor.busy&&!editor.leaving&&!submitRequested,onClick={
    focus.clearFocus();keyboard?.hide()
    submitRequested=true
   },shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("album-save")){Text(if(editor.busy)"正在保存…"else if(editor.forms.any{it.frozen!=null}||saved>0)"重试未完成的照片"else if(existingPhoto)"保存修改"else"放进纪念册")}
   else TextButton(enabled=!editor.busy,onClick={act{closeAlbumFeature(repo,p)}},modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).testTag("album-done")){Text("返回纪念册")}
   if(!editor.busy&&editor.forms.any{it.phase=="SAVED"&&it.locationPending})
    TextButton(onClick={act{repo.album.retrySavedLocations(p)}},modifier=Modifier.testTag("album-location-retry")){Text("重试识别拍摄地点")}
  }
 }}){
 Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).imePadding().padding(horizontal=20.dp).padding(bottom=16.dp).testTag("album-editor"),verticalArrangement=Arrangement.spacedBy(14.dp)){
  if(!existingPhoto&&(editor.forms.isEmpty()||editor.forms.any{it.phase!="SAVED"})) {
   OutlinedButton(enabled=editor.forms.size<12&&!editor.busy&&!editor.leaving,onClick=choosePhotos,
    shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("album-choose")){DiaryIcon("image-plus",size=20.dp);Spacer(Modifier.width(8.dp));Text(if(editor.forms.isEmpty())"选择照片"else"继续添加");Spacer(Modifier.width(8.dp));Text("${editor.forms.size} / 12 张",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)}
  }
  if(!existingPhoto&&editor.forms.size>1)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.Bottom){
   Column(Modifier.weight(1f)){SitesFeatureDateField(allDate,{allDate=it},"全部设为同一天","album-date-all",enabled=!editor.busy&&!editor.leaving)}
   OutlinedButton(enabled=AlbumRules.validDate(allDate,"day")&&!editor.pending&&!editor.busy&&!editor.leaving,onClick={for(f in repo.album.state.value.forms.filter{repo.album.editable(p,it)})edit(f.id,date=allDate,precision="day")},shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=48.dp).testTag("album-date-apply-all")){Text("应用")}
  }
  for((index,f)in editor.forms.withIndex())Column(Modifier.fillMaxWidth().testTag("album-form-${f.id}")){
   Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
    val existingAsset=f.remote?.optString("assetId")?.takeIf{it.isNotBlank()&&it!="null"}
    Box(Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(DiaryRoseSoft),contentAlignment=Alignment.Center){
     if(f.local!=null)EntryThumbnail(repo,p,f.local.assetId,f.local,localStamp=repo.album.originalStamp(p,f),modifier=Modifier.fillMaxSize(),description="照片 ${index+1}")
     else if(existingAsset!=null)EntryThumbnail(repo,p,existingAsset,null,modifier=Modifier.fillMaxSize(),description="照片 ${index+1}")
     else DiaryIcon("image-plus",size=24.dp,tint=DiaryMeta)
    }
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)){
     if(!existingPhoto){
      Text(f.filename.ifBlank{"照片 ${index+1}"},style=MaterialTheme.typography.bodyMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
      val stepCopy=when(f.phase){
       "SAVED"->"已上传"
       "MISSING"->"请移除后重新选择照片"
       "SENDING"->"正在上传 ${index+1} / ${editor.forms.size}"
       else->""
      }
      if(stepCopy.isNotBlank())Text(stepCopy,style=MaterialTheme.typography.bodySmall,color=if(f.phase=="MISSING")MaterialTheme.colorScheme.error else DiaryMeta)
     }
     if(!existingPhoto&&supportsLocation&&f.local!=null){
      key(p,f.id,f.local.assetId) {
       AlbumLocationPreview(f,addresses,visible&&repo.current(p),editor.busy){repo.current(p)&&visibleNow()}
      }
      if(f.phase=="SAVED"&&!editor.busy)TextButton(onClick={act{repo.go(p,Screen.ALBUM_DETAIL,f.id)}},
       contentPadding=PaddingValues(0.dp),modifier=Modifier.testTag("album-open-saved-${f.id}")){Text("查看照片详情")}
     }
     val editable=repo.album.editable(p,f)
     AlbumDateFields(f.id,f.date,f.precision,editable){date,precision->edit(f.id,date,precision)}
     SitesFeatureTextField(f.caption,{edit(f.id,caption=it)},if(existingPhoto)"一句话说明"else"一句话说明（选填）","album-caption-${f.id}",enabled=editable,multiline=true,isError=!AlbumRules.captionValid(f.caption),minimumLines=2)
     if(!AlbumRules.captionValid(f.caption))Text("照片说明最多 200 字",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("album-caption-error-${f.id}"))
     if(f.message.isNotBlank()&&f.phase !in listOf("EDIT","SAVED","MISSING","SENDING"))EditorStatusNotice(editorStatusCopy(f.phase,f.message,f.frozen!=null,editor.pending,f.method=="DELETE"),f.message,true,Modifier.testTag("album-status-${f.id}"))
     if(!existingPhoto&&f.phase !in listOf("SAVED","DELETED"))LocalDraftDeleteAction(repo,p,"album",f.id,act,deleteLabel="移除这张"){repo.go(p,Screen.ALBUM_EDITOR,f.batchId,push=false)}
     if(f.phase=="CONFLICT")OutlinedButton(onClick={act{repo.album.fetchConflict(p,f.id);repo.album.state.value.forms.find{it.id==f.id}?.remote?.let{review=f.id to JSONObject(it.toString())}}},shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=44.dp).testTag("album-review-${f.id}")){Text("对比修改")}
     if(f.phase=="REVIEW_REQUIRED"&&f.frozen!=null)OutlinedButton(onClick={refused=f},shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=44.dp).testTag("album-refused-${f.id}")){Text("查看结果并继续")}
    }
   }
   if(!existingPhoto)HorizontalDivider(color=DiaryDivider)
  }
  if(editor.message.isNotBlank()&&editor.forms.any{it.phase!="EDIT"}&&!editor.busy)Notice(editor.message,false,Modifier.testTag("album-editor-status"))
 }
 }
 review?.let{(id,shown)->val local=editor.forms.single{it.id==id};AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("album-review-dialog"),onDismissRequest={review=null},title={Text("对比照片修改")},text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Column(Modifier.testTag("album-review-synced"),verticalArrangement=Arrangement.spacedBy(4.dp)){Text("已保存内容",style=MaterialTheme.typography.titleMedium);Text("日期：${albumDate(shown)}\n说明：${albumString(shown,"caption").orEmpty().ifBlank{"无"}}\n上传人：${albumUploader(shown)}"+albumCreated(shown).let{if(it.isNotBlank())"\n时间：$it"else""});EntryThumbnail(repo,p,shown.getString("assetId"),null,modifier=Modifier.size(100.dp).clip(RoundedCornerShape(10.dp)))};HorizontalDivider();Column(Modifier.testTag("album-review-local"),verticalArrangement=Arrangement.spacedBy(4.dp)){Text("我的修改",style=MaterialTheme.typography.titleMedium);Text("日期：${AlbumRules.dateLabel(local.date,local.precision)}\n说明：${local.caption.ifBlank{"无"}}")}
 }},confirmButton={if(shown.optBoolean("canEdit"))TextButton(onClick={act{repo.album.review(p,id,shown);review=null}},modifier=Modifier.heightIn(min=48.dp).testTag("album-review-confirm")){Text("确认并继续编辑")}},dismissButton={TextButton(onClick={review=null}){Text("取消")}})}
 refused?.let{f->AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("album-refused-dialog"),onDismissRequest={refused=null},title={Text("确认上次保存结果")},text={Text("${AlbumRules.dateLabel(f.date,f.precision)}\n说明：${f.caption.ifBlank{"无"}}\n${f.message}")},confirmButton={TextButton(onClick={act{repo.album.reopenRefused(p,f.id,checkNotNull(f.frozen));refused=null}},modifier=Modifier.heightIn(min=48.dp).testTag("album-refused-confirm")){Text("查看结果")}},dismissButton={TextButton(onClick={refused=null}){Text("取消")}})}
}

@Composable private fun AlbumLocationPreview(
 photo:AlbumForm,addresses:AlbumAddressLookup,visible:Boolean,saving:Boolean,isCurrent:()->Boolean,
) {
 val context=LocalContext.current
 val current by rememberUpdatedState(isCurrent)
 val canReadLocation=context.canReadAlbumPhotoLocation()
 val point=photo.coordinates.takeIf{canReadLocation}
 var preview by remember(point){mutableStateOf<String?>(null)}
 LaunchedEffect(point,visible,photo.phase=="SAVED"){
  if(point==null||!visible||photo.phase=="SAVED"||preview!=null||!current())return@LaunchedEffect
  val address=addresses.preview(point)
  if(current()){
   preview=when {
    address!=null -> listOfNotNull(address.address,address.place).joinToString(" · ")
    context.albumAddressNetworkUnavailable() -> "暂未识别地点，保存后重试"
    else -> "暂未识别拍摄地点"
   }
  }
 }
 val text=when {
  photo.locationHint.isNotBlank() -> photo.locationHint
  !canReadLocation||photo.locationReadable==false -> "未读取到拍摄地点"
  photo.phase=="SAVED"&&photo.locationPending ->
   if(saving)"正在识别拍摄地点…" else "可在照片详情查看拍摄地点"
  photo.phase=="SAVED" -> "照片未包含地点信息"
  point!=null -> preview ?: "正在识别拍摄地点…"
  photo.locationReadable==true -> "照片未包含地点信息"
  photo.locationPending -> "上传后自动识别地点"
  else -> "未读取到拍摄地点"
 }
 Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
  Text("拍摄地点",style=MaterialTheme.typography.labelSmall,color=DiarySecondary)
  Text(text,style=MaterialTheme.typography.bodySmall,color=DiaryMeta,maxLines=2,
   overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,
   modifier=Modifier.testTag("album-upload-location-${photo.id}"))
 }
}

@Composable internal fun AlbumDetail(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,photos:AlbumPhotoTransition?=null,
 cityAlbum:FootprintCityAlbum?=null){
 val j=s.entry;var deleting by remember(p.nonce){mutableStateOf<JSONObject?>(null)};val editor by repo.album.state.collectAsState()
 val deleteTarget=s.filter=="delete"
 if(deleteTarget){AlbumDeleteSurface(repo,p,s,act);return}
 Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp).testTag("album-detail"),verticalArrangement=Arrangement.spacedBy(14.dp)){
  if(j==null){Text("这张照片已删除。",color=DiarySecondary);OutlinedButton(onClick={act{repo.go(p,Screen.ALBUM)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=48.dp).testTag("album-detail-done")){Text("返回纪念册")};return@Column}
  val photoKey=AlbumPhotoKey.read(j)
  val asset=j.getString("assetId");val thumbnail=remember(p,photoKey,asset){ViewerThumbnail(p,asset)}
  val canEdit=j.optBoolean("canEdit")
  val localPending=s.panel?.optBoolean("albumLocalPending")==true
  val visibleNow=LocalPrivateUiVisibleNow.current
  val openViewer:()->Unit={act{
   photos?.discard(photos.pending)
   val pixels=thumbnail.pixelsFor(p,asset)
   if(cityAlbum!=null)cityAlbum.openViewer(repo,p,visibleNow,j,pixels)
   else repo.album.openViewer(p,j,pixels)
  }}
  val openPhotoLabel=if(j.optBoolean("hasOriginal"))"查看原图"else"查看大图"
  Row(Modifier.fillMaxWidth().graphicsLayer {
   val progress = photos?.chromeProgress(p,photoKey) ?: 1f
   alpha = ((progress - .18f) / .58f).coerceIn(0f,1f)
  },verticalAlignment=Alignment.CenterVertically){
   Text(albumDate(j),style=MaterialTheme.typography.headlineSmall,modifier=Modifier.weight(1f).testTag("album-detail-date"))
   if(canEdit){
    IconButton(
     onClick={act{repo.go(p,Screen.ALBUM_EDITOR,j.getString("id"))}},
     modifier=Modifier.size(48.dp).testTag("album-edit"),
     enabled=!editor.busy,
     colors=IconButtonDefaults.iconButtonColors(contentColor=DiaryRose)
    ){
     DiaryIcon("pencil",description=if(localPending)"查看未完成的修改"else"编辑照片",size=18.dp)
    }
    if(!localPending)IconButton(
     onClick={deleting=JSONObject(j.toString())},
     modifier=Modifier.size(48.dp).testTag("album-delete"),
     enabled=!editor.busy,
     colors=IconButtonDefaults.iconButtonColors(contentColor=DiarySecondary)
    ){
     DiaryIcon("trash",description="删除照片",size=18.dp)
    }
   }
  }
  Box(Modifier.fillMaxWidth().heightIn(min=240.dp,max=360.dp).aspectRatio(4f/3f).clip(RoundedCornerShape(16.dp))){
   Box(Modifier.matchParentSize().clickable(onClickLabel=openPhotoLabel,role=Role.Button,onClick=openViewer).testTag("album-view-photo")){
    AlbumMotionThumbnail(photos,repo,p,j,"纪念册照片",onPreview={thumbnail.bitmap=it})
   }
  }
  Column(Modifier.fillMaxWidth().graphicsLayer {
   val progress = photos?.chromeProgress(p,photoKey) ?: 1f
   alpha = ((progress - .48f) / .52f).coerceIn(0f,1f)
   translationY = 12.dp.toPx() * (1f - alpha)
  },verticalArrangement=Arrangement.spacedBy(14.dp)){
  val createdText=albumCreated(j)
  Text(listOf("${albumUploader(j)}上传",createdText).filter{it.isNotBlank()}.joinToString(" · "),style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  AlbumFootprint(repo,p,j.getString("id"))
  if(p.scope.accountKey in listOf("peng","ping")){
   val profiles by repo.album.comments.profiles.collectAsState()
   LaunchedEffect(p.nonce){repo.album.comments.loadProfiles(p)}
   AlbumCommentSection(repo,p,j.getString("id"),profiles,act)
  }else albumString(j,"caption")?.takeIf{it.isNotBlank()}?.let{Text(it,modifier=Modifier.testTag("album-detail-caption"))}
  if(canEdit&&localPending)Notice("这张照片有未完成的修改，请先核对后再删除。",true)
  val deletion=editor.forms.firstOrNull{it.id==j.getString("id")&&it.method=="DELETE"&&it.frozen!=null};if(deletion!=null){Notice(deletion.message,true);OutlinedButton(onClick={act{repo.go(p,Screen.ALBUM_EDITOR,deletion.batchId)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=48.dp).testTag("album-delete-pending")){Text("核对删除结果")}}
  }
 }
 deleting?.let{shown->AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("album-delete-dialog"),onDismissRequest={deleting=null},title={Text("确定删除这张照片吗？")},text={Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){Text("${albumDate(shown)} · ${albumUploader(shown)}",style=MaterialTheme.typography.bodySmall,color=DiaryMeta);EntryThumbnail(repo,p,shown.getString("assetId"),null,modifier=Modifier.size(120.dp).clip(RoundedCornerShape(10.dp)));Text("删除后将从纪念册移除，无法撤销。")}},confirmButton={TextButton(onClick={deleting=null;act{repo.album.delete(p,shown)}},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),modifier=Modifier.heightIn(min=48.dp).testTag("album-delete-confirm")){Text("确认删除")}},dismissButton={TextButton(onClick={deleting=null}){Text("取消")}})}
}

/** A viewer-originated deletion stays above that viewer's captured background until the outcome is known. */
@Composable private fun AlbumDeleteSurface(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 val editor by repo.album.state.collectAsState()
 val photo=s.entry
 val pending=editor.forms.firstOrNull{it.id==s.id&&it.method=="DELETE"&&it.frozen!=null}
 val blocked=s.panel?.optBoolean("albumLocalPending")==true&&pending==null
 val allowed=photo?.optBoolean("canEdit")==true&&!blocked
 fun close(){act{closeAlbumFeature(repo,p)}}
 SitesFeatureSurface("确定删除这张照片吗？","删除后将从纪念册移除，无法撤销。",onClose=::close,
  sheet=false,interactive=!editor.busy,tag="album-delete-dialog"){
  Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp).padding(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
   if(photo!=null)Text("${albumDate(photo)} · ${albumUploader(photo)}",style=MaterialTheme.typography.bodyMedium,color=DiaryMeta)
   if(photo?.optBoolean("canEdit")!=true)Notice("这张照片暂时无法删除。",true)
   if(blocked)Notice("这张照片有未完成的修改，请先核对后再删除。",true)
   if(pending!=null&&pending.phase!="SENDING")Notice(pending.message.ifBlank{"删除结果待确认。"},true,Modifier.testTag("album-delete-status"))
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){
    TextButton(enabled=!editor.busy,onClick=::close,modifier=Modifier.heightIn(min=48.dp).testTag("album-delete-cancel")){Text("取消")}
    Spacer(Modifier.width(12.dp))
    Button(enabled=allowed&&!editor.busy&&(pending==null||pending.phase=="PENDING"),onClick={act{
     if(pending!=null)repo.album.submit(p)else repo.album.delete(p,JSONObject(checkNotNull(photo).toString()))
     if(repo.current(p)&&repo.album.state.value.forms.any{it.id==s.id&&it.phase=="DELETED"})closeAlbumFeature(repo,p)
    }},shape=RoundedCornerShape(12.dp),colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error,contentColor=DiaryPaper),modifier=Modifier.heightIn(min=48.dp).testTag("album-delete-confirm")){
     Text(if(editor.busy)"删除中…"else if(pending!=null)"重试删除"else"确认删除")
    }
   }
  }
 }
}

/** Same-window viewer. Returning from a child always starts a freshly authorized session. */
@Composable internal fun AlbumViewerDialog(session:AlbumViewerSession,onEdit:((JSONObject)->Unit)?=null,onDelete:((JSONObject)->Unit)?=null,
 onDetails:((JSONObject)->Unit)?=null,onClose:()->Unit){
 val s by session.state.collectAsState();val photo=s.photos.getOrNull(s.index)?:return
 val visible=LocalPrivateUiVisible.current;val visibleNow=LocalPrivateUiVisibleNow.current
 val dark=androidx.compose.ui.graphics.Color(0xFF171413)
 val onDark=DiaryPaper
 fun interact(action:()->Unit){if(visible&&visibleNow())action()}
 fun dismiss(){interact(onClose)}
 DisposableEffect(session){onDispose{session.close()}}
 BackHandler(enabled=visible){dismiss()}
 Box(Modifier.fillMaxSize().background(dark).safeDrawingPadding().graphicsLayer{alpha=if(visible)1f else 0f}
  .then(if(visible)Modifier.semantics{testTagsAsResourceId=true}.testTag("album-viewer")else Modifier.clearAndSetSemantics{hideFromAccessibility()})){
  Column(Modifier.fillMaxSize()){
   Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
     Text(albumDate(photo),style=MaterialTheme.typography.titleMedium,color=onDark)
     val uploader=if(albumString(photo,"uploaderRole")=="admin")"" else "${albumUploader(photo)}留下的照片"
     if(uploader.isNotBlank())Text(uploader,style=MaterialTheme.typography.bodySmall,color=onDark.copy(alpha=.72f))
    }
    if(s.photos.size>1)Text("${s.index+1} / ${s.photos.size}",style=MaterialTheme.typography.bodySmall,color=onDark.copy(alpha=.8f),modifier=Modifier.testTag("album-viewer-count"))
    IconButton(onClick=::dismiss,enabled=visible,modifier=Modifier.size(48.dp).testTag("album-viewer-close")){DiaryIcon("close","关闭照片",tint=onDark,size=22.dp)}
   }
   Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(),contentAlignment=Alignment.Center){
    AndroidView(factory={c->OriginalViewer(c,dark.toArgb()){session.isCurrent(it)}.also{session.attach(it)}},update={it.visibility=if(visible)android.view.View.VISIBLE else android.view.View.INVISIBLE},modifier=Modifier.fillMaxSize().testTag("album-original-view"))
   }
   Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
    if(s.phase !in listOf("ORIGINAL","DETAIL"))Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
     Text(when(s.phase){"LOCKED"->"照片暂时无法查看";"NO_ORIGINAL"->"仅可查看预览图";"RETRY"->"原图加载失败";else->"正在加载原图…"},Modifier.weight(1f).testTag("album-viewer-phase"),style=MaterialTheme.typography.bodySmall,color=onDark.copy(alpha=.85f))
     if(s.phase=="RETRY")TextButton(onClick={interact{session.retry()}},enabled=visible,colors=ButtonDefaults.textButtonColors(contentColor=onDark),modifier=Modifier.heightIn(min=44.dp).testTag("album-viewer-retry")){Text("重试")}
    }
    if(s.message.isNotBlank())Text(s.message,style=MaterialTheme.typography.bodySmall,color=onDark.copy(alpha=.8f))
    onDetails?.let{action->
     albumString(photo,"caption")?.takeIf(String::isNotBlank)?.let{
      Text(it,style=MaterialTheme.typography.bodySmall,color=onDark.copy(alpha=.9f),maxLines=2,overflow=TextOverflow.Ellipsis)
     }
    }
    if(s.dayFailed||s.moreBusy)TextButton(enabled=visible&&!s.moreBusy,onClick={interact{session.more(advance=false)}},colors=ButtonDefaults.textButtonColors(contentColor=onDark),contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=44.dp).testTag("album-viewer-day-retry")){
     Text(if(s.moreBusy)"正在加载更多照片…"else"重试加载更多")
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
     if(s.photos.size>1||s.cursor!=null){
      Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
       IconButton(enabled=visible&&s.index>0,onClick={interact{session.move(-1)}},modifier=Modifier.size(44.dp).testTag("album-viewer-previous")){DiaryIcon("back","上一张",tint=if(s.index>0)onDark else onDark.copy(alpha=.35f),size=20.dp)}
       IconButton(enabled=visible&&!s.moreBusy&&(s.index<s.photos.lastIndex||s.cursor!=null),onClick={interact{session.move(1)}},modifier=Modifier.size(44.dp).testTag("album-viewer-next")){DiaryIcon("next","下一张",tint=if(s.index<s.photos.lastIndex||s.cursor!=null)onDark else onDark.copy(alpha=.35f),size=20.dp)}
      }
     }else Spacer(Modifier.width(1.dp))
     Row(horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically){
      if(s.phase in listOf("ORIGINAL","DETAIL"))TextButton(onClick={interact{session.resetZoom()}},enabled=visible,colors=ButtonDefaults.textButtonColors(contentColor=onDark.copy(alpha=.85f)),modifier=Modifier.heightIn(min=44.dp).testTag("album-viewer-reset")){Text("恢复全图",style=MaterialTheme.typography.bodySmall)}
      onDetails?.let{action->
       TextButton(onClick={interact{if(session.isCurrent(session.stamp()))action(photo)}},enabled=visible,colors=ButtonDefaults.textButtonColors(contentColor=onDark),modifier=Modifier.heightIn(min=44.dp).testTag("album-viewer-details")){Text("详情与留言",style=MaterialTheme.typography.bodySmall)}
      }
      if(photo.optBoolean("canEdit")){
       onEdit?.let{action->IconButton(enabled=visible,onClick={interact{if(session.isCurrent(session.stamp()))action(JSONObject(photo.toString()))}},modifier=Modifier.size(44.dp).testTag("album-viewer-edit")){DiaryIcon("pencil","编辑照片",size=18.dp,tint=onDark)}}
       onDelete?.let{action->IconButton(enabled=visible,onClick={interact{if(session.isCurrent(session.stamp()))action(JSONObject(photo.toString()))}},modifier=Modifier.size(44.dp).testTag("album-viewer-delete")){DiaryIcon("trash","删除照片",size=18.dp,tint=onDark)}}
      }
     }
    }
   }
  }
 }
}
