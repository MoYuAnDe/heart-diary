package cn.heartdiary.m1.lab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

private fun value(j:JSONObject,k:String)=j.optString(k).takeUnless{it.isBlank()||it=="null"}
private fun profiles(c:JSONObject)=c.getJSONArray("profiles").let{a->(0 until a.length()).map{a.getJSONObject(it)}}
@Composable internal fun CoupleAvatar(repo:DiaryScreenModel,p:PageStamp,j:JSONObject,size:Int=64,allowThumbnailRetry:Boolean=true){
 val asset=value(j,"avatarAssetId")
 if(asset!=null)EntryThumbnail(repo,p,asset,null,modifier=Modifier.size(size.dp).clip(CircleShape),description="${value(j,"name")?:roleName(j.optString("role"))}的头像",compactStatus=size<=48,allowCompactRetry=allowThumbnailRetry)
 else CoupleAvatarFallback(j.optString("role"),value(j,"name")?:roleName(j.optString("role")),size)
}
@Composable internal fun CoupleAvatarFallback(role:String,name:String,size:Int){
 val fontSize=(size*0.42f).coerceIn(11f,28f).sp
 Surface(Modifier.size(size.dp),shape=CircleShape,color=if(role=="peng")DiarySageSoft else DiaryRoseSoft){Box(contentAlignment=Alignment.Center){Text(name.take(1),fontSize=fontSize,lineHeight=(size*0.52f).coerceIn(14f,34f).sp,fontWeight=FontWeight.Medium,color=if(role=="peng")DiarySage else DiaryPingInk)}}
}
@Composable internal fun HomePage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,pending:CorePendingSummary,onPending:()->Unit){
 val newEntry=LocalSitesNewEntry.current
 val scroll=rememberSitesTabScroll(repo,p,s)
 val h=s.panel?:JSONObject()
 val items=h.optJSONArray("entries")?:org.json.JSONArray()
 val homeRefresh by repo.homeLoads.refresh.collectAsState()
 val recentStale=s.refreshFailed&&h.optJSONArray("entries")!=null&&!(homeRefresh.nonce==p.nonce&&homeRefresh.sharedFailure)
 SitesHomeLayout(scroll,Modifier.fillMaxSize(),
 greeting={HomeGreeting(p,h)},
 fromPartner={HomeTodayNotes(repo,p,act)},
 composer={if(p.scope.accountKey in listOf("peng","ping"))HomeNoteComposer(repo,p,act){HomeCoupleMoods(repo,p,h,act)}else HomeCoupleMoods(repo,p,h,act)},
 write={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  Surface(onClick={newEntry?.invoke(null)?:act{repo.newDraft(p)}},color=DiaryRose,contentColor=DiaryWhite,
   shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp).testTag("home-write")){
   Row(Modifier.padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
    DiaryIcon("pen",size=20.dp)
    Text("记录今天的心动",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
    DiaryIcon("next",size=18.dp)
   }
  }
  if(pending.visible){
   TextButton(onClick=onPending,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("core-pending-inline").semantics{contentDescription=pending.description}){
    Text(pending.title,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,color=DiarySecondary);DiaryIcon("next")
   }
  }
  s.homeDrafts.firstOrNull()?.let{draft->Surface(onClick={act{repo.go(p,Screen.EDITOR,draft.getString("id"))}},color=DiaryCanvas,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("home-continue").semantics{contentDescription="继续编辑日记草稿"}){
   Row(Modifier.padding(start=12.dp,end=4.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
    Column(Modifier.weight(1f)){Text("继续编辑",style=MaterialTheme.typography.titleMedium,color=DiarySage);Text(draft.optString("text").ifBlank{"还没有正文"}+if(draft.optInt("photos")>0)" · ${draft.getInt("photos")}张照片"else"",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)}
    TextButton(onClick={act{repo.go(p,Screen.DRAFTS)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-all-drafts")){Text("草稿箱")}
   }
  }}
 }},
 overview={HomeOverview(repo,p,h,act)},
 question={HomeQuestions(repo,p,act)},
 recent={Column(Modifier.padding(top=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  CoreSection("最近的心动",subtitle="暂未更新".takeIf{recentStale},action={TextButton(onClick={act{repo.go(p,Screen.STORIES)}},modifier=Modifier.heightIn(min=48.dp)){Text("查看故事",style=MaterialTheme.typography.bodySmall);Spacer(Modifier.width(4.dp));DiaryIcon("next",size=16.dp)}})
  if(h.optJSONArray("entries")==null)Text("暂未获取最近的日记",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  else if(items.length()==0)Text("还没有日记。",style=MaterialTheme.typography.bodyLarge,color=DiarySecondary)
  for(index in 0 until items.length()){
   val entry=items.getJSONObject(index)
   val id=entry.getString("id")
   key(id){CoreStoryCard(repo,p,entry,s.catalogs,"home-entry-$id",act=act,onOpen={act{repo.go(p,Screen.DETAIL,id)}})}
  }
 }})
}

@Composable private fun HomeGreeting(p:PageStamp,home:JSONObject){
 val people=home.optJSONObject("couple")?.optJSONArray("profiles")
 val person=people?.let{a->(0 until a.length()).map{a.getJSONObject(it)}.singleOrNull{it.optString("role")==p.scope.accountKey}}
 val name=person?.let{value(it,"name")}?:roleName(p.scope.accountKey)
 val today=StoryReadingPolicy.today()
 val greeting=sitesDailyGreeting(p.scope.accountKey,name,today)
 Column(Modifier.fillMaxWidth().testTag("home-greeting"),verticalArrangement=Arrangement.spacedBy(4.dp)){
  Text(today.format(java.time.format.DateTimeFormatter.ofPattern("M月d日 EEEE",java.util.Locale.SIMPLIFIED_CHINESE)),style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  Text(greeting,style=MaterialTheme.typography.headlineMedium.copy(fontWeight=FontWeight.Normal))
 }
}

@Composable internal fun HomeProfileAction(repo:DiaryScreenModel,p:PageStamp,home:JSONObject?,act:PageAction){
 if(p.scope.accountKey !in listOf("peng","ping"))return
 val people=home?.optJSONObject("couple")?.optJSONArray("profiles")
 val own=people?.let{a->(0 until a.length()).map{a.getJSONObject(it)}.singleOrNull{it.optString("role")==p.scope.accountKey}}?:JSONObject().put("role",p.scope.accountKey)
 HomeProfileButton(onEdit={act{repo.go(p,Screen.PROFILE,p.scope.accountKey)}}){allowRetry->CoupleAvatar(repo,p,own,32,allowRetry)}
}
@Composable internal fun HomeProfileButton(onEdit:()->Unit,avatar:@Composable (allowRetry:Boolean)->Unit){
 // This is a navigation control in every image state; a child retry must not steal its tap.
 IconButton(onClick=onEdit,modifier=Modifier.size(48.dp).testTag("home-profile").semantics{contentDescription="编辑我的资料"}){avatar(false)}
}
@Composable private fun OursCoupleHeader(repo:DiaryScreenModel,p:PageStamp,c:JSONObject,act:PageAction){
 val people=profiles(c)
 val relationship=HomeOverviewPolicy.relationship(JSONObject().put("couple",c))
 Surface(Modifier.fillMaxWidth().testTag("ours-couple"),color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(24.dp)){
 Column(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=30.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)){
  Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(24.dp)){
   for((index,role)in listOf("peng","ping").withIndex()){
    if(index==1)Text("&",modifier=Modifier.testTag("ours-heart"),fontFamily=FontFamily.Serif,fontSize=32.sp,color=DiarySecondary)
    val j=people.singleOrNull{it.optString("role")==role}?:JSONObject().put("role",role)
    Box(contentAlignment=Alignment.Center){
     val editable=p.scope.accountKey==role
     Box(Modifier.size(72.dp).testTag("ours-avatar-$role")){
      val avatar=Modifier.fillMaxSize()
      Box(if(editable)avatar.testTag("edit-profile-$role").clickable(role=Role.Button,onClickLabel="编辑我的资料"){act{repo.go(p,Screen.PROFILE,role)}}else avatar){CoupleAvatar(repo,p,j,72,allowThumbnailRetry=!editable)}
     }
    }
   }
  }
  Text(listOf("peng","ping").joinToString(" & "){role->people.singleOrNull{it.optString("role")==role}?.let{value(it,"name")}?:roleName(role)},textAlign=TextAlign.Center,style=MaterialTheme.typography.titleMedium)
  Text(if(relationship.value.matches(Regex("第[0-9]+天")))"一起走过的${relationship.value}"else relationship.value,modifier=Modifier.fillMaxWidth().testTag("ours-together"),style=MaterialTheme.typography.bodySmall,color=DiarySecondary,textAlign=TextAlign.Center)
 }
 }
}

internal data class SitesOursLink(val title:String,val subtitle:String,val icon:String,val screen:Screen,val tag:String)
internal val sitesOursLinks=listOf(
 SitesOursLink("今晚聊什么","让我们再多了解彼此一点","message",Screen.QUESTIONS,"ours-questions"),
 SitesOursLink("想和你一起做","把想一起做的小事，慢慢完成","check",Screen.WISHES,"ours-wishes"),
 SitesOursLink("特别日子","记住每一个值得庆祝的日子","calendar",Screen.EVENTS,"ours-events"),
 SitesOursLink("纪念册","把一起走过的日子，慢慢放进这里","image",Screen.ALBUM,"ours-album"),
 SitesOursLink("我们的足迹","看看一起去过的城市","location",Screen.FOOTPRINTS,"ours-footprints"),
 SitesOursLink("建议箱","有什么想法，都先放在这里","draft",Screen.SUGGESTIONS,"ours-suggestions"),
 SitesOursLink("我的","头像、昵称与应用设置","settings",Screen.PROFILE,"ours-profile"),
)

@Composable internal fun SitesOursMenu(pendingWishes:Int?=null,locationCard:@Composable ()->Unit={},onOpen:(Screen)->Unit){
 Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(16.dp)){
  locationCard()
  for(link in sitesOursLinks)SitesOursMenuItem(link.title,link.icon,{onOpen(link.screen)},Modifier.testTag(link.tag)){
   Spacer(Modifier.height(6.dp))
   val subtitle=if(link.screen==Screen.WISHES&&pendingWishes!=null)"还有 $pendingWishes 件小事等我们完成"else link.subtitle
   Text(subtitle,style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  }
 }
}

@Composable internal fun SitesOursMenuItem(
 title:String,icon:String,onClick:()->Unit,modifier:Modifier=Modifier,verticalPadding:Dp=20.dp,
 content:@Composable ()->Unit,
){
 Surface(onClick=onClick,modifier=modifier.fillMaxWidth(),color=DiaryWhite,tonalElevation=0.dp,
  shape=RoundedCornerShape(22.dp),border=BorderStroke(1.dp,DiaryLine),shadowElevation=1.dp){
  Row(Modifier.padding(horizontal=20.dp,vertical=verticalPadding).heightIn(min=52.dp),
   verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
   DiaryIcon(icon,tint=DiaryMeta,size=22.dp)
   Column(Modifier.weight(1f)){
    Text(title,style=MaterialTheme.typography.titleMedium.copy(fontWeight=FontWeight.Normal))
    content()
   }
   DiaryIcon("next",tint=DiaryMeta,size=20.dp)
  }
 }
}

/** Shared observed feature heading; callers keep their own scroll and mutation contracts. */
@Composable internal fun SitesOursSectionHeader(title:String,onBack:()->Unit){
 Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
  TextButton(onClick=onBack,contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=48.dp).testTag("sites-back-ours")){
   DiaryIcon("back",size=16.dp,tint=DiaryMeta);Spacer(Modifier.width(8.dp));Text("返回「我们的」",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  }
  SitesSectionHeading("BETTER TOGETHER",title)
 }
}

@Composable internal fun OursPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,onLogout:()->Unit,pending:CorePendingSummary?=null,onPending:(()->Unit)?=null,onAppLockSettings:(()->Unit)?=null,onMessagePermission:(()->Unit)?=null,locationCard:@Composable ()->Unit={}){
 val c=checkNotNull(s.panel)
 val pendingWishes by repo.pendingWishCount.collectAsState()
 val scroll=rememberSitesTabScroll(repo,p,s)
 Column(Modifier.fillMaxSize().verticalScroll(scroll).testTag("ours-screen")){
  LocalSitesBrandHeader.current(20.dp)
  Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(top=24.dp,bottom=24.dp),verticalArrangement=Arrangement.spacedBy(28.dp)){
  SitesSectionHeading("BETTER TOGETHER","关于我们，还有好多以后。")
  OursCoupleHeader(repo,p,c,act)
  SitesOursMenu(pendingWishes,locationCard){screen->act{repo.go(p,screen,if(screen==Screen.PROFILE)p.scope.accountKey else null)}}
  if(pending?.visible==true)DestinationRow(pending.title,"alert","ours-conflicts"){if(onPending!=null)onPending()else act{repo.go(p,Screen.CONFLICTS)}}
  Text("一点一滴，都算数。　　心动日记",modifier=Modifier.fillMaxWidth().padding(vertical=20.dp),textAlign=TextAlign.Center,style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  }
 }

}
@Composable internal fun CoupleEditor(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 val f by repo.couple.state.collectAsState();var review by remember(p.nonce){mutableStateOf<JSONObject?>(null)};val start=s.screen==Screen.START_DATE;val editable=f.frozen==null&&f.phase!="SENDING"&&!f.leaving
 fun edit(name:String?=null,date:String?=null){val sequence=repo.couple.editVisible(p,name,date)?:return;act{repo.couple.persistEdit(p,sequence)}}
 val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)act{repo.couple.choose(p,uri)}}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(24.dp).testTag("couple-editor"),verticalArrangement=Arrangement.spacedBy(20.dp)){
  Text(if(start)"我们的起点"else"${sitesFeatureRoleName(f.target)}的资料",style=MaterialTheme.typography.headlineSmall)
  if(!start){Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(20.dp)){
    if(f.local!=null)EntryThumbnail(repo,p,f.local!!.assetId,f.local,modifier=Modifier.size(88.dp).clip(CircleShape),description="本机选择的头像",localStamp=p.scope.copy(entityId="profile-${f.target}",draftRevision=1))
    else CoupleAvatar(repo,p,JSONObject().put("role",f.target).put("name",f.name).put("avatarAssetId",f.avatar?:JSONObject.NULL),88)
    OutlinedButton(enabled=editable&&!f.pending,onClick={focus.clearFocus();keyboard?.hide();picker.launch(arrayOf("image/jpeg","image/png"))},modifier=Modifier.heightIn(min=48.dp).testTag("profile-avatar")){Text("选择头像")}
   }
   OutlinedTextField(f.name,{v->edit(name=v)},enabled=editable,singleLine=true,label={Text("昵称")},supportingText={Text("1–12个字符")},modifier=Modifier.fillMaxWidth().testTag("profile-name"))
  }else ChoiceDateField(f.date,{v->edit(date=v)},"相恋起点","relationship-date",enabled=editable)
  if(f.message.isNotBlank())EditorStatusNotice(if(f.pending&&f.frozen!=null&&f.phase=="PENDING")f.message else editorStatusCopy(f.phase,f.message,f.frozen!=null,f.pending),f.message,f.phase in listOf("CONFLICT","AUTH_REQUIRED","FORBIDDEN","REVIEW_REQUIRED")||f.pending&&f.message.startsWith("尚未保存"),Modifier.testTag("profile-status"))
  if(f.phase=="CONFLICT"){Text("本次修改已保存在这台设备上，尚未更新到双方资料。",style=MaterialTheme.typography.bodyMedium);if(f.remote!=null)OutlinedButton(onClick={review=JSONObject(f.remote.toString())},modifier=Modifier.heightIn(min=48.dp).testTag("profile-review")){Text("重新核对")}}
  if(f.phase=="REVIEW_REQUIRED"&&f.frozen!=null)OutlinedButton(onClick={act{repo.couple.reopenRefused(p,checkNotNull(f.frozen))}},modifier=Modifier.heightIn(min=48.dp).testTag("profile-rejected-review")){Text("查看上次保存结果")}
  val valid=if(start)try{java.time.LocalDate.parse(f.date);true}catch(_:Exception){false}else f.name.trim().length in 1..12
  Button(enabled=valid&&(!f.pending||f.frozen!=null)&&!f.leaving&&f.phase !in listOf("SENDING","SAVED","CONFLICT","AUTH_REQUIRED","FORBIDDEN","REVIEW_REQUIRED"),onClick={focus.clearFocus();keyboard?.hide();act{repo.couple.submit(p)}},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("profile-save")){Text(if(f.phase=="SENDING")"保存中…"else if(f.frozen!=null)"重试上次保存"else"保存")}
  if(f.phase!="SAVED"&&f.target.isNotBlank())LocalDraftDeleteAction(repo,p,"couple",f.target,act){repo.go(p,s.screen,s.id,push=false)}
  if(f.phase=="SAVED")OutlinedButton(onClick={act{repo.go(p,Screen.OURS)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("profile-done")){Text("返回「我们的」")}
 }
 review?.let{shown->AlertDialog(onDismissRequest={review=null},title={Text("查看已保存的资料")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){Text(if(start)"当前起点：${value(shown,"date")?:"尚未设置"}"else"当前昵称：${value(shown,"name")?:"尚未设置"}");if(!start){Text("已同步头像",style=MaterialTheme.typography.labelMedium);CoupleAvatar(repo,p,shown,64)};Text(if(start)"本次修改的相恋起点：${f.date}"else"本次修改的昵称：${f.name}");if(!start){Text("本次修改的头像",style=MaterialTheme.typography.labelMedium);if(f.local!=null)EntryThumbnail(repo,p,f.local!!.assetId,f.local,modifier=Modifier.size(64.dp).clip(CircleShape),description="这台设备上的头像",localStamp=p.scope.copy(entityId="profile-${f.target}",draftRevision=1))else CoupleAvatar(repo,p,JSONObject().put("role",f.target).put("name",f.name).put("avatarAssetId",f.avatar?:JSONObject.NULL),64)};Text(if(start)"确认后，再次保存会更新相恋起点。"else"确认后，再次保存会以本次修改的昵称和头像为准；不会自动合并其他修改。")}},confirmButton={TextButton(onClick={act{repo.couple.review(p,shown);review=null}},modifier=Modifier.heightIn(min=48.dp).testTag("profile-review-confirm")){Text("已核对")}},dismissButton={TextButton(onClick={review=null},modifier=Modifier.heightIn(min=48.dp)){Text("暂不处理")}})}
}
