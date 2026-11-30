package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.*
import androidx.core.view.WindowCompat
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun ColumnScope.EntryDetail(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,pendingFavorite:Boolean){
 val scroll=rememberScrollState(s.scroll);LaunchedEffect(scroll.value){if(repo.current(p))repo.scroll(p,scroll.value)};val e=checkNotNull(s.entry);val ps=e.optJSONArray("photos")?:org.json.JSONArray()
 val detailConfirmed=!s.refreshing&&!s.refreshFailed
 val entryReferences=e.optJSONArray("activityNotifications")
 fun readWhenVisible(part:String,shown:Boolean=true)=Modifier.actuallyVisible(repo,p,
  "entry:${s.id}:${e.optLong("revision")}:$entryReferences:$part",enabled=detailConfirmed&&shown){
  repo.notifications.activityVisible(p,"entry",e.getString("id"),entryReferences)
 }
 val anchor=remember(p.nonce){BringIntoViewRequester()}
 @Composable fun Photo(index:Int,modifier:Modifier){
  val photo=ps.getJSONObject(index);val attachment=photo.getString("attachmentId");val asset=photo.getString("assetId")
  var displayed by remember(p.nonce,attachment){mutableStateOf(false)}
  val thumbnail=remember(p,attachment,asset){ViewerThumbnail(p,asset)}
  Box(modifier.clip(RoundedCornerShape(12.dp)).background(DiaryPaper).clickable{act{repo.openViewer(p,attachment,thumbnail)}}.testTag("detail-photo-$index").semantics{contentDescription="第${index+1}张照片，共${ps.length()}张，查看原图"}){
   EntryThumbnail(repo,p,asset,null,modifier=Modifier.fillMaxSize(),description=null,bitmapModifier=readWhenVisible("photo:$attachment",displayed),onDisplayed={displayed=it},contentScale=androidx.compose.ui.layout.ContentScale.Crop,onPreview={thumbnail.bitmap=it})
  }
 }
 Column(Modifier.weight(1f).fillMaxWidth().imePadding().verticalScroll(scroll).padding(horizontal=20.dp).testTag("entry-detail"),verticalArrangement=Arrangement.spacedBy(14.dp)){
  val role=e.optString("owner_role",e.optString("authorRole"))
  Row(Modifier.fillMaxWidth().padding(top=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
   if(role in listOf("peng","ping"))SitesAuthorAvatar(repo,p,role,36)
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
    Text(if(StoryReadingPolicy.date(e.opt("date") as? String)==null)"无日期"else dateLabel(e.getString("date")),style=MaterialTheme.typography.titleMedium)
    Text(sitesAuthorName(role)+fieldText(e,"time").let{if(it.isBlank())""else" · $it"},style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   }
  }
  HorizontalDivider(color=DiaryDivider)
  if(fieldText(e,"text").isNotBlank())androidx.compose.foundation.text.selection.SelectionContainer{
   Text(e.getString("text"),style=MaterialTheme.typography.bodyLarge,modifier=Modifier.testTag("detail-body").then(readWhenVisible("body")))
  }
  DiaryLocationLine(e.optJSONObject("location"),"detail-diary-location")
  val stickerId=fieldText(e,"stickerId");val moodId=fieldText(e,"moodOptionId")
  if(stickerId.isNotBlank())Column(Modifier.testTag("detail-sticker"),verticalArrangement=Arrangement.spacedBy(8.dp)){
   val selected=CatalogReferenceOption(repo,p,s.catalogs,"sticker",stickerId);val asset=selected?.let(CatalogRules::asset);var displayed by remember(p.nonce,asset){mutableStateOf(false)}
   if(!asset.isNullOrBlank())EntryThumbnail(repo,p,asset,null,modifier=Modifier.size(128.dp),bitmapModifier=readWhenVisible("sticker:$asset",displayed),description="日记表情包",onDisplayed={displayed=it},sticker=true)
   else Text(if(s.catalogs==null)"表情包加载中…"else"表情包暂时无法显示",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  }
  if((stickerId.isNotBlank()||moodId.isNotBlank())&&s.catalogs==null)TextButton(onClick={act{repo.refreshCatalogs(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("detail-catalog-retry")){Text("重新加载表情和心情")}
  if(fieldText(e,"why").isNotBlank())Surface(color=DiaryCanvas,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth()){
   Text(e.getString("why"),modifier=Modifier.padding(12.dp).then(readWhenVisible("reason")),style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
  }
  if(ps.length()>0){
   val first=ps.getJSONObject(0)
   val aspectRatio=if(first.optInt("width")>0&&first.optInt("height")>0)(first.getInt("width").toFloat()/first.getInt("height")).coerceIn(.8f,2f)else 4f/3f
   Photo(0,Modifier.fillMaxWidth().aspectRatio(aspectRatio))
   for(first in 1 until ps.length() step 2)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
    for(i in first until minOf(first+2,ps.length()))Photo(i,Modifier.weight(1f).aspectRatio(1f))
    if(first+1>=ps.length())Spacer(Modifier.weight(1f))
   }
  }
  if(fieldText(e,"text").isBlank()&&stickerId.isBlank()&&ps.length()==0)Text("这篇日记没有文字或照片。",style=MaterialTheme.typography.bodyLarge,color=DiarySecondary)
  val mood=if(moodId.isNotBlank())MoodReferenceLabel(repo,p,s.catalogs,moodId)else fieldText(e,"mood")
  if(moodId.isNotBlank()&&fieldText(e,"mood").isNotBlank()&&fieldText(e,"mood")!=mood)Text("心情备注："+fieldText(e,"mood"),style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  if(mood.isNotBlank()||e.optBoolean("memorial"))Surface(color=DiarySageSoft.copy(alpha=.45f),shape=RoundedCornerShape(14.dp)){Text(listOf(mood,if(e.optBoolean("memorial"))"值得记住的一天"else"").filter{it.isNotBlank()}.joinToString(" · "),style=MaterialTheme.typography.bodyMedium,color=DiarySage,modifier=Modifier.fillMaxWidth().padding(14.dp).testTag("detail-flags"))}
  if(pendingFavorite)Notice("收藏状态待确认，可点右上角收藏图标重试。",true,Modifier.testTag("detail-pending-favorite"))
  HorizontalDivider(color=DiaryLine)
  InlineEntryComments(repo,p,s,act,anchor)
  Spacer(Modifier.height(16.dp))
 }
}

@Composable internal fun EntryDetailActions(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,onClose:()->Unit,onChange:(PageCommand)->Unit){
 val e=s.entry?:return
 CoreActionSheet("操作",onClose){
  Text((if(StoryReadingPolicy.date(e.opt("date") as? String)==null)"无日期"else dateLabel(e.optString("date")))+" · "+sitesAuthorName(e.optString("owner_role",e.optString("authorRole"))),style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  SheetAction("修改历史","book","entry-history"){onClose();act{repo.go(p,Screen.HISTORY,s.id)}}
  SheetAction("刷新日记","refresh","entry-refresh"){onClose();act{repo.refreshPage(p)}}
  if(ownsDiaryEntry(p.scope.accountKey,e))SheetAction("移入回收站","trash","entry-delete",destructive=true){onClose();act{onChange(repo.prepareChange(p,delete=true,displayed=repo.shownChange(s)))}}
 }
}

@Composable fun EntryViewerDialog(repo:DiaryScreenModel,session:EntryViewerSession,onClose:()->Unit){
 val s by session.state.collectAsState();val dark=Color(0xFF171413);val onDark=DiaryPaper
 val thumbScroll=rememberScrollState()
 val density=LocalDensity.current
 LaunchedEffect(s.index){
  if(s.count>1){
   val target=with(density){(s.index*60.dp.toPx()).toInt()}
   thumbScroll.animateScrollTo(target.coerceAtLeast(0))
  }
 }
 DisposableEffect(session){onDispose{session.close()}}
 Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
  val view=LocalView.current
  SideEffect{generateSequence(view as android.view.View?){it.parent as? android.view.View}.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window?.let{w->
   w.decorView.setBackgroundColor(dark.toArgb());w.statusBarColor=dark.toArgb();w.navigationBarColor=dark.toArgb();w.isNavigationBarContrastEnforced=false
   WindowCompat.getInsetsController(w,w.decorView).apply{isAppearanceLightStatusBars=false;isAppearanceLightNavigationBars=false}
  }}
  Surface(Modifier.fillMaxSize(),color=dark,contentColor=onDark){Column(Modifier.fillMaxSize().background(dark).safeDrawingPadding().semantics{testTagsAsResourceId=true}){
   Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
    Text(if(s.count>1)"${s.index+1} / ${s.count}"else"",Modifier.weight(1f).testTag("viewer-count"),color=onDark,style=MaterialTheme.typography.bodyMedium)
    IconButton(onClick=onClose,modifier=Modifier.size(48.dp).testTag("viewer-close").semantics{contentDescription="关闭原图"}){DiaryIcon("close",tint=onDark,size=22.dp)}
   }
   BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds(),contentAlignment=Alignment.Center){AndroidView(factory={c->OriginalViewer(c,dark.toArgb()){session.isCurrent(it)}.also{session.attach(it)}},modifier=Modifier.fillMaxSize().testTag("original-viewer"))}
   val status=when(s.phase){
    "ORIGINAL","DETAIL"->null
    "ORIGINAL_LOADING"->"正在加载原图…"
    "RETRY"->"原图加载失败"
    "LOCKED"->"这张照片暂时无法查看"
    else->"正在加载…"
   }
   if(status!=null||s.count>1||s.phase=="RETRY")Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
    if(status!=null){
     Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
      Text(status,Modifier.weight(1f).testTag("viewer-phase"),color=onDark.copy(alpha=.85f),style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
      if(s.phase=="RETRY")TextButton(onClick={session.retry()},modifier=Modifier.heightIn(min=44.dp),colors=ButtonDefaults.textButtonColors(contentColor=onDark)){Text("重试")}
     }
     if(s.phase=="ORIGINAL_LOADING")LinearProgressIndicator(Modifier.fillMaxWidth(),color=DiaryRose,trackColor=onDark.copy(alpha=.2f))
    }
    if(s.count>1){
     Row(Modifier.fillMaxWidth().horizontalScroll(thumbScroll),horizontalArrangement=Arrangement.spacedBy(8.dp)){
      for((i,photo)in session.photos.withIndex())Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).border(if(s.index==i)2.dp else 0.dp,if(s.index==i)DiaryRose else Color.Transparent,RoundedCornerShape(8.dp)).clickable{session.select(i)}.testTag("viewer-photo-$i").semantics{contentDescription="查看第${i+1}张照片，共${session.photos.size}张";selected=s.index==i}){EntryThumbnail(repo,session.page,photo.assetId,photo.local,modifier=Modifier.fillMaxSize(),description=null)}
     }
     Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
      TextButton(enabled=s.index>0,onClick={session.move(-1)},modifier=Modifier.heightIn(min=48.dp),colors=ButtonDefaults.textButtonColors(contentColor=onDark,disabledContentColor=onDark.copy(alpha=.32f))){Text("上一张")}
      TextButton(enabled=s.index<s.count-1,onClick={session.move(1)},modifier=Modifier.heightIn(min=48.dp),colors=ButtonDefaults.textButtonColors(contentColor=onDark,disabledContentColor=onDark.copy(alpha=.32f))){Text("下一张")}
     }
    }
   }
  }}
 }
}
