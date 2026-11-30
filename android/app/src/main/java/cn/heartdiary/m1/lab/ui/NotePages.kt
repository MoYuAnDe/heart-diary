package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

/** Short status from the existing draft and write result; no persistence promises for pending input. */
internal fun noteStatusCopy(f:NoteForm):String {
 val action=if(f.method=="DELETE")"删除"else if(f.revision==null)"发送"else"保存修改"
 return when(f.phase){
  "SAVED","SENDING"->"" // Confirmed content has its own reading status; the active button shows sending.
  "EDIT"->when{
   f.pending->"正在保存草稿…"
   f.message in listOf("已暂存本机，尚未同步","首页未发送的文字和表情已保留","首页未发送的文字和表情包已保留","本机未完成的修改已保留；请核对后继续")->"草稿已保存"
   f.message.startsWith("已核对：原操作未提交")->"已确认，可以继续编辑草稿。"
   f.message.startsWith("已另存新ID")->"已另存草稿，可以继续编辑。"
   f.message.startsWith("已核对。若仍要删除")->"已核对，请再次确认是否删除。"
   f.message.startsWith("已核对。请再次点击保存")->"已核对，请再次保存修改。"
   else->f.message
  }
  "PENDING"->"${action}结果尚未确认"
  "REVIEW_REQUIRED"->when{
   f.message.startsWith("表情已不可用")||f.message.startsWith("表情包已不可用")->"原表情包已不可用，请核对后重新选择或取消。"
   f.message.startsWith("服务未接受")->"${action}失败，请核对后重试。"
   else->"暂时无法确认${action}是否成功，请先查看当前内容。"
  }
  "DAY_CHANGED"->"这是之前的小纸条，可另写今天的内容。"
  "CONFLICT"->"这张小纸条已被修改，请对比两份内容后再保存。"
  "IDENTITY_CHANGED"->"设备绑定或账号资料已变化，请到草稿箱查看原稿。"
  "FORBIDDEN"->"无权修改这张小纸条。"
  "AUTH_REQUIRED"->"请先验证设备身份，再处理这张小纸条。"
  "REMOTE_DELETED"->"原小纸条已删除。"
  else->f.message
 }
}

private fun noteValue(j:JSONObject,k:String)=j.optString(k).takeUnless{it.isBlank()||it=="null"}?:"未记载"
private fun noteCreated(j:JSONObject):String {
 val raw=j.optString("createdAt").takeUnless{it.isBlank()||it=="null"}?:return "未记载"
 return try{java.time.Instant.parse(raw).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}catch(_:Exception){"时间未记载"}
}
/** A history preview is not evidence that the complete body was displayed. */
internal fun noteHistoryBodyComplete(j:JSONObject):Boolean = j.opt("contentTruncated")==false&&
 j.opt("content") is String&&j.optLong("revision")>0&&j.isNull("deletedAt")&&j.optString("role") in listOf("peng","ping")

internal fun noteHistoryCanEdit(actor:String,today:String,j:JSONObject):Boolean = j.opt("canEdit")==true&&
 j.isNull("deletedAt")&&(actor=="admin"||actor in listOf("peng","ping")&&actor==j.optString("role")&&today.isNotBlank()&&today==j.optString("date"))

/** This is checked only after the explicit button's submit returns, never on entry. */
internal fun noteWriteAcknowledged(before:NoteForm,after:NoteForm,delete:Boolean):Boolean {
 val deleting=delete||before.frozen!=null&&before.method=="DELETE"
 return before.id.isNotBlank()&&before.phase in listOf("EDIT","PENDING")&&
  before.id==after.id&&before.businessDate==after.businessDate&&before.text==after.text&&before.stickerId==after.stickerId&&
  after.phase==(if(deleting)"DELETED"else"SAVED")&&after.method==(if(deleting)"DELETE"else"PUT")&&
  after.revision==(before.revision?:0L)+1L&&after.frozen==null&&!after.pending&&!after.leaving
}

