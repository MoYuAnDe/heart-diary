package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Observes the actual clipped body, including view lifecycle and the focused window. */
internal fun Modifier.actuallyVisible(repo:DiaryScreenModel,p:PageStamp,identity:String,enabled:Boolean=true,onVisible:suspend()->Unit):Modifier=composed {
 val view=LocalView.current;val focused=LocalWindowInfo.current.isWindowFocused
 val privateVisible=LocalPrivateUiVisible.current
 val privacyNow=rememberUpdatedState(LocalPrivateUiVisibleNow.current)
 val latestPrivateVisible=rememberUpdatedState(privateVisible)
 val latestEnabled=rememberUpdatedState(enabled);val latestFocused=rememberUpdatedState(focused)
 var bounds by remember(p.nonce,identity){mutableStateOf(Rect.Zero)}
 var resumed by remember(view){mutableStateOf(view.findViewTreeLifecycleOwner()?.lifecycle?.currentState==Lifecycle.State.RESUMED)}
 DisposableEffect(view){
  val lifecycle=view.findViewTreeLifecycleOwner()?.lifecycle
  val observer=androidx.lifecycle.LifecycleEventObserver{_,_->resumed=lifecycle?.currentState==Lifecycle.State.RESUMED}
  lifecycle?.addObserver(observer);onDispose{lifecycle?.removeObserver(observer);resumed=false}
 }
 val observedBounds=bounds
 val visibility=remember(p.nonce,identity,enabled,focused,privateVisible,bounds,resumed){ReadVisibility {
  latestPrivateVisible.value&&privacyNow.value()&&latestEnabled.value&&latestFocused.value&&resumed&&bounds==observedBounds&&repo.current(p)
 }}
 DisposableEffect(visibility){onDispose{visibility.invalidate()}}
 val jobs=rememberCoroutineScope()
 LaunchedEffect(visibility){
  val action=onVisible
  if(!privateVisible||!enabled||!focused||!resumed||bounds.width<8f||bounds.height<8f)return@LaunchedEffect
  fun valid():Boolean {val b=android.graphics.Rect();return visibility.current()&&view.isShown&&view.windowVisibility==android.view.View.VISIBLE&&view.hasWindowFocus()&&view.findViewTreeLifecycleOwner()?.lifecycle?.currentState==Lifecycle.State.RESUMED&&view.getLocalVisibleRect(b)&&run { val at=IntArray(2);view.getLocationInWindow(at);b.contains((bounds.center.x-at[0]).toInt(),(bounds.center.y-at[1]).toInt()) }}
  while(visibility.current()){
   if(awaitReadVisibility(::valid)){
    // Delivery survives bounds changes caused by its own pending-state UI.
    // The captured callback and page remain bound to this visibility observation.
    jobs.launch(visibility){
     if(!valid())return@launch
     try{action()}catch(e:CancellationException){throw e}catch(e:IllegalStateException){if(repo.current(p)||e.message !in listOf("STALE_NOTIFICATION_PAGE","STALE_PAGE_SCOPE"))throw e}
    }
    break
   }
  }
 }
 this.onGloballyPositioned{bounds=it.boundsInWindow()}
}
internal fun notificationTime(value:String):String=try{java.time.Instant.parse(value).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))}catch(_:Exception){"时间未记载"}
internal fun activityWhen(value:String,now:java.time.Instant=java.time.Instant.now()):String=try{
 val at=java.time.Instant.parse(value);val minutes=java.time.Duration.between(at,now).toMinutes().coerceAtLeast(0)
 when{minutes<1->"刚刚";minutes<60->"$minutes 分钟前";minutes<1440->"${minutes/60} 小时前";else->at.atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("M月d日"))}
}catch(_:Exception){"时间未记载"}
internal fun activityTitle(row:JSONObject,name:String):String=when(row.optString("type")){
 "entry_created"->"${name}留下了一份新的心动。"
 "entry_comment_created"->{val count=row.optJSONObject("metadata")?.optInt("count",1)?:1;"${name}在一份心动下面留了"+if(count>1)" $count 条新留言。"else"句话。"}
 "small_note_created"->"${name}给你留了一张小纸条。"
 "question_answered"->{
  val date=row.optJSONObject("metadata")?.optString("date")?.takeIf{it.isNotBlank()}?:row.optString("entityId")
  val at=runCatching{java.time.Instant.parse(row.optString("createdAt")).atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate()}.getOrNull()
  val assignment=runCatching{java.time.LocalDate.parse(date)}.getOrNull()
  when{at==null||assignment==null||assignment>at->"${name}留下了问题的答案。";assignment==at->"${name}已经回答了今天的问题。";else->"${name}补答了一道以前的问题。"}
 }
 "question_unlocked"->"你们都回答啦，可以看看彼此怎么想。"
 "suggestion_created"->"${name}提了一个新建议。"
 "suggestion_status_changed"->when(row.optJSONObject("metadata")?.optString("status")){"done"->"你的建议已经完成啦。";"doing"->"你的建议已开始处理。";"backlog"->"你的建议已经记下，有空处理。";"wont_do"->"你的建议暂时先放一放。";else->"你的建议状态有了更新。"}
 else->"以前的动态"
}
@Composable internal fun NotificationsPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 val scroll=rememberScrollState(s.scroll)
 val pendingSync by repo.notifications.pendingCount.collectAsState()
 val syncMessage by repo.notifications.message.collectAsState()
 var retryingSync by remember(p.nonce){mutableStateOf(false)}
 var markingAll by remember(p.nonce){mutableStateOf(false)}
 var restoringPosition by remember(p.nonce){mutableStateOf(true)}
 val profiles=LocalSitesProfiles.current
 val privateVisible=LocalPrivateUiVisible.current
 val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
 LaunchedEffect(p.nonce,privateVisible){if(privateVisible)while(repo.current(p)){
  delay(30_000)
  if(visibleNow()&&repo.current(p)&&!repo.state.value.busy)repo.notifications.load(p,refresh=true,preservePosition=true)
 }}
 LaunchedEffect(p.nonce,s.busy){if(!s.busy&&s.panel!=null&&restoringPosition){withFrameNanos{};withFrameNanos{};scroll.scrollTo(s.scroll);restoringPosition=false}}
 LaunchedEffect(scroll.value,restoringPosition){if(!restoringPosition&&repo.current(p))repo.notifications.position(p,scroll.value){repo.scroll(p,it)}}
 val count=s.panel?.takeIf{it.has("unreadCount")&&!it.isNull("unreadCount")}?.optInt("unreadCount")
 val snapshot=s.panel?.optString("snapshot")?.takeUnless{it.isBlank()||it=="null"}
 Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal=20.dp).padding(bottom=20.dp)
  .testTag("notifications-screen").semantics{stateDescription=count?.let{"未读 $it 条"}?:"未读数量暂不可用"},
  verticalArrangement=Arrangement.spacedBy(16.dp)){
  Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
   Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
    for((index,pair)in listOf("unread" to "未读","all" to "全部").withIndex()){
     if(index>0)Text(" · ",color=DiaryMeta)
     val (scope,label)=pair
     TextButton(onClick={act{repo.go(p,Screen.NOTIFICATIONS,filter=scope,push=false)}},contentPadding=PaddingValues(horizontal=4.dp),
      modifier=Modifier.heightIn(min=44.dp).testTag("notifications-$scope").semantics{selected=(if(s.filter=="all")"all"else"unread")==scope}){
      Text(label,color=if((if(s.filter=="all")"all"else"unread")==scope)DiaryRose else DiaryMeta)
     }
    }
   }
   Spacer(Modifier.weight(1f))
   TextButton(enabled=!s.busy&&!markingAll&&snapshot!=null&&(count?:0)>0,onClick={val shown=snapshot?:return@TextButton;act{markingAll=true;try{repo.notifications.markAll(p,shown)}finally{markingAll=false}}},
    contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=44.dp).testTag("notifications-read-all")){
    Text(if(markingAll)"正在标记…"else"全部标为已读",style=MaterialTheme.typography.bodySmall)
   }
  }
  if(s.notice.isNotBlank()){
   val canRefresh=s.notice in setOf("通知读取失败，请重试；已查看的位置保留","暂时无法读取通知，请重试","通知目标已变化，请刷新后重试")
   val feedback=when(s.notice){
    "通知读取失败，请重试；已查看的位置保留","暂时无法读取通知，请重试"->"暂时无法加载通知。"
    "通知目标已变化，请刷新后重试"->"这条通知已变化。"
    "暂时无法核对通知，请重试","暂时无法核对原内容，请重试"->"暂时打不开，请稍后再点这条通知。"
    else->s.notice
   }
   Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
    Text(feedback,color=DiarySecondary,style=MaterialTheme.typography.bodyMedium)
    if(canRefresh)TextButton(enabled=!s.busy,contentPadding=PaddingValues(horizontal=4.dp),onClick={act{repo.notifications.load(p,refresh=true,preservePosition=true)}},modifier=Modifier.heightIn(min=44.dp).testTag("notifications-refresh")){Text("刷新通知")}
   }
  }
  if(pendingSync>0&&syncMessage.isNotBlank()){
   Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
    Text("暂时无法确认部分通知的已读状态。",color=DiarySecondary,style=MaterialTheme.typography.bodyMedium)
    TextButton(enabled=!retryingSync&&!markingAll&&!s.busy,contentPadding=PaddingValues(horizontal=4.dp),onClick={act{
     retryingSync=true
     try{repo.notifications.retry(p)}finally{retryingSync=false}
    }},modifier=Modifier.heightIn(min=44.dp).testTag("notifications-retry-sync")){Text(if(retryingSync)"正在同步…"else"重试同步")}
   }
  }
  Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
   for(j in s.rows){val id=j.getString("id");key(id){
    val unread=j.isNull("readAt");val role=j.optString("actorRole")
    val profile=profiles?.let{a->(0 until a.length()).map{a.getJSONObject(it)}.firstOrNull{it.optString("role")==role}}
    val name=cn.heartdiary.m1.lab.data.MemberNames.displayName(role,profile?.optString("name"),"TA")
    Surface(onClick={if(!s.busy)act{repo.openNotification(p,j)}},shape=RoundedCornerShape(14.dp),
     color=if(unread)DiaryRoseSurface else DiaryPaper,
     border=if(unread)null else BorderStroke(1.dp,DiaryLine),
     modifier=Modifier.fillMaxWidth().testTag("notification-row-$id").semantics{stateDescription=if(unread)"未读"else"已读"}){
     Row(Modifier.padding(16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=androidx.compose.ui.Alignment.Top){
      if(unread)Box(Modifier.padding(top=7.dp).size(8.dp).background(DiaryRose,androidx.compose.foundation.shape.CircleShape))
      Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
       Text(activityTitle(j,name),style=MaterialTheme.typography.bodyMedium)
       if(j.optString("type")=="question_answered")Text("你回答后，就可以一起看看答案。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
       j.optString("preview").takeIf{it.isNotBlank()&&it!="null"}?.let{Text("「$it」",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)}
       Text(activityWhen(j.optString("createdAt")),style=MaterialTheme.typography.labelSmall,color=DiaryMeta,modifier=Modifier.testTag("notification-read-$id"))
      }
      DiaryIcon("next",tint=DiaryMeta,size=16.dp)
     }
    }
   }}
  }
  if(s.panel!=null&&s.rows.isEmpty()&&!s.busy)Column(Modifier.fillMaxWidth().padding(vertical=40.dp).testTag("notifications-empty"),
   horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
   DiaryIcon("bell",size=26.dp,tint=DiaryMeta)
   Text(if(s.filter=="all")"有新的小事，会轻轻留在这里。"else"新的都看过啦。",color=DiarySecondary)
  }
  if(s.busy)Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.Center,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
   CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp,color=DiaryRose)
   Spacer(Modifier.width(8.dp))
   Text("正在加载…",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  }
  if(s.panel?.optString("nextCursor")?.let{it.isNotBlank()&&it!="null"}==true)TextButton(enabled=!s.busy,onClick={act{repo.notifications.load(p,more=true)}},modifier=Modifier.heightIn(min=44.dp).testTag("notifications-more")){Text("再看看以前的")}
 }
}
/** The receipt must identify this paper note, reader and exact revision. */
internal fun notePeerReadCopy(rows:List<JSONObject>,id:String,partner:String,revision:Long):String {
 val matches=rows.filter{it.optString("contentType")=="small_note"&&it.optString("contentId")==id&&it.optString("readerRole")==partner}
 return when{
  revision<=0->"暂时无法确认阅读状态"
  matches.any{!it.isNull("contentRevision")&&it.optLong("contentRevision")==revision}->"对方已读"
  matches.any{it.isNull("contentRevision")||it.optLong("contentRevision")>revision}->"暂时无法确认阅读状态"
  else->"对方未读"
 }
}

