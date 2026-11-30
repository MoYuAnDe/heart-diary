package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable private fun ConflictFields(repo:DiaryScreenModel,p:PageStamp,fields:JSONObject,catalogs:JSONObject?){
 for((key,label)in listOf("date" to "日期","time" to "时间","text" to "正文","why" to "想记住的理由","moodOptionId" to "心情","mood" to "心情备注","stickerId" to "表情包","favorite" to "收藏","memorial" to "值得记住的一天")){
  val sticker=if(key=="stickerId")fieldText(fields,key)else ""
  if(sticker.isNotBlank())CatalogStickerReference(repo,p,sticker)
  else if(key!="stickerId"){
   val value=when{
    fields.isNull(key)->""
    key in listOf("favorite","memorial")->if(fields.optBoolean(key))"是"else""
    key=="moodOptionId"->catalogLabel(catalogs,"moods",fields.optString(key))
    key=="date"->fields.optString(key).takeIf{it.isNotBlank()}?.let(::dateLabel).orEmpty()
    else->fields.optString(key).trim()
   }
   if(value.isNotBlank())Text("$label：$value",style=MaterialTheme.typography.bodyMedium)
  }
 }
}
@Composable internal fun ConflictDialog(repo:DiaryScreenModel,p:PageStamp,review:ConflictReview,onClose:()->Unit){
 var busy by remember{mutableStateOf(false)};var error by remember{mutableStateOf("")};var full by remember{mutableStateOf(false)};val jobs=rememberCoroutineScope()
 Dialog(onDismissRequest={if(!busy)onClose()},properties=DialogProperties(usePlatformDefaultWidth=false)){
  Surface(color=DiaryCanvas){Column(Modifier.fillMaxSize().safeDrawingPadding().semantics{testTagsAsResourceId=true}.testTag("conflict-review")){
   Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically){
    Text("核对这篇日记",style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
    IconButton(enabled=!busy,onClick=onClose){DiaryIcon("close",size=20.dp,tint=DiarySecondary)}
   }
   Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
    Text("这篇日记已有新变化，请核对后再决定是否覆盖。",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
    TextButton(onClick={full=!full},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=44.dp).testTag("conflict-expand")){Text(if(full)"收起详情"else"查看全部内容和照片")}
    val local=JSONObject(checkNotNull(review.local.fields));val remotePhotos=review.remote.getJSONArray("photos")
    Surface(color=DiarySageSoft,shape=RoundedCornerShape(16.dp)){Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text("你的修改" + if(review.local.originals.isNotEmpty())" · ${review.local.originals.size} 张照片" else "",style=MaterialTheme.typography.titleMedium,color=DiarySage)
     if(full)ConflictFields(repo,p,local,repo.state.value.catalogs)else Text(local.optString("text"),style=MaterialTheme.typography.bodyLarge,maxLines=6,overflow=TextOverflow.Ellipsis)
     val shown=if(full)review.local.originals.size else minOf(3,review.local.originals.size)
     for(first in 0 until shown step 3)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){for(i in first until minOf(first+3,shown)){val photo=review.local.originals[i];EntryThumbnail(repo,p,photo.local.assetId,photo.local,modifier=Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)),contentScale=ContentScale.Crop)};repeat(3-minOf(3,shown-first)){Spacer(Modifier.weight(1f))}}
    }}
    Surface(color=DiaryPaper,shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,DiaryLine)){Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text("当前已保存" + if(remotePhotos.length()>0)" · ${remotePhotos.length()} 张照片" else "",style=MaterialTheme.typography.titleMedium,color=DiaryRose)
     if(full)ConflictFields(repo,p,review.remote,repo.state.value.catalogs)else Text(review.remote.optString("text"),style=MaterialTheme.typography.bodyLarge,maxLines=6,overflow=TextOverflow.Ellipsis)
     val shown=if(full)remotePhotos.length()else minOf(3,remotePhotos.length())
     for(first in 0 until shown step 3)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){for(i in first until minOf(first+3,shown)){val photo=remotePhotos.getJSONObject(i);EntryThumbnail(repo,p,photo.getString("assetId"),null,modifier=Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)),contentScale=ContentScale.Crop)};repeat(3-minOf(3,shown-first)){Spacer(Modifier.weight(1f))}}
    }}
    if(error.isNotBlank())Notice(error,true);Spacer(Modifier.height(4.dp))
   }
   Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
    Button(enabled=!busy,onClick={jobs.launch{busy=true;try{repo.confirmConflict(p,review);onClose()}catch(e:CancellationException){throw e}catch(_:Exception){error="暂时无法确认保存结果，请稍后查看。"}finally{busy=false}}},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("conflict-confirm")){Text("用我的修改覆盖保存")}
    TextButton(enabled=!busy,onClick=onClose,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("conflict-cancel")){Text("暂不处理")}
   }
  }}
 }
}
