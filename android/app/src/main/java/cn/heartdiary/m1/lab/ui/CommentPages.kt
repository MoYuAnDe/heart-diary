package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.relocation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import kotlinx.coroutines.delay
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

private fun commentString(j:JSONObject,k:String)=j.optString(k).takeUnless{it=="null"}.orEmpty()
@Composable private fun commentAuthor(j:JSONObject)=when(val r=commentString(j,"role")){"peng","ping"->sitesAuthorName(r);"admin"->"管理员";else->"我们"}
private fun commentTime(j:JSONObject,key:String="createdAt"):String {val t=commentString(j,key);if(t.isBlank())return "";return try{java.time.Instant.parse(t).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))}catch(_:Exception){""}}
private const val CONFIRM_COMMENT_DELETE="confirm-comment-delete"
private fun ownsComment(p:PageStamp,j:JSONObject)=p.scope.accountKey in listOf("peng","ping")&&commentString(j,"role")==p.scope.accountKey&&j.isNull("deletedAt")

@Composable private fun CommentActions(repo:DiaryScreenModel,p:PageStamp,j:JSONObject,legacy:Boolean,act:PageAction){
 val id=j.getString("id")
 var expanded by remember(p.nonce,id){mutableStateOf(false)}
 Box{
  IconButton(onClick={expanded=true},modifier=Modifier.size(48.dp).testTag("comment-actions-$id")){DiaryIcon("more","留言操作")}
  DropdownMenu(expanded=expanded,onDismissRequest={expanded=false},modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("comment-actions-$id-dialog")){
   if(j.optBoolean("canEdit"))DropdownMenuItem(text={Text("编辑留言")},onClick={expanded=false;act{if(legacy)repo.go(p,Screen.COMMENT_EDITOR,id)else repo.comments.openDetailAction(p,id)}},modifier=Modifier.testTag("comment-edit-$id"))
   if(j.optBoolean("canDelete"))DropdownMenuItem(text={Text("删除留言")},onClick={expanded=false;act{if(legacy)repo.go(p,Screen.COMMENT_EDITOR,id,filter=CONFIRM_COMMENT_DELETE)else repo.comments.openDetailAction(p,id,delete=true)}},modifier=Modifier.testTag("comment-delete-$id"))
  }
 }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun CommentCard(repo:DiaryScreenModel,p:PageStamp,j:JSONObject,selected:Boolean,bringHere:Boolean,legacy:Boolean,act:PageAction,confirmed:Boolean=true){
 val id=j.getString("id")
 val requester=remember(p.nonce,id){BringIntoViewRequester()}
 LaunchedEffect(p.nonce,id,bringHere){if(bringHere){delay(150);requester.bringIntoView()}}
 val route:suspend ()->Unit={repo.go(p,Screen.COMMENT_EDITOR,id)}
 val card=Modifier.fillMaxWidth().bringIntoViewRequester(requester).testTag("comment-row-$id")
 Surface(color=DiaryCanvas,shape=RoundedCornerShape(12.dp),border=if(selected)BorderStroke(1.5.dp,DiaryRose)else null,
  modifier=if(legacy)card.clickable{act(route)}else card){
  Column(Modifier.padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
   val role=commentString(j,"role")
   val time=commentTime(j)
   Row(Modifier.fillMaxWidth().heightIn(min=32.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
    if(role in listOf("peng","ping"))SitesAuthorAvatar(repo,p,role,24)
    Text(commentAuthor(j),modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=DiaryInk)
    if(time.isNotBlank())Text(time,style=MaterialTheme.typography.labelSmall,color=DiaryMeta)
    if((ownsComment(p,j)||legacy&&p.scope.accountKey=="admin")&&(j.optBoolean("canEdit")||j.optBoolean("canDelete"))){
     CommentActions(repo,p,j,legacy,act)
    }
   }
   val onRead:suspend()->Unit={repo.notifications.contentVisible(p,"entry_comment",j)}
   val revision=j.optLong("revision")
   val content=commentString(j,"content")
   if(content.isNotEmpty())Text(content,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.actuallyVisible(repo,p,"comment-text:$id:$revision",enabled=confirmed&&content.isNotBlank()){onRead()})
   CommentReferences(repo,p,commentString(j,"stickerId"),commentString(j,"moodOptionId"),onContentVisible=onRead.takeIf{confirmed},readIdentity="$id:$revision",sites=true)
   ReceiptStatus(repo,p,"entry_comment",j)
   if(legacy&&j.optBoolean("canEdit"))Text("查看或编辑留言",color=DiaryRose,style=MaterialTheme.typography.bodySmall)
  }
 }
}
@OptIn(ExperimentalFoundationApi::class,ExperimentalLayoutApi::class)
@Composable internal fun InlineEntryComments(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction,anchor:BringIntoViewRequester){
 val current by repo.comments.detail.collectAsState()
 val activeForm by repo.comments.state.collectAsState()
 val comments=current.takeIf{it.nonce==p.nonce&&it.entryId==s.id}
 val focus=LocalFocusManager.current
 val keyboard=LocalSoftwareKeyboardController.current
 var picker by remember(p.nonce){mutableStateOf("")}
 LaunchedEffect(p.nonce,s.refreshing){if(!s.refreshing)repo.comments.loadDetail(p,refresh=comments!=null)}
 LaunchedEffect(p.nonce,s.filter){if(s.filter=="inline-comments"){delay(150);anchor.bringIntoView()}}
 Text("留言",style=MaterialTheme.typography.titleMedium,modifier=Modifier.bringIntoViewRequester(anchor).testTag("detail-comments-section"))
 when(comments?.phase){
  null,"LOADING"->Text("正在加载留言…",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  "READY"->if(comments.rows.isEmpty())Text("还没有留言。",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
  "UNAVAILABLE"->Text("暂时无法查看这篇日记的留言。",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
  "FAILED"->TextButton(onClick={act{repo.comments.loadDetail(p,refresh=true)}},modifier=Modifier.heightIn(min=48.dp).testTag("detail-comments-retry")){Text("留言加载失败 · 重新加载")}
 }
 val rows=comments?.rows.orEmpty()
 val selected=s.filter.takeIf{it.startsWith("notification-comment:")}?.removePrefix("notification-comment:")
 val bring=comments?.savedId?:selected
 val targetPage=rows.indexOfFirst{it.optString("id")==bring}.coerceAtLeast(0)/12*12
 var earlier by remember(p.nonce,bring){mutableIntStateOf(0)}
 var later by remember(p.nonce,bring){mutableIntStateOf(0)}
 val first=(targetPage-earlier).coerceAtLeast(0)
 val end=(targetPage+12+later).coerceAtMost(rows.size)
 val shown=rows.subList(first,end)
 if(comments?.savedId!=null&&rows.none{it.optString("id")==comments.savedId})Text("留言已发送",style=MaterialTheme.typography.bodySmall,color=DiarySage,modifier=Modifier.testTag("detail-comment-ack"))
 if(first>0)TextButton(onClick={earlier+=12},modifier=Modifier.heightIn(min=48.dp).testTag("detail-comments-earlier")){Text("查看更早的 $first 条留言")}
 for(row in shown)key(row.getString("id")){
  val id=row.getString("id")
  CommentCard(repo,p,row,id==selected,id==bring,legacy=false,act=act,confirmed=comments?.phase=="READY"&&comments.action==null)
 }
 if(rows.size>end)TextButton(onClick={later+=12},modifier=Modifier.heightIn(min=48.dp).testTag("detail-comments-more")){Text("查看后续的 ${rows.size-end} 条留言")}
 if(shown.any{commentString(it,"stickerId").isNotBlank()||commentString(it,"moodOptionId").isNotBlank()}&&s.catalogPhase!="READY")
  ReferenceCatalogStatus(repo,p,s,act,"detail-comments-catalog-retry",true)
 if(p.scope.accountKey in listOf("peng","ping")){
  if(comments?.draftPhase=="FAILED")TextButton(onClick={act{repo.comments.loadDetail(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("detail-comment-draft-retry")){Text("留言草稿加载失败 · 重新加载")}
  val f=comments?.action?.composer?:activeForm
  if(comments?.draftPhase=="READY"&&f.entryId==s.id){
   val modal=comments.action!=null
   val editable=repo.comments.canEdit(p,f)&&f.phase=="EDIT"&&f.frozen==null&&!f.leaving&&comments.phase!="UNAVAILABLE"
   fun edit(text:String?=null,sticker:String?=null,mood:String?=null){
    if(modal)return
    val n=repo.comments.editVisible(p,text,sticker,mood)?:return
    act{repo.comments.persistEdit(p,n)}
   }
   val (input,editInput)=key(f.id){rememberDraftTextField(f.text){edit(text=it)}}
   OutlinedTextField(input,editInput,enabled=!modal&&editable,placeholder={Text("留句话…")},minLines=2,maxLines=5,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("detail-comment-text"))
   CommentReferences(repo,p,f.stickerId,f.moodOptionId,sites=true)
   if(repo.comments.codePoints(f.text)>200)Text("留言最多 200 字",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
   if(f.phase!="EDIT")Text(when(f.phase){"SENDING"->"发送中…";"PENDING"->"发送结果待确认";"REVIEW_REQUIRED"->"发送失败，请查看结果";else->"这条留言的结果需要确认"},modifier=Modifier.testTag("detail-comment-status"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
   FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp,Alignment.End)){
    if(editable){
     TextButton(enabled=!modal,onClick={focus.clearFocus();keyboard?.hide();picker="stickers";if(s.catalogPhase=="IDLE")act{repo.refreshCatalogs(p,announce=false)}},modifier=Modifier.heightIn(min=48.dp).testTag("detail-comment-sticker")){Text("表情包")}
     TextButton(enabled=!modal,onClick={focus.clearFocus();keyboard?.hide();picker="moods";if(s.catalogPhase=="IDLE")act{repo.refreshCatalogs(p,announce=false)}},modifier=Modifier.heightIn(min=48.dp).testTag("detail-comment-mood")){Text("心情")}
    }
    if(f.phase in listOf("EDIT","PENDING","SENDING"))Button(enabled=!modal&&!f.leaving&&comments.phase!="UNAVAILABLE"&&(editable&&repo.comments.valid(f)||f.phase=="PENDING"&&f.frozen!=null),shape=RoundedCornerShape(12.dp),onClick={focus.clearFocus();keyboard?.hide();act{repo.comments.submitDetail(p,f.id)}},modifier=Modifier.heightIn(min=48.dp).testTag("detail-comment-save")){
     Text(if(f.phase=="PENDING")"重试发送"else if(f.phase=="SENDING")"发送中…"else"发送留言")
    }
    else if(f.phase!="SAVED"&&f.id.isNotBlank())TextButton(enabled=!modal,onClick={act{repo.go(p,Screen.COMMENT_EDITOR,f.id)}},modifier=Modifier.heightIn(min=48.dp).testTag("detail-comment-review")){Text("核对留言")}
   }
   if(picker.isNotEmpty())CommentPicker(repo,p,s,act,picker,if(picker=="stickers")f.stickerId else f.moodOptionId,onClose={picker=""}){value->
    if(picker=="stickers")edit(sticker=value)else edit(mood=value)
    picker=""
   }
  }
 }
 comments?.action?.takeIf{it.id==activeForm.id&&activeForm.entryId==s.id}?.let{action->
  key(action.id){CommentEditPanel(repo,p,s,activeForm,act,requestedDelete=action.delete,editingExisting=true,
   onClose={act{repo.comments.closeDetailAction(p,action.id)}},
   onSubmit={delete->act{repo.comments.submitDetailAction(p,action.id,delete)}})}
 }
}
@Composable internal fun CommentReferences(repo:DiaryScreenModel,p:PageStamp,sticker:String,mood:String,onContentVisible:(suspend()->Unit)?=null,readIdentity:String="",compact:Boolean=false,sites:Boolean=false){
 val page by repo.state.collectAsState()
 val catalogs=page.takeIf{it.stamp?.nonce==p.nonce}?.catalogs
 if(sticker.isNotBlank()){
  val j=CatalogReferenceOption(repo,p,catalogs,"sticker",sticker);val asset=j?.let(CatalogRules::asset)
  if(!asset.isNullOrBlank()){
   var displayed by remember(p.nonce,asset){mutableStateOf(false)}
   val observed=if(onContentVisible!=null)Modifier.actuallyVisible(repo,p,"comment-sticker:$readIdentity:$asset",enabled=displayed){onContentVisible()}else Modifier
   EntryThumbnail(repo,p,asset,null,modifier=Modifier.size(if(compact)36.dp else if(sites)112.dp else 88.dp).then(observed),description="留言表情包",onDisplayed=if(onContentVisible!=null)({ready->displayed=ready})else null,sticker=true,contentScale=if(compact)ContentScale.Inside else ContentScale.Fit)
  }else Text(if(catalogs==null&&page.catalogPhase in listOf("IDLE","LOADING"))"表情包加载中…"else if(catalogs==null)"表情包加载失败"else"表情包暂不可用",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
 }
 if(mood.isNotBlank()){
  val label=CatalogReferenceOption(repo,p,catalogs,"mood",mood)?.optString("label")?.takeUnless{it.isBlank()||it=="null"}
  val observed=if(onContentVisible!=null&&label!=null)Modifier.actuallyVisible(repo,p,"comment-mood:$readIdentity:$mood"){onContentVisible()}else Modifier
  val copy=label?:if(catalogs==null&&page.catalogPhase in listOf("IDLE","LOADING"))"加载中…"else if(catalogs==null)"心情加载失败"else"心情暂缺"
  if(sites)Surface(color=DiarySageSoft,shape=RoundedCornerShape(50),modifier=observed){Text(copy,Modifier.padding(horizontal=10.dp,vertical=4.dp),color=DiarySage,style=MaterialTheme.typography.labelSmall)}
  else Text("心情："+copy,modifier=observed,color=DiarySage,style=if(compact)MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
 }
}
@Composable private fun CommentVersion(repo:DiaryScreenModel,p:PageStamp,j:JSONObject,local:CommentForm?=null){
 Column(Modifier.fillMaxWidth().testTag(if(local==null)"comment-review-synced"else"comment-review-local"),verticalArrangement=Arrangement.spacedBy(6.dp)){
  Text(if(local==null)"已保存的留言"else"我的修改",style=MaterialTheme.typography.titleMedium)
  if(local==null){
   val t=commentTime(j,if(commentString(j,"updatedAt").isNotBlank())"updatedAt"else"createdAt")
   Text(listOf(commentAuthor(j),t).filter{it.isNotBlank()}.joinToString(" · "),style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  }
  if(!j.isNull("deletedAt"))Text("已删除",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
  val body=local?.text?:commentString(j,"content")
  if(body.isNotBlank())Text(body,style=MaterialTheme.typography.bodyLarge)
  CommentReferences(repo,p,local?.stickerId?:commentString(j,"stickerId"),local?.moodOptionId?:commentString(j,"moodOptionId"),sites=true)
 }
}
@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun CommentsPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).testTag("comments-screen"),verticalArrangement=Arrangement.spacedBy(12.dp)){
  if(s.id==null)Text("这台设备上的留言草稿与待处理内容",style=MaterialTheme.typography.titleMedium)
  if(s.id!=null){Row{if(p.scope.accountKey in listOf("peng","ping"))Button(onClick={act{repo.go(p,Screen.COMMENT_EDITOR,repo.comments.create(p))}},modifier=Modifier.heightIn(min=48.dp).testTag("comment-new")){Text("写留言")};if(s.notice.isNotBlank())TextButton(onClick={act{repo.comments.loadList(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("comments-refresh")){Text("重新加载")}}}
  if(s.id!=null)ReferenceCatalogStatus(repo,p,s,act,"comments-catalog-retry",true)
  val drafts=s.panel?.optJSONArray("drafts")
  if(drafts!=null&&drafts.length()>0){Text("本机留言草稿（尚未同步）",style=MaterialTheme.typography.titleMedium);for(i in 0 until drafts.length()){val f=drafts.getJSONObject(i);Column{TextButton(onClick={act{repo.go(p,Screen.COMMENT_EDITOR,f.getString("id"))}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("comment-draft-${f.getString("id")}")){Column{Text(f.optString("text").ifBlank{"没有文字内容"},maxLines=2);Text(when(f.optString("phase")){"EDIT"->"尚未发送";"PENDING","SENDING"->"发送结果暂未确认";"CONFLICT","REMOTE_DELETED"->"已发送的留言需要确认";"PARENT_DELETED"->"原日记已删除";else->"需核对"},style=MaterialTheme.typography.bodySmall)}};LocalDraftDeleteAction(repo,p,"comments",f.getString("id"),act){repo.go(p,Screen.COMMENT_EDITOR,f.getString("id"))}}}}
  if(s.id!=null&&s.rows.isEmpty()){
   if(s.busy)Text("正在加载留言…",color=DiarySecondary)
   else if(s.notice.isBlank())Text("还没有留言。",color=DiarySecondary)
  }
  for(j in s.rows)key(j.getString("id")){
   val selected=s.filter=="notification-comment:${j.getString("id")}"
   CommentCard(repo,p,j,selected,selected,legacy=true,act=act)
  }
 }
}
@Composable internal fun CommentEditor(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val page by repo.state.collectAsState()
 val f by repo.comments.state.collectAsState()
 if(page.stamp?.nonce!=p.nonce||page.id!=f.id)return
 val editingExisting=remember(p.nonce,f.id){f.revision!=null}
 val onClose:()->Unit={act{repo.back(p)}}
 if(f.phase !in listOf("SAVED","DELETED")&&(repo.comments.canEdit(p,f)||f.frozen!=null)){
  CommentEditPanel(repo,p,page,f,act,requestedDelete=page.filter==CONFIRM_COMMENT_DELETE,editingExisting=editingExisting,
   onClose=onClose,onSubmit={delete->act{
    repo.comments.submit(p,delete=delete,expectedId=f.id)
    if(editingExisting&&repo.current(p)&&repo.comments.state.value.phase in listOf("SAVED","DELETED"))repo.back(p)
   }})
 }else ReadOnlyComment(repo,p,page,f,act,onClose)
}

@Composable private fun ReadOnlyComment(repo:DiaryScreenModel,p:PageStamp,page:DiaryPage,f:CommentForm,act:PageAction,onClose:()->Unit){
 val parent=page.entry?.takeIf{page.commentParentPhase=="READY"&&it.optString("id")==f.entryId}
 val denied=page.commentParentPhase in listOf("FORBIDDEN","NOT_FOUND","AUTH_REQUIRED","CHANGED")
 val synced=f.remote?.takeIf{f.phase=="EDIT"&&f.revision==it.optLong("revision")&&f.text==commentString(it,"content")&&
  f.stickerId==commentString(it,"stickerId")&&f.moodOptionId==commentString(it,"moodOptionId")&&parent!=null}
 val onRead:(suspend()->Unit)?=if(synced!=null)({repo.notifications.contentVisible(p,"entry_comment",synced)})else null
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).testTag("comment-editor"),verticalArrangement=Arrangement.spacedBy(12.dp)){
  if(denied&&f.remote!=null)Text("暂时无法读取原日记，因此无法显示已同步的留言。",modifier=Modifier.testTag("comment-protected-content"),color=DiarySecondary)
  else {
   f.remote?.let{Text(commentAuthor(it)+" · "+commentTime(it),style=MaterialTheme.typography.bodySmall,color=DiarySecondary)}
   Text(f.text,modifier=Modifier.testTag("comment-full-text").actuallyVisible(repo,p,"comment-read:${f.id}:${f.revision}",enabled=onRead!=null&&f.text.isNotBlank()){onRead?.invoke()})
   CommentReferences(repo,p,f.stickerId,f.moodOptionId,onContentVisible=onRead,readIdentity="${f.id}:${f.revision}")
   if(f.stickerId.isNotBlank()||f.moodOptionId.isNotBlank())ReferenceCatalogStatus(repo,p,page,act,"comment-catalog-retry",true)
   if(parent!=null)f.remote?.let{ReceiptStatus(repo,p,"entry_comment",it)}
  }
  if(parent==null&&f.remote!=null&&page.commentParentPhase !in listOf("IDLE","LOADING"))
   TextButton(onClick={act{repo.refreshCommentParent(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("comment-parent-retry")){Text("重新加载日记")}
  if(f.phase in listOf("SAVED","DELETED"))Text(if(f.phase=="DELETED")"已删除留言"else"留言已发送",color=DiarySage)
  TextButton(onClick=onClose,modifier=Modifier.heightIn(min=48.dp).testTag("comment-done")){Text("返回")}
 }
}

@Composable internal fun CommentEditPanel(repo:DiaryScreenModel,p:PageStamp,page:DiaryPage,f:CommentForm,act:PageAction,
 requestedDelete:Boolean,editingExisting:Boolean,onClose:()->Unit,onSubmit:(Boolean)->Unit,comments:CommentsRepository=repo.comments){
 val focus=LocalFocusManager.current
 val keyboard=LocalSoftwareKeyboardController.current
 var picker by remember(p.nonce,f.id){mutableStateOf("")}
 var review by remember(p.nonce,f.id){mutableStateOf<JSONObject?>(null)}
 var refused by remember(p.nonce,f.id){mutableStateOf(false)}
 var checking by remember(p.nonce,f.id){mutableStateOf(false)}
 var merging by remember(p.nonce,f.id){mutableStateOf(false)}
 val mayEdit=comments.canEdit(p,f)
 val editable=mayEdit&&f.frozen==null&&f.phase=="EDIT"&&!f.leaving
 val deleting=f.method=="DELETE"||requestedDelete&&f.frozen==null
 val sending=f.phase=="SENDING"
 val recovery=f.frozen!=null&&!sending
 val canClose=!sending&&!f.leaving
 val close:()->Unit={if(canClose){focus.clearFocus();keyboard?.hide();onClose()}}
 val submit:(Boolean)->Unit={delete->focus.clearFocus();keyboard?.hide();onSubmit(delete)}
 fun edit(text:String?=null,sticker:String?=null,mood:String?=null){
  val n=comments.editVisible(p,text,sticker,mood)?:return
  act{comments.persistEdit(p,n)}
 }
 fun choose(kind:String){
  focus.clearFocus();keyboard?.hide();picker=kind
  if(page.catalogPhase=="IDLE")act{repo.refreshCatalogs(p,announce=false)}
 }
 fun checkOriginal(){
  if(checking)return
  checking=true
  act{try{
   comments.verifyOriginal(p)
   val checked=comments.state.value
   if(checked.id==f.id&&checked.checked&&checked.phase=="CONFLICT")review=checked.remote
  }finally{checking=false}}
 }
 val showDeleteConfirmation=requestedDelete&&editable&&!f.pending&&f.remote?.optBoolean("canDelete")==true
 val dialogTag=Modifier.semantics{testTagsAsResourceId=true}
 if(showDeleteConfirmation)AlertDialog(modifier=dialogTag.testTag("comment-delete-dialog"),onDismissRequest=close,
  title={Text("删除这条留言？")},
  text={Text("删除后，双方都无法再查看这条留言，且无法恢复。即使恢复日记，也不会恢复留言。")},
  confirmButton={TextButton(onClick={submit(true)},modifier=Modifier.heightIn(min=48.dp).testTag("comment-delete-confirm")){Text("确认删除")}},
  dismissButton={TextButton(onClick=close,modifier=Modifier.heightIn(min=48.dp).testTag("comment-done")){Text("取消")}})
 else AlertDialog(
  modifier=dialogTag.imePadding().testTag("comment-edit-dialog"),onDismissRequest=close,
  properties=DialogProperties(dismissOnBackPress=canClose,dismissOnClickOutside=canClose,decorFitsSystemWindows=false),
  title={Text(if(recovery)"核对留言保存结果"else if(deleting)"删除留言"else if(editingExisting)"编辑留言"else"写留言")},
  text={Column(Modifier.fillMaxWidth().heightIn(max=340.dp).verticalScroll(rememberScrollState()).testTag("comment-edit-panel"),verticalArrangement=Arrangement.spacedBy(6.dp)){
   if(!deleting){
    if(editable&&merging)f.remote?.let{CommentVersion(repo,p,it)}
    val (editInput,onEditInput)=key(f.id){rememberDraftTextField(f.text){edit(text=it)}}
    OutlinedTextField(editInput,onEditInput,enabled=editable,label={Text(if(recovery)"我的草稿"else"留言内容")},minLines=2,maxLines=5,
     shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("comment-text"))
    val count=comments.codePoints(f.text)
    Text("$count / 200",style=MaterialTheme.typography.bodySmall,color=if(count>200)MaterialTheme.colorScheme.error else DiarySecondary)
    if(f.stickerId.isNotBlank()||f.moodOptionId.isNotBlank()){
     Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
      CommentReferences(repo,p,f.stickerId,f.moodOptionId,compact=true,sites=true)
     }
    }
    if(editable)Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
     TextButton(onClick={choose("stickers")},modifier=Modifier.heightIn(min=48.dp).testTag("comment-pick-sticker")){Text("表情包")}
     TextButton(onClick={choose("moods")},modifier=Modifier.heightIn(min=48.dp).testTag("comment-pick-mood")){Text("心情")}
    }
   }
   if(f.message==COMMENT_DRAFT_SAVE_FAILED||f.phase !in listOf("EDIT","SENDING","SAVED","DELETED"))Text(
    if(recovery||f.message==COMMENT_DRAFT_SAVE_FAILED)f.message else editorStatusCopy(f.phase,f.message,f.frozen!=null,f.pending,deleting,actionLabel=if(!deleting&&!editingExisting)"发送"else null),
    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("comment-status"))
   if(f.message==COMMENT_DRAFT_SAVE_FAILED&&f.frozen==null&&f.pending)
    TextButton(onClick={act{comments.retryEditPersistence(p,f.id)}},modifier=Modifier.heightIn(min=48.dp)){Text("重试保存草稿")}
   if(f.phase=="EDIT"&&requestedDelete&&!showDeleteConfirmation&&!f.pending)
    Text("暂时无法删除这条留言。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
   if(recovery&&f.phase=="CONFLICT")TextButton(onClick={if(f.checked)review=f.remote else checkOriginal()},enabled=!checking,modifier=Modifier.heightIn(min=48.dp).testTag("comment-review")){Text("对比两份留言")}
   if(recovery&&f.checked&&f.phase=="REVIEW_REQUIRED")TextButton(onClick={refused=true},modifier=Modifier.heightIn(min=48.dp).testTag("comment-rejected-review")){Text("继续修改")}
  }},
  confirmButton={
   if(recovery&&!(f.phase=="PENDING"&&f.checked))TextButton(onClick=::checkOriginal,enabled=!checking&&!f.leaving,
    modifier=Modifier.heightIn(min=48.dp).testTag("comment-check-original")){Text(if(checking)"正在核对…"else"核对结果")}
   else if(sending||(!deleting&&editable)||f.phase=="PENDING"&&f.frozen!=null)
    TextButton(enabled=!f.pending&&!f.leaving&&!sending&&(f.frozen!=null||comments.valid(f)),onClick={submit(false)},
     modifier=Modifier.heightIn(min=48.dp).testTag("comment-save")){
     Text(when{sending->if(deleting)"删除中…"else if(editingExisting)"保存中…"else"发送中…"
      f.frozen!=null->"重试"
      editingExisting->"保存";else->"发送留言"})
    }
  },
  dismissButton={TextButton(enabled=canClose,onClick=close,modifier=Modifier.heightIn(min=48.dp).testTag("comment-done")){Text(if(recovery)"稍后处理"else"取消")}}
 )
 if(picker.isNotEmpty())CommentPicker(repo,p,page,act,picker,if(picker=="stickers")f.stickerId else f.moodOptionId,onClose={picker=""}){value->
  if(picker=="stickers")edit(sticker=value)else edit(mood=value)
  picker=""
 }
 if(refused)AlertDialog(modifier=dialogTag.testTag("review-dialog"),onDismissRequest={refused=false},title={Text("核对这次操作")},
  text={Text("请先确认上次发送是否成功，再继续修改。")},
  confirmButton={TextButton(onClick={act{comments.reopenRefused(p,checkNotNull(f.frozen));refused=false}},modifier=Modifier.testTag("comment-rejected-confirm")){Text("确认结果")}},
  dismissButton={TextButton(onClick={refused=false}){Text("取消")}})
 review?.let{shown->
  val canChoose=shown.isNull("deletedAt")&&shown.optBoolean("canEdit")
  fun chooseVersion(useServer:Boolean=false,merge:Boolean=false){
   if(checking)return
   checking=true
   act{try{val accepted=comments.review(p,shown,useServer);review=null;if(accepted){merging=merge;if(useServer)onClose()}}finally{checking=false}}
  }
  AlertDialog(modifier=dialogTag.testTag("review-dialog"),onDismissRequest={review=null},title={Text("对比两份留言")},
  text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
   val differences=listOfNotNull("文字".takeIf{f.text!=commentString(shown,"content")},
    "心情".takeIf{f.moodOptionId!=commentString(shown,"moodOptionId")},"表情包".takeIf{f.stickerId!=commentString(shown,"stickerId")})
   if(differences.isNotEmpty())Text("差异项：${differences.joinToString("、")}",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
   CommentVersion(repo,p,shown);HorizontalDivider(color=DiaryDivider);CommentVersion(repo,p,shown,f)
   if(canChoose){
    OutlinedButton(onClick={chooseVersion(useServer=true)},enabled=!checking,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).testTag("comment-review-use-server")){Text("使用已保存版本")}
    OutlinedButton(onClick={chooseVersion(merge=true)},enabled=!checking,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).testTag("comment-review-merge")){Text("对照并手动合并")}
   }
  }},
  confirmButton={if(canChoose)TextButton(onClick={chooseVersion()},enabled=!checking,modifier=Modifier.heightIn(min=48.dp).testTag("comment-review-confirm")){Text("保留我的修改")}},
  dismissButton={TextButton(onClick={review=null},modifier=Modifier.testTag("comment-review-dismiss")){Text("稍后处理")}})}
}

@Composable private fun CommentPicker(repo:DiaryScreenModel,p:PageStamp,page:DiaryPage,act:PageAction,picker:String,selectedId:String,onClose:()->Unit,onPick:(String)->Unit){
 if(picker=="stickers"){
  StickerPickerDialog(repo,p,selectedId,"comment-sticker",act,onClose,onPick)
  return
 }
 MoodPickerDialog(repo,p,page,act,selectedId,"comment-mood",onClose,onPick)
}

@Composable internal fun MoodPickerDialog(repo:DiaryScreenModel,p:PageStamp,page:DiaryPage,act:PageAction,selectedId:String,tagPrefix:String,onClose:()->Unit,onPick:(String)->Unit){
 val catalog=page.takeIf{it.stamp?.nonce==p.nonce}?.catalogs
 val options=remember(catalog){CatalogRules.rows(catalog,"mood").filter{CatalogRules.selectable(it,"mood")}}
 val labelStyle=MaterialTheme.typography.bodyMedium
 val measurer=rememberTextMeasurer()
 val density=LocalDensity.current
 val gap=6.dp
 AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest=onClose,title={Text("选择心情")},text={
  BoxWithConstraints(Modifier.fillMaxWidth()){
   // Use one height for every mood cell, allowing the longest label to wrap at the current font size.
   val cellHeight=with(density){
    val innerWidth=((constraints.maxWidth-2*gap.roundToPx())/3-8.dp.roundToPx()).coerceAtLeast(1)
    val textHeight=options.maxOfOrNull{measurer.measure(it.optString("label"),labelStyle,constraints=Constraints(maxWidth=innerWidth)).size.height}?:0
    maxOf(48.dp,textHeight.toDp()+12.dp)
   }
   LazyVerticalGrid(columns=GridCells.Fixed(3),modifier=Modifier.fillMaxWidth().heightIn(max=380.dp).selectableGroup().testTag("$tagPrefix-grid"),
    horizontalArrangement=Arrangement.spacedBy(gap),verticalArrangement=Arrangement.spacedBy(gap)){
    item(span={GridItemSpan(maxLineSpan)}){Column{
     TextButton(onClick={onPick("")},modifier=Modifier.heightIn(min=48.dp).testTag("$tagPrefix-none")){Text("不选择")}
     CatalogPickerStatus(repo,p,"moods",act=act)
    }}
    items(options,key={it.getString("id")}){j->
     val id=j.getString("id")
     val label=j.optString("label")
     val selected=id==selectedId
     Surface(shape=RoundedCornerShape(12.dp),color=if(selected)DiarySageSoft else DiaryPaper,
      border=BorderStroke(if(selected)2.dp else 1.dp,if(selected)DiarySage else MaterialTheme.colorScheme.outline),
      modifier=Modifier.height(cellHeight).testTag("$tagPrefix-$id").selectable(selected=selected,role=Role.RadioButton,onClick={onPick(id)})){
      Box(Modifier.fillMaxSize().padding(horizontal=4.dp,vertical=6.dp),contentAlignment=Alignment.Center){
       Text(label,style=labelStyle,textAlign=TextAlign.Center)
      }
     }
    }
   }
  }
 },confirmButton={TextButton(onClick=onClose){Text("取消")}})
}
