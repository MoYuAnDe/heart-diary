package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

private data class SuggestionStateStyle(val label: String, val icon: String)

private val suggestionStates = linkedMapOf(
    "idea" to SuggestionStateStyle("待评估", "question"),
    "backlog" to SuggestionStateStyle("已列入计划", "calendar"),
    "doing" to SuggestionStateStyle("进行中", "clock-field"),
    "done" to SuggestionStateStyle("已完成", "check"),
    "wont_do" to SuggestionStateStyle("暂不实施", "close"),
)
private val unrecordedSuggestionState = SuggestionStateStyle("状态未记录", "question")
private val completedSuggestionInk = Color(0xFF214A32)

/** Format only the display; source DTO timestamps are never changed. */
internal fun suggestionTimeLabel(raw:String?):String {
 val value=raw?.takeUnless{it=="null"||it.isBlank()}?:return "未知（旧资料未记载）"
 return try{java.time.Instant.parse(value).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))+"（北京时间）"}catch(_:Exception){value}
}
internal fun suggestionCompletionLabel(j:JSONObject):String {
 val raw=j.optString("completedAt").takeUnless{it=="null"||it.isBlank()}
 return if(raw==null&&j.optString("status")!="done")"尚未完成" else "完成时间：${suggestionTimeLabel(raw)}"
}
internal fun suggestionStatusLabel(status: String) = (suggestionStates[status] ?: unrecordedSuggestionState).label

@Composable
private fun SuggestionStatusBadge(status: String) {
    val style = suggestionStates[status] ?: unrecordedSuggestionState
    val completed = status == "done"
    Surface(
        shape = CircleShape,
        color = if (completed) DiarySageSoft else DiaryCanvas,
        contentColor = if (completed) completedSuggestionInk else DiaryInk,
        modifier = Modifier.testTag("suggestion-state-badge-$status"),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DiaryIcon(style.icon, size = 16.dp, modifier = Modifier.testTag("suggestion-state-icon-${style.icon}"))
            Text(style.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("suggestion-current-state"))
        }
    }
}

@Composable
private fun SuggestionCompletion(j: JSONObject, showMissing: Boolean = false) {
    val completedAt = j.optString("completedAt").takeUnless { it == "null" || it.isBlank() }
    if (showMissing || j.optString("status") == "done" || completedAt != null) {
        Text(suggestionCompletionLabel(j), style = MaterialTheme.typography.bodySmall, color = DiaryInk,
            modifier = Modifier.testTag("suggestion-completion"))
    }
}

