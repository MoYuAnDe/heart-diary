package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

private fun wishSummary(j:JSONObject?)=j?.let{(it.optString("date").takeUnless{value->value.isBlank()||value=="null"}?:"无日期")+" · "+(it.optString("text").takeUnless{value->value.isBlank()||value=="null"}?.take(120)?:"无正文")}
private fun wishValue(j:JSONObject,k:String)=j.optString(k).takeUnless{it.isBlank()||it=="null"}
@Composable private fun wishRole(j:JSONObject,k:String)=wishValue(j,k)?.let{sitesFeatureRoleName(it)}?:"我们"
internal fun wishCompletionDate(j:JSONObject):String? {
 val raw=j.opt("done") as? String?:return null
 return runCatching{java.time.LocalDate.parse(raw).toString()}.getOrNull()
}
internal fun wishIsCompleted(j:JSONObject)=wishCompletionDate(j)!=null||j.opt("done")==true
internal fun countPendingWishes(rows:List<JSONObject>)=rows.count{it.isNull("deletedAt")&&!wishIsCompleted(it)}
private fun wishTime(j:JSONObject):String=wishValue(j,"completedAt")?.let{raw->try{java.time.Instant.parse(raw).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}catch(_:Exception){""}}.orEmpty()
@Composable private fun WishMetadata(j:JSONObject,showCompletion:Boolean,compact:Boolean=false){
 if(j.optJSONObject("display")?.optString("phase")=="invalid")Text("愿望信息需确认",color=MaterialTheme.colorScheme.error)
 if(!compact||wishValue(j,"addedBy")!=null)Text((if(compact)""else"添加人：")+wishRole(j,"addedBy")+if(compact)" · 想和你一起"else"",style=MaterialTheme.typography.bodySmall.copy(fontSize=12.sp),color=DiarySecondary)
 if(showCompletion){val date=wishCompletionDate(j);val shortDate=date?.let{java.time.LocalDate.parse(it)}?.let{"${it.monthValue}月${it.dayOfMonth}日"}
  val completedTime=wishTime(j)
  Text(if(date==null)"已完成"else if(compact){if(wishValue(j,"completedByRole")!=null)"${wishRole(j,"completedByRole")}标记完成 · $shortDate"else"${shortDate}完成"}else"完成日期：$date · ${wishRole(j,"completedByRole")}"+if(completedTime.isNotBlank())"\n完成时间：$completedTime"else"",style=MaterialTheme.typography.bodySmall.copy(fontSize=12.sp),color=DiarySecondary)}
}
@Composable private fun WishState(done:Boolean,linked:Boolean,linkUnavailable:Boolean){
 val completion=if(done)"已完成"else"未完成"
 val link=when{!linked->"未关联日记";linkUnavailable->"暂时无法查看关联日记";else->"已关联日记"}
 Text("$completion · $link",color=DiarySecondary,style=MaterialTheme.typography.bodySmall,modifier=Modifier.testTag("wish-business-state"))
}
@Composable internal fun WishBusiness(j:JSONObject,compact:Boolean=false,completionMotion:Modifier=Modifier){
 val completed=wishIsCompleted(j);val linked=wishValue(j,"entry")!=null;val linkUnavailable=linked&&!j.optBoolean("entryAvailable")
 Row(verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(8.dp)){
  if(compact&&completed)DiaryIcon("check",tint=DiarySage,size=18.dp,modifier=completionMotion)
  Text(wishValue(j,"text")?:"未填写内容",style=if(compact)MaterialTheme.typography.bodyLarge.copy(fontSize=16.sp,fontWeight=if(completed)FontWeight.Normal else FontWeight.Medium)else MaterialTheme.typography.titleMedium,color=if(compact&&completed)DiarySage else DiaryInk)
 }
 if(!compact)WishState(completed,linked,linkUnavailable)
 else if(linkUnavailable)Text("暂时无法查看关联日记",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
 WishMetadata(j,completed,compact)
 if(!compact&&linked&&!linkUnavailable)Text(wishSummary(j.optJSONObject("entrySummary"))?:"暂时无法加载关联日记",style=MaterialTheme.typography.bodySmall)
}

@Composable internal fun SitesWishRow(j:JSONObject,busy:Boolean,onToggle:(Boolean)->Unit,onDelete:()->Unit,onLink:()->Unit,onOpenEntry:()->Unit,modifier:Modifier=Modifier,completionMotion:Modifier=Modifier){
 val completed=wishIsCompleted(j);var menu by remember(j.optString("id")){mutableStateOf(false)}
 Surface(color=if(completed)DiarySageSoft else DiaryWhite,tonalElevation=0.dp,border=BorderStroke(1.dp,DiaryLine),shape=RoundedCornerShape(16.dp),modifier=modifier.fillMaxWidth().testTag("wish-row-${j.getString("id")}")){
  Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
     WishBusiness(j,compact=true,completionMotion=completionMotion)
     if(wishValue(j,"entry")!=null)TextButton(onClick=onOpenEntry,contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=44.dp).testTag("wish-open-${j.getString("id")}")){Text("查看关联日记",style=MaterialTheme.typography.bodySmall);Spacer(Modifier.width(4.dp));DiaryIcon("next",size=14.dp)}
    }
    if(!completed)FilledTonalButton(onClick={onToggle(true)},enabled=!busy,shape=RoundedCornerShape(12.dp),colors=ButtonDefaults.filledTonalButtonColors(containerColor=DiaryRoseSoft,contentColor=DiaryRose),contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp),modifier=Modifier.heightIn(min=44.dp).testTag("wish-complete-${j.getString("id")}")){DiaryIcon("check",size=16.dp);Spacer(Modifier.width(4.dp));Text("完成",style=MaterialTheme.typography.bodySmall)}
    Box{
     IconButton(onClick={menu=true},enabled=!busy,modifier=Modifier.size(44.dp).testTag("wish-edit-${j.getString("id")}")){DiaryIcon("more",description="愿望「${j.optString("text")}」的更多操作",tint=DiaryMeta,size=20.dp)}
     DropdownMenu(expanded=menu&&LocalPrivateUiVisible.current,onDismissRequest={menu=false}){
      if(completed){
       DropdownMenuItem(text={Text("放回清单")},onClick={menu=false;onToggle(false)},enabled=!busy,modifier=Modifier.testTag("wish-undo-${j.getString("id")}"))
       DropdownMenuItem(text={Text("关联日记")},onClick={menu=false;onLink()},enabled=!busy,modifier=Modifier.testTag("wish-link-${j.getString("id")}"))
      }
      DropdownMenuItem(text={Text("删除愿望")},onClick={menu=false;onDelete()},enabled=!busy,modifier=Modifier.testTag("wish-delete-${j.getString("id")}"))
     }
    }
   }
  }
 }
}
@Composable internal fun WishesPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 val position=rememberFeatureListPosition(repo,p,s)
 val owned by repo.wishes.inlineScope.collectAsState()
 val composer by repo.wishes.inlineComposer.collectAsState()
 val operation by repo.wishes.inlineOperation.collectAsState()
 val f=if(owned==p)composer else WishForm()
 val pendingAction=if(owned==p)operation else WishForm()
 val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 var loadFailed by remember(p.nonce){mutableStateOf(false)}
 var deleting by remember(p.nonce){mutableStateOf<JSONObject?>(null)}
 var linking by remember(p.nonce){mutableStateOf<JSONObject?>(null)}
 var candidates by remember(p.nonce){mutableStateOf<List<JSONObject>>(emptyList())}
 var candidatesBusy by remember(p.nonce){mutableStateOf(false)}
 var candidatesFailed by remember(p.nonce){mutableStateOf(false)}
 var completion by remember(p){mutableStateOf<FeedbackReceipt?>(null)}
 val feedbackWindow=rememberEmotionFeedbackWindow(repo,p)
 val completionMotion=rememberEmotionPulse(completion){feedbackWindow()!=null}
 LaunchedEffect(p.nonce){try{repo.wishes.enterInline(p)}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){if(repo.current(p))loadFailed=true}}
 suspend fun reloadAfterAction(receipt:FeedbackReceipt?, startedIn:Any?){
  repo.load(p)
  val latest=repo.state.value
  if(receipt!=null&&startedIn!=null&&startedIn===feedbackWindow()&&latest.phase=="READY"&&latest.rows.any(receipt::matchesCompletedWish))completion=receipt
 }
 fun command(row:JSONObject,done:Boolean?=null,delete:Boolean=false,entryId:String?=null){
  val startedIn=feedbackWindow()
  act{
  if(repo.wishes.runInlineAction(p,row,done,delete,entryId)){
   val receipt=if(done==true)remoteWishForm(row).confirmedCompletion(repo.wishes.inlineOperation.value)else null
   reloadAfterAction(receipt,startedIn)
  }
  }
 }
 fun loadCandidates(){act{
  candidatesBusy=true;candidatesFailed=false
  try{candidates=repo.wishes.inlineEntries(p)}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){candidatesFailed=true}finally{candidatesBusy=false}
 }}
 val actionBusy=pendingAction.phase in listOf("LOADING","SENDING")||pendingAction.frozen!=null
 val drafts=s.panel?.optJSONArray("drafts")?.let{a->(0 until a.length()).map{a.getJSONObject(it)}.filter{it.optString("id")!=f.id}}.orEmpty()
 Column(Modifier.fillMaxSize().then(position.viewport).verticalScroll(position.scroll).imePadding().testTag("wishes-screen")){
  LocalSitesBrandHeader.current(20.dp)
  Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(20.dp)){
   SitesOursSectionHeader("想和你一起做"){act{repo.go(p,Screen.OURS)}}
   Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
     Column(Modifier.weight(1f)){
      SitesFeatureTextField(f.text,{value->repo.wishes.editInlineVisible(p,value.take(100))?.let{ticket->act{repo.wishes.persistInlineEdit(p,ticket)}}},"","wish-new-prompt",
       enabled=f.id.isNotBlank()&&!f.leaving&&f.frozen==null&&f.phase=="EDIT",placeholder="写下一个想和你一起做的愿望…",accessibilityLabel="愿望内容")
     }
     Button(onClick={focus.clearFocus();keyboard?.hide();act{if(repo.wishes.submitInline(p))repo.load(p)}},
      enabled=f.id.isNotBlank()&&!f.leaving&&f.phase in listOf("EDIT","PENDING")&&(!f.pending||f.frozen!=null)&&(f.frozen!=null||repo.wishes.valid(f)),
      shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(horizontal=14.dp),modifier=Modifier.heightIn(min=48.dp).testTag("wish-new")){
      if(f.frozen==null)DiaryIcon("plus",size=18.dp);Spacer(Modifier.width(4.dp));Text(if(f.frozen==null)"添加"else"重试")
     }
    }
    if(loadFailed)TextButton(onClick={act{repo.wishes.enterInline(p);loadFailed=false}},modifier=Modifier.testTag("wish-composer-retry")){Text("无法恢复草稿 · 重试")}
    if(f.message.isNotBlank()&&(f.phase!="EDIT"||f.message.startsWith("尚未保存")))EditorStatusNotice(editorStatusCopy(f.phase,f.message,f.frozen!=null,f.pending),f.message,f.phase!="SAVED",Modifier.testTag("wish-inline-status"))
    if(f.phase in listOf("CONFLICT","REVIEW_REQUIRED","FORBIDDEN","AUTH_REQUIRED","IDENTITY_CHANGED"))TextButton(onClick={act{repo.go(p,Screen.WISH_EDITOR,f.id)}},modifier=Modifier.testTag("wish-inline-review")){Text("查看并核对")}
    if(pendingAction.message.isNotBlank()&&pendingAction.phase !in listOf("SAVED","DELETED")){
     Notice(pendingAction.message,true,Modifier.testTag("wish-action-status"))
     if(pendingAction.phase=="PENDING"&&pendingAction.frozen!=null)TextButton(onClick={
      val startedIn=feedbackWindow()
      act{if(repo.wishes.retryInlineAction(p))reloadAfterAction(pendingAction.confirmedCompletion(repo.wishes.inlineOperation.value),startedIn)}
     },modifier=Modifier.testTag("wish-action-retry")){Text("重试")}
     else if(pendingAction.id.isNotBlank()&&pendingAction.phase !in listOf("READ_FAILED","CHANGED","LOADING"))TextButton(onClick={act{repo.go(p,Screen.WISH_EDITOR,pendingAction.id)}},modifier=Modifier.testTag("wish-action-review")){Text("查看并核对")}
     else TextButton(onClick={act{repo.load(p)}},modifier=Modifier.testTag("wish-action-refresh")){Text("重新加载")}
    }
    if(s.notice.isNotBlank())TextButton(onClick={act{repo.load(p)}},modifier=Modifier.heightIn(min=44.dp).testTag("wishes-refresh")){Text("重试")}
    if(drafts.isNotEmpty()){
     TextButton(onClick={position.draftsOpen=!position.draftsOpen},modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).testTag("wish-drafts-summary")){
      Text("草稿 · ${drafts.size} 份",Modifier.weight(1f))
      DiaryIcon(if(position.draftsOpen)"up"else"down",size=16.dp)
     }
     if(position.draftsOpen)for(draft in drafts)Column{
      TextButton(onClick={act{position.save("draft:"+draft.getString("id"));repo.go(p,Screen.WISH_EDITOR,draft.getString("id"))}},modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).then(position.row("draft:"+draft.getString("id"))).testTag("wish-draft-${draft.getString("id")}")){Text(draft.optString("text").ifBlank{"未命名愿望"},maxLines=2,overflow=TextOverflow.Ellipsis)}
      LocalDraftDeleteAction(repo,p,"wishes",draft.getString("id"),act){repo.go(p,Screen.WISH_EDITOR,draft.getString("id"))}
     }
    }
    for(completed in listOf(false,true)){
     val rows=s.rows.filter{wishIsCompleted(it)==completed}
     if(completed&&rows.isNotEmpty())Text("我们已经一起完成",modifier=Modifier.padding(top=16.dp,bottom=2.dp),style=MaterialTheme.typography.titleMedium)
     if(!completed&&rows.isEmpty()&&!s.busy&&s.notice.isBlank())Text(if(s.rows.isEmpty())"有什么事情，是你很想和 TA 一起完成的？"else"想做的小事都完成啦。",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
     for(row in rows)SitesWishRow(row,actionBusy,
      onToggle={done->command(JSONObject(row.toString()),done=done)},
      onDelete={deleting=JSONObject(row.toString())},
      onLink={linking=JSONObject(row.toString());loadCandidates()},
      onOpenEntry={wishValue(row,"entry")?.let{id->act{position.save(row.getString("id"));repo.go(p,Screen.DETAIL,id)}}},
      modifier=Modifier.then(position.row(row.getString("id"))),
      completionMotion=if(completion?.matchesCompletedWish(row)==true)completionMotion else Modifier)
    }
   }
  }
 }
 deleting?.let{row->AlertDialog(onDismissRequest={deleting=null},title={Text("删除这个愿望？")},text={Text(row.optString("text")+"\n这个操作无法撤销。")},
  confirmButton={TextButton(onClick={deleting=null;command(row,delete=true)},modifier=Modifier.testTag("wish-list-delete-confirm")){Text("确认删除")}},
  dismissButton={TextButton(onClick={deleting=null}){Text("再想想")}})}
 linking?.let{row->AlertDialog(modifier=Modifier.testTag("wish-link-dialog"),onDismissRequest={linking=null},title={Text("关联一段心动")},text={Column(Modifier.fillMaxWidth().heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Text("把关于我们的记忆，放在一起。",style=MaterialTheme.typography.bodyMedium,color=DiaryMeta)
  if(candidatesBusy)Text("正在读取心动记录…")
  else if(candidatesFailed)TextButton(onClick=::loadCandidates){Text("暂时无法读取，点击重试")}
  else if(candidates.isEmpty())Text("先写下一条心动记录，再把它们连起来。")
  else for(entry in candidates)TextButton(enabled=!actionBusy,onClick={act{
   if(repo.wishes.runInlineAction(p,row,entryId=entry.getString("id"))){linking=null;repo.load(p)}
  }},modifier=Modifier.fillMaxWidth().testTag("wish-link-entry-${entry.getString("id")}")){
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){Text(entry.optString("date"),style=MaterialTheme.typography.bodySmall,color=DiaryMeta);Text(entry.optString("text").ifBlank{"打开这条心动"},style=MaterialTheme.typography.bodyMedium)}
   DiaryIcon("next",size=16.dp)
  }
  if(pendingAction.id==row.optString("id")&&pendingAction.message.isNotBlank()&&pendingAction.phase !in listOf("SAVED","DELETED")){
   Notice(pendingAction.message,true,Modifier.testTag("wish-link-status"))
   if(pendingAction.phase=="PENDING"&&pendingAction.frozen!=null)TextButton(onClick={act{
    if(repo.wishes.retryInlineAction(p)){linking=null;repo.load(p)}
   }},modifier=Modifier.testTag("wish-link-retry")){Text("重试原操作")}
  }
 }},confirmButton={},dismissButton={TextButton(onClick={linking=null}){Text("关闭")}})}
}
@Composable internal fun WishEditor(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val f by repo.wishes.state.collectAsState();val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 var completion by remember(p){mutableStateOf<FeedbackReceipt?>(null)}
 var submitting by remember(p){mutableStateOf(false)}
 val feedbackWindow=rememberEmotionFeedbackWindow(repo,p)
 val completionMotion=rememberEmotionPulse(completion){feedbackWindow()!=null}
 var entries by remember(p.nonce){mutableStateOf<List<JSONObject>>(emptyList())}
 var entriesLoading by remember(p.nonce){mutableStateOf(false)}
 var picker by remember(p.nonce){mutableStateOf(false)};var deleting by remember(p.nonce){mutableStateOf(false)};var review by remember(p.nonce){mutableStateOf<JSONObject?>(null)};var refused by remember(p.nonce){mutableStateOf<String?>(null)}
 fun edit(text:String?=null,done:Boolean?=null,entryId:String?=null,doneDate:String?=null){val sequence=repo.wishes.editVisible(p,text,done,entryId,doneDate)?:return;act{repo.wishes.persistEdit(p,sequence)}}
 // The list action prepares the existing private form; only its existing Save action publishes.
 LaunchedEffect(p.nonce){if(repo.state.value.filter=="complete"&&!f.done&&f.phase=="EDIT"&&f.frozen==null&&!f.pending)repo.wishes.editVisible(p,done=true)?.let{ticket->act{repo.wishes.persistEdit(p,ticket)}}}
 val editable=!f.leaving&&f.frozen==null&&f.phase !in listOf("REMOTE_DELETED","DELETED","SAVED","SENDING")
 val linked=f.entryId.isNotBlank();val savedLink=f.remote?.takeIf{wishValue(it,"entry")==f.entryId};val linkUnavailable=linked&&savedLink?.optBoolean("entryAvailable")==false
 val linkedSummary=wishSummary(savedLink?.optJSONObject("entrySummary")?.takeIf{it.optString("id")==f.entryId}?:entries.find{it.optString("id")==f.entryId})
 val linkText=when{!linked->"未关联日记";linkUnavailable->"关联日记暂不可用";else->linkedSummary?:"已关联日记，摘要暂时无法显示"}
 val showSave=f.phase !in listOf("CONFLICT","IDENTITY_CHANGED","FORBIDDEN","AUTH_REQUIRED","REVIEW_REQUIRED","REMOTE_DELETED","SAVED","DELETED")
 fun save(){focus.clearFocus();keyboard?.hide();val startedIn=feedbackWindow();act{
  val before=repo.wishes.state.value
  if(!submitting&&before.phase in listOf("EDIT","PENDING")&&!before.pending&&!before.leaving){
   submitting=true
   try{
    repo.wishes.submit(p)
    if(startedIn!=null&&startedIn===feedbackWindow()){
     val result=repo.wishes.state.value
     completion=before.confirmedCompletion(result)
     if(completion==null&&result.phase=="SAVED"&&result.id==before.id&&result.revision==(before.revision?:0)+1&&result.frozen==null)
      repo.reportPageSuccess(p,"愿望已保存")
    }
   }finally{submitting=false}
  }
 }}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(24.dp).testTag("wish-editor"),verticalArrangement=Arrangement.spacedBy(12.dp)){
  OutlinedTextField(f.text,{edit(text=it)},enabled=editable,label={Text("想一起做的事（1–100字）")},modifier=Modifier.fillMaxWidth().testTag("wish-text"))
  Row(verticalAlignment=Alignment.CenterVertically){
   Box(if(f.phase=="SAVED"&&f.done)completionMotion else Modifier){
    Checkbox(f.done,{edit(done=it)},enabled=editable,modifier=Modifier.testTag("wish-completed").semantics{contentDescription="标记完成"})
   }
   Text("标记完成")
  }
  if(p.scope.accountKey=="admin"&&f.done)ChoiceDateField(f.doneDate,{edit(doneDate=it)},"完成日期（选填）","wish-done-date",enabled=editable,nullable=true,emptyLabel="未指定")
  if(linked){
   Text(linkText,style=MaterialTheme.typography.bodyMedium,color=if(linkUnavailable)DiaryRose else DiarySecondary)
   if(!linkUnavailable)TextButton(enabled=!f.pending,onClick={act{repo.go(p,Screen.DETAIL,f.entryId)}},modifier=Modifier.heightIn(min=48.dp).testTag("wish-open-entry")){Text("查看关联日记")}
  }
  if(editable)Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
   TextButton(enabled=!entriesLoading,onClick={focus.clearFocus();keyboard?.hide();act{
    if(!entriesLoading){entriesLoading=true;try{
     repo.wishes.loadEntries(p)
     if(repo.current(p)){entries=repo.wishes.entries.value;picker=true}
    }finally{entriesLoading=false}}
   }},modifier=Modifier.heightIn(min=48.dp).testTag("wish-pick-entry")){Text(if(linked)"更换关联日记"else"关联日记")}
   if(linked)TextButton(onClick={edit(entryId="")},modifier=Modifier.heightIn(min=48.dp).testTag("wish-unlink")){Text("解除关联")}
  }
  when(f.phase){
   "SAVED"->OutlinedButton(onClick={act{repo.back(p)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("wish-saved-back")){Text("返回愿望清单")}
   "DELETED"->Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
    Text("已删除",color=DiarySecondary,modifier=Modifier.testTag("wish-status"))
    OutlinedButton(onClick={act{repo.back(p)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("返回愿望清单")}
   }
   "EDIT"->when{
    f.message.startsWith("旧愿望内容未记载")->Text("这条愿望缺少内容，请补充后再保存。",color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("wish-status"))
    f.message.startsWith("已另存")->Text("已存为新草稿，保存后对方可见。",color=DiarySecondary,modifier=Modifier.testTag("wish-status"))
    f.message.startsWith("已核对")->Text(if(f.method=="DELETE")"请再次确认删除。"else"请检查内容后再保存。",color=DiarySecondary,modifier=Modifier.testTag("wish-status"))
    else->Unit
   }
   "SENDING"->Unit // The single save action already shows the active operation.
   else->if(f.message.isNotBlank())EditorStatusNotice(editorStatusCopy(f.phase,f.message,f.frozen!=null,f.pending,f.method=="DELETE"),f.message,f.phase in listOf("CONFLICT","AUTH_REQUIRED","FORBIDDEN","IDENTITY_CHANGED","REVIEW_REQUIRED"),Modifier.testTag("wish-status"))
  }
  if(f.phase=="CONFLICT")OutlinedButton(onClick={act{repo.wishes.fetchConflict(p);review=repo.wishes.state.value.remote?.let{JSONObject(it.toString())}}},modifier=Modifier.heightIn(min=48.dp).testTag("wish-review")){Text("查看愿望的修改内容")}
  if(f.phase=="REMOTE_DELETED")OutlinedButton(onClick={review=f.remote?.let{JSONObject(it.toString())}},modifier=Modifier.heightIn(min=48.dp).testTag("wish-review")){Text("确认后另存为新愿望")}
  if(f.phase=="REVIEW_REQUIRED"&&f.frozen!=null)OutlinedButton(onClick={refused=f.frozen},modifier=Modifier.heightIn(min=48.dp).testTag("wish-rejected-review")){Text("确认后继续修改")}
  if(showSave)Button(enabled=!submitting&&!f.leaving&&!f.pending&&(repo.wishes.valid(f)||f.frozen!=null)&&f.phase!="SENDING",onClick=::save,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("wish-save")){
   Text(when{f.phase=="SENDING"->if(f.method=="DELETE")"删除中…"else"保存中…";f.frozen!=null->if(f.method=="DELETE")"重试删除"else"重试保存";else->"保存愿望"})
  }
  if(f.revision!=null&&editable&&!f.pending)TextButton(onClick={deleting=true},modifier=Modifier.heightIn(min=48.dp).testTag("wish-delete")){Text("删除共同愿望")}
 }
 if(picker&&editable)WishEntryPicker(entries,f.entryId,onClose={picker=false},onChoose={id->
  if(id!=f.entryId)edit(entryId=id)
  picker=false
 })
 if(deleting)AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true},onDismissRequest={deleting=false},title={Text("删除共同愿望？")},text={Text(f.text+"\n删除后，双方都无法再查看这条愿望。")},confirmButton={TextButton(onClick={deleting=false;act{repo.wishes.submit(p,delete=true)}},modifier=Modifier.heightIn(min=48.dp).testTag("wish-delete-confirm")){Text("删除愿望")}},dismissButton={TextButton(onClick={deleting=false}){Text("取消")}})
 refused?.let{shown->AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true},onDismissRequest={refused=null},title={Text("核对未保存的愿望")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){WishReviewLocal(f,linkText);Text(f.message);Text("请先确认上次操作是否成功，再继续修改。")}},confirmButton={TextButton(onClick={act{repo.wishes.reopenRefused(p,shown);refused=null}},modifier=Modifier.heightIn(min=48.dp).testTag("wish-rejected-confirm")){Text("核对后继续修改")}},dismissButton={TextButton(onClick={refused=null}){Text("取消")}})}
 review?.let{shown->val deleted=!shown.isNull("deletedAt");AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true},onDismissRequest={review=null},title={Text("核对愿望变化")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){Text(if(deleted)"这条共享愿望已删除"else"当前共享内容",style=MaterialTheme.typography.titleSmall);WishBusiness(shown);HorizontalDivider();WishReviewLocal(f,linkText);Text("确认后还需再次保存，对方才能看到修改。")}},confirmButton={TextButton(onClick={act{repo.wishes.review(p,shown,asNew=deleted)?.let{repo.go(p,Screen.WISH_EDITOR,it)};review=null}},modifier=Modifier.heightIn(min=48.dp).testTag("wish-review-confirm")){Text(if(deleted)"确认后另存为新愿望"else"已核对")}},dismissButton={TextButton(onClick={review=null}){Text("暂不处理")}})}
}

@Composable private fun WishReviewLocal(f:WishForm,linkText:String){
 Text("这台设备上的修改",style=MaterialTheme.typography.titleSmall)
 Text(f.text,style=MaterialTheme.typography.bodyMedium)
 Text(if(f.done)"已完成"else"尚未完成",style=MaterialTheme.typography.bodySmall)
 Text(linkText,style=MaterialTheme.typography.bodySmall)
 if(f.doneDate.isNotBlank())Text("完成日期：${f.doneDate}",style=MaterialTheme.typography.bodySmall)
}
