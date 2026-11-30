package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.AlbumComment
import cn.heartdiary.m1.lab.data.AlbumCommentsView
import cn.heartdiary.m1.lab.data.AlbumPhotoComments
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.data.PageStamp
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val albumCommentTimeFormat=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun AlbumCommentSection(
 repo:DiaryScreenModel,p:PageStamp,photoId:String,profiles:Map<String,JSONObject>,act:PageAction
){
 // Popups and dialogs must never stay visible over the private app-lock gate.
 if(p.scope.accountKey !in listOf("peng","ping")||!LocalPrivateUiVisible.current)return
 val comments=remember(p.nonce,photoId){repo.album.comments.forPhoto(p,photoId)}
 val v by comments.view.collectAsState()
 val generation by repo.album.comments.refreshes.collectAsState()
 val focus=LocalFocusManager.current
 val keyboard=LocalSoftwareKeyboardController.current
 var delete by remember(p.nonce,photoId){mutableStateOf<AlbumComment?>(null)}
 var writingNew by rememberSaveable(p.nonce,photoId){mutableStateOf(false)}
 var editId by rememberSaveable(p.nonce,photoId){mutableStateOf<String?>(null)}
 var mergeWith by remember(p.nonce,photoId){mutableStateOf<AlbumComment?>(null)}
 val composer=remember(p.nonce,photoId){BringIntoViewRequester()}
 val draft=v.draft
 val editing=draft.revision!=null&&draft.method!="DELETE"
 val editorOpen=editing&&editId==draft.id
 val newOpen=writingNew&&!editing&&draft.method!="DELETE"
 LaunchedEffect(p.nonce,photoId,generation){comments.load(p,generation=generation)}
 LaunchedEffect(newOpen){if(newOpen)composer.bringIntoView()}
 LaunchedEffect(draft.id){if(!editing&&draft.frozen==null&&draft.text.isEmpty())writingNew=false}

 fun dismissEditor(){
  if(v.writing)return
  focus.clearFocus()
  keyboard?.hide()
  mergeWith=null
  if(draft.frozen==null)act{comments.cancelEdit(p);editId=null}else editId=null
 }
 fun send(){
  focus.clearFocus();keyboard?.hide()
  act{comments.submit(p)}
 }

 Column(Modifier.fillMaxWidth().testTag("album-comments-$photoId"),verticalArrangement=Arrangement.spacedBy(8.dp)){
  HorizontalDivider(color=DiaryDivider)
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   Text("留言",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
   if(!newOpen&&!editorOpen&&(v.canCompose&&draft.frozen==null||draft.method=="POST"&&draft.text.isNotBlank()||editing)){
    TextButton(onClick={if(editing)editId=draft.id else writingNew=true},
     enabled=!v.writing&&!v.leaving,modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-open-$photoId")){
     Text(if(editing)"继续编辑" else if(draft.text.isNotBlank())"继续留言" else "写留言")
    }
   }
  }
  when(v.phase){
   "LOADING"->Text("正在加载留言…",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   "REFRESHING"->Text("正在刷新留言…",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   "READY"->if(v.rows.isEmpty())Text("还没有留言。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   "FAILED","UNAVAILABLE"->Row(verticalAlignment=Alignment.CenterVertically){
    val failed=v.phase=="FAILED"
    Text(if(failed)"暂时无法加载留言。"else"暂时无法查看这张照片的留言。",
     style=MaterialTheme.typography.bodySmall,color=DiarySecondary,
     modifier=Modifier.weight(1f).testTag("album-comments-"+(if(failed)"failed" else "unavailable")+"-$photoId"))
    TextButton(onClick={act{comments.load(p,refresh=true)}},enabled=!v.loading,
     modifier=Modifier.heightIn(min=48.dp).testTag("album-comments-refresh-$photoId")){Text("重试")}
   }
  }
  if(!newOpen&&!editorOpen){
   AlbumCommentStatus(v,photoId)
   if(draft.frozen!=null)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
    AlbumCommentRecovery(comments,p,v,photoId,act)
   }
  }
  for(row in v.rows.ifEmpty{listOfNotNull(comments.fallbackCaption(p))})key(row.id){
   AlbumCommentCard(repo,p,profiles,row,v.canManage,
    onEdit={act{comments.startEdit(p,row);if(comments.view.value.draft.id==row.id)editId=row.id}},
    onDelete={delete=row})
  }

  if(newOpen&&v.draftReady){
   Column(Modifier.fillMaxWidth().bringIntoViewRequester(composer),verticalArrangement=Arrangement.spacedBy(6.dp)){
    AlbumCommentInput(comments,p,v,photoId,act)
    AlbumCommentStatus(v,photoId)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){
     TextButton(onClick={focus.clearFocus();keyboard?.hide();writingNew=false},
      enabled=!v.writing,modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-cancel-$photoId")){Text("取消")}
     if(draft.frozen!=null)AlbumCommentRecovery(comments,p,v,photoId,act)
     else Button(onClick=::send,enabled=v.canEditText&&comments.valid(draft),
      modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-send-$photoId")){Text(if(v.writing)"发送中…"else"发送")}
    }
   }
  }
 }

 if(editorOpen)AlertDialog(
  onDismissRequest=::dismissEditor,
  title={Text(if(draft.frozen==null)"编辑留言"else"确认留言结果")},
  text={Column(Modifier.fillMaxWidth().heightIn(max=340.dp).verticalScroll(rememberScrollState()),
   verticalArrangement=Arrangement.spacedBy(8.dp)){
   mergeWith?.takeIf{it.id==draft.id&&draft.frozen==null}?.let{Text("已保存的留言",style=MaterialTheme.typography.labelMedium,color=DiaryMeta);Text(it.content)}
   AlbumCommentInput(comments,p,v,photoId,act)
   AlbumCommentStatus(v,photoId)
   if(draft.frozen!=null)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
    AlbumCommentRecovery(comments,p,v,photoId,act)
   }
  }},
  confirmButton={
   if(draft.frozen==null)TextButton(onClick=::send,enabled=v.canEditText&&comments.valid(draft),
    modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-save-$photoId")){Text(if(v.writing)"保存中…"else"保存")}
  },
  dismissButton={TextButton(onClick=::dismissEditor,enabled=!v.writing,modifier=Modifier.heightIn(min=48.dp)
   .testTag("album-comment-cancel-edit-$photoId")){Text(if(draft.frozen==null)"取消"else"关闭")}},
  modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("album-comment-editor-$photoId-dialog")
 )

 delete?.let{shown->
  AlertDialog(onDismissRequest={delete=null},title={Text("删除这条留言？")},text={Text("删除后无法撤销。")},
   confirmButton={TextButton(onClick={delete=null;act{comments.submit(p,shown)}},
    colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),
    modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-delete-confirm-$photoId")){Text("确认删除")}},
   dismissButton={TextButton(onClick={delete=null},modifier=Modifier.heightIn(min=48.dp)){Text("取消")}},
   modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("album-comment-delete-$photoId-dialog"))
 }
 v.review?.let{shown->
  fun chooseVersion(useServer:Boolean=false,merge:Boolean=false){
   act{if(comments.acceptReview(p,shown,useServer)){
    mergeWith=shown.takeIf{merge};editId=shown.id.takeUnless{useServer}
   }}
  }
  AlertDialog(onDismissRequest={comments.dismissReview(p)},title={Text("对比两份留言")},text={
   Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
    Text("已保存的留言",style=MaterialTheme.typography.titleSmall);Text(shown.content)
    runCatching{albumCommentTimeFormat.format(Instant.parse(shown.updatedAt.ifBlank{shown.createdAt}))}.getOrNull()?.let{Text(it,style=MaterialTheme.typography.labelSmall,color=DiaryMeta)}
    HorizontalDivider(color=DiaryDivider)
    Text("我的草稿",style=MaterialTheme.typography.titleSmall);Text(draft.text)
    OutlinedButton(onClick={chooseVersion(useServer=true)},shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("album-comment-use-server-$photoId")){Text("使用已保存版本")}
    OutlinedButton(onClick={chooseVersion(merge=true)},shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("album-comment-merge-$photoId")){Text("对照并手动合并")}
   }
  },confirmButton={TextButton(onClick={chooseVersion()},
   modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-accept-review-$photoId")){Text("保留我的修改")}},
   dismissButton={TextButton(onClick={comments.dismissReview(p)},modifier=Modifier.heightIn(min=48.dp)){Text("稍后处理")}},
   modifier=Modifier.semantics{testTagsAsResourceId=true})
 }
}

@Composable private fun AlbumCommentInput(comments:AlbumPhotoComments,p:PageStamp,v:AlbumCommentsView,photoId:String,act:PageAction){
 val count=comments.codePoints(v.draft.text)
 val (input,editInput)=key(v.draft.id){rememberDraftTextField(v.draft.text){text->comments.editVisible(p,text)?.let{sequence->act{comments.persistEdit(p,sequence)}}}}
 OutlinedTextField(input,editInput,
  enabled=v.canEditText,placeholder={Text("留句话…")},minLines=2,maxLines=4,isError=count>200,
  shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
  supportingText={Text(if(count>200)"留言最多 200 字 · $count / 200"else"$count / 200")},
  modifier=Modifier.fillMaxWidth().testTag("album-comment-text-$photoId"))
}

@Composable private fun AlbumCommentStatus(v:AlbumCommentsView,photoId:String){
 val message=v.message.ifBlank{
  when{
   v.writing->"发送中…"
   v.draft.problem!=null->"操作未完成，草稿已保留，请先核对。"
   v.draft.frozen!=null->"上次发送结果待确认，可重试。"
   else->""
  }
 }
 if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall,color=if(v.writing)DiarySecondary else MaterialTheme.colorScheme.error,
  modifier=Modifier.testTag("album-comment-status-$photoId"))
}

@Composable private fun AlbumCommentRecovery(comments:AlbumPhotoComments,p:PageStamp,v:AlbumCommentsView,photoId:String,act:PageAction){
 TextButton(onClick={act{comments.verifyOriginal(p)}},enabled=!v.writing&&!v.leaving,
  modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-review-$photoId")){Text("核对结果")}
 if(v.draft.problem==null||v.retryStaleDraft)TextButton(onClick={act{comments.submit(p)}},enabled=v.canCompose&&!v.writing&&!v.leaving,
  modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-retry-$photoId")){Text("重试")}
}

@Composable private fun AlbumCommentCard(
 repo:DiaryScreenModel,p:PageStamp,profiles:Map<String,JSONObject>,row:AlbumComment,canManage:Boolean,
 onEdit:()->Unit,onDelete:()->Unit
){
 val profile=profiles[row.role]?:remember(row.role){JSONObject().put("role",row.role)}
 val name=profile.optString("name").takeIf{it.isNotBlank()&&it!="null"}
  ?:if(row.role.isBlank())"我们"else roleName(row.role)
 val time=remember(row.createdAt){runCatching{albumCommentTimeFormat.format(Instant.parse(row.createdAt))}.getOrNull()}
 val edit=row.ownEditable(p.scope.accountKey);val remove=row.ownDeletable(p.scope.accountKey)
 var menu by remember(row.id,row.revision){mutableStateOf(false)}
 Surface(color=DiaryCanvas,shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("album-comment-row-"+row.id)){
  Column(Modifier.padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
    CoupleAvatar(repo,p,profile,size=26)
    Column(Modifier.weight(1f)){
     Text(name,style=MaterialTheme.typography.bodySmall,color=DiaryInk)
     if(time!=null)Text(time,style=MaterialTheme.typography.labelSmall,color=DiaryMeta)
    }
    if(edit||remove)Box{
     IconButton(onClick={menu=true},modifier=Modifier.size(36.dp).testTag("album-comment-actions-"+row.id)
      .semantics{contentDescription="留言操作"}){DiaryIcon("more",size=18.dp,tint=DiaryMeta)}
     DropdownMenu(expanded=menu,onDismissRequest={menu=false},
      modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("album-comment-actions-dialog")){
      if(edit)DropdownMenuItem(text={Text("编辑留言")},enabled=canManage,onClick={menu=false;onEdit()},
       modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-edit-"+row.id))
      if(remove)DropdownMenuItem(text={Text("删除留言")},enabled=canManage,onClick={menu=false;onDelete()},
       modifier=Modifier.heightIn(min=48.dp).testTag("album-comment-delete-"+row.id))
      if(!canManage)Text("请先处理尚未完成的留言",modifier=Modifier.padding(horizontal=16.dp,vertical=8.dp),
       style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
     }
    }
   }
   Text(row.content,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.testTag(if(row.firstCaption)"album-detail-caption"else"album-comment-content-"+row.id))
  }
 }
}