@Composable internal fun ReceiptStatus(repo:DiaryScreenModel,p:PageStamp,type:String,j:JSONObject,synchronizedRevision:Long=j.optLong("revision"),refreshAfterSave:Boolean=false,compact:Boolean=false){
 val rows by repo.notifications.receipts.collectAsState();val phase by repo.notifications.receiptPhase.collectAsState();val page by repo.notifications.receiptPage.collectAsState();val jobs=rememberCoroutineScope()
 val id=j.optString("id")
 var fetchedAfterSave by remember(p.nonce,type,id,synchronizedRevision,refreshAfterSave){mutableStateOf(!refreshAfterSave)}
 LaunchedEffect(p.nonce,type,id,synchronizedRevision,refreshAfterSave){
  if(j.optString("role")==p.scope.accountKey||p.scope.accountKey=="admin"){
   repo.notifications.authorReceipts(p,refresh=refreshAfterSave)
   fetchedAfterSave=true
  }
 }
 if(j.optString("role")!=p.scope.accountKey&&p.scope.accountKey!="admin")return
 val matches=rows.filter{it.optString("contentType")==type&&it.optString("contentId")==j.optString("id")&&(type!="entry_comment"||it.isNull("contentRevision")&&!refreshAfterSave||it.optLong("contentRevision")==synchronizedRevision)}
 Column(Modifier.testTag("receipt-$type-${j.optString("id")}")){
  if(compact){
   val partner=when(p.scope.accountKey){"peng"->"ping";"ping"->"peng";else->null}
   when{
    !fetchedAfterSave||page!=p.nonce||phase=="LOADING"->Text("正在加载阅读状态…",color=DiarySecondary,style=MaterialTheme.typography.bodySmall)
    phase!="READY"->TextButton(onClick={jobs.launch{repo.notifications.authorReceipts(p,refresh=true)}},modifier=Modifier.heightIn(min=48.dp).testTag("receipt-retry")){Text("暂时无法获取阅读状态 · 重新加载")}
    partner!=null->{val copy=notePeerReadCopy(rows,id,partner,synchronizedRevision);Text(copy,style=MaterialTheme.typography.bodySmall,color=if(copy=="对方已读")DiarySage else DiarySecondary,modifier=Modifier.testTag("note-peer-read-state"))}
   }
   return@Column
  }
  if(!fetchedAfterSave||page!=p.nonce||phase=="LOADING")Text("正在加载阅读状态…",color=DiarySecondary,style=MaterialTheme.typography.bodySmall)
  else if(phase!="READY")TextButton(onClick={jobs.launch{try{repo.notifications.authorReceipts(p,refresh=true)}catch(_:Exception){}}},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=44.dp).testTag("receipt-retry")){Text("阅读状态加载失败 · 重试")}
  else if(matches.isEmpty())Text("对方未读",color=DiarySecondary,style=MaterialTheme.typography.bodySmall)
  else for(r in matches){
   val reader=sitesAuthorName(r.optString("readerRole"))
   val suffix=when{r.isNull("contentRevision")->"";r.optLong("contentRevision")!=synchronizedRevision->"（修改前）";else->""}
   Text("${reader}已读 · ${notificationTime(r.optString("readAt"))}$suffix",style=MaterialTheme.typography.bodySmall,color=DiarySage)
  }
 }
}
@Composable internal fun NotificationDelivery(repo:DiaryScreenModel,p:PageStamp,active:Boolean){
 val count by repo.notifications.automaticPending.collectAsState()
 val connectivity=LocalContext.current.getSystemService(ConnectivityManager::class.java)
 val jobs=rememberCoroutineScope()
 var networkChanged by remember(repo){mutableIntStateOf(0)}
 val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
 DisposableEffect(repo,p.nonce,connectivity,active){
  if(!active)return@DisposableEffect onDispose{}
  fun NetworkCapabilities?.online()=this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
  var connected=connectivity?.getNetworkCapabilities(connectivity.activeNetwork).online()
  val callback=object:ConnectivityManager.NetworkCallback(){
   override fun onLost(network:Network){connected=false}
   override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities){
    val now=capabilities.online()
    if(now&&!connected)jobs.launch{networkChanged++}
    connected=now
   }
  }
  val registered=runCatching{connectivity?.registerDefaultNetworkCallback(callback)!=null}.getOrDefault(false)
  onDispose{if(registered)runCatching{connectivity?.unregisterNetworkCallback(callback)}}
 }
 LaunchedEffect(repo,p.nonce,active){if(active)try{repo.notifications.pending(p)}catch(e:CancellationException){throw e}catch(_:Exception){}}
 // A 502 can recover without an Android network callback. Back off and stop
 // after a bounded cycle; a later foreground/network transition can resume it.
 LaunchedEffect(repo,p.nonce,active,networkChanged,count>0){
  if(!active||count==0)return@LaunchedEffect
  for(wait in listOf(2_000L,6_000L,15_000L,30_000L,60_000L)){
   delay(wait)
   if(!visibleNow()||!repo.current(p)||repo.notifications.automaticPending.value==0)break
   try{repo.notifications.retry(p,automatic=true)}catch(e:CancellationException){throw e}catch(_:Exception){if(!repo.current(p))break}
  }
 }
}

@Composable internal fun NotificationSyncDetails(repo:DiaryScreenModel,p:PageStamp){
 val count by repo.notifications.pendingCount.collectAsState()
 val isolated by repo.notifications.isolatedCount.collectAsState()
 val jobs=rememberCoroutineScope()
 var retrying by remember(p.nonce){mutableStateOf(false)}
 var failed by remember(p.nonce){mutableStateOf(false)}
 HorizontalDivider(color=DiaryLine)
 Text("已读状态同步",style=MaterialTheme.typography.titleMedium)
 Text(if(count>0)"$count 条消息的已读状态待同步"else"已读状态均已同步",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
 if(isolated>0)Text("$isolated 条记录暂时无法同步",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
 if(count>0)TextButton(enabled=!retrying,onClick={
  retrying=true;failed=false
  jobs.launch{
   try{repo.notifications.retry(p);failed=repo.notifications.pendingCount.value>0}
   catch(e:CancellationException){throw e}catch(_:Exception){failed=true}
   finally{retrying=false}
  }
 },modifier=Modifier.heightIn(min=48.dp).testTag("notification-retry")){Text(if(retrying)"正在同步…"else"重试同步")}
 if(failed&&count>0)Text("仍有已读状态未同步，稍后再试。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
}