@Composable internal fun SitesSuggestionContent(j:JSONObject,modifier:Modifier=Modifier,actionLabel:String="查看建议",showDescription:Boolean=true,onOpen:(()->Unit)?=null){
 Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
  SuggestionStatusBadge(j.optString("status"))
  Text(j.optString("title"),style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("suggestion-display-title"))
  val created=if(onOpen==null)suggestionTimeLabel(j.optString("createdAt")) else
   runCatching{java.time.Instant.parse(j.optString("createdAt")).atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate().let{"${it.year}/${it.monthValue}/${it.dayOfMonth}"}}.getOrDefault("无日期")
  Text(sitesFeatureRoleName(j.optString("authorRole"))+" · "+created,style=MaterialTheme.typography.bodySmall,color=DiaryMeta,
   modifier=Modifier.testTag("suggestion-created-time"))
  SuggestionCompletion(j)
  if(showDescription)j.optString("description").takeUnless{it.isBlank()||it=="null"}?.let{Text(it,style=MaterialTheme.typography.bodyLarge,maxLines=if(onOpen!=null)4 else Int.MAX_VALUE,overflow=TextOverflow.Ellipsis)}
  j.optString("processingNote").takeIf{!j.isNull("processingNote")&&it.isNotBlank()}?.let{
   Text("处理说明：$it",style=MaterialTheme.typography.bodyMedium,modifier=Modifier.testTag("suggestion-processing-note-display"))
  }
  onOpen?.let{action->TextButton(onClick=action,contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=44.dp).testTag("suggestion-edit-${j.optString("id")}")){Text(actionLabel,style=MaterialTheme.typography.bodyMedium)}}
 }
}
@Composable internal fun SuggestionBusiness(j:JSONObject,showRevision:Boolean=false,showProcessingNote:Boolean=true){
 Text(j.optString("title"),style=MaterialTheme.typography.titleLarge,modifier=Modifier.testTag("suggestion-display-title"))
 SuggestionStatusBadge(j.optString("status"))
 Text(sitesFeatureRoleName(j.optString("authorRole")),style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
 j.optString("description").takeUnless{it.isBlank()||j.isNull("description")}?.let{Text(it)}
 if(showProcessingNote)j.optString("processingNote").takeUnless{it.isBlank()||j.isNull("processingNote")}?.let{Text("处理说明：$it",modifier=Modifier.testTag("suggestion-processing-note-display"))}
 Text("创建时间：${suggestionTimeLabel(j.optString("createdAt"))}",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("suggestion-created-time"))
 Text("更新时间：${suggestionTimeLabel(j.optString("updatedAt"))}",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("suggestion-updated-time"))
 SuggestionCompletion(j,showMissing=showRevision)
}
@Composable internal fun SuggestionsPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 val position=rememberFeatureListPosition(repo,p,s)
 Column(Modifier.fillMaxSize().then(position.viewport).verticalScroll(position.scroll).testTag("suggestions-screen")){
  LocalSitesBrandHeader.current(20.dp)
  Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  SitesOursSectionHeader("建议箱"){act{repo.go(p,Screen.OURS)}}
  Row(Modifier.fillMaxWidth().padding(vertical=16.dp),verticalAlignment=Alignment.CenterVertically){
   Text("有什么想法，都先放在这里。",modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
   if(p.scope.accountKey in listOf("peng","ping"))TextButton(onClick={act{repo.go(p,Screen.SUGGESTION_EDITOR,repo.suggestions.create(p))}},modifier=Modifier.heightIn(min=48.dp).testTag("suggestion-new")){DiaryIcon("plus",size=16.dp);Spacer(Modifier.width(6.dp));Text("留下建议",style=MaterialTheme.typography.bodySmall)}
  }
  if(s.notice.isNotBlank())TextButton(enabled=!s.busy,onClick={act{repo.go(p,Screen.SUGGESTIONS,push=false)}},modifier=Modifier.heightIn(min=48.dp).testTag("suggestions-refresh")){Text("重试")}
  val drafts=s.panel?.optJSONArray("drafts");if(drafts!=null&&drafts.length()>0){Text("未提交的建议 · ${drafts.length()} 份",style=MaterialTheme.typography.titleMedium);for(i in 0 until drafts.length()){val f=drafts.getJSONObject(i);Column{OutlinedButton(onClick={act{position.save("draft:"+f.getString("id"));repo.go(p,Screen.SUGGESTION_EDITOR,f.getString("id"))}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).then(position.row("draft:"+f.getString("id"))).testTag("suggestion-draft-${f.getString("id")}")){Text(f.optString("title").ifBlank{"未命名建议"}+if(!f.isNull("frozen"))" · 待确认"else" · 草稿")};LocalDraftDeleteAction(repo,p,"suggestions",f.getString("id"),act){repo.go(p,Screen.SUGGESTION_EDITOR,f.getString("id"))}}}}
  if(s.busy&&s.rows.isEmpty())Text("正在加载建议…",color=DiarySecondary)else if(s.rows.isEmpty()&&s.notice.isBlank())Text("有个小想法？先把它留在这里。",color=DiarySecondary)
  val (finished,open)=s.rows.partition{it.optString("status")=="done"}
  for((heading,group) in listOf("" to open,"已完成" to finished)){
   if(group.isNotEmpty()&&heading.isNotBlank())Text(heading,modifier=Modifier.padding(top=16.dp,bottom=8.dp),style=MaterialTheme.typography.titleMedium)
   for(j in group)Surface(shape=RoundedCornerShape(24.dp),color=DiaryWhite,tonalElevation=0.dp,border=BorderStroke(1.dp,DiaryLine),shadowElevation=1.dp,modifier=Modifier.fillMaxWidth().then(position.row(j.getString("id"))).testTag("suggestion-row-${j.getString("id")}")){
    val actionLabel=when{
     SuggestionRules.canProcess(p.scope.accountKey,j.optBoolean("canChangeStatus"))->"处理建议"
     j.optBoolean("canEditDescription")->"补充说明"
     else->"查看建议"
    }
    SitesSuggestionContent(j,Modifier.padding(20.dp),actionLabel){act{position.save(j.getString("id"));repo.go(p,Screen.SUGGESTION_EDITOR,j.getString("id"))}}
   }
  }
  }
 }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SuggestionEditor(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val f by repo.suggestions.state.collectAsState();val keyboard=LocalSoftwareKeyboardController.current;val focus=LocalFocusManager.current
 var review by remember(p.nonce){mutableStateOf<JSONObject?>(null)};var refused by remember(p.nonce){mutableStateOf<String?>(null)}
 fun edit(title:String?=null,description:String?=null,status:String?=null,processingNote:String?=null){val ticket=repo.suggestions.editVisible(p,title,description,status,processingNote)?:return;act{repo.suggestions.persistEdit(p,ticket)}}
 val editable=!f.leaving&&f.frozen==null&&f.phase=="EDIT"
 val notificationTarget=LocalSitesNotificationTarget.current
 val processingNoteBlocked=f.frozen==null&&f.processingNoteChanged&&!f.canEditProcessingNote
 val statusBlocked=f.frozen==null&&f.statusChanged&&!f.canChangeStatus
 @Composable fun Content(modifier:Modifier){
 Column(modifier.verticalScroll(rememberScrollState()).imePadding().padding(horizontal=20.dp).padding(bottom=20.dp).testTag("suggestion-editor"),verticalArrangement=Arrangement.spacedBy(16.dp)){
  if(notificationTarget){
   f.remote?.let{j->SitesSuggestionContent(j,Modifier.testTag("suggestion-full-body").actuallyVisible(repo,p,"suggestion:${f.id}:${j.optLong("revision")}:${j.optJSONArray("activityNotifications")}"){repo.notifications.activityVisible(p,"suggestion",j.getString("id"))})}
    ?:Text(f.message.ifBlank{"暂时无法读取这条建议。"},color=DiaryMeta)
   return@Column
  }
  if(f.revision==null)SitesFeatureTextField(f.title,{edit(title=it)},"想法","suggestion-title",enabled=editable,isError=SuggestionRules.count(f.title)>100)
  else if(f.remote==null)Text(f.title,style=MaterialTheme.typography.titleLarge)
  f.remote?.let{j->SitesSuggestionContent(j,Modifier.testTag("suggestion-full-body").actuallyVisible(repo,p,"suggestion:${f.id}:${j.optLong("revision")}:${j.optJSONArray("activityNotifications")}"){repo.notifications.activityVisible(p,"suggestion",j.getString("id"))},showDescription=!f.canEditDescription)}
  if(f.revision!=null&&f.remote==null)SuggestionStatusBadge(f.status)
  if(f.canEditDescription)SitesFeatureTextField(f.description,{edit(description=it)},"补充说明","suggestion-description",enabled=editable,multiline=true,isError=SuggestionRules.count(f.description)>5000)
  else if(f.remote==null&&f.description.isNotEmpty())Text(f.description)
  if(f.canChangeStatus&&f.phase!="SAVED"){
   Text("处理进度",style=MaterialTheme.typography.titleMedium)
   FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    for((status,style)in suggestionStates)FilterChip(
     selected=f.status==status,
     onClick={edit(status=status)},
     enabled=editable,
     label={Text(style.label)},
     leadingIcon={DiaryIcon(style.icon,size=16.dp)},
     colors=if(status=="done")FilterChipDefaults.filterChipColors(
      selectedContainerColor=DiarySageSoft,selectedLabelColor=completedSuggestionInk,selectedLeadingIconColor=completedSuggestionInk,
     ) else FilterChipDefaults.filterChipColors(),
     modifier=Modifier.heightIn(min=48.dp).testTag("suggestion-status-$status"),
    )
   }
  }
  if(f.canEditProcessingNote&&f.phase!="SAVED")SitesFeatureTextField(f.processingNote,{edit(processingNote=it)},"处理说明（选填）","suggestion-processing-note",enabled=editable,multiline=true,minimumLines=2,isError=SuggestionRules.count(f.processingNote)>SuggestionRules.PROCESSING_NOTE_LIMIT)
  else if(f.processingNoteChanged)Text("本次修改的处理说明：${f.processingNote.ifBlank{"已清空"}}")
  else if(f.remote==null&&f.processingNote.isNotBlank())Text("处理说明：${f.processingNote}",modifier=Modifier.testTag("suggestion-processing-note-display"))
  if(processingNoteBlocked)Text("暂时无法保存处理说明，请重新打开这条建议后重试。",color=DiaryRose)
  if(statusBlocked)Text("暂时无法保存处理进度，请重新打开这条建议后重试。",color=DiaryRose)
  if(!repo.suggestions.valid(f)&&(f.title.isNotEmpty()||f.description.isNotEmpty()))Text(if(f.revision==null)"请填写想法（100字以内），补充说明不超过5000字。"else"补充说明和处理说明各不超过5000字。",color=DiaryRose,modifier=Modifier.testTag("suggestion-validation"))
  if(f.message.isNotBlank()&&f.phase!="SENDING")EditorStatusNotice(editorStatusCopy(f.phase,suggestionEditorMessage(f),f.frozen!=null,f.pending),f.message,f.phase !in listOf("EDIT","SAVED"),Modifier.testTag("suggestion-status"))
  if(f.phase=="CONFLICT")OutlinedButton(onClick={act{repo.suggestions.fetchConflict(p);review=repo.suggestions.state.value.remote?.let{JSONObject(it.toString())}}},modifier=Modifier.heightIn(min=48.dp).testTag("suggestion-review")){Text("查看建议的修改内容")}
  if(f.phase=="REVIEW_REQUIRED")OutlinedButton(onClick={refused=f.frozen},modifier=Modifier.heightIn(min=48.dp).testTag("suggestion-rejected-review")){Text("查看上次保存结果")}
  if(f.phase!="SAVED"&&(f.canEditDescription||f.canChangeStatus||f.frozen!=null))Button(enabled=!f.leaving&&!f.pending&&!processingNoteBlocked&&!statusBlocked&&f.phase in listOf("EDIT","PENDING")&&(repo.suggestions.valid(f)&&f.hasPermittedEdit||f.frozen!=null),onClick={focus.clearFocus();keyboard?.hide();act{repo.suggestions.submit(p);if(repo.current(p)&&repo.suggestions.state.value.phase=="SAVED")repo.back(p)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("suggestion-save")){Text(when{f.phase=="SENDING"->"正在放好……";f.frozen!=null->"重试保存";f.revision==null->"放进建议箱";f.canChangeStatus&&f.processingNoteChanged&&!f.statusChanged->"保存处理说明";f.canChangeStatus&&f.statusChanged->"保存处理进度";else->"保存补充"})}
  if(f.phase=="SAVED")OutlinedButton(onClick={act{repo.back(p)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("suggestion-done")){Text("返回建议列表")}
 }
 }
 if(notificationTarget)Content(Modifier.fillMaxWidth())
 else SitesFeatureSurface(if(f.revision==null)"留下一个小建议"else"补充建议","关于我们的小空间，想到什么都可以说。",onClose={act{repo.back(p)}},interactive=!f.leaving&&f.phase!="SENDING",tag="suggestion-editor-surface"){
  Content(Modifier.weight(1f,fill=false))
 }
 val localNote=if(f.processingNoteChanged)"\n本机处理说明：${f.processingNote.ifBlank{"已清空"}}"else""
 review?.let{shown->AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("suggestion-review-dialog"),onDismissRequest={review=null},title={Text("查看建议的修改内容")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){SuggestionBusiness(shown,showRevision=true);Text("本次修改：标题：${f.title}\n说明：${f.description}\n状态：${suggestionStatusLabel(f.status)}$localNote");Text("对比内容不会自动保存。确认无误后，还需再次保存。")}},confirmButton={TextButton(onClick={act{repo.suggestions.review(p,shown);review=null}},modifier=Modifier.heightIn(min=48.dp).testTag("suggestion-review-confirm")){Text("已确认，保留本次修改")}},dismissButton={TextButton(onClick={review=null}){Text("暂不处理")}})}
 refused?.let{shown->AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true},onDismissRequest={refused=null},title={Text("核对保存结果")},text={Text("这台设备上的建议\n${f.title}\n${f.description}\n处理进度：${suggestionStatusLabel(f.status)}$localNote\n确认上次没有保存成功后，才能继续修改。")},confirmButton={TextButton(onClick={act{repo.suggestions.reopenRefused(p,shown);refused=null}},modifier=Modifier.heightIn(min=48.dp).testTag("suggestion-rejected-confirm")){Text("核对后继续修改")}},dismissButton={TextButton(onClick={refused=null}){Text("取消")}})}
}

/** Keep read failures and unresolved writes distinct in the primary summary. */
private fun suggestionEditorMessage(f:SuggestionForm):String=when {
 f.phase=="CONFLICT"->"共享建议已发生变化，请先查看最新内容。"
 f.phase=="IDENTITY_CHANGED"->"账号或资料已变化，原操作不会自动提交。"
 f.phase=="EDIT"&&f.message.startsWith("已恢复")->"已恢复这台设备上的草稿。"
 f.phase=="EDIT"&&f.message.startsWith("本机修改保留")->"这台设备上的修改尚未提交。"
 f.phase=="EDIT"&&f.message.startsWith("暂时无法读取共享原文")->"暂时无法加载已共享的建议。"
 f.phase=="EDIT"&&f.message.startsWith("已核对")->"已核对，请检查修改后再保存。"
 else->f.message
}
