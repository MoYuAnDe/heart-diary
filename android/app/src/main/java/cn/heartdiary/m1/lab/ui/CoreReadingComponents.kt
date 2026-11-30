package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

/** Components shared by the three reading surfaces. */
@Composable internal fun CoreSection(title:String,subtitle:String?=null,action:(@Composable ()->Unit)?=null){
 Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
  Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.titleLarge);if(!subtitle.isNullOrBlank())Text(subtitle,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)}
  action?.invoke()
 }
}
@Composable internal fun CoreHelp(title:String,text:String,tag:String){
 var open by remember{mutableStateOf(false)}
 Column(Modifier.fillMaxWidth()){
  TextButton(onClick={open=!open},modifier=Modifier.heightIn(min=48.dp).testTag(tag)){Text(if(open)"收起说明"else title,style=MaterialTheme.typography.bodySmall);DiaryIcon(if(open)"up"else"down")}
  if(open)Text(text,style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.padding(horizontal=12.dp,vertical=8.dp))
 }
}
@Composable internal fun CoreStoryCard(repo:DiaryScreenModel,p:PageStamp,row:JSONObject,catalogs:JSONObject?,tag:String,compact:Boolean=false,showDate:Boolean=true,act:PageAction,onOpen:()->Unit){
 val id=row.getString("id")
 val page by repo.state.collectAsState()
 val denied by repo.readingCardDenied.collectAsState()
 val onHome=page.screen==Screen.HOME
 var reachedViewport by remember(p.nonce,id){mutableStateOf(!onHome)}
 val loadOnReach=if(reachedViewport)Modifier else Modifier.onGloballyPositioned{
  if(it.boundsInWindow().height>16f)reachedViewport=true
 }
 var full by remember(p.nonce,id,row.optLong("revision"),row.optLong("orderRevision")){mutableStateOf<JSONObject?>(null)}
 var fullFailed by remember(p.nonce,id,row.optLong("revision")){mutableStateOf(false)}
 var reload by remember(p.nonce,id){mutableIntStateOf(0)}
 val comments=remember(p.nonce,id,reachedViewport){if(reachedViewport)runCatching{repo.inlineComments(p,row)}.getOrNull()else null}
 LaunchedEffect(p.nonce,id,row.optLong("revision"),row.optLong("orderRevision"),reload,reachedViewport){
  if(!reachedViewport)return@LaunchedEffect
  fullFailed=false
  try{val loaded=repo.displayCardFull(p,row,refresh=reload>0);if(repo.readingCardCurrent(p,row))full=loaded}
  catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
  catch(_:Exception){if(repo.current(p))fullFailed=true}
 }
 LaunchedEffect(p.nonce,id,page.refreshing,comments){if(!page.refreshing)comments?.loadDetail(p,refresh=true)}
 val entry=full?:row
 val role=entry.optString("owner_role").takeIf{it.isNotBlank()&&it!="null"}?:entry.optString("authorRole")
 val text=if(entry.has("text"))fieldText(entry,"text")else fieldText(entry,"textPreview")
 var textExpanded by remember(p.nonce,id){mutableStateOf(false)}
 var textOverflow by remember(id,text){mutableStateOf<Boolean?>(null)}
 val entryReferences=full?.optJSONArray("activityNotifications")?.takeIf{it.length()>0}
 fun readWhenVisible(part:String,shown:Boolean=true):Modifier {
  if(entryReferences==null)return Modifier
  return Modifier.actuallyVisible(repo,p,"story-entry:$id:${entry.optLong("revision")}:$entryReferences:$part",enabled=shown){
   if(repo.readingCardCurrent(p,row))repo.notifications.activityVisible(p,"entry",id,entryReferences)
  }
 }
 val photos=entry.optJSONArray("photos");val count=(photos?.length()?:0).coerceAtMost(9)
 val legacyAsset=fieldText(entry,"assetId").takeIf{count==0&&it.matches(Regex("[A-Za-z0-9_-]{1,80}"))}
 val stickerId=fieldText(entry,"stickerId");val moodId=fieldText(entry,"moodOptionId")
 val mood=if(moodId.isNotBlank())if(catalogs==null)""else MoodReferenceLabel(repo,p,catalogs,moodId)else fieldText(entry,"mood")
 var deletion by remember(p.nonce,id){mutableStateOf<JSONObject?>(null)}
 var deleteCommand by remember(p.nonce,id){mutableStateOf<PageCommand?>(null)}
 var deleting by remember(p.nonce,id){mutableStateOf(false)}
 var deleteNotice by remember(p.nonce,id){mutableStateOf("")}
 if((p to id) in denied){
  Surface(color=DiaryWhite,shape=RoundedCornerShape(20.dp),border=BorderStroke(1.dp,DiaryLine),modifier=Modifier.fillMaxWidth().testTag(tag)){
   Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
    Text("这篇日记暂时无法加载。",color=DiarySecondary)
    TextButton(onClick={reload++},modifier=Modifier.heightIn(min=44.dp).testTag("story-read-full-$id")){Text("重新加载")}
   }
  }
  return
 }
 SitesStoryCardFrame(Modifier.testTag(tag).then(loadOnReach),onOpen=onOpen,header={
    val recordedDay=StoryReadingPolicy.date(entry.opt("date") as? String)
    val dateText=recordedDay?.let{"${it.monthValue}月${it.dayOfMonth}日"}?:"无日期"
    val time=fieldText(entry,"time").takeIf{it.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))}
    val heading=listOfNotNull(dateText.takeIf{showDate},time).joinToString(" · ")
    SitesAuthorAvatar(repo,p,role,32)
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
     Text(sitesAuthorName(role),style=MaterialTheme.typography.bodySmall,color=DiaryInk)
     if(heading.isNotBlank())Text(heading,style=MaterialTheme.typography.labelSmall,color=DiaryMeta)
    }
    if(mood.isNotBlank())Surface(color=DiarySageSoft,shape=RoundedCornerShape(50)){
     Text(mood,Modifier.padding(horizontal=10.dp,vertical=4.dp),style=MaterialTheme.typography.labelSmall,color=DiarySage,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
    IconButton(onClick=onOpen,modifier=Modifier.size(48.dp).testTag("reading-detail-$id")){
     DiaryIcon("next","打开日记",tint=DiaryMeta,size=20.dp)
    }
   },body=text,bodyTag="story-excerpt-$id",maxLines=if(textExpanded)Int.MAX_VALUE else 5,
    bodyModifier=readWhenVisible("body",textExpanded||textOverflow==false),
    onBodyLayout={if(!textExpanded)textOverflow=it.hasVisualOverflow}){
   DiaryLocationLine(entry.optJSONObject("location"),"story-diary-location-$id")
   if(textExpanded||textOverflow==true)TextButton(onClick={textExpanded=!textExpanded},
    contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=48.dp).testTag("reading-expand-$id")){
    Text(if(textExpanded)"收起正文"else"展开正文")
   }
   if(entry.optBoolean("memorial"))Text("值得记住的一天",style=MaterialTheme.typography.labelSmall,color=DiaryRose)
   if(stickerId.isNotBlank()){
    val item=CatalogReferenceOption(repo,p,catalogs,"sticker",stickerId);val asset=item?.let(CatalogRules::asset)
    val inStories=page.screen==Screen.STORIES
    if(!asset.isNullOrBlank()){
     var displayed by remember(p.nonce,id,asset){mutableStateOf(false)}
     EntryThumbnail(repo,p,asset,null,modifier=Modifier.size(128.dp),description="日记表情包",sticker=true,
      failureLabel=if(inStories)"表情暂不可用"else null,bitmapModifier=readWhenVisible("sticker:$asset",displayed),onDisplayed={displayed=it})
    }
    else if(!inStories){
     if(catalogs==null)TextButton(onClick={act{repo.retryCatalogs(p)}},contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=44.dp).testTag("story-sticker-retry-$id")){Text("表情包暂未加载 · 重试",style=MaterialTheme.typography.bodySmall)}
     else Text("表情包暂时无法显示",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
    }
    else if(!page.catalogRefreshing&&page.catalogPhase !in listOf("IDLE","LOADING")){
     Text("表情暂不可用",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
     if(page.catalogPhase=="NETWORK_ERROR")TextButton(onClick={act{repo.retryCatalogs(p)}},
      modifier=Modifier.heightIn(min=48.dp).testTag("story-sticker-retry-$id")){Text("重试")}
    }
   }
   if(count>0){
    val columns=if(count<3)count else 3
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
     for(indices in readingPhotoRows(count))Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
      for(n in indices){val photo=photos!!.getJSONObject(n);val attachment=photo.getString("attachmentId");val asset=photo.getString("assetId")
       val ratio=(if(photo.optInt("width")>0&&photo.optInt("height")>0)photo.getInt("width").toFloat()/photo.getInt("height") else 1.5f).coerceIn(.8f,2f)
       val cell=Modifier.weight(1f).then(if(count==1)Modifier.heightIn(max=360.dp).aspectRatio(ratio)else Modifier.aspectRatio(1f))
       val thumbnail=remember(p,id,attachment,asset){ViewerThumbnail(p,asset)}
       Box(cell.clip(RoundedCornerShape(12.dp)).clickable{act{repo.openCardViewer(p,row,attachment,thumbnail)}}.testTag("story-photo-$id-$attachment")){
        var displayed by remember(p.nonce,id,attachment,asset){mutableStateOf(false)}
        if(reachedViewport)EntryThumbnail(repo,p,asset,null,modifier=Modifier.fillMaxSize(),description="查看第${n+1}张日记照片",
         bitmapModifier=readWhenVisible("photo:$attachment",displayed),onDisplayed={displayed=it},onPreview={thumbnail.bitmap=it})
       }
      }
      repeat(columns-indices.count()){Spacer(Modifier.weight(1f))}
     }
    }
   }
   if(legacyAsset!=null)Box(Modifier.fillMaxWidth().clickable(onClick=onOpen)){
    var displayed by remember(p.nonce,id,legacyAsset){mutableStateOf(false)}
    EntryThumbnail(repo,p,legacyAsset,null,modifier=Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(12.dp)),
     bitmapModifier=readWhenVisible("legacy-photo:$legacyAsset",displayed),onDisplayed={displayed=it})
   }
   if(fieldText(entry,"why").isNotBlank())Surface(color=DiaryCanvas,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth()){
    Text(fieldText(entry,"why"),Modifier.padding(12.dp).then(readWhenVisible("reason")),style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
   }
   if(text.isBlank()&&count==0&&legacyAsset==null&&stickerId.isBlank())Text("这篇日记没有文字或照片",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
   if(full==null&&fullFailed)TextButton(onClick={reload++},modifier=Modifier.heightIn(min=44.dp).testTag("story-read-full-$id")){Text("完整内容加载失败 · 重试",style=MaterialTheme.typography.bodySmall)}
   else if(full==null&&row.optBoolean("textTruncated"))Text("正在加载完整日记…",style=MaterialTheme.typography.bodySmall,color=DiaryMeta,modifier=Modifier.testTag("story-read-full-$id"))
   if(comments!=null)StoryInlineComments(repo,p,id,comments,act)
   HorizontalDivider(color=DiaryLine)
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
    TextButton(enabled=!page.busy,onClick={act{repo.favoriteCard(p,row)}},contentPadding=PaddingValues(horizontal=0.dp),modifier=Modifier.heightIn(min=44.dp).testTag("story-favorite-$id")){
     DiaryIcon("couple-heart",tint=if(entry.optBoolean("favorite"))DiaryRose else DiaryMeta,size=16.dp)
     Spacer(Modifier.width(6.dp));Text(if(entry.optBoolean("favorite"))"已收藏"else"收藏",style=MaterialTheme.typography.bodySmall,color=if(entry.optBoolean("favorite"))DiaryRose else DiaryMeta)
    }
    Spacer(Modifier.weight(1f))
    if(readingEntryAuthor(p.scope.accountKey,row)){
     TextButton(enabled=!page.busy,onClick={act{repo.editCard(p,row)}},modifier=Modifier.heightIn(min=44.dp).testTag("story-edit-$id")){Text("编辑",style=MaterialTheme.typography.bodySmall)}
     TextButton(enabled=!page.busy,onClick={act{deletion=repo.readCardFull(p,row,authorOnly=true);deleteNotice=""}},modifier=Modifier.heightIn(min=44.dp).testTag("story-delete-$id")){Text("删除",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)}
    }
   }
   if(row.optBoolean("needsReview")||row.optBoolean("locked"))Text(if(row.optBoolean("locked"))"这篇内容暂时无法打开"else"这篇内容有未确认的修改",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
 }
 deletion?.let{shown->AlertDialog(onDismissRequest={if(!deleting)deletion=null},title={Text("删除这篇日记？")},
  text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
   val shownDate=StoryReadingPolicy.date(shown.opt("date") as? String)?.let{dateLabel(it.toString())}?:"无日期"
   Text("$shownDate · ${sitesAuthorName(role)}",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
   Text(fieldText(shown,"text").ifBlank{"这篇日记没有文字内容"},style=MaterialTheme.typography.bodyMedium)
   Text("删除后可在回收站恢复。")
   if(deleteNotice.isNotBlank())Text(deleteNotice,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
  }},confirmButton={TextButton(enabled=!deleting,onClick={act{
   deleting=true
   try{val command=deleteCommand?:repo.prepareCardDelete(p,shown).also{deleteCommand=it};if(repo.deleteCard(p,command)){deletion=null;deleteCommand=null}else deleteNotice=repo.state.value.notice}
   finally{deleting=false}
  }},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),modifier=Modifier.heightIn(min=44.dp).testTag("story-delete-confirm-$id")){Text(if(deleting)"删除中…"else if(deleteCommand!=null)"重试删除"else"移入回收站")}},
  dismissButton={TextButton(enabled=!deleting,onClick={deletion=null},modifier=Modifier.heightIn(min=44.dp)){Text("取消")}})}
}