private suspend fun submitNoteAndReturn(repo:DiaryScreenModel,p:PageStamp,delete:Boolean=false){
 val before=repo.notes.state.value
 repo.notes.submit(p,delete,expectedId=before.id)
 val after=repo.notes.state.value;val page=repo.state.value
 if(repo.current(p)&&page.screen==Screen.NOTE_EDITOR&&page.id==before.id&&noteWriteAcknowledged(before,after,delete))repo.back(p)
}
@Composable internal fun NoteSticker(repo:DiaryScreenModel,p:PageStamp,id:String,onContentVisible:(suspend()->Unit)?=null,readIdentity:String="",size:Int=80){
 val page by repo.state.collectAsState()
 val catalogs=page.takeIf{it.stamp?.nonce==p.nonce}?.catalogs
 val option=CatalogReferenceOption(repo,p,catalogs,"sticker",id)
 val asset=option?.let(CatalogRules::asset)?.takeIf(String::isNotBlank)
 if(asset!=null){
  var displayed by remember(p.nonce,asset){mutableStateOf(false)}
  val observed=if(onContentVisible!=null)Modifier.actuallyVisible(repo,p,"note-sticker:$readIdentity:$asset",enabled=displayed){onContentVisible()}else Modifier
  EntryThumbnail(repo,p,asset,null,modifier=Modifier.size(size.dp).then(observed),description="纸条表情包",onDisplayed=if(onContentVisible!=null)({ready->displayed=ready})else null,sticker=true)
 }
 else Text(if(page.catalogs==null&&page.catalogPhase in listOf("IDLE","LOADING"))"正在读取表情包资料…"else if(page.catalogs==null)"表情包资料读取失败，请重试"else"原表情包暂不可用",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
}
@Composable private fun NoteBusiness(repo:DiaryScreenModel,p:PageStamp,j:JSONObject,today:String,act:PageAction){
 val id=j.getString("id");val revision=j.optLong("revision");val text=j.optString("content").takeUnless{it=="null"}.orEmpty()
 var expanded by remember(p.nonce,id,revision,text){mutableStateOf(false)}
 var overflow by remember(p.nonce,id,revision,text){mutableStateOf<Boolean?>(null)}
 val complete=noteHistoryBodyComplete(j)
 val bodyShown=complete&&(expanded||overflow==false)
 val onRead:(suspend()->Unit)?=if(bodyShown)({repo.notifications.contentVisible(p,"small_note",j)})else null
 val author=j.optString("role")
 val role=if(author in listOf("peng","ping"))sitesAuthorName(author)else"作者未知（旧资料未记录）"
 Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
  if(author in listOf("peng","ping"))SitesAuthorAvatar(repo,p,author,32)
  Text(role,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
  val created=noteCreated(j)
  val timestamp=created.removePrefix(noteValue(j,"date")+" ")
  Text(timestamp,style=MaterialTheme.typography.bodySmall,color=DiarySecondary,
   modifier=Modifier.semantics{contentDescription="写于 $created"})
 }
 val hasSticker=!j.isNull("stickerId")&&j.optString("stickerId").isNotBlank()
 if(text.isNotEmpty()||!hasSticker)Text(text.ifEmpty{"无正文"},style=MaterialTheme.typography.bodyLarge,maxLines=if(expanded)Int.MAX_VALUE else 7,overflow=TextOverflow.Ellipsis,
  onTextLayout={if(!expanded)overflow=it.hasVisualOverflow},modifier=Modifier.fillMaxWidth().testTag("note-body-$id")
   .actuallyVisible(repo,p,"note-history:$id:$revision:${text.hashCode()}",enabled=bodyShown&&text.isNotBlank()){onRead?.invoke()})
 if(j.optJSONObject("display")?.optString("phase")=="invalid")Text("旧资料需核对",color=DiaryRose)
 if(hasSticker)NoteSticker(repo,p,j.getString("stickerId"),onContentVisible=onRead,readIdentity="$id:$revision")
 ReceiptStatus(repo,p,"small_note",j,compact=p.scope.accountKey!="admin")
 val canEdit=noteHistoryCanEdit(p.scope.accountKey,today,j)
 if(!complete||expanded||overflow==true||canEdit)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.CenterVertically){
  val more=if(!complete)"查看全文"else if(expanded)"收起"else "展开全文"
  if(!complete||expanded||overflow==true)TextButton(onClick={
   if(complete)expanded=!expanded else act{repo.go(p,Screen.NOTE_EDITOR,id,filter="read")}
  },contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=48.dp).testTag(if(complete)"note-expand-$id"else"note-preview-full-$id")){Text(more)}
  if(canEdit)TextButton(onClick={act{repo.go(p,Screen.NOTE_EDITOR,id,filter="edit")}},contentPadding=PaddingValues(horizontal=8.dp),modifier=Modifier.heightIn(min=48.dp).testTag("note-edit-$id")){Text("编辑")}
 }
}
@Composable private fun NoteReviewVersion(repo:DiaryScreenModel,p:PageStamp,shown:JSONObject,local:NoteForm?=null){
 val role=sitesFeatureRoleName(shown.optString("role"))
 val deleted=!shown.isNull("deletedAt")
 Column(Modifier.fillMaxWidth().testTag(if(local==null)"note-review-synced"else"note-review-local"),verticalArrangement=Arrangement.spacedBy(8.dp)){
  Text(if(local==null)"当前已保存"else"你的修改",style=MaterialTheme.typography.titleMedium)
  Text("$role · ${(local?.businessDate?:shown.optString("date")).ifBlank{"无日期"}}",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  if(deleted)Text(if(local==null)"已删除"else"原纸条已删除，你的草稿仍保留",color=DiaryRose)
  val content=local?.text?:shown.optString("content").takeUnless{shown.isNull("content")}.orEmpty()
  val sticker=local?.stickerId?:shown.optString("stickerId").takeUnless{it=="null"}.orEmpty()
  if(content.isNotBlank()||sticker.isBlank())Text(content.ifBlank{"无正文"},style=MaterialTheme.typography.bodyLarge)
  if(sticker.isNotBlank())NoteSticker(repo,p,sticker)
 }
}
@Composable internal fun NotesPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 val drafts=s.panel?.optJSONArray("drafts");val scroll=rememberScrollState(s.scroll)
 var draftsExpanded by remember(p.nonce){mutableStateOf(false)}
 LaunchedEffect(scroll.value){repo.notes.positionHistory(p,scroll.value)}
 Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal=20.dp).padding(top=8.dp,bottom=24.dp).testTag("notes-screen"),verticalArrangement=Arrangement.spacedBy(8.dp)){
  ReferenceCatalogStatus(repo,p,s,act,"notes-catalog-retry",false)
  if(s.notice.isNotBlank())TextButton(enabled=!s.busy,onClick={act{repo.notes.loadHistory(p,refresh=true)}},modifier=Modifier.heightIn(min=48.dp).testTag("notes-refresh")){Text("重新加载")}
  if(drafts!=null&&drafts.length()>0){
   val urgent=(0 until drafts.length()).count{val f=drafts.getJSONObject(it);!f.isNull("frozen")||f.optString("phase") !in listOf("EDIT","SAVED","DELETED")}
   TextButton(onClick={draftsExpanded=!draftsExpanded},contentPadding=PaddingValues(horizontal=0.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("notes-drafts-summary")){
    Text("草稿 · ${drafts.length()} 份",Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
    DiaryIcon(if(draftsExpanded)"up"else"down",if(draftsExpanded)"收起"else"展开",size=18.dp)
   }
   if(urgent>0)Notice("有 $urgent 项待核对",true,Modifier.testTag("notes-drafts-attention"))
   if(draftsExpanded)for(i in 0 until drafts.length()){val f=drafts.getJSONObject(i);val preview=f.optString("text").ifBlank{if(f.optString("stickerId").isNotBlank())"表情包"else"未填写内容"};Column{TextButton(onClick={act{repo.go(p,Screen.NOTE_EDITOR,f.getString("id"))}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("note-draft-${f.getString("id")}")){Text("${f.optString("businessDate")} · $preview",maxLines=2,overflow=TextOverflow.Ellipsis)};LocalDraftDeleteAction(repo,p,"notes",f.getString("id"),act){repo.go(p,Screen.NOTE_EDITOR,f.getString("id"))}}}
  }
  if(s.rows.isEmpty()&&!s.busy&&s.notice.isBlank()&&s.panel?.has("today")==true)Text("还没有小纸条。",color=DiarySecondary)
  var previousDate:String?=null
  for(j in s.rows)key(j.getString("id")){
   val date=noteValue(j,"date")
   if(date!=previousDate)Text(dateLabel(date),Modifier.padding(top=12.dp,bottom=4.dp),style=MaterialTheme.typography.labelMedium,color=DiarySecondary)
   Column(Modifier.fillMaxWidth().testTag("note-row-${j.getString("id")}").padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
    NoteBusiness(repo,p,j,s.panel?.optString("today").orEmpty(),act)
   }
   HorizontalDivider(color=DiaryDivider)
   previousDate=date
  }
  if(s.panel?.optString("nextCursor")?.let{it.isNotBlank()&&it!="null"}==true)OutlinedButton(enabled=!s.busy,onClick={act{repo.notes.loadHistory(p,more=true)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("notes-more")){Text(if(s.busy)"正在加载…"else"查看全部小纸条")}
  if(s.busy&&s.rows.isEmpty())Text("正在加载小纸条…",style=MaterialTheme.typography.bodySmall)

 }
}
@Composable internal fun NoteEditor(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val page by repo.state.collectAsState()
 val f by repo.notes.state.collectAsState();val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 var picker by remember(p.nonce){mutableStateOf(false)};var deleting by remember(p.nonce){mutableStateOf(false)};var review by remember(p.nonce){mutableStateOf<JSONObject?>(null)};var refused by remember(p.nonce){mutableStateOf(false)}
 fun edit(text:String?=null,stickerId:String?=null){val sequence=repo.notes.editVisible(p,text,stickerId)?:return;act{repo.notes.persistEdit(p,sequence)}}
 val today by repo.notes.today.collectAsState()
 val reading=page.filter=="read"
 val canEdit=repo.notes.canEdit(p,f)&&(f.revision==null||f.remote?.let{noteHistoryCanEdit(p.scope.accountKey,today,it)}==true)
 val editable=!reading&&canEdit&&!f.leaving&&f.frozen==null&&f.phase=="EDIT"
 // A read route displays the confirmed detail, not an unfinished local edit of it.
 val published=f.remote?.takeIf{it.optString("id")==f.id&&it.optLong("revision")>0&&it.isNull("deletedAt")&&(!it.has("contentTruncated")||it.opt("contentTruncated")==false)&&it.opt("content") is String}
 val displayText=if(reading)published?.optString("content").orEmpty()else f.text
 val displaySticker=if(reading)published?.optString("stickerId")?.takeUnless{it=="null"}.orEmpty()else f.stickerId
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(24.dp).testTag("note-editor"),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Text(f.businessDate.takeIf{it.isNotBlank()}?.let(::dateLabel)?:"",color=DiarySecondary)
  if(f.revision!=null){val remote=f.remote;val author=remote?.optString("role")?.takeIf{it.isNotBlank()}?.let{sitesFeatureRoleName(it)}?:"";val created=remote?.let{noteCreated(it)}.orEmpty();val info=listOf(author,created).filter{it.isNotBlank()&&it!="未记载"&&it!="时间未记载"}.joinToString(" · ");if(info.isNotBlank())Text(info,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)}
  val synced=if(reading)published else published?.takeIf{f.revision==it.optLong("revision")&&f.text==it.optString("content").takeUnless{v->v=="null"}.orEmpty()&&f.stickerId==it.optString("stickerId").takeUnless{v->v=="null"}.orEmpty()&&!f.pending&&f.frozen==null&&!f.leaving&&f.phase=="EDIT"}
  val onRead:(suspend()->Unit)?=if(synced!=null&&!editable&&!picker&&!deleting&&review==null&&!refused)({repo.notifications.contentVisible(p,"small_note",synced)})else null
  Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
  if(editable){
   val (input,editInput)=key(f.id){rememberDraftTextField(f.text){edit(text=it)}}
   OutlinedTextField(input,editInput,label={Text("小纸条内容")},minLines=3,maxLines=8,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("note-text"))
   Text("${repo.notes.graphemes(f.text)} / 5000",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  }else if(displayText.isNotEmpty()||displaySticker.isBlank())Text(displayText.ifEmpty{if(reading&&published==null)"暂时无法加载完整内容，请重新打开。"else"无正文"},style=MaterialTheme.typography.bodyLarge,modifier=Modifier.fillMaxWidth().testTag("note-full-text").actuallyVisible(repo,p,"note-text:${f.id}:${synced?.optLong("revision")}:${displayText.hashCode()}",enabled=onRead!=null&&displayText.isNotBlank()){onRead?.invoke()})
  if(displaySticker.isNotBlank())NoteSticker(repo,p,displaySticker,onContentVisible=onRead,readIdentity="${f.id}:${synced?.optLong("revision")}")
  if(displaySticker.isNotBlank())ReferenceCatalogStatus(repo,p,page,act,"note-catalog-retry",false)
  }
  // Never attach the old reading status to text or stickers that have been edited locally.
  val acknowledged=f.takeIf{!reading&&it.phase=="SAVED"&&!it.pending&&it.frozen==null&&it.revision!=null}
  val receiptNote=acknowledged?.let{
   JSONObject().put("id",it.id).put("role",it.remote?.optString("role")?:p.scope.accountKey).put("revision",it.revision)
  }?:synced
  receiptNote?.let{ReceiptStatus(repo,p,"small_note",it,refreshAfterSave=acknowledged!=null,compact=p.scope.accountKey!="admin")}
  if(reading&&canEdit)TextButton(enabled=!f.pending&&!f.leaving,onClick={act{repo.go(p,Screen.NOTE_EDITOR,f.id,filter="edit",push=false)}},modifier=Modifier.heightIn(min=48.dp).testTag("note-edit-${f.id}")){Text("编辑")}
  if(editable)OutlinedButton(onClick={focus.clearFocus();keyboard?.hide();picker=true},shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=48.dp).testTag("note-pick-sticker")){Text(if(f.stickerId.isBlank())"选择表情包"else"更换表情包")}
  val status=noteStatusCopy(f)
  if(status.isNotBlank())EditorStatusNotice(status,f.message,f.phase !in listOf("EDIT","DELETED"),Modifier.testTag("note-status"))
  if(f.phase=="DAY_CHANGED"&&p.scope.accountKey in listOf("peng","ping"))OutlinedButton(onClick={act{repo.go(p,Screen.NOTE_EDITOR,repo.notes.writeToday(p),push=false)}},modifier=Modifier.heightIn(min=48.dp).testTag("note-write-today")){Text("另写今天的小纸条")}
  if(f.phase in listOf("CONFLICT","REMOTE_DELETED"))OutlinedButton(onClick={act{if(f.phase=="CONFLICT")repo.notes.fetchConflict(p);review=repo.notes.state.value.remote?.let{JSONObject(it.toString())}}},modifier=Modifier.heightIn(min=48.dp).testTag("note-review")){Text("对比两份小纸条")}
  if(f.phase=="REVIEW_REQUIRED"&&f.frozen!=null)OutlinedButton(onClick={refused=true},modifier=Modifier.heightIn(min=48.dp).testTag("note-rejected-review")){Text("核对后继续修改")}
  if(!reading&&(canEdit||f.frozen!=null))Button(enabled=!f.leaving&&!f.pending&&(repo.notes.valid(f)||f.frozen!=null)&&f.phase in listOf("EDIT","PENDING"),onClick={focus.clearFocus();keyboard?.hide();act{submitNoteAndReturn(repo,p)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("note-save")){Text(if(f.phase=="SENDING")if(f.method=="DELETE")"删除中…"else if(f.revision==null)"发送中…"else"保存中…"else if(f.frozen!=null)if(f.method=="DELETE")"重试删除"else if(f.revision==null)"重试发送"else"重试保存"else if(f.revision==null)"留下小纸条"else"保存修改")}
  if(editable&&!f.pending&&p.scope.accountKey=="admin"&&f.remote?.optBoolean("canDelete")==true)OutlinedButton(onClick={deleting=true},modifier=Modifier.heightIn(min=48.dp).testTag("note-delete")){Text("删除纸条")}
 }
 if(picker)StickerPickerDialog(repo,p,f.stickerId,"note-sticker",act,onClose={picker=false}){
  edit(stickerId=it)
  picker=false
 }
 if(deleting)AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest={deleting=false},title={Text("删除这张纸条？")},text={Text(f.text+"\n删除后，双方都无法再从历史记录中查看这张纸条。")},confirmButton={TextButton(onClick={deleting=false;act{submitNoteAndReturn(repo,p,true)}},modifier=Modifier.heightIn(min=48.dp).testTag("note-delete-confirm")){Text("确认删除")}},dismissButton={TextButton(onClick={deleting=false}){Text("取消")}})
 if(refused)AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest={refused=false},title={Text("查看上次操作结果")},text={
  Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
   Text("${f.businessDate}\n${f.text}")
   if(f.stickerId.isNotBlank())NoteSticker(repo,p,f.stickerId)
   Text("${f.message}\n请先核对上次操作，确认未完成后才能继续修改。")
  }
 },confirmButton={TextButton(onClick={act{repo.notes.reopenRefused(p,checkNotNull(f.frozen));refused=false}},modifier=Modifier.heightIn(min=48.dp).testTag("note-rejected-confirm")){Text("核对结果")}},dismissButton={TextButton(onClick={refused=false}){Text("取消")}})
 review?.let{shown->val deleted=!shown.isNull("deletedAt");AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest={review=null},title={Text("对比两份小纸条内容")},text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)){NoteReviewVersion(repo,p,shown);HorizontalDivider();NoteReviewVersion(repo,p,shown,f);Text("确认修改后，还需再次保存，对方才能看到。",style=MaterialTheme.typography.bodySmall)}},confirmButton={if((!deleted&&shown.optBoolean("canEdit"))||(deleted&&p.scope.accountKey in listOf("peng","ping")))TextButton(onClick={act{repo.notes.review(p,shown,asNew=deleted)?.let{repo.go(p,Screen.NOTE_EDITOR,it,push=false)};review=null}},modifier=Modifier.heightIn(min=48.dp).testTag("note-review-confirm")){Text(if(deleted)"复制为今天的草稿"else"已核对，准备再次保存")}},dismissButton={TextButton(onClick={review=null}){Text("保留原稿，暂不处理")}})}
}
