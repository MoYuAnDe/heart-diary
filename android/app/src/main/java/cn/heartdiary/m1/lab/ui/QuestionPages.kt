package cn.heartdiary.m1.lab.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

internal fun questionStatus(day:JSONObject,own:Int):String{
 val answered=day.getJSONArray("answered")
 return when{
  answered.getBoolean(own)&&answered.getBoolean(1-own)->"双方已回答"
  answered.getBoolean(own)->"我已回答 · 等TA回答"
  answered.getBoolean(1-own)->"TA 已回答，回答后可查看"
  else->"双方待回答"
 }
}

private fun questionAssignmentCopy(review:QuestionAssignmentReview):String=when(review.phase){
 "CHECKING"->"正在确认题目结果…"
 "UNREADABLE"->"暂时无法确认这一天的题目。"
 "ACK"->"已找到这一天的题目。"
 "ABSENT"->"没有找到这一天的题目记录。"
 "UNCONFIRMED"->if(review.message.startsWith("旧请求已成功"))"上次操作已成功，但暂时无法加载这一天的题目。"else"暂时无法确认这一天的题目记录。"
 else->"可以查看这一天的题目结果。"
}

@Composable internal fun HomeQuestions(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val stored by repo.questions.home.collectAsState()
 val v=if(stored.today.isNotBlank()&&stored.today!=StoryReadingPolicy.today().toString())QuestionHome("FAILED")else stored
 Surface(color=DiaryPaper,shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth().testTag("home-questions")){
  Column(Modifier.padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
   Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){DiaryIcon("message",tint=DiaryRose,size=18.dp);Text("今晚聊什么",style=MaterialTheme.typography.bodySmall,color=DiaryRose)}
   when(v.phase){
    "LOADING"->Text("正在加载今天的题目…")
    "FAILED"->Text("暂未获取今天的题目",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
    else->{
     val day=v.day
     if(day!=null){
      Text(day.getString("question"),style=MaterialTheme.typography.titleLarge)
     }else if(v.phase=="READY")Text("暂无新问题",modifier=Modifier.testTag("home-questions-exhausted"),color=DiarySecondary)
    }
   }
   if(v.phase=="STALE")Text("题目暂未更新",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   val answers=v.day?.optJSONArray("answered")
   val own=if(p.scope.accountKey=="peng")0 else 1
   val actionLabel=when{answers==null->"查看题目";!answers.optBoolean(own)->"写下我的答案";answers.optBoolean(1-own)->"看看彼此的答案";else->"看看我的答案"}
   TextButton(onClick={act{repo.go(p,Screen.QUESTIONS)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-questions-open"),contentPadding=PaddingValues(0.dp)){
    Text(actionLabel);Spacer(Modifier.width(4.dp));DiaryIcon("next",size=16.dp)
   }
  }
 }
}
@Composable internal fun SitesQuestionHistoryItem(day:JSONObject,own:Int,onEdit:()->Unit,modifier:Modifier=Modifier){
 val answered=day.getJSONArray("answered");val ownAnswered=answered.optBoolean(own);val answers=day.optJSONObject("answers")?:JSONObject()
 Column(modifier.fillMaxWidth().padding(top=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
  Text(day.getString("date"),style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
  Text(day.getString("question"),style=MaterialTheme.typography.bodyLarge.copy(fontWeight=FontWeight.Medium))
  for(index in 0..1){
   val answer=if(index==own||ownAnswered&&answered.optBoolean(index))answers.optString(index.toString()).takeUnless{it.isBlank()||it=="null"}else null
   val empty=if(index==own)"还没有回答"else if(ownAnswered)"TA 那天没有留下答案。"else"先留下自己的答案，才能看到 TA 的答案。"
   Text("${sitesFeatureRoleName(if(index==0)"peng"else"ping")}：${answer?:empty}",style=MaterialTheme.typography.bodyMedium,color=if(answer==null)DiarySecondary else DiaryInk,modifier=Modifier.testTag("question-history-answer-${day.getString("date")}-$index"))
  }
  TextButton(onClick=onEdit,contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=48.dp).testTag("question-day-${day.getString("date")}")){Text(if(ownAnswered)"编辑我的答案"else"补答我的答案")}
  HorizontalDivider(color=DiaryDivider)
 }
}

@Composable private fun QuestionAnswerIdentity(repo:DiaryScreenModel,p:PageStamp,index:Int,avatarMotion:Modifier=Modifier){
 val role=if(index==0)"peng"else"ping"
 val people=LocalSitesProfiles.current
 val person=people?.let{array->(0 until array.length()).mapNotNull{array.optJSONObject(it)}.firstOrNull{it.optString("role")==role}?:array.optJSONObject(index)}
 val name=sitesFeatureRoleName(role)
 Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
  Box(avatarMotion){if(person!=null)CoupleAvatar(repo,p,person,34)else CoupleAvatarFallback(role,name,34)}
  Text(name,style=MaterialTheme.typography.bodyMedium,color=if(index==0)DiarySage else DiaryPingInk)
 }
}

@Composable internal fun QuestionsPage(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val page by repo.state.collectAsState();val read by repo.questions.view.collectAsState();val f by repo.questions.state.collectAsState()
 val drafts by repo.questions.localDrafts.collectAsState();val assignment by repo.questions.assignment.collectAsState()
 val storedHistory by repo.questions.inlineHistory.collectAsState();val historyScope by repo.questions.inlineHistoryScope.collectAsState()
 val notification=LocalSitesNotificationTarget.current
 val historical=page.screen==Screen.QUESTION_DAY
 val returned=remember(p.nonce){if(historical)null else repo.questions.takeHistoryReturn(p)}
 val v=read.takeUnless{it.history}?:QuestionView()
 val history=storedHistory.takeIf{historyScope==p}?:QuestionView(history=true,incomplete=page.filter=="incomplete")
 val own=if(p.scope.accountKey=="peng")0 else 1
 var confirmation by remember(p){mutableStateOf<FeedbackReceipt?>(null)}
 val feedbackWindow=rememberEmotionFeedbackWindow(repo,p)
 val answerMotion=rememberEmotionPulse(confirmation){feedbackWindow()!=null}
 var review by remember(p.nonce){mutableStateOf<JSONObject?>(null)}
 var expanded by remember(p.nonce){mutableStateOf(returned?.draftsExpanded?:false)}
 var reveal by remember(p.nonce){mutableStateOf(returned?.revealToday?:notification)}
 val scroll=remember(p.nonce){ScrollState(0)}
 val origin=remember(p.nonce){returned?.scroll?:page.scroll}
 val rowTops=remember(p.nonce){mutableMapOf<String,Int>()}
 var viewportTop by remember(p.nonce){mutableFloatStateOf(0f)}
 fun openPast(date:String){act{
  val anchor=date.takeIf{rowTops.containsKey(it)}?:rowTops.entries.filter{it.value<=scroll.value}.maxByOrNull{it.value}?.key
  val intent=if(!historical)repo.questions.captureHistoryReturn(p,date,reveal,expanded,scroll.value,anchor,anchor?.let{rowTops.getValue(it)-scroll.value}?:0)else null
  repo.scroll(p,scroll.value)
  repo.go(p,Screen.QUESTION_DAY,date,onEnter={child->if(intent!=null)repo.questions.bindHistoryReturn(child,intent)})
 }}
 LaunchedEffect(p.nonce){
  try{
   if(!historical)repo.questions.loadInlineHistory(p,page.filter=="incomplete")
   withFrameNanos{};withFrameNanos{}
   val seenCursors=mutableSetOf<String>()
   while(!historical&&repo.current(p)&&repo.questions.inlineHistory.value.nextCursor!=null&&
    (origin>scroll.maxValue||returned?.needsMore(repo.questions.inlineHistory.value)==true)){
    val previous=repo.questions.inlineHistory.value
    val cursor=previous.nextCursor?:break
    if(!seenCursors.add(cursor))break
    repo.questions.loadInlineHistory(p,previous.incomplete,cursor)
    withFrameNanos{};withFrameNanos{}
    if(repo.questions.inlineHistory.value.phase!="READY"||repo.questions.inlineHistory.value.nextCursor==cursor)break
   }
   if(repo.current(p))scroll.scrollTo(featureListRestoredScroll(origin,returned?.anchorDate?.let{rowTops[it]},returned?.anchorOffset?:0,scroll.maxValue))
   snapshotFlow{scroll.value}.distinctUntilChanged().collect{if(repo.current(p))repo.scroll(p,it)}
  }catch(e:CancellationException){throw e}catch(_:Exception){}
 }
 fun edit(text:String){repo.questions.editDisplayedAnswer(p,text.take(2000))?.let{ticket->act{repo.questions.persistEdit(p,ticket)}}}
 fun saveAnswer(shown:String,displayed:Boolean=true){
  val startedIn=feedbackWindow()
  val ticket=if(displayed&&f.phase in listOf("READ_ONLY","SAVED"))repo.questions.editDisplayedAnswer(p,shown)else null
  act{
   if(ticket!=null)repo.questions.persistEdit(p,ticket)
   val before=repo.questions.state.value
   repo.questions.submit(p)
   val saved=repo.questions.state.value
   if(repo.current(p)&&saved.phase=="SAVED"){
    if(displayed&&historical&&!notification)repo.back(p)
    else{
     if(startedIn!=null&&startedIn===feedbackWindow())confirmation=before.confirmedAnswer(saved,repo.questions.view.value)
     if(displayed&&!historical){reveal=true;repo.questions.loadInlineHistory(p,history.incomplete,preserveLoaded=true)}
    }
   }
  }
 }
 val body:@Composable ColumnScope.()->Unit={
  if(v.phase in listOf("FAILED","STALE"))TextButton(onClick={act{repo.questions.resume(p)}},modifier=Modifier.heightIn(min=44.dp).testTag("question-read-retry")){Text("重新加载")}
  if(v.phase=="STALE")Notice("暂时无法更新，当前显示的是上次加载的内容。",true)
  if(assignment.date.isNotBlank())Column(Modifier.fillMaxWidth().testTag("question-assignment-review"),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Text("当天题目 · ${assignment.date}",style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("question-assignment-date"))
   if(assignment.message.isNotBlank())Notice(questionAssignmentCopy(assignment),assignment.phase!="ACK",Modifier.testTag("question-assignment-status"))
   if(assignment.frozen.isNotBlank()&&assignment.phase!="UNREADABLE")OutlinedButton(enabled=assignment.phase!="CHECKING",onClick={act{repo.questions.reviewAssignment(p,assignment.frozen)}},modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).testTag("question-assignment-check")){Text(if(assignment.phase=="CHECKING")"正在确认…"else"核对题目结果")}
  }
  when(v.phase){
   "LOADING"->Text("正在加载题目…")
   "FAILED"->Notice("暂时无法加载题目和回答。",true)
   else->{
    val day=v.day
    if(day==null&&v.phase=="READY")Text(if(v.exhausted)"暂无新问题"else"这一天没有题目。",modifier=Modifier.testTag(if(v.exhausted)"question-exhausted"else"question-no-assignment"),color=DiarySecondary)
    else if(day!=null){
     val answered=day.getJSONArray("answered");val ownAnswered=answered.optBoolean(own);val peerAnswered=answered.optBoolean(1-own)
     val answers=day.optJSONObject("answers")?:JSONObject()
     val matching=f.assignmentId==day.getString("id")&&f.date==day.getString("date")
     val confirmingRead=matching&&f.phase=="SAVED"&&f.revision!=day.optLong("ownRevision")
     val editable=matching&&!confirmingRead&&v.phase=="READY"&&f.frozen==null&&!f.leaving&&f.phase in listOf("EDIT","READ_ONLY","SAVED")
     val currentInput=if(historical||f.phase !in listOf("READ_ONLY","SAVED"))f.text else ""
     val saved=answers.optString(own.toString()).takeIf{ownAnswered&&answers.has(own.toString())}
     val pulse=if(ownAnswered&&confirmation?.id==f.answerId&&confirmation?.revision==day.optLong("ownRevision"))answerMotion else Modifier
     val pulseOnAvatar=reveal&&(!historical||notification)
     Text(day.getString("date")+if(!historical)" · 今天的问题"else"",style=MaterialTheme.typography.bodySmall,color=DiaryMeta,
      modifier=Modifier.testTag("question-original-date").then(if(pulseOnAvatar||!historical)Modifier else pulse))
     Text(day.getString("question"),style=MaterialTheme.typography.headlineMedium,modifier=Modifier.testTag("question-snapshot").actuallyVisible(repo,p,"question:${day.getString("id")}:${day.optJSONArray("activityNotifications")}"){repo.notifications.activityVisible(p,"question",day.getString("date"))})
     if(day.optString("source")=="legacy-missing")Text("这道旧题没有保存题目内容",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
     if(!historical||notification){
      if(ownAnswered){
       if(!notification)TextButton(onClick={reveal=!reveal},contentPadding=PaddingValues(horizontal=0.dp),modifier=Modifier.heightIn(min=48.dp).testTag("question-reveal")){
        Text(if(reveal)"收起答案"else if(peerAnswered)"查看双方答案"else"查看我的答案");Spacer(Modifier.width(8.dp));DiaryIcon(if(reveal)"up"else"down",size=16.dp,modifier=if(pulseOnAvatar)Modifier else pulse)
       }
       AnimatedVisibility(reveal,enter=expandVertically(MotionTokens.page())+fadeIn(MotionTokens.icon()),exit=shrinkVertically(MotionTokens.page())+fadeOut(MotionTokens.icon())){
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
         for(index in 0..1)Surface(color=if(index==own)DiaryRoseSurface else MaterialTheme.colorScheme.surfaceVariant,shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth()){
          Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
           QuestionAnswerIdentity(repo,p,index,if(index==own)pulse else Modifier)
           val answer=answers.optString(index.toString()).takeIf{answered.optBoolean(index)&&answers.has(index.toString())}
           Text(answer?:"TA 还没有留下答案。",style=MaterialTheme.typography.bodyLarge,modifier=Modifier.testTag("question-answer-$index"))
          }
         }
        }
       }
      }else Row(Modifier.fillMaxWidth().testTag("question-peer-locked"),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(8.dp)){
       DiaryIcon("lock",tint=DiaryMeta,size=18.dp);Text("回答之后可以看到 TA 的答案。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
      }
     }
     val editingSaved=historical||!ownAnswered||f.phase !in listOf("READ_ONLY","SAVED")||f.frozen!=null||f.text.isNotBlank()
     if(confirmingRead)Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
      Text("我的答案",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
      Text(f.text,style=MaterialTheme.typography.bodyLarge)
      Text(if(v.phase=="STALE")"答案已保存，暂时无法刷新。"else"答案已保存，正在更新…",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("question-save-confirmed"))
     }
     else if(editingSaved&&(editable||matching&&f.text.isNotBlank()||matching&&f.frozen!=null))SitesFeatureTextField(currentInput,::edit,"我的答案","question-text",enabled=editable,
      placeholder="想到什么，就写一点什么……",multiline=true,minimumLines=2,
      isError=trimQuestionText(currentInput).length>2000)
     if(!historical&&saved!=null&&!editingSaved)OutlinedButton(onClick={edit(saved)},enabled=editable,shape=MaterialTheme.shapes.small,modifier=Modifier.heightIn(min=44.dp).testTag("question-edit-again")){Text("修改我的答案")}
     if(matching&&f.message.isNotBlank()&&f.phase !in listOf("SAVED","READ_ONLY","SENDING")&&(f.phase!="EDIT"||f.message.startsWith("尚未保存")))EditorStatusNotice(editorStatusCopy(f.phase,f.message,f.frozen!=null,f.pending),f.message,f.phase!="EDIT",Modifier.testTag("question-status"))
     if(editingSaved&&(editable||matching&&f.frozen!=null&&f.phase in listOf("PENDING","SENDING")))Button(enabled=!f.pending&&!f.leaving&&f.phase!="SENDING"&&(f.frozen!=null||currentInput.hasDraftText()&&trimQuestionText(currentInput).length<=2000),onClick={saveAnswer(currentInput)},shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("question-save")){
      Text(if(f.phase=="SENDING")"保存中…"else if(f.frozen!=null)"重试保存"else if(historical){if(ownAnswered)"保存修改"else"保存答案"}else"保存我的答案")
     }
     if(matching&&f.phase=="CONFLICT")OutlinedButton(onClick={act{review=repo.questions.fetchConflict(p).let{JSONObject(it.toString())}}},modifier=Modifier.heightIn(min=44.dp).testTag("question-review")){Text("核对回答变化")}
    }
   }
  }
  if(f.assignmentId.isNotBlank()&&(v.phase=="FAILED"||v.day?.optString("id")!=f.assignmentId)){
   Text("${f.date}\n${f.question}\n${f.text}",Modifier.testTag("question-offline-original"))
   if(f.phase=="PENDING"&&f.frozen!=null){Notice("暂时无法确认回答是否保存成功。",true,Modifier.testTag("question-status"));Button(onClick={saveAnswer(f.text,displayed=false)},modifier=Modifier.heightIn(min=48.dp).testTag("question-save")){Text("重试保存回答")}}
  }
  if(f.phase=="REVIEW_REQUIRED"&&f.frozen!=null)OutlinedButton(onClick={act{repo.questions.reopenRefused(p,checkNotNull(f.frozen))}},modifier=Modifier.heightIn(min=44.dp).testTag("question-rejected-review")){Text("核对回答结果")}
  if(!historical){
   Column(Modifier.fillMaxWidth().testTag("question-inline-history"),verticalArrangement=Arrangement.spacedBy(8.dp)){
    HorizontalDivider(color=DiaryDivider,modifier=Modifier.padding(top=8.dp))
    Text(if(history.incomplete)"以前没答完"else"历史问答",style=MaterialTheme.typography.titleLarge,modifier=Modifier.padding(top=8.dp))
    TextButton(onClick={act{repo.questions.selectInlineHistory(p,!history.incomplete,scroll.value)}},contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=44.dp).testTag("question-incomplete").semantics{selected=history.incomplete}){Text(if(history.incomplete)"返回全部历史问答"else"以前没答完 · ${history.incompleteCount}")}
    for(day in history.items){
     val alreadyAnswered=day.getJSONArray("answered").optBoolean(own)
     val marker=if(alreadyAnswered)Modifier.actuallyVisible(repo,p,"question:${day.getString("id")}:${day.getJSONArray("answered")}"){repo.notifications.activityVisible(p,"question",day.getString("date"))}else Modifier
     SitesQuestionHistoryItem(day,own,{openPast(day.getString("date"))},marker.onGloballyPositioned{
      rowTops[day.getString("date")]=(it.positionInRoot().y-viewportTop+scroll.value).roundToInt()
     })
    }
    if(history.phase=="LOADING")Text("正在打开以前的问题…",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
    if(history.phase in listOf("FAILED","STALE"))TextButton(onClick={act{repo.questions.loadInlineHistory(p,history.incomplete,preserveLoaded=true)}},modifier=Modifier.testTag("question-history-retry")){Text("以前的问题暂时没打开，再试一次吧。")}
    if(history.phase=="READY"&&history.items.isEmpty())Text(if(history.incomplete)"以前的问题都答完了。"else"还没有历史问答。",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
    if(history.nextCursor!=null)TextButton(enabled=history.phase!="LOADING",onClick={act{repo.questions.loadInlineHistory(p,history.incomplete,history.nextCursor)}},modifier=Modifier.heightIn(min=44.dp).testTag("question-more")){Text("查看更多")}
   }
  }
  val others=drafts.filter{it.optString("assignmentId")!=f.assignmentId||it.optString("date")!=f.date}
  if(others.isNotEmpty()){
   TextButton(onClick={expanded=!expanded},modifier=Modifier.heightIn(min=44.dp).testTag("questions-drafts")){Text("未保存的回答草稿 · ${others.size} 份 · ${if(expanded)"收起"else"展开"}")}
   if(expanded)for(draft in others)Column{
    TextButton(onClick={openPast(draft.getString("date"))},modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).testTag("question-draft-${draft.getString("date")}")){Text("${draft.getString("date")} · ${if(!draft.isNull("frozen"))"暂时无法确认回答是否保存成功"else"尚未提交"}")}
    LocalDraftDeleteAction(repo,p,"questions",draft.getString("assignmentId")+"_"+draft.getString("date"),act){repo.go(p,Screen.QUESTION_DAY,draft.getString("date"))}
   }
  }
 }
 if(historical){
  if(notification)Column(Modifier.fillMaxSize().verticalScroll(scroll).imePadding().padding(20.dp).testTag("questions-screen"),verticalArrangement=Arrangement.spacedBy(16.dp),content=body)
  else SitesFeatureSurface(if(v.day?.getJSONArray("answered")?.optBoolean(own)==true)"修改我的答案"else"补答我的答案","",{act{repo.back(p)}},sheet=false,interactive=!f.leaving&&f.phase!="SENDING",tag="question-history-surface"){
   Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(scroll).imePadding().padding(horizontal=20.dp).padding(bottom=20.dp).testTag("questions-screen"),verticalArrangement=Arrangement.spacedBy(16.dp),content=body)
  }
 }else Column(Modifier.fillMaxSize().onGloballyPositioned{viewportTop=it.positionInRoot().y}.verticalScroll(scroll).imePadding().testTag("questions-screen")){
  LocalSitesBrandHeader.current(20.dp)
  Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
   TextButton(onClick={act{repo.go(p,Screen.OURS)}},contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=48.dp).testTag("sites-back-ours")){
    DiaryIcon("back",size=16.dp);Spacer(Modifier.width(8.dp));Text("返回「我们的」",style=MaterialTheme.typography.bodySmall)
   }
   Text("今晚聊什么",style=MaterialTheme.typography.titleLarge)
   Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp),content=body)
  }
 }
 review?.let{shown->AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest={review=null},title={Text("核对我的回答")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Text("已保存的回答\n${shown.getString("date")} · ${shown.getString("question")}\n${shown.getString("text")}",Modifier.testTag("question-review-synced"));Text("这次修改：\n${f.text}",Modifier.testTag("question-review-local"));Text("确认后，点击「保存我的答案」才会生效。")
 }},confirmButton={TextButton(onClick={act{repo.questions.review(p,shown);review=null}},modifier=Modifier.heightIn(min=44.dp).testTag("question-review-confirm")){Text("已确认，继续修改")}},dismissButton={TextButton(onClick={review=null}){Text("暂不核对")}})}
}
