package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import org.json.*

internal data class EntryEditorText(val body:TextFieldValue,val explanation:TextFieldValue,val mood:TextFieldValue){
 val composing get()=body.composition!=null||explanation.composition!=null||mood.composition!=null

 fun draftFields(form:JSONObject)=JSONObject(form.toString()).put("text",body.text).put("why",explanation.text)
  .put("mood",mood.text.ifBlank{null}?:JSONObject.NULL)
}

@Composable internal fun ColumnScope.EntryEditor(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,ui:LabUi,act:PageAction,onFooterHeightChanged:(Int)->Unit={},onConflict:(ConflictReview)->Unit,onReview:(DraftReview)->Unit){
 val engine=repo.engine;val d=checkNotNull(s.editor);val scroll=rememberScrollState(s.scroll);val jobs=rememberCoroutineScope()
 val formState=remember(d.row.draftId,p.scope.scopeNonce){mutableStateOf(JSONObject(d.fields.toString()))};var form by formState;var error by remember{mutableStateOf("")};var expanded by remember(d.row.draftId){mutableStateOf(false)};var sorting by remember(d.row.draftId){mutableStateOf(false)}
 var text by remember(formState){mutableStateOf(EntryEditorText(TextFieldValue(fieldText(form,"text")),
  TextFieldValue(fieldText(form,"why")),TextFieldValue(fieldText(form,"mood"))))}
 DisposableEffect(repo,p.nonce){
  val unregister=repo.registerEditorInput(p){
   try{
    val visible=text.draftFields(formState.value)
    repo.persistEditorInput(p,visible);formState.value=visible;error=""
   }
   catch(e:CancellationException){throw e}
   catch(e:Exception){if(repo.current(p)){error="草稿暂未保存，请稍后重试。";if(text.mood.text.length>100)expanded=true};throw e}
  }
  onDispose{unregister()}
 }
 LaunchedEffect(scroll.value){if(repo.current(p))repo.scroll(p,scroll.value)}
 fun patchFields(change:JSONObject.()->Unit){
  val sequence=try{repo.nextEditSequence(p)}catch(_:IllegalStateException){return}
  val next=JSONObject(form.toString()).apply(change)
  form=next
  jobs.launch{
   try{repo.edit(p,next,sequence);error=""}
   catch(canceled:CancellationException){throw canceled}
   catch(_:Exception){if(repo.current(p))error="草稿暂未保存，输入内容仍保留。"}
  }
 }
 fun patch(k:String,value:Any)=patchFields{put(k,value)}
 var locationWanted by remember(formState){mutableStateOf(form.optJSONObject("location")!=null)}
 var saveWithoutLocation by remember(formState){mutableStateOf<(() -> Unit)?>(null)}
 fun patchLocation(location:JSONObject?){
  if(saveWithoutLocation!=null||repo.state.value.busy)return
  patchFields{
   put("location",location?:JSONObject.NULL)
   put("locationChanged",true)
  }
 }
 val drawn=ui.stamp?.takeIf{it.entityId==d.row.draftId&&it.draftRevision==d.row.localRevision&&it.scopeNonce==p.scope.scopeNonce}
 var stickerPicker by remember(d.row.draftId,p.scope.scopeNonce){mutableStateOf(false)}
 var moodPicker by remember(formState){mutableStateOf(false)}
 val selectedMood=fieldText(form,"moodOptionId")
 LaunchedEffect(p.nonce){repo.refreshCatalogs(p,announce=false)}
 val submissionCheck=EntrySubmissionValidation.fields(fieldText(form,"text").takeIf(String::hasDraftText).orEmpty(),form.opt("why"),d.photos.size,fieldText(form,"stickerId"))
 // A retry uses its frozen request, independently of the current text fields.
 val inputInvalid=d.operation?.submitRevision!=d.row.localRevision&&submissionCheck.errors.isNotEmpty()
 var showValidation by remember(formState,inputInvalid){mutableStateOf(false)}
 SitesEditorLayout(scroll,Modifier.weight(1f).fillMaxWidth(),footer={
  Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
   if(text.composing)Text("请先确认输入法候选词，再保存日记。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,
    modifier=Modifier.testTag("entry-ime-confirm"))
   if(showValidation&&inputInvalid){
    val reason=submissionCheck.errors.first()
    Text(if(reason==EntrySubmissionValidation.EMPTY_CONTENT)"请填写正文、添加照片或表情包" else entryInputCopy(reason),
     Modifier.fillMaxWidth().semantics{liveRegion=LiveRegionMode.Polite}.testTag("entry-submission-validation"),
     style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
   }
   EntrySaveAction(repo,p,s,ui,act,composing={text.composing},validate={
    showValidation=inputInvalid
    !inputInvalid
   },beforeSave={save->
    if(locationWanted&&form.optJSONObject("location")==null)saveWithoutLocation=save else save()
   })
  }
 },onFooterHeightChanged=onFooterHeightChanged){
  Text("由 ${sitesFeatureRoleName(p.scope.accountKey)} 记录",style=MaterialTheme.typography.labelSmall,color=DiaryMeta)
  if(d.sourceCurrent&&!s.busy&&!s.formPending&&d.operation?.state=="ACK"&&d.row.lastAckRevision==d.row.localRevision)OutlinedButton(onClick={act{repo.go(p,Screen.DETAIL,s.id)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("saved-entry-open")){Text("查看已保存日记")}
  if(!d.sourceCurrent)Button(enabled=drawn!=null,onClick={val captured=drawn?:return@Button;act{onReview(engine.reviewOldDraft(captured))}},modifier=Modifier.heightIn(min=48.dp).testTag("review-local")){Text("查看这份草稿")}
  SitesEntryTextField("正文",text.body,{next->
   text=text.copy(body=next)
   if(next.composition==null&&next.text!=fieldText(form,"text"))patch("text",next.text)
  },
   "写下今天的事","editor-text",d.sourceCurrent&&!s.busy)
  SitesEntryTextField("想记住的理由（选填）",text.explanation,{next->
   text=text.copy(explanation=next)
   if(next.composition==null&&next.text!=fieldText(form,"why"))patch("why",next.text)
  },
   null,"editor-why",d.sourceCurrent&&!s.busy,singleLine=true)
  Surface(
   onClick={moodPicker=true},enabled=d.sourceCurrent&&!s.busy,
   color=DiaryWhite,shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,DiaryInputBorder),
   modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("editor-mood-open"),
  ){
   Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
    Text("心情（选填）",Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
    if(selectedMood.isNotBlank())Text(MoodReferenceLabel(repo,p,s.catalogs,selectedMood),Modifier.widthIn(max=180.dp),
     style=MaterialTheme.typography.bodyMedium,color=DiaryInk)
    Spacer(Modifier.width(6.dp))
    DiaryIcon("next",tint=DiarySecondary,size=16.dp)
   }
  }
  if(p.scope.accountKey in listOf("peng","ping"))DiaryLocationEditor(
   p,locationWanted,form.optJSONObject("location"),
   enabled=d.sourceCurrent&&!s.busy&&saveWithoutLocation==null,
   confirmReplacement=d.row.remoteRevision!=null,current={repo.current(p)},
   onChecked={checked->
    locationWanted=checked
    if(!checked&&form.optJSONObject("location")!=null)patchLocation(null)
   },
   onLocation={location->if(locationWanted)patchLocation(location)},
  )
  if(!s.busy&&s.notice.isNotBlank()&&d.operation?.state!="CONFLICT"&&s.notice!=submissionMessage("CATALOG_REJECTED")&&!(inputInvalid&&s.notice.startsWith("上次未提交：")))Notice(entrySaveCopy(s.notice),true,Modifier.testTag("entry-submit-feedback"))
  if(d.operation?.state=="CONFLICT"){Notice("内容已发生变化，请先对比两份修改。",true);OutlinedButton(onClick={act{onConflict(repo.reviewConflict(p))}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("resolve-conflict")){Text("核对两份修改")};TextButton(onClick={act{repo.go(p,Screen.DETAIL,s.id)}},modifier=Modifier.heightIn(min=48.dp)){Text("查看已保存的日记")}}
  if(d.operation?.state=="CATALOG_REJECTED"){
   Notice("草稿还在。所选心情或表情已不可用。",true,Modifier.testTag("catalog-rejection"))
   if(d.sourceCurrent&&d.operation.canCheckSave)OutlinedButton(enabled=!s.busy&&!d.pendingSelection,onClick={act{repo.reviewCatalogRejection(p,d.operation.operationId)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("review-catalog-rejection")){Text("检查上次是否保存")}
  }
  if(d.sourceCurrent&&d.operation!=null&&d.operation.canCheckSave&&d.operation.state!="CATALOG_REJECTED"){
   OutlinedButton(enabled=!s.busy&&!d.pendingSelection,onClick={act{repo.checkDiarySave(p,d.operation.operationId)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("check-diary-save")){Text("检查保存结果")}
  }
  if(d.sourceCurrent&&d.operation!=null&&d.operation.submitRevision<d.row.localRevision&&d.operation.state in listOf("PENDING","AUTH_REQUIRED","LOCAL_REVIEW"))OutlinedButton(enabled=!s.busy,onClick={act{repo.retryPrevious(p,d.operation.operationId)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("retry-previous-operation")){Text("重试上次保存")}
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("照片（选填） ${d.photos.size}/9",style=MaterialTheme.typography.bodyMedium,modifier=Modifier.weight(1f));TextButton(enabled=d.sourceCurrent&&!s.busy,onClick={stickerPicker=true},modifier=Modifier.heightIn(min=48.dp).testTag("editor-sticker-open")){DiaryIcon("mood",size=17.dp);Spacer(Modifier.width(5.dp));Text("表情包",style=MaterialTheme.typography.bodySmall)}}
  val showPicker=d.sourceCurrent&&drawn!=null&&!s.formPending&&!s.busy&&d.photos.size<9
  val photoSlots=d.photos.size+if(showPicker)1 else 0
  for(first in 0 until photoSlots step 3)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
   for(i in first until minOf(first+3,photoSlots)){
    if(i<d.photos.size){val photo=d.photos[i];Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(16.dp)).clickable{act{repo.openViewer(p,photo.attachmentId)}}.testTag("editor-photo-$i")){
     EntryThumbnail(repo,p,photo.assetId,photo.local,modifier=Modifier.fillMaxSize());if(sorting)Surface(Modifier.padding(6.dp),color=DiaryPaper.copy(alpha=.94f),shape=RoundedCornerShape(6.dp)){Text("${i+1}",Modifier.padding(horizontal=6.dp,vertical=2.dp),style=MaterialTheme.typography.labelSmall)}
    }}else PhotoPicker(engine,checkNotNull(drawn),onBegin={repo.cancelEditorSaveReturn(p)},tile=true,modifier=Modifier.weight(1f)){act{repo.refreshEditor(p)}}
   };repeat(3-minOf(3,photoSlots-first)){Spacer(Modifier.weight(1f))}
  }
  if(d.photos.isNotEmpty())TextButton(onClick={sorting=!sorting},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=44.dp).semantics{stateDescription=if(sorting)"已展开"else"已收起"}.testTag("photo-order-toggle")){Text(if(sorting)"完成调整"else"调整顺序或移除照片",style=MaterialTheme.typography.bodySmall)}
  if(sorting)for((i,photo)in d.photos.withIndex())Surface(color=DiaryPaper,shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,DiaryLine)){
   Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
    EntryThumbnail(repo,p,photo.assetId,photo.local,modifier=Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
    Text("第 ${i+1} 张",modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
    TextButton(enabled=d.sourceCurrent&&drawn!=null&&!s.formPending&&!s.busy&&i>0,contentPadding=PaddingValues(horizontal=8.dp),onClick={val captured=checkNotNull(drawn);val ids=d.photos.map{it.attachmentId}.toMutableList();java.util.Collections.swap(ids,i,i-1);act{engine.reorderDraft(captured,ids);repo.refreshEditor(p)}},modifier=Modifier.heightIn(min=44.dp).testTag("photo-up-${photo.attachmentId}")){Text("上移",style=MaterialTheme.typography.bodySmall)}
    TextButton(enabled=d.sourceCurrent&&drawn!=null&&!s.formPending&&!s.busy&&i<d.photos.lastIndex,contentPadding=PaddingValues(horizontal=8.dp),onClick={val captured=checkNotNull(drawn);val ids=d.photos.map{it.attachmentId}.toMutableList();java.util.Collections.swap(ids,i,i+1);act{engine.reorderDraft(captured,ids);repo.refreshEditor(p)}},modifier=Modifier.heightIn(min=44.dp).testTag("photo-down-${photo.attachmentId}")){Text("下移",style=MaterialTheme.typography.bodySmall)}
    TextButton(enabled=d.sourceCurrent&&drawn!=null&&!s.formPending&&!s.busy,contentPadding=PaddingValues(horizontal=8.dp),onClick={val captured=checkNotNull(drawn);act{engine.removeDraftAttachment(captured,photo.attachmentId);repo.refreshEditor(p)}},modifier=Modifier.heightIn(min=44.dp).testTag("photo-remove-${photo.attachmentId}")){Text("移除",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
   }
  }
  if(d.pendingSelection){Notice("上次选择照片尚未完成，请取消后再保存。",true);OutlinedButton(enabled=drawn!=null,onClick={val captured=drawn?:return@OutlinedButton;act{engine.discardPhotoSelection(captured);repo.refreshEditor(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("discard-selection")){Text("取消上次选图")}}
  if(s.busy&&d.photos.isNotEmpty()){
   val totalBytes=d.photos.sumOf{it.local.bytes.coerceAtLeast(0L)}
   val doneBytes=d.photos.sumOf{photo->if(photo.verified)photo.local.bytes.coerceAtLeast(0L)else (s.progress[photo.assetId]?:0L).coerceIn(0L,photo.local.bytes.coerceAtLeast(0L))}
   Text("正在上传照片（${d.photos.count{it.verified}}/${d.photos.size}）",style=MaterialTheme.typography.bodySmall,color=DiarySage)
   if(totalBytes>0L)LinearProgressIndicator(progress={(doneBytes.toFloat()/totalBytes.toFloat()).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
  }
  if(fieldText(form,"stickerId").isNotBlank())Box(Modifier.testTag("editor-sticker-selected")){CatalogStickerReference(repo,p,fieldText(form,"stickerId"))}
   TextButton(onClick={expanded=!expanded},enabled=!expanded||text.mood.composition==null,modifier=Modifier.heightIn(min=48.dp).semantics{stateDescription=if(expanded)"已展开"else"已收起"}.testTag("metadata-toggle"),contentPadding=PaddingValues(horizontal=0.dp,vertical=8.dp)){
   Text("日期与纪念标记",style=MaterialTheme.typography.bodyMedium);Spacer(Modifier.width(7.dp));DiaryIcon(if(expanded)"up"else"down",tint=DiarySecondary)
  }
  if(expanded){
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
    Surface(Modifier.weight(1f),color=DiaryWhite,shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,DiaryInputBorder)){ChoiceDateField(fieldText(form,"date"),{patch("date",it)},"日期","editor-date",enabled=d.sourceCurrent&&!s.busy)}
    Surface(Modifier.weight(1f),color=DiaryWhite,shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,DiaryInputBorder)){ChoiceTimeField(fieldText(form,"time"),{patch("time",it.ifBlank{null}?:JSONObject.NULL)},"时间（选填）","editor-time",enabled=d.sourceCurrent&&!s.busy)}
   }
   val tooLong=text.mood.text.length>100
   OutlinedTextField(text.mood,{next->
    text=text.copy(mood=next)
    if(next.composition==null&&next.text!=fieldText(form,"mood"))patch("mood",next.text.ifBlank{null}?:JSONObject.NULL)
   },label={Text("心情备注（选填）")},enabled=d.sourceCurrent&&!s.busy,singleLine=true,isError=tooLong,shape=RoundedCornerShape(12.dp),colors=OutlinedTextFieldDefaults.colors(focusedContainerColor=DiaryWhite,unfocusedContainerColor=DiaryWhite,focusedBorderColor=DiaryRose,unfocusedBorderColor=DiaryInputBorder),supportingText=if(tooLong||text.mood.text.isNotEmpty()){{Text(if(tooLong)"心情备注不能超过 100 字"else "${text.mood.text.length} / 100 字")}}else null,modifier=Modifier.fillMaxWidth().testTag("editor-mood").then(if(tooLong)Modifier.semantics{error("心情备注不能超过 100 字")}else Modifier))
   for((k,label)in listOf("favorite" to "收藏","memorial" to "值得记住的一天"))Row(Modifier.fillMaxWidth().clickable(enabled=d.sourceCurrent&&!s.busy){patch(k,!form.optBoolean(k))},verticalAlignment=Alignment.CenterVertically){Checkbox(form.optBoolean(k),{patch(k,it)},enabled=d.sourceCurrent&&!s.busy,modifier=Modifier.size(48.dp).testTag("editor-$k"));Text(label)}
  }
  if(!s.busy&&error.isBlank()&&d.operation?.state!="CONFLICT"&&s.notice.isBlank()){
   val status=if(s.formPending&&(d.hasContent||d.row.remoteRevision!=null))"正在保存草稿…"else draftStatus(d)
   if(status.isNotBlank())Text(status,style=MaterialTheme.typography.bodySmall,color=if(d.operation?.state in listOf("REVIEW_REQUIRED","AUTH_REQUIRED","LOCAL_REVIEW"))DiaryRose else DiarySecondary,modifier=Modifier.testTag("save-state"))
  }
  if(error.isNotBlank())Notice(error,true,Modifier.testTag("entry-local-save-feedback"))
  Spacer(Modifier.height(20.dp))
 }
 saveWithoutLocation?.let { save ->
  AlertDialog(onDismissRequest={saveWithoutLocation=null},title={Text("保存日记？")},
   text={Text("尚未获取到位置。")},
   confirmButton={TextButton(onClick={locationWanted=false;saveWithoutLocation=null;save()},
    modifier=Modifier.testTag("entry-save-without-location")){Text("不带位置保存")}},
   dismissButton={TextButton(onClick={saveWithoutLocation=null}){Text("继续编辑")}})
 }
 if(moodPicker&&d.sourceCurrent&&!s.busy)MoodPickerDialog(repo,p,s,act,selectedMood,"editor-mood-option",onClose={moodPicker=false}){id->
  patch("moodOptionId",id.takeIf{it.isNotBlank()&&it!=selectedMood}?:JSONObject.NULL)
  moodPicker=false
 }
 if(stickerPicker)StickerPickerDialog(repo,p,fieldText(form,"stickerId"),"editor-sticker",act,onClose={stickerPicker=false}){value->patch("stickerId",value.ifBlank{null}?:JSONObject.NULL);stickerPicker=false}
}

/** V58's static labels and input boxes; all edits still use the owner's revisioned patch. */
@Composable private fun SitesEntryTextField(label:String,input:TextFieldValue,onChange:(TextFieldValue)->Unit,
 placeholder:String?,tag:String,enabled:Boolean,singleLine:Boolean=false){
 var focused by remember{mutableStateOf(false)}
 Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
  Text(label,style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
  BasicTextField(input,onChange,enabled=enabled,singleLine=singleLine,minLines=if(singleLine)1 else 4,
   maxLines=if(singleLine)1 else 14,textStyle=MaterialTheme.typography.bodyLarge.copy(color=DiaryInk),
   cursorBrush=SolidColor(DiaryRose),modifier=Modifier.fillMaxWidth().heightIn(min=if(singleLine)52.dp else 128.dp)
    .onFocusChanged{focused=it.isFocused}.background(DiaryWhite,RoundedCornerShape(12.dp))
    .border(1.dp,if(focused)DiaryRose else DiaryInputBorder,RoundedCornerShape(12.dp)).padding(12.dp)
    .testTag(tag).semantics{contentDescription=label},decorationBox={inner->
     Box{if(input.text.isEmpty()&&placeholder!=null)Text(placeholder,color=DiaryPlaceholder,style=MaterialTheme.typography.bodyLarge);inner()}
    })
 }
}

/** Keep submission limits unchanged while shortening their visible descriptions. */
private fun entryInputCopy(message:String)=message.split("；").joinToString("；"){part->
 when{
  part.startsWith("正文超过")->"正文不能超过 3000 字"
  part.startsWith("补充说明超过")->"想记住的理由不能超过 500 字"
  part.startsWith("本次提交内容超过")->"内容太长，请适当缩短后再保存"
  else->part
 }
}

private fun entrySaveCopy(message:String):String {
 if(message.startsWith("上次未提交："))return "未能保存："+entryInputCopy(message.substringAfter("上次未提交："))
 val previous=message.startsWith("上次操作：")
 val short=when(val detail=message.removePrefix("上次操作：")){
  "已提交，等待自动补传；未确认的修改仍仅在本机","已确认的操作等待自动补传；本机内容保留","网络未确认；已提交操作会自动补传，原件和新修改留在本机"->"暂时无法确认保存结果，系统会继续尝试同步。"
  "上次已确认内容等待补传；当前新修改未提交"->"上次保存还未同步；这次修改尚未提交。"
  "服务端已有新版本，自动补传已暂停，请核对冲突"->"日记已有其他修改，请先核对。"
  "身份已失效，补传已暂停；重新登录后请明确重试"->"请验证身份后再重试保存。"
  "原件或提交内容需核对，补传已暂停"->"请核对照片和内容后再保存。"
  "旧身份或旧队列需人工核对，未自动重放"->"上次保存结果需要确认，尚未自动提交。"
  "服务端拒绝此提交，已停止重试，请核对内容与权限"->"保存失败，请检查内容和权限后重试。"
  "服务端版本已有变化。本机内容独立保留，请明确核对另建草稿。"->"已保存的日记有变化。请先核对，再决定是否另存草稿。"
  else->detail
 }
 return if(previous)"上次保存：$short"else short
}
