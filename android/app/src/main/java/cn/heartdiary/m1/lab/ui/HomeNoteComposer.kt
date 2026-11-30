package cn.heartdiary.m1.lab.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*

/** One account-scoped home original; all persistence and sending use NotesRepository. */
@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun HomeNoteComposer(repo:DiaryScreenModel,p:PageStamp,act:PageAction,moods:@Composable ()->Unit={}){
 if(p.scope.accountKey !in listOf("peng","ping"))return
 val page by repo.state.collectAsState()
 val stored by repo.notes.state.collectAsState()
 val load by repo.notes.homeLoad.collectAsState()
 val owned=load.nonce==p.nonce&&load.phase=="READY"&&repo.notes.ownsHome(p)
 val f=if(owned)stored else NoteForm()
 val focus=LocalFocusManager.current
 val keyboard=LocalSoftwareKeyboardController.current
 var expanded by remember(p.nonce){mutableStateOf(false)}
 var focusOnOpen by remember(p.nonce){mutableStateOf(false)}
 fun openComposer(){focusOnOpen=true;expanded=true}
 var picker by remember(p.nonce){mutableStateOf(false)}
 var refused by remember(p.nonce){mutableStateOf(false)}
 var focused by remember(p.nonce){mutableStateOf(false)}
 val previewScroll=rememberScrollState()
 val footer=remember(p.nonce){BringIntoViewRequester()}
 val ime=WindowInsets.ime.getBottom(LocalDensity.current)
 val visibleNow=LocalPrivateUiVisibleNow.current
 LaunchedEffect(ime,focused,expanded){if(focused&&expanded&&ime>0){withFrameNanos{};footer.bringIntoView()}}
 fun edit(text:String?=null,sticker:String?=null){
  if(!visibleNow())return
  val ticket=repo.notes.editVisible(p,text=text,stickerId=sticker)?:return
  act{repo.notes.persistEdit(p,ticket)}
 }
 fun dismissInput(){focus.clearFocus();keyboard?.hide()}
 val editable=owned&&repo.notes.canEdit(p,f)&&!f.leaving&&f.frozen==null&&f.phase=="EDIT"
 Surface(color=DiaryPaper,shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth().testTag("home-note-composer")){
  Column(Modifier.animateContentSize(MotionTokens.page(),Alignment.TopStart).padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
    Text("写张小纸条",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
    TextButton(onClick={dismissInput();act{repo.go(p,Screen.NOTES)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-note-history"),contentPadding=PaddingValues(horizontal=4.dp)){Text("以前的小纸条",style=MaterialTheme.typography.bodySmall)}
   }
   if(!owned){
    if(load.nonce==p.nonce&&load.phase=="FAILED")TextButton(onClick={act{repo.notes.loadHome(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-note-load-retry")){Text("无法加载小纸条草稿 · 重新加载")}
    else Text("正在加载草稿…",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("home-note-loading"))
   }else{
    if(expanded&&editable){
     val inputFocus=remember{FocusRequester()}
     LaunchedEffect(focusOnOpen){
      if(focusOnOpen&&visibleNow()){
       inputFocus.requestFocus()
       keyboard?.show()
       focusOnOpen=false
      }
     }
     val tooLong=repo.notes.graphemes(f.text)>5000
     val (input,editInput)=key(f.id){rememberDraftTextField(f.text){edit(text=it)}}
     OutlinedTextField(value=input,onValueChange=editInput,placeholder={Text("写下想对 TA 说的话")},minLines=2,maxLines=8,shape=MaterialTheme.shapes.small,
      isError=tooLong,supportingText=if(tooLong)({Text("最多 5000 字，请缩短后发送")})else null,
      modifier=Modifier.fillMaxWidth().focusRequester(inputFocus).onFocusChanged{focused=it.isFocused}.testTag("home-note-text"))
    }else if(f.text.isNotBlank())Text(f.text,style=MaterialTheme.typography.bodyLarge,maxLines=if(expanded)Int.MAX_VALUE else 2,overflow=TextOverflow.Ellipsis,modifier=Modifier.fillMaxWidth().then(if(expanded)Modifier.heightIn(max=160.dp).verticalScroll(previewScroll)else Modifier).testTag("home-note-preview"))
    if((expanded||f.text.isBlank())&&f.stickerId.isNotBlank())NoteSticker(repo,p,f.stickerId,size=64)
    if(expanded){
     if(editable)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
      TextButton(onClick={dismissInput();picker=true;if(page.catalogs==null&&page.catalogPhase!="LOADING")act{repo.refreshCatalogs(p,announce=false)}},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=48.dp).testTag("home-note-pick-sticker")){
       DiaryIcon("mood",size=18.dp);Spacer(Modifier.width(6.dp));Text(if(f.stickerId.isBlank())"表情包"else"更换表情包",style=MaterialTheme.typography.bodySmall)
      }
      if(f.stickerId.isNotBlank())TextButton(onClick={edit(sticker="")},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=48.dp).testTag("home-note-clear-sticker")){Text("移除",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)}
      Spacer(Modifier.weight(1f))
      TextButton(enabled=!f.leaving,onClick={dismissInput();act{repo.notes.flushPending(p);repo.notes.cancelLeaving(p);expanded=false}},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=48.dp).testTag("home-note-collapse")){Text("收起",style=MaterialTheme.typography.bodySmall)}
     }
     if(f.phase !in listOf("SAVED","DELETED"))Button(
      shape=MaterialTheme.shapes.small,
      enabled=!f.pending&&!f.leaving&&f.phase in listOf("EDIT","PENDING")&&(repo.notes.valid(f)||f.frozen!=null),
      onClick={
       dismissInput()
       act{
        repo.notes.submit(p,expectedId=f.id)
        if(repo.current(p)&&noteWriteAcknowledged(f,repo.notes.state.value,delete=false))expanded=false
       }
      },
      modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).bringIntoViewRequester(footer).testTag("home-note-save")){
       Text(if(f.phase=="SENDING")"发送中…"else if(f.frozen!=null)"重试发送"else"发送小纸条")
      }
    }else if(editable&&f.text.isBlank()&&f.stickerId.isBlank())SitesNotePrompt{openComposer()}
    else if(f.phase!="SAVED")TextButton(onClick={if(editable)openComposer() else expanded=true},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("home-note-expand")){Text(if(editable)"继续写小纸条"else"展开小纸条")}
    val status=noteStatusCopy(f)
    if(status.isNotBlank())Text(status,style=MaterialTheme.typography.bodySmall,color=if(f.phase in listOf("REVIEW_REQUIRED","CONFLICT","FORBIDDEN","IDENTITY_CHANGED"))MaterialTheme.colorScheme.error else DiarySecondary,modifier=Modifier.testTag("home-note-status"))
    if(f.phase=="SAVED"){
     Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
      Box(Modifier.weight(1f)){ReceiptStatus(repo,p,"small_note",org.json.JSONObject().put("id",f.id).put("role",p.scope.accountKey).put("revision",f.revision),synchronizedRevision=checkNotNull(f.revision),refreshAfterSave=true,compact=true)}
      TextButton(onClick={act{repo.notes.writeHomeToday(p);openComposer()}},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=48.dp).testTag("home-note-another")){Text("再写一张",style=MaterialTheme.typography.bodySmall)}
     }
    }
    if(f.phase=="DAY_CHANGED")TextButton(enabled=!f.pending&&!f.leaving,onClick={dismissInput();act{repo.notes.writeHomeToday(p);openComposer()}},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=48.dp).testTag("home-note-write-today")){Text("写今天的小纸条",style=MaterialTheme.typography.bodySmall)}
    if(f.phase=="REVIEW_REQUIRED"&&f.frozen!=null)TextButton(onClick={refused=true},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=48.dp).testTag("home-note-rejected-review")){Text("核对后再修改",style=MaterialTheme.typography.bodySmall)}
   }
   HorizontalDivider(color=DiaryDivider)
   moods()
  }
 }
 if(picker)StickerPickerDialog(repo,p,f.stickerId,"home-note-sticker",act,onClose={picker=false}){
  edit(sticker=it)
  picker=false
 }
 if(refused)AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest={refused=false},title={Text("确认上次发送结果")},text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){Text(dateLabel(f.businessDate),style=MaterialTheme.typography.bodySmall,color=DiaryMeta);if(f.text.isNotBlank())Text(f.text,style=MaterialTheme.typography.bodyMedium);Text("请先确认上次是否已发送成功，再继续修改。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)}},confirmButton={TextButton(onClick={act{repo.notes.reopenRefused(p,checkNotNull(f.frozen));refused=false}},modifier=Modifier.heightIn(min=48.dp).testTag("home-note-rejected-confirm")){Text("查看发送结果")}},dismissButton={TextButton(onClick={refused=false}){Text("取消")}})
}
