package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable internal fun SitesAuthorAvatar(repo:DiaryScreenModel,p:PageStamp,role:String,size:Int){
 val profiles=LocalSitesProfiles.current
 val profile=profiles?.let{a->(0 until a.length()).map{a.getJSONObject(it)}.firstOrNull{it.optString("role")==role}}
 if(profile!=null)CoupleAvatar(repo,p,profile,size,allowThumbnailRetry=false)
 else CoupleAvatarFallback(role,roleName(role),size)
}
@Composable internal fun sitesAuthorName(role:String):String {
 return sitesFeatureRoleName(role)
}
private fun shortCommentTime(row:JSONObject)=runCatching{
 Instant.parse(row.getString("createdAt")).atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
}.getOrDefault("")

/** Each visible diary owns a separate session; all sessions share the durable draft lock. */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun StoryInlineComments(repo:DiaryScreenModel,p:PageStamp,entryId:String,comments:CommentsRepository,act:PageAction){
 val page by repo.state.collectAsState()
 val current by comments.detail.collectAsState()
 val active by comments.state.collectAsState()
 val detail=current.takeIf{it.nonce==p.nonce&&it.entryId==entryId}?:return
 val focus=LocalFocusManager.current
 val keyboard=LocalSoftwareKeyboardController.current
 var writing by remember(p.nonce,entryId){mutableStateOf(false)}
 var showAllRows by remember(p.nonce,entryId){mutableStateOf(false)}
 var moodOpen by remember(p.nonce,entryId){mutableStateOf(false)}
 var stickerOpen by remember(p.nonce,entryId){mutableStateOf(false)}
 var reviewComposer by remember(p.nonce,entryId){mutableStateOf(false)}
 LaunchedEffect(p.nonce,entryId,detail.savedId){if(detail.savedId!=null&&detail.rows.size>4)showAllRows=true}
 LaunchedEffect(p.nonce,entryId,detail.action?.id){if(detail.action?.delete==false)writing=true}
 Column(Modifier.fillMaxWidth().padding(top=4.dp).testTag("story-comments-$entryId"),verticalArrangement=Arrangement.spacedBy(8.dp)){
  if(detail.rows.isNotEmpty()){
   Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
    DiaryIcon("message",size=16.dp,tint=DiaryMeta)
    Text("${detail.rows.size} 条留言",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
   }
   val visibleRows=if(showAllRows||detail.rows.size<=4)detail.rows else detail.rows.takeLast(4)
   if(!showAllRows&&detail.rows.size>4){
    TextButton(onClick={showAllRows=true},contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=40.dp)){
     Text("查看更早的 ${detail.rows.size-4} 条留言",style=MaterialTheme.typography.bodySmall)
    }
   }
   Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
    for(row in visibleRows)key(row.getString("id")){StoryCommentRow(repo,p,row,comments,act,detail.phase=="READY"&&detail.action==null)}
   }
  }
  when(detail.phase){
   "LOADING"->Text("正在加载留言…",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
   "FAILED"->TextButton(onClick={act{comments.loadDetail(p,true)}},modifier=Modifier.heightIn(min=44.dp).testTag("story-comments-retry-$entryId")){Text("留言加载失败 · 重试")}
   "UNAVAILABLE"->Text("暂时无法查看这篇日记的留言。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  }
  if(p.scope.accountKey in listOf("peng","ping")){
   if(detail.draftPhase=="FAILED")TextButton(onClick={act{comments.loadDetail(p)}},modifier=Modifier.heightIn(min=44.dp)){Text("留言草稿加载失败 · 重试")}
   val editing=detail.action?.delete==false
   val modal=detail.action?.delete==true
   val form=if(editing)active else detail.action?.composer?:active
   if(detail.draftPhase=="READY"&&form.entryId==entryId){
    val editable=!modal&&comments.canEdit(p,form)&&form.phase=="EDIT"&&form.frozen==null&&!form.leaving&&detail.phase!="UNAVAILABLE"
    fun edit(text:String?=null,sticker:String?=null,mood:String?=null){
     if(!editable)return
     val sequence=comments.editVisible(p,text,sticker,mood)?:return
     act{comments.persistEdit(p,sequence)}
    }
    if(!writing)TextButton(enabled=!modal,onClick={writing=true},contentPadding=PaddingValues(horizontal=0.dp),modifier=Modifier.heightIn(min=44.dp).testTag("story-comment-compose-$entryId")){
     DiaryIcon("message",size=16.dp);Spacer(Modifier.width(8.dp));Text("留句话…",style=MaterialTheme.typography.bodySmall)
     if(form.text.isNotBlank()||form.stickerId.isNotBlank()||form.moodOptionId.isNotBlank()||form.frozen!=null){Spacer(Modifier.width(8.dp));Text("有草稿",style=MaterialTheme.typography.labelSmall,color=DiaryMeta)}
    }
    else Column(Modifier.fillMaxWidth().testTag("story-comment-composer-$entryId"),verticalArrangement=Arrangement.spacedBy(8.dp)){
     if(editing)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
      Text("编辑留言",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
      TextButton(enabled=form.phase!="SENDING",onClick={act{comments.closeDetailAction(p,form.id);writing=false;moodOpen=false}},modifier=Modifier.heightIn(min=44.dp).testTag("story-comment-edit-cancel-$entryId")){Text("取消编辑")}
     }
     val (input,editInput)=key(form.id){rememberDraftTextField(form.text){edit(text=it)}}
     OutlinedTextField(input,editInput,enabled=editable,placeholder={Text("留句话…")},minLines=2,maxLines=5,
      shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=88.dp).testTag("story-comment-text-$entryId"))
     Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
      val mood=if(form.moodOptionId.isBlank())null else CatalogReferenceOption(repo,p,page.catalogs,"mood",form.moodOptionId)?.optString("label")
      TextButton(enabled=editable,onClick={moodOpen=!moodOpen;if(moodOpen&&page.catalogPhase=="IDLE")act{repo.refreshCatalogs(p,announce=false)}},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=44.dp).testTag("story-comment-mood-$entryId")){
       Text(if(form.moodOptionId.isBlank())"心情"else mood?.takeIf{it.isNotBlank()}?:"已选心情",style=MaterialTheme.typography.bodySmall);Spacer(Modifier.width(4.dp));DiaryIcon(if(moodOpen)"up"else"down",size=14.dp)
      }
      if(form.moodOptionId.isNotBlank())TextButton(enabled=editable,onClick={edit(mood="")},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=44.dp).testTag("story-comment-mood-clear-$entryId")){Text("清除",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)}
      TextButton(enabled=editable,onClick={focus.clearFocus();keyboard?.hide();stickerOpen=true},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=44.dp).testTag("story-comment-sticker-$entryId")){DiaryIcon("mood",size=16.dp);Spacer(Modifier.width(4.dp));Text("表情包",style=MaterialTheme.typography.bodySmall)}
     }
     if(moodOpen){
      CatalogPickerStatus(repo,p,"moods",act=act)
      FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
       for(option in CatalogRules.rows(page.catalogs,"mood").filter{CatalogRules.selectable(it,"mood")}){
        val id=option.getString("id")
        FilterChip(selected=form.moodOptionId==id,enabled=editable,onClick={edit(mood=if(form.moodOptionId==id)""else id);moodOpen=false},label={Text(option.optString("label"))},modifier=Modifier.heightIn(min=44.dp).testTag("story-comment-mood-$entryId-$id"))
       }
      }
     }
     if(form.stickerId.isNotBlank())Row(verticalAlignment=Alignment.CenterVertically){
      CommentReferences(repo,p,form.stickerId,"",sites=true)
      TextButton(enabled=editable,onClick={edit(sticker="")},modifier=Modifier.heightIn(min=44.dp)){Text("移除",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)}
     }
     val count=form.text.codePointCount(0,form.text.length)
     Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
      Text("$count/200",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=if(count>200)MaterialTheme.colorScheme.error else DiaryMeta)
      TextButton(enabled=form.phase!="SENDING",onClick={focus.clearFocus();keyboard?.hide();if(editing)act{comments.closeDetailAction(p,form.id);writing=false;moodOpen=false}else{writing=false;moodOpen=false}},modifier=Modifier.heightIn(min=44.dp).testTag("story-comment-collapse-$entryId")){Text("收起")}
      if(form.phase in listOf("EDIT","PENDING","SENDING"))Button(enabled=!modal&&!form.leaving&&detail.phase!="UNAVAILABLE"&&(editable&&count<=200&&comments.valid(form)||form.phase=="PENDING"&&form.frozen!=null),onClick={focus.clearFocus();keyboard?.hide();act{
       if(editing){comments.submitDetailAction(p,form.id);if(comments.detail.value.action==null){writing=false;moodOpen=false}}
       else{val beforeId=form.id;comments.submitDetail(p,beforeId);if(comments.state.value.id!=beforeId||comments.state.value.phase=="SAVED"){writing=false;moodOpen=false}}
      }},shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=44.dp).testTag("story-comment-send-$entryId")){
       Text(if(form.phase=="SENDING")if(editing)"保存中…"else"发送中…"else if(form.phase=="PENDING")if(editing)"重试保存"else"重试发送"else if(editing)"保存"else"发送")
      }else TextButton(onClick={reviewComposer=true},modifier=Modifier.heightIn(min=44.dp)){Text("核对留言")}
     }
     if(form.message==COMMENT_DRAFT_SAVE_FAILED||form.phase !in listOf("EDIT","SAVED")){
      Text(form.message.ifBlank{"发送结果待确认，内容已保留。"},style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("story-comment-status-$entryId"))
      if(form.pending&&form.frozen==null)TextButton(onClick={act{comments.retryEditPersistence(p,form.id)}},modifier=Modifier.heightIn(min=44.dp)){Text("重试保存草稿")}
     }
    }
    if(stickerOpen)StickerPickerDialog(repo,p,form.stickerId,"story-comment-$entryId",act,{stickerOpen=false}){edit(sticker=it);stickerOpen=false}
    if(reviewComposer&&!modal)CommentEditPanel(repo,p,page,active,act,false,editing,{reviewComposer=false},{_->act{
     if(editing){comments.submitDetailAction(p,active.id);if(comments.detail.value.action==null){reviewComposer=false;writing=false}}
     else {comments.submitDetail(p,active.id);if(comments.state.value.id!=active.id){reviewComposer=false;writing=false}}
    }},comments)
   }
  }
 }
 detail.action?.takeIf{it.delete&&it.id==active.id&&active.entryId==entryId}?.let{action->
  CommentEditPanel(repo,p,page,active,act,action.delete,true,{act{comments.closeDetailAction(p,action.id)}},{delete->act{comments.submitDetailAction(p,action.id,delete)}},comments)
 }
}

