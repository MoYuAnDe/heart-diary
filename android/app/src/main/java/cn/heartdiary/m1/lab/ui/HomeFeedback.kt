package cn.heartdiary.m1.lab.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

@Composable internal fun NotificationBell(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 if(p.scope.accountKey !in listOf("peng","ping"))return
 val state by repo.notifications.unread.collectAsState()
 val count=state.visibleCount(repo.notifications.unreadOwner(p))
 if(repo.state.value.screen==Screen.STORIES)LaunchedEffect(p.nonce){repo.notifications.refreshUnreadCount(p)}
 IconButton(onClick={act{repo.go(p,Screen.NOTIFICATIONS,filter="unread")}},modifier=Modifier.size(44.dp).testTag("top-notifications").semantics{contentDescription=when{count==null->"暂时无法获取未读通知数量";count>0->"$count 条未读通知";else->"通知"}}){
  BadgedBox(badge={if(count!=null&&count>0)Badge(modifier=Modifier.size(20.dp)){Text(if(count>9)"9+"else "$count")}}){DiaryIcon("bell",size=20.dp)}
 }
}

/** Preserve the server's order within the partner's date-scoped notes. */
internal fun homePartnerNotes(rows:List<JSONObject>,actor:String,today:String):List<JSONObject> {
 val peer=when(actor){"peng"->"ping";"ping"->"peng";else->return emptyList()}
 return HomeNotePreviewPolicy.savedToday(today,rows).filter{it.optString("role")==peer}
}

/** Confirm a read only when the revealed, complete content is actually visible. */
@Composable internal fun HomeTodayNotes(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 if(p.scope.accountKey !in listOf("peng","ping"))return
 val snapshot by repo.homeLoads.notes.collectAsState()
 val today=StoryReadingPolicy.today().toString()
 val read=snapshot.takeIf{it.date==today}?:TodayNoteRead()
 val notes=read.rows
 val partnerRole=if(p.scope.accountKey=="peng")"ping"else"peng"
 val partner=sitesFeatureRoleName(partnerRole)
 var opened by remember(p.scope.accountKey,p.nonce,today){mutableStateOf(false)}
 Surface(color=DiaryRoseSurface,shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth().animateContentSize().testTag("home-today-note")){
  Column(Modifier.padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Row(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.Top){
    DiaryIcon("mail",tint=DiaryRose)
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
     Text("来自 $partner",style=MaterialTheme.typography.bodySmall,color=if(partnerRole=="peng")DiarySage else DiaryPingInk)
     if(notes.isEmpty())Text(when{read.phase=="LOADING"->"正在打开今天的小纸条…";read.known&&read.phase=="READY"->"今天还没有收到小纸条。";else->"暂时无法获取今天的小纸条。"},style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
     if(notes.isNotEmpty())TextButton(onClick={opened=!opened},modifier=Modifier.heightIn(min=48.dp).testTag("home-note-reveal"),contentPadding=PaddingValues(0.dp)){
      Text(if(opened)"收起小纸条"else"打开今天的小纸条")
      Spacer(Modifier.width(4.dp))
      DiaryIcon(if(opened)"up"else"down",size=16.dp)
     }
     if(read.phase!="READY"&&read.phase!="LOADING")TextButton(onClick={act{repo.refreshHome(p,HomeTrigger.MANUAL)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-note-read-retry"),contentPadding=PaddingValues(0.dp)){Text(if(read.known)"暂未更新 · 重试"else"重新加载")}
    }
   }
   if(opened){
    for((index,note) in notes.withIndex())key(note.getString("id")){
     HorizontalDivider(color=DiaryNoteBorder)
     val text=note.optString("content").takeUnless{it=="null"}.orEmpty()
     val identity="${note.getString("id")}:${note.optLong("revision")}"
     val complete=noteHistoryBodyComplete(note)
     val onRead:suspend ()->Unit={repo.notifications.contentVisible(p,"small_note",note)}
     Column(Modifier.fillMaxWidth().testTag("home-partner-note-${note.getString("id")}"),verticalArrangement=Arrangement.spacedBy(4.dp)){
      if(text.isNotBlank())Text(text,style=MaterialTheme.typography.bodyLarge,
       modifier=Modifier.actuallyVisible(repo,p,"home-note:$identity",enabled=complete,onVisible=onRead))
      if(note.opt("contentTruncated")==true)Text("正文待加载",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
      val sticker=note.optString("stickerId").takeUnless{it.isBlank()||it=="null"}
      if(sticker!=null)NoteSticker(repo,p,sticker,onContentVisible=onRead.takeIf{complete},readIdentity=identity,size=64)
      TextButton(onClick={act{repo.go(p,Screen.NOTE_EDITOR,note.getString("id"))}},
       modifier=Modifier.heightIn(min=48.dp).testTag(if(index==0)"home-note-open"else "home-note-open-${note.getString("id")}")){
       Text("查看详情")
      }
     }
    }
    if(read.phase=="LOADING")Text("正在加载纸条…",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
    if(notes.isNotEmpty())TextButton(onClick={act{repo.openStoryDay(p,today)}},
     modifier=Modifier.heightIn(min=48.dp).testTag("home-notes-all")){Text("今日纸条")}
   }
  }
 }
}
@Composable internal fun RemovedMonthlyPage(repo:DiaryScreenModel,p:PageStamp,act:PageAction){Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){Text("历史资料仍保留。");TextButton(onClick={act{repo.back(p)}}){Text("返回")};TextButton(onClick={act{repo.go(p,Screen.OURS)}}){Text("返回「我们的」")}}}
