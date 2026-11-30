package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject
import kotlinx.coroutines.CancellationException

@Composable internal fun ColumnScope.HistoryScreen(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,onChange:(PageCommand)->Unit){
 val reading by repo.diaryReads.history.collectAsState()
 val list=rememberLazyListState()
 var snapshots by remember(p.nonce){mutableStateOf(emptyMap<String,JSONObject>())}
 var loading by remember(p.nonce){mutableStateOf(emptySet<String>())}
 var failed by remember(p.nonce){mutableStateOf(emptySet<String>())}
 val nearEnd by remember(list){derivedStateOf{list.layoutInfo.visibleItemsInfo.any{it.key=="history-pager"}}}
 LaunchedEffect(p.nonce,reading.cursor,reading.loading,reading.failed,nearEnd){if(nearEnd&&reading.cursor!=null&&!reading.loading&&!reading.failed)act{repo.diaryReads.moreHistory(p)}}
 LazyColumn(state=list,modifier=Modifier.weight(1f).fillMaxWidth().testTag("history-screen"),contentPadding=PaddingValues(horizontal=20.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
  item("history-current"){Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
   if(s.catalogs==null)TextButton(onClick={act{repo.refreshCatalogs(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("history-catalog-retry")){Text("重新加载表情包与心情")}
   s.entry?.let{current->Surface(color=DiarySageSoft,shape=RoundedCornerShape(16.dp)){Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
    Text("当前版本",style=MaterialTheme.typography.titleMedium,color=DiarySage)
    if(current.optString("text").isNotBlank())Text(current.optString("text"),style=MaterialTheme.typography.bodyLarge)
    HistorySnapshotFields(historyEntryPreview(current),"history-current"){asset,description,modifier->EntryThumbnail(repo,p,asset,null,modifier=modifier.clip(RoundedCornerShape(10.dp)),description=description,contentScale=ContentScale.Crop)}
    HistoricalCatalogReferences(repo,p,current)
   }}}
  }}
  items(s.history,key={it.getString("historyId")}){h->
   val id=h.getString("historyId");val selected=snapshots[id]?:h.takeIf{it.has("snapshot")};val snapshot=selected?.getJSONObject("snapshot")
   Card(shape=RoundedCornerShape(16.dp),colors=CardDefaults.cardColors(containerColor=DiaryPaper),border=BorderStroke(1.dp,DiaryLine)){
    Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
     Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
      Text(sitesAuthorName(h.optString("actorRole")),style=MaterialTheme.typography.titleMedium)
      Text("第 ${h.optLong("fromRevision")} 版",style=MaterialTheme.typography.labelSmall,color=DiaryMeta)
     }
     if(snapshot!=null){
      val entryBody=snapshot.getJSONObject("entry").optString("text")
      if(entryBody.isNotBlank())Text(entryBody,Modifier.testTag("history-body-$id"),style=MaterialTheme.typography.bodyLarge)
      HistorySnapshotFields(historyEntryPreview(snapshot.getJSONObject("entry"),snapshot.optJSONArray("links")),"history-$id"){asset,description,modifier->EntryThumbnail(repo,p,asset,null,modifier=modifier.clip(RoundedCornerShape(10.dp)),description=description,contentScale=ContentScale.Crop)}
      HistoricalCatalogReferences(repo,p,snapshot.getJSONObject("entry"))
      if(!snapshot.getBoolean("deleted"))OutlinedButton(onClick={act{
       val shown=checkNotNull(selected)
       val summary=historyRestoreSummary(checkNotNull(s.entry),shown)
       onChange(repo.prepareChange(p,historyId=id,displayed=repo.shownChange(s.copy(history=listOf(shown)),id),confirmation=summary))
      }},modifier=Modifier.heightIn(min=48.dp).testTag("history-restore-$id")){Text("恢复这个版本")}
     }else TextButton(enabled=id !in loading,contentPadding=PaddingValues(horizontal=4.dp),onClick={act{
      loading+=id;failed-=id
      try{val value=repo.diaryReads.historySnapshot(p,checkNotNull(s.id),id,fresh=false);if(repo.current(p))snapshots+=id to value}
      catch(e:CancellationException){throw e}catch(_:Exception){if(repo.current(p))failed+=id}
      finally{if(repo.current(p))loading-=id}
     }},modifier=Modifier.heightIn(min=44.dp).testTag("history-open-$id")){Text(if(id in loading)"正在加载…"else if(id in failed)"加载失败 · 重试"else"查看这个版本")}
    }
   }
  }
  item("history-pager"){DiaryPageFooter(reading,"history-page",{act{repo.diaryReads.moreHistory(p)}},{s.entry?.let{entry->act{repo.diaryReads.refreshHistory(p,entry)}}})}
  item("history-bottom"){Spacer(Modifier.height(16.dp))}
 }
}

@Composable internal fun HistorySnapshotFields(preview:HistoryEntryPreview,tag:String,photo:@Composable (String,String,Modifier)->Unit){
 Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  val dateAndTime=listOf(preview.date.takeIf{it.isNotBlank()}?.let(::dateLabel).orEmpty(),preview.time).filter{it.isNotBlank()}.joinToString(" · ")
  if(dateAndTime.isNotBlank())Text(dateAndTime,style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("$tag-date"))
  if(preview.why.isNotBlank())Text("想记住的理由：${preview.why}",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary,modifier=Modifier.testTag("$tag-why"))
  if(preview.memorial)Text("值得记住的一天",style=MaterialTheme.typography.labelSmall,color=DiarySage,modifier=Modifier.testTag("$tag-memorial"))
  if(preview.photos.isNotEmpty()){
   Text("${preview.photos.size} 张照片",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("$tag-photos"))
   for(first in preview.photos.indices step 3)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
    for(i in first until minOf(first+3,preview.photos.size)){
     photo(preview.photos[i],"第${i+1}张照片，共${preview.photos.size}张",Modifier.weight(1f).aspectRatio(1f).testTag("$tag-photo-$i"))
    }
    repeat(3-minOf(3,preview.photos.size-first)){Spacer(Modifier.weight(1f))}
   }
  }
 }
}

@Composable internal fun HistoricalCatalogReferences(repo:DiaryScreenModel,p:PageStamp,entry:org.json.JSONObject){
 val sticker=fieldText(entry,"stickerId");val mood=fieldText(entry,"moodOptionId")
 if(sticker.isNotBlank())CatalogStickerReference(repo,p,sticker)
 val moodText=if(mood.isNotBlank()){val page by repo.state.collectAsState();MoodReferenceLabel(repo,p,page.catalogs,mood)}else ""
 val moodNote=fieldText(entry,"mood")
 val combined=listOf(moodText,moodNote).filter{it.isNotBlank()}.joinToString(" · ")
 if(combined.isNotBlank())Text("心情：$combined",style=MaterialTheme.typography.bodySmall,color=DiarySage)
}