@Composable private fun StoryCommentRow(repo:DiaryScreenModel,p:PageStamp,row:JSONObject,comments:CommentsRepository,act:PageAction,confirmed:Boolean){
 val id=row.getString("id");val role=row.optString("role");val revision=row.optLong("revision")
 var actions by remember(p.nonce,id){mutableStateOf(false)}
 Surface(color=DiaryCanvas,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("story-comment-row-$id")){
  Column(Modifier.padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Row(Modifier.fillMaxWidth().heightIn(min=32.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
    SitesAuthorAvatar(repo,p,role,24)
    Text(sitesAuthorName(role),Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=DiaryInk)
    val time=shortCommentTime(row)
    if(time.isNotBlank())Text(time,style=MaterialTheme.typography.labelSmall,color=DiaryMeta)
    if(p.scope.accountKey in listOf("peng","ping")&&role==p.scope.accountKey&&row.isNull("deletedAt")&&(row.optBoolean("canEdit")||row.optBoolean("canDelete")))Box{
     IconButton(onClick={actions=true},modifier=Modifier.size(36.dp).testTag("story-comment-actions-$id")){DiaryIcon("more","留言操作",size=18.dp,tint=DiaryMeta)}
     DropdownMenu(expanded=actions&&LocalPrivateUiVisible.current,onDismissRequest={actions=false}){
      if(row.optBoolean("canEdit"))DropdownMenuItem(text={Text("编辑")},onClick={actions=false;act{comments.openDetailAction(p,id)}},modifier=Modifier.testTag("story-comment-edit-$id"))
      if(row.optBoolean("canDelete"))DropdownMenuItem(text={Text("删除")},onClick={actions=false;act{comments.openDetailAction(p,id,true)}},modifier=Modifier.testTag("story-comment-delete-$id"))
     }
    }
   }
   val content=fieldText(row,"content")
   val onRead:suspend()->Unit={repo.notifications.contentVisible(p,"entry_comment",row)}
   if(content.isNotBlank())Text(content,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.actuallyVisible(repo,p,"story-comment:$id:$revision",enabled=confirmed){onRead()})
   CommentReferences(repo,p,fieldText(row,"stickerId"),fieldText(row,"moodOptionId"),onContentVisible=onRead.takeIf{confirmed},readIdentity="$id:$revision",sites=true)
   StoryCommentReceipt(repo,p,row,act)
  }
 }
}

@Composable private fun StoryCommentReceipt(repo:DiaryScreenModel,p:PageStamp,row:JSONObject,act:PageAction){
 if(p.scope.accountKey !in listOf("peng","ping")||row.optString("role")!=p.scope.accountKey)return
 val receipts by repo.notifications.receipts.collectAsState()
 val phase by repo.notifications.receiptPhase.collectAsState()
 val receiptPage by repo.notifications.receiptPage.collectAsState()
 val id=row.getString("id");val revision=row.getLong("revision")
 val partner=if(p.scope.accountKey=="peng")"ping"else"peng"
 val partnerName=sitesAuthorName(partner)
 LaunchedEffect(p.nonce,id,revision){repo.notifications.authorReceipts(p)}
 if(receiptPage!=p.nonce||phase!="READY")return
 // A receipt for an earlier edit or an unversioned legacy row cannot prove
 // that the partner saw this exact synchronized comment.
 val read=receipts.any{it.optString("contentType")=="entry_comment"&&it.optString("contentId")==id&&it.optString("readerRole")==partner&&!it.isNull("contentRevision")&&it.optLong("contentRevision")==revision}
 Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp),modifier=Modifier.testTag("story-comment-receipt-$id")){
  if(read)DiaryIcon("couple-heart",size=13.dp,tint=DiaryMeta)
  Text(if(read)"${partnerName}看过了"else"等${partnerName}看到",style=MaterialTheme.typography.labelSmall,color=DiaryMeta)
 }
}
