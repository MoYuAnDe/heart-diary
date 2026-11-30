package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

@Composable internal fun EventSummary(j:JSONObject,compact:Boolean=false){
 val d=j.optJSONObject("display");val phase=d?.optString("phase");val date=j.optString("date").takeUnless{it.isBlank()||it=="null"};val endDate=j.optString("endDate").takeUnless{it.isBlank()||it=="null"}
 val range=when{date!=null&&endDate!=null->"$date 至 $endDate";date!=null->date;endDate!=null->"开始日期未记录 · 结束于 $endDate";else->"日期未记载"}
 Text(j.optString("title").takeUnless{it.isBlank()||it=="null"}?:"旧记录没有填写标题",style=MaterialTheme.typography.titleMedium,maxLines=if(compact)1 else Int.MAX_VALUE,overflow=TextOverflow.Ellipsis)
 val dateLabel=if(compact&&phase in listOf("upcoming","today"))d?.optString("targetDate").orEmpty()else range
 Text(dateLabel+if(!compact&&j.optBoolean("annual"))" · 每年纪念"else"",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
 d?.let{val days=if(it.isNull("days"))null else it.getLong("days");val label=it.optString("label")
  if(!compact&&phase=="upcoming"&&days!=null)Row(Modifier.padding(top=12.dp),verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(12.dp)){
   Text("距离还有",style=MaterialTheme.typography.bodySmall,color=DiaryMeta,modifier=Modifier.padding(bottom=8.dp))
   Text(days.toString(),fontFamily=FontFamily.Serif,fontSize=40.sp,lineHeight=46.sp,color=DiarySecondary)
   Text("天",style=MaterialTheme.typography.bodySmall,color=DiaryMeta,modifier=Modifier.padding(bottom=8.dp))
  }else Text(if(phase=="upcoming"&&days!=null&&!label.contains(days.toString()))"$label · 还有${days}天"else label,color=DiaryRose)
  val note=it.optString("leapNote");if(!compact&&note.isNotBlank()&&note!="null")Text(note,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)}
}
/** Keep the full snapshot for review comparison; render only decision-relevant business fields. */
@Composable private fun EventBusinessFields(j:JSONObject){
 fun field(name:String)=if(j.isNull(name))"未填写"else j.optString(name).ifBlank{"未设置"}
 val type=if(j.isNull("meeting"))"未记录"else if(j.optBoolean("meeting"))"见面"else"纪念日"
 val lines=buildList{
  add("标题：${field("title")}")
  add("类型：$type")
  add("开始日期：${field("date")}")
  if(!j.optBoolean("meeting"))add("每年纪念：${if(j.optBoolean("annual"))"是"else"否"}")
  val end=j.optString("endDate").takeUnless{j.isNull("endDate")||it.isBlank()}
  if(end!=null)add("结束日期：$end")
  if(!j.isNull("deletedAt"))add("该记录已删除")
 }
 Text(lines.joinToString("\n"))
}
@Composable internal fun HomeSpecialDates(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 val dates=s.panel?.optJSONObject("specialDates")
 Surface(color=DiarySageSoft.copy(alpha=.45f),shape=RoundedCornerShape(20.dp),border=BorderStroke(1.dp,DiarySageSoft),modifier=Modifier.fillMaxWidth().testTag("home-special-dates")){
  Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("值得期待的日子",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f));TextButton(onClick={act{repo.go(p,Screen.EVENTS)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-events")){Text("查看")};TextButton(onClick={act{repo.refreshHome(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-refresh")){Text("刷新")}}
   if(dates==null)Text("暂时无法加载纪念日和见面安排",color=DiaryRose)else {
    if(dates.optBoolean("empty"))Text("近期没有纪念日或见面安排",style=MaterialTheme.typography.bodyLarge,color=DiarySecondary)
    else {dates.optJSONObject("meeting")?.let{EventSummary(it,compact=true)};dates.optJSONObject("anniversary")?.let{EventSummary(it,compact=true)};val extra=dates.optInt("anniversaryExtraCount",0);if(extra>0)TextButton(onClick={act{repo.go(p,Screen.EVENTS)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-anniversary-extra")){Text("同日还有 $extra 项 · 查看全部")}}
   }
  }
 }
}
@Composable internal fun EventsPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,dateFeedback:ImportantDateFeedback,enteredInCurrentWindow:Boolean,act:PageAction){
 val position=rememberFeatureListPosition(repo,p,s)
 val drafts=s.panel?.optJSONArray("drafts")
 val feedbackWindow=rememberEmotionFeedbackWindow(repo,p)
 var emphasized by remember(p){mutableStateOf(emptySet<String>())}
 LaunchedEffect(p){
  val from=repo.navigationOrigins().lastOrNull()?.first
  emphasized=dateFeedback.takeForEntry(s,StoryReadingPolicy.today(),
   allowed=enteredInCurrentWindow&&feedbackWindow()!=null&&(from==Screen.HOME||from==Screen.OURS))
 }
 val dateMotion=rememberEmotionPulse(emphasized.takeIf{it.isNotEmpty()}){feedbackWindow()!=null}
 Column(Modifier.fillMaxSize().then(position.viewport).verticalScroll(position.scroll).testTag("events-screen")){
  LocalSitesBrandHeader.current(20.dp)
  Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(20.dp)){
  SitesOursSectionHeader("特别日子"){act{repo.go(p,Screen.OURS)}}
  Row{Button(onClick={act{repo.go(p,Screen.EVENT_EDITOR,repo.events.create(p))}},shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=48.dp).testTag("event-new")){DiaryIcon("plus",size=18.dp);Spacer(Modifier.width(8.dp));Text("添加特别日子")};if(s.notice.isNotBlank())TextButton(onClick={act{repo.go(p,Screen.EVENTS,push=false)}},modifier=Modifier.heightIn(min=48.dp).testTag("events-refresh")){Text("重试")}}
  if(drafts!=null&&drafts.length()>0){val needs=(0 until drafts.length()).count{val f=drafts.getJSONObject(it);!f.isNull("frozen")||f.optString("phase") !in listOf("EDIT","SAVED","DELETED")}
   OutlinedButton(onClick={position.draftsOpen=!position.draftsOpen},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("event-drafts-summary")){Text("未保存草稿 · ${drafts.length()} 份"+if(needs>0)" · $needs 份需核对"else"")}
   if(position.draftsOpen)Column(Modifier.fillMaxWidth().testTag("event-drafts-list")){for(i in 0 until drafts.length()){val f=drafts.getJSONObject(i);Column{TextButton(onClick={act{position.save("draft:"+f.getString("id"));repo.go(p,Screen.EVENT_EDITOR,f.getString("id"))}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).then(position.row("draft:"+f.getString("id"))).testTag("event-draft-${f.getString("id")}")){Text("${f.optString("title").ifBlank{"未命名记录"}} · ${if(f.isNull("frozen"))"继续编辑"else"需核对"}",maxLines=2,overflow=TextOverflow.Ellipsis)};LocalDraftDeleteAction(repo,p,"events",f.getString("id"),act){repo.go(p,Screen.EVENT_EDITOR,f.getString("id"))}}}}}
  if(s.rows.isEmpty()&&!s.busy&&s.notice.isBlank())Text("还没有纪念日或见面安排。",modifier=Modifier.testTag("events-empty"),color=DiarySecondary)
  for(j in s.rows)Surface(onClick={act{position.save(j.getString("id"));repo.go(p,Screen.EVENT_EDITOR,j.getString("id"))}},shape=RoundedCornerShape(20.dp),color=DiaryWhite,tonalElevation=0.dp,border=BorderStroke(1.dp,DiaryLine),shadowElevation=1.dp,modifier=Modifier.fillMaxWidth().then(position.row(j.getString("id"))).testTag("event-row-${j.getString("id")}")){
   Box(Modifier.fillMaxWidth()){
    Column(Modifier.fillMaxWidth().padding(24.dp)){
     DiaryIcon("calendar",tint=DiaryMeta,size=22.dp,modifier=if(j.optString("id") in emphasized)dateMotion else Modifier)
     Spacer(Modifier.height(16.dp))
     Column(verticalArrangement=Arrangement.spacedBy(8.dp)){EventSummary(j)}
    }
    Row(Modifier.align(Alignment.TopEnd).padding(8.dp)){
     IconButton(onClick={act{position.save(j.getString("id"));repo.go(p,Screen.EVENT_EDITOR,j.getString("id"))}},modifier=Modifier.size(44.dp).testTag("event-edit-${j.getString("id")}")){DiaryIcon("pen",description="编辑特别日子",tint=DiaryMeta,size=16.dp)}
     IconButton(onClick={act{position.save(j.getString("id"));repo.go(p,Screen.EVENT_EDITOR,j.getString("id"),filter="delete")}},modifier=Modifier.size(44.dp).testTag("event-delete-${j.getString("id")}")){DiaryIcon("trash",description="删除特别日子",tint=DiaryMeta,size=16.dp)}
    }
   }
  }
  }
 }
}
@Composable internal fun EventEditor(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val f by repo.events.state.collectAsState();val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 val deleteTarget=remember(p.nonce){repo.state.value.filter=="delete"}
 if(deleteTarget){EventDeleteSurface(repo,p,act);return}
 var review by remember(p.nonce){mutableStateOf<JSONObject?>(null)};var refused by remember(p.nonce){mutableStateOf<String?>(null)}
 fun edit(title:String?=null,date:String?=null,annual:Boolean?=null,meeting:Boolean?=null,endDate:String?=null){val sequence=repo.events.editVisible(p,title,date,annual,meeting,endDate)?:return;act{repo.events.persistEdit(p,sequence)}}
 val editable=!f.leaving&&f.frozen==null&&f.phase !in listOf("REMOTE_DELETED","DELETED","SAVED","SENDING")
 SitesFeatureSurface("记住一个特别的日子","把关于我们的记忆，放在一起。",onClose={act{repo.back(p)}},sheet=false,interactive=!f.leaving&&f.phase!="SENDING",tag="event-editor-surface"){
 Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).imePadding().padding(horizontal=20.dp).padding(bottom=20.dp).testTag("event-editor"),verticalArrangement=Arrangement.spacedBy(16.dp)){
  if(f.remote?.let{it.isNull("title")||it.isNull("date")||it.isNull("annual")}==true)Text("这条记录信息不完整，请核对后再保存。",color=DiarySecondary,modifier=Modifier.testTag("event-legacy-warning"))
  SitesFeatureTextField(f.title,{edit(title=it)},"日子的名字","event-title",enabled=editable,placeholder="第一次见面、生日、下次见面……",isError=f.title.trim().length>60)
  if(f.title.trim().length>60)Text("标题不能超过60字",Modifier.testTag("event-title-error"),color=DiaryRose,style=MaterialTheme.typography.bodySmall)
  SitesFeatureDateField(f.date,{edit(date=it)},if(f.meeting)"开始日期"else"日期","event-date",enabled=editable)
  Row(Modifier.fillMaxWidth().clickable(enabled=editable){edit(meeting=!f.meeting)},verticalAlignment=Alignment.CenterVertically){Checkbox(f.meeting,{edit(meeting=it)},enabled=editable,modifier=Modifier.testTag("event-type-meeting").semantics{contentDescription="这是一次见面"});Text("这是一次见面",style=MaterialTheme.typography.bodyMedium)}
  if(f.meeting){SitesFeatureDateField(f.endDate,{edit(endDate=it)},"结束日期（选填）","event-end-date",enabled=editable,nullable=true);val reversed=runCatching{f.endDate.isNotBlank()&&java.time.LocalDate.parse(f.endDate).isBefore(java.time.LocalDate.parse(f.date))}.getOrDefault(false)
   if(reversed)Text("结束日期不能早于见面日期",color=DiaryRose,modifier=Modifier.semantics{error("结束日期不能早于见面日期");liveRegion=LiveRegionMode.Polite}.testTag("event-end-date-error"))}
  else Row(Modifier.fillMaxWidth().clickable(enabled=editable){edit(annual=!f.annual)},verticalAlignment=Alignment.CenterVertically){Checkbox(f.annual,{edit(annual=it)},enabled=editable,modifier=Modifier.testTag("event-annual").semantics{contentDescription="每年纪念"});Text("每年纪念",style=MaterialTheme.typography.bodyMedium)}
  if(f.message.isNotBlank()&&f.phase!="SENDING"&&!(f.phase=="EDIT"&&f.message.startsWith("旧资料")))EditorStatusNotice(editorStatusCopy(f.phase,eventStatus(f),f.frozen!=null,f.pending,f.method=="DELETE"),f.message,f.phase in listOf("CONFLICT","IDENTITY_CHANGED","FORBIDDEN","AUTH_REQUIRED","REVIEW_REQUIRED"),Modifier.testTag("event-status"))
  if(f.phase=="CONFLICT"){OutlinedButton(onClick={act{repo.events.fetchConflict(p);review=repo.events.state.value.remote?.let{JSONObject(it.toString())}}},modifier=Modifier.heightIn(min=48.dp).testTag("event-review")){Text("核对内容")}}
  if(f.phase=="REMOTE_DELETED")OutlinedButton(onClick={review=f.remote?.let{JSONObject(it.toString())}},modifier=Modifier.heightIn(min=48.dp).testTag("event-review")){Text("核对并另存新记录")}
  if(f.phase=="REVIEW_REQUIRED"&&f.frozen!=null)OutlinedButton(onClick={refused=f.frozen},modifier=Modifier.heightIn(min=48.dp).testTag("event-rejected-review")){Text("核对后继续修改")}
  Button(enabled=!f.leaving&&!f.pending&&(repo.events.valid(f)||f.frozen!=null)&&f.phase !in listOf("CONFLICT","IDENTITY_CHANGED","FORBIDDEN","AUTH_REQUIRED","REVIEW_REQUIRED","REMOTE_DELETED","SAVED","DELETED","SENDING"),onClick={focus.clearFocus();keyboard?.hide();act{repo.events.submit(p);if(repo.current(p)&&repo.events.state.value.phase in listOf("SAVED","DELETED"))repo.back(p)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("event-save")){Text(if(f.phase=="SENDING")if(f.method=="DELETE")"删除中…"else"保存中…"else if(f.frozen!=null)if(f.method=="DELETE")"重试删除"else"重试保存"else"记住这一天")}
  if(f.phase in listOf("SAVED","DELETED"))OutlinedButton(onClick={act{repo.back(p)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("event-done")){Text("返回特别日子")}
 }
 }
 refused?.let{shown->AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true},onDismissRequest={refused=null},title={Text("核对操作结果")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){Text("${f.title}\n类型：${if(f.meeting)"见面安排"else"纪念日"}\n开始日期：${f.date}\n每年纪念：${if(f.annual)"是"else"否"}\n结束日期：${f.endDate.ifBlank{"未设置"}}");Text("请先确认上次操作是否成功，再继续修改。")}},confirmButton={TextButton(onClick={act{repo.events.reopenRefused(p,shown);refused=null}},modifier=Modifier.heightIn(min=48.dp).testTag("event-rejected-confirm")){Text("核对后继续修改")}},dismissButton={TextButton(onClick={refused=null}){Text("取消")}})}
 review?.let{shown->val deleted=!shown.isNull("deletedAt");AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true},onDismissRequest={review=null},title={Text("核对内容变化")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){Text("当前已保存",style=MaterialTheme.typography.titleSmall);EventBusinessFields(shown);Text("你的修改：${f.title}\n${f.date}"+f.endDate.takeIf{it.isNotBlank()}?.let{" 至 $it"}.orEmpty()+"\n${if(f.meeting)"见面"else"纪念日"}"+if(!f.meeting)" · 每年纪念：${if(f.annual)"是"else"否"}"else"");Text(if(deleted)"这条记录已删除，如需保留可另存为新记录。"else"确认后再次保存，会以你的修改为准。")}},confirmButton={TextButton(onClick={act{repo.events.review(p,shown,asNew=deleted)?.let{repo.go(p,Screen.EVENT_EDITOR,it)};review=null}},modifier=Modifier.heightIn(min=48.dp).testTag("event-review-confirm")){Text(if(deleted)"已核对，另存新记录"else"已核对")}},dismissButton={TextButton(onClick={review=null}){Text("暂不处理")}})}
}
/** List deletion is its own confirmation surface, never an editor underneath a second dialog. */
@Composable private fun EventDeleteSurface(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val f by repo.events.state.collectAsState()
 val sending=f.phase=="SENDING"
 val fresh=f.phase=="EDIT"&&f.frozen==null&&f.revision!=null
 val retry=f.phase=="PENDING"&&f.frozen!=null&&f.method=="DELETE"
 fun close(){act{repo.back(p)}}
 SitesFeatureSurface("删除这条${if(f.meeting)"见面安排"else"纪念日"}？","删除后，双方都无法再查看这条记录。",onClose=::close,
  sheet=false,interactive=!sending&&!f.leaving,tag="event-delete-dialog"){
  Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp).padding(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
   Text(f.title,style=MaterialTheme.typography.titleMedium)
   Text(f.date+f.endDate.takeIf{it.isNotBlank()}?.let{" 至 $it"}.orEmpty(),style=MaterialTheme.typography.bodyMedium,color=DiaryMeta)
   if(f.message.isNotBlank()&&!sending)EditorStatusNotice(editorStatusCopy(f.phase,eventStatus(f),f.frozen!=null,f.pending,true),f.message,
    f.phase !in listOf("EDIT","DELETED"),Modifier.testTag("event-delete-status"))
   if(!fresh&&!retry&&!sending&&f.phase!="DELETED"){
    Text("请先核对这条记录和保留的操作，再决定是否删除。",style=MaterialTheme.typography.bodyMedium,color=DiaryMeta)
    TextButton(enabled=!f.leaving&&!f.pending,onClick={act{repo.go(p,Screen.EVENT_EDITOR,f.id,push=false)}},modifier=Modifier.heightIn(min=48.dp).testTag("event-delete-review")){Text("打开保留内容并核对")}
   }
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){
    TextButton(enabled=!sending&&!f.leaving,onClick=::close,modifier=Modifier.heightIn(min=48.dp).testTag("event-delete-cancel")){Text("再想想")}
    Spacer(Modifier.width(12.dp))
    Button(enabled=!f.leaving&&!f.pending&&(fresh||retry),onClick={act{
     repo.events.submit(p,delete=true)
     if(repo.current(p)&&repo.events.state.value.phase=="DELETED")repo.back(p)
    }},shape=RoundedCornerShape(12.dp),colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error,contentColor=DiaryWhite),modifier=Modifier.heightIn(min=48.dp).testTag("event-delete-confirm")){
     Text(if(sending)"删除中…"else if(retry)"重试删除"else"确认删除")
    }
   }
  }
 }
}
private fun eventStatus(f:EventForm):String=when{
 f.phase=="EDIT"&&f.message.startsWith("本机未完成")->"已恢复这台设备上未提交的修改。"
 f.phase=="EDIT"&&f.message.startsWith("已另存")->"已另存为本机草稿。"
 f.phase=="EDIT"&&f.message.startsWith("已核对")->if(f.method=="DELETE")"已核对。如果仍要删除，请再次确认。"else"已核对，请检查修改后再保存。"
 f.phase=="PENDING"->"暂时无法确认上次操作是否成功。"
 f.phase=="SAVED"->"已保存，双方可见。"
 f.phase=="DELETED"->"已删除这条记录。"
 f.phase=="CONFLICT"->"共享内容已发生变化，请先查看最新内容。"
 f.phase=="AUTH_REQUIRED"->"请重新验证身份后再试。"
 f.phase=="FORBIDDEN"->"当前账号无法完成这项操作。"
 f.phase=="IDENTITY_CHANGED"->"账号或资料已变化。请先查看最新内容，原操作不会自动提交。"
 f.phase=="REMOTE_DELETED"->"这条共享记录已被删除。这台设备上的修改仍保留。"
 else->f.message
}
