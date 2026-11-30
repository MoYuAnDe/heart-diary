package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*

internal typealias PageAction = (suspend ()->Unit)->Unit
@Composable internal fun ColumnScope.EntryList(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){EntryCollection(repo,p,s,act,null)}
@Composable internal fun ColumnScope.EntryCollection(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,onRestore:((PageCommand)->Unit)?,selectedRows:List<org.json.JSONObject>?=null,emptyMessage:String?=null,emptyAction:@Composable ()->Unit={},footer:@Composable (ScrollState)->Unit={},header:@Composable (ScrollState)->Unit={}){
 val scroll=rememberScrollState(s.scroll)
 LaunchedEffect(scroll.value){if(repo.current(p)){if(s.screen==Screen.STORIES)repo.storyPosition(p,checkNotNull(s.reading.timelineDay),scroll.value)else repo.scroll(p,scroll.value)}}
 Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal=20.dp).testTag(when(s.screen){Screen.STORIES->"stories-list";Screen.DRAFTS->"drafts-list";Screen.TRASH->"trash-screen";else->"conflicts-screen"}),verticalArrangement=Arrangement.spacedBy(14.dp)){
  header(scroll)
  val rows=selectedRows?:if(s.screen==Screen.TRASH)s.rows.filter{s.id==null||it.optString("id")==s.id}.sortedByDescending{it.optLong("deleted_at")}else s.rows.filter{s.filter.isBlank()||it.optString("text").contains(s.filter)}
  if(rows.isEmpty())Column{Text(emptyMessage?:when(s.screen){Screen.STORIES->"这一天没有日记。";Screen.TRASH->"回收站没有日记。";else->"还没有内容。"},style=MaterialTheme.typography.bodyLarge,color=DiarySecondary,modifier=Modifier.padding(vertical=24.dp).testTag("reading-empty"));emptyAction()}
  for(row in rows){val id=row.getString("id");if(s.screen==Screen.STORIES){key(id){CoreStoryCard(repo,p,row,s.catalogs,"entry-row-$id",act=act,onOpen={act{repo.openStoryContent(p,checkNotNull(s.reading.timelineDay),scroll.value,Screen.DETAIL,id)}})};continue};val preview=s.trashPreviews[id]?.takeIf{it.entryId==id&&it.deletedRevision==row.optLong("deleted_revision")&&it.ownerRole==row.optString("owner_role")};key(id){val cardClick=if(s.screen==Screen.TRASH)Modifier else Modifier.clickable{act{repo.go(p,if(s.screen in listOf(Screen.DRAFTS,Screen.CONFLICTS))Screen.EDITOR else Screen.DETAIL,id)}};Card(Modifier.fillMaxWidth().testTag("entry-row-$id").then(cardClick),shape=RoundedCornerShape(16.dp),colors=CardDefaults.cardColors(containerColor=DiaryPaper),border=BorderStroke(1.dp,DiaryLine)){
   Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(if(s.screen==Screen.TRASH)preview?.date?.let(::dateLabel)?:"无日期"else if(StoryReadingPolicy.date(row.opt("date") as? String)==null)"无日期"else dateLabel(row.optString("date")),style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f));val role=row.optString("owner_role",row.optString("authorRole"));Text(if(s.screen==Screen.DRAFTS)"草稿"else sitesAuthorName(role),style=MaterialTheme.typography.bodySmall,color=if(role=="ping")DiaryRose else DiarySage)}
    Text(if(s.screen==Screen.TRASH)preview?.text?.ifBlank{"这篇日记没有正文"}?:"暂时无法加载正文"else row.optString("text","已移入回收站"),style=MaterialTheme.typography.bodyLarge,maxLines=if(s.screen==Screen.STORIES)4 else 3,overflow=TextOverflow.Ellipsis)
    if(s.screen==Screen.TRASH){
     val photos=preview?.photos
     if(photos!=null&&photos.isNotEmpty()){
      Text("${photos.size} 张照片",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
       for(asset in photos.take(3))Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))){EntryThumbnail(repo,p,asset,null,modifier=Modifier.fillMaxSize())}
       repeat(3-minOf(3,photos.size)){Spacer(Modifier.weight(1f))}
      }
     }
     if(p.scope.accountKey=="admin"||row.optString("owner_role")==p.scope.accountKey)Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
      TextButton(onClick={act{onRestore?.invoke(repo.prepareChange(p,displayed=repo.shownChange(s.copy(id=id,entry=row))))}},modifier=Modifier.heightIn(min=48.dp).testTag("restore-entry-$id")){Text("恢复日记")}
      TextButton(onClick={act{onRestore?.invoke(repo.preparePurge(p,repo.shownChange(s.copy(id=id,entry=row))))}},modifier=Modifier.heightIn(min=48.dp).testTag("purge-entry-$id")){Text("彻底删除",color=MaterialTheme.colorScheme.error)}
     }
    }
    if(s.screen==Screen.STORIES&&row.optBoolean("favorite"))Text("已收藏",style=MaterialTheme.typography.bodySmall,color=DiarySage)
    if(s.screen in listOf(Screen.DRAFTS,Screen.CONFLICTS))LocalDraftDeleteAction(repo,p,"diary",id,act){repo.go(p,Screen.EDITOR,id)}
    if(row.optBoolean("needsReview"))Text("需要确认这份草稿",style=MaterialTheme.typography.bodySmall,color=DiaryRose)
    if(row.optBoolean("locked"))Text("暂时无法打开，草稿已保留",style=MaterialTheme.typography.bodySmall,color=DiaryRose)
    val photos=row.optJSONArray("photos")
    if(photos!=null&&photos.length()>0&&s.screen==Screen.STORIES)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
     for(n in 0 until minOf(3,photos.length())){val photo=photos.getJSONObject(n);Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))){EntryThumbnail(repo,p,photo.getString("assetId"),null,repo.thumbnailIdentity(p,row,photo),Modifier.fillMaxSize());if(n==2&&photos.length()>3)Surface(Modifier.align(Alignment.BottomEnd).padding(6.dp),color=DiaryInk.copy(alpha=.8f),shape=RoundedCornerShape(7.dp)){Text("+${photos.length()-3}",Modifier.padding(horizontal=7.dp,vertical=3.dp),style=MaterialTheme.typography.labelSmall,color=DiaryPaper)}}}
     repeat(3-minOf(3,photos.length())){Spacer(Modifier.weight(1f))}
    }
    if(s.screen==Screen.STORIES)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(fieldText(row,"time"),style=MaterialTheme.typography.bodySmall,color=DiarySecondary);Row(verticalAlignment=Alignment.CenterVertically){DiaryIcon("check",tint=DiarySage,modifier=Modifier.size(16.dp));Spacer(Modifier.width(4.dp));Text("已同步",style=MaterialTheme.typography.bodySmall,color=DiarySage)}}
    else if(s.screen in listOf(Screen.DRAFTS,Screen.CONFLICTS)&&row.opt("photos") is Number&&row.optInt("photos",0)>0)Text("${row.optInt("photos",0)} 张照片",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   }
  }}}
  if(s.screen==Screen.CONFLICTS)for(op in s.operations){Text(operationStatus(op.state),style=MaterialTheme.typography.bodyMedium,color=DiaryRose);TextButton(onClick={act{repo.go(p,Screen.EDITOR,op.draftId)}},modifier=Modifier.heightIn(min=48.dp)){Text("查看这份草稿")}}
  footer(scroll)
  Spacer(Modifier.height(24.dp))
 }
}
