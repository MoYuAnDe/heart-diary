package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** ECMAScript TrimString whitespace, measured in UTF-16 units by Kotlin String.length. */
fun trimQuestionText(value:String)=value.trim{ch->ch in '\u0009'..'\u000D'||ch in '\u2000'..'\u200A'||ch in charArrayOf('\u0020','\u00A0','\u1680','\u2028','\u2029','\u202F','\u205F','\u3000','\uFEFF')}

// Read projections never enter Room. Only the current account's original form is encrypted there.
data class QuestionForm(val assignmentId:String="",val date:String="",val question:String="",val text:String="",val revision:Long?=null,val answerId:String?=null,val frozen:String?=null,val phase:String="EDIT",val pending:Boolean=false,val leaving:Boolean=false,val message:String="",val remote:JSONObject?=null)
data class QuestionView(val phase:String="LOADING",val today:String="",val day:JSONObject?=null,val items:List<JSONObject> = emptyList(),val history:Boolean=false,val incomplete:Boolean=false,val nextCursor:String?=null,val total:Int=0,val incompleteCount:Int=0,val exhausted:Boolean=false)
data class QuestionHome(val phase:String="LOADING",val today:String="",val day:JSONObject?=null)
data class QuestionCatalog(val phase:String="LOADING",val revision:Long=0,val rows:List<JSONObject> = emptyList(),val text:String="",val message:String="",val frozen:String?=null,val method:String="PUT",val review:JSONObject?=null)
data class QuestionAssignmentReview(val date:String="",val frozen:String="",val phase:String="PENDING",val message:String="")
internal object QuestionFormRuntimeProbe {
 @Volatile var beforePersist:(suspend(PageStamp)->Unit)?=null
 suspend fun persist(p:PageStamp){if(BuildConfig.DEBUG)beforePersist?.invoke(p)}
}
class QuestionsRepository internal constructor(private val data:PageData,private val pageAccess:PageAccess,private val privateReads:PrivateReads,private val dateSelected:suspend (PageStamp,String)->Unit,private val tabSelected:suspend (PageStamp,String,String?,Int)->Unit){
 val state=MutableStateFlow(QuestionForm());val view=MutableStateFlow(QuestionView());val home=MutableStateFlow(QuestionHome());val catalog=MutableStateFlow(QuestionCatalog());val localDrafts=MutableStateFlow<List<JSONObject>>(emptyList());val assignment=MutableStateFlow(QuestionAssignmentReview())
 val inlineHistory=MutableStateFlow(QuestionView(history=true))
 val inlineHistoryScope=MutableStateFlow<PageStamp?>(null)
 private var inlineHistoryGeneration=0L
 private val mutex=Mutex();private val reads=Mutex();private val tabChanges=Mutex();private var sequence=0L
 private val historyTabs=mutableMapOf<String,QuestionView>()
 private val historyReturns=QuestionHistoryReturns()
 private var originalTodayDate:String?=null
 fun clear(){historyReturns.leaving(pageAccess.value);sequence++;inlineHistoryGeneration++;inlineHistory.value=QuestionView(history=true);inlineHistoryScope.value=null;view.value=QuestionView();home.value=QuestionHome();state.value=QuestionForm();catalog.value=QuestionCatalog();localDrafts.value=emptyList();assignment.value=QuestionAssignmentReview();historyTabs.clear();originalTodayDate=null}
 internal fun captureHistoryReturn(p:PageStamp,date:String,revealToday:Boolean,draftsExpanded:Boolean,scroll:Int,anchorDate:String?,anchorOffset:Int):QuestionHistoryReturn {
  checkPage(p);own(p);val page=pageAccess.value;check(page.screen==Screen.QUESTIONS)
  val history=inlineHistory.value.takeIf{inlineHistoryScope.value==p&&it.incomplete==(page.filter=="incomplete")}
  return QuestionHistoryReturn(p.scope,checkedMoodDate(date),page.filter,revealToday,draftsExpanded,scroll.coerceAtLeast(0),history?.items?.size?:0,
   history?.items?.map{it.getString("date")}?.minOrNull(),anchorDate?.let(::checkedMoodDate),anchorOffset)
 }
 internal fun bindHistoryReturn(p:PageStamp,intent:QuestionHistoryReturn){checkPage(p);check(pageAccess.value.stamp==p);historyReturns.bind(pageAccess.value,intent)}
 internal fun takeHistoryReturn(p:PageStamp):QuestionHistoryReturn? {checkPage(p);check(pageAccess.value.screen==Screen.QUESTIONS);return historyReturns.take(pageAccess.value)}
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)){"STALE_QUESTION_PAGE"}}
 private fun key(p:PageStamp)="questions-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun catalogKey(p:PageStamp)="questions-catalog|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun slot(f:QuestionForm)="${f.assignmentId}_${checkedMoodDate(f.date)}"
 private fun own(p:PageStamp)=when(p.scope.accountKey){"peng"->0;"ping"->1;else->error("MEMBER_QUESTIONS_ONLY")}
 private fun nullable(j:JSONObject,k:String)=if(j.isNull(k))null else j.getString(k)
 private fun revision(j:JSONObject,k:String)=if(j.isNull(k))null else j.getLong(k)
 private fun list(j:JSONArray)=(0 until j.length()).map{j.getJSONObject(it)}
 private fun exhausted(j:JSONObject)=j.has("day")&&j.isNull("day")&&j.optString("availability")=="exhausted"
 private fun keepOriginal(f:QuestionForm)=f.pending||f.frozen!=null||f.phase=="EDIT"&&f.text.hasDraftText()
 private suspend fun all(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p),id){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  removeLocalForm(data,pageAccess,p,key(p),id){sequence++;localDrafts.value=localDrafts.value.filter{it.optString("assignmentId")+"_"+it.optString("date")!=id};if(state.value.date.isNotBlank()&&slot(state.value)==id)state.value=QuestionForm()}
 }
 private fun encode(f:QuestionForm)=JSONObject().put("assignmentId",f.assignmentId).put("date",f.date).put("question",f.question).put("text",f.text).put("revision",f.revision?:JSONObject.NULL).put("answerId",f.answerId?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL).put("phase",f.phase).put("message",f.message).put("remote",f.remote?:JSONObject.NULL)
 private fun decode(j:JSONObject)=QuestionForm(assignmentId=j.getString("assignmentId"),date=checkedMoodDate(j.getString("date")),question=j.getString("question"),text=j.getString("text"),revision=revision(j,"revision"),answerId=nullable(j,"answerId"),frozen=nullable(j,"frozen"),phase=j.optString("phase","EDIT"),message=j.optString("message"),remote=j.optJSONObject("remote"))
 private suspend fun save(p:PageStamp,f:QuestionForm,publish:Boolean=true){checkPage(p);val forms=all(p);checkPage(p);if(f.phase in listOf("SAVED","READ_ONLY"))forms.remove(slot(f))else forms.put(slot(f),encode(f));check(data.writePageCache(p.scope,key(p),forms.toString(),current={pageAccess.current(p)}));checkPage(p);localDrafts.value=forms.keys().asSequence().filter{!it.startsWith("assignment_")}.map{forms.getJSONObject(it)}.filter{keepLocalFormDraft("questions",it)}.toList();if(publish)state.value=f}
 private suspend fun request(p:PageStamp,method:String,path:String,body:String?=null,draftSlot:String?=null):cn.heartdiary.m1.lab.sync.ApiReply{checkPage(p);val a=data.pageSession(p.scope);checkPage(p);val r=data.api.call(method,path,a.token,body,draftSubmission=draftSlot?.let{data.preparePrivateFormSubmission(p.scope,key(p),it)});checkPage(p);if(r.status==401&&method=="GET")data.applyUnauthorized(CapturedResponse(p.scope,401,r.body),current={pageAccess.current(p)});return r}
 private fun envelope(p:PageStamp,payload:JSONObject,rev:Long?)=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",rev?:JSONObject.NULL).put("payload",payload).toString()
 private fun validateDay(p:PageStamp,j:JSONObject,today:String):JSONObject{check(j.getString("date")<=today);checkedMoodDate(j.getString("date"));check(j.getString("id").isNotBlank()&&j.getString("question").isNotBlank());val answered=j.getJSONArray("answered");check(answered.length()==2);val index=own(p);if(!answered.getBoolean(index)||!answered.getBoolean(1-index))check(!j.getJSONObject("answers").has((1-index).toString())){"UNAUTHORIZED_PEER_ANSWER"};return j}
 private fun assignmentOperation(p:PageStamp,date:String,shown:String):String {
  checkPage(p);own(p);val page=pageAccess.value;check(page.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY)&&!view.value.history&&(page.id==null||page.id==date)){"ASSIGNMENT_ROUTE_CHANGED"}
  checkedMoodDate(date);val wire=JSONObject(shown);check(wire.has("expectedRevision")&&wire.isNull("expectedRevision")&&wire.getJSONObject("payload").length()==1&&wire.getJSONObject("payload").getString("date")==date){"ASSIGNMENT_BINDING_CHANGED"}
  return originalOperation(p,shown,null)
 }
 private suspend fun originalAssignment(p:PageStamp,shown:String):Pair<String,String>{
  checkPage(p);val retained=assignment.value;check(retained.date.isNotBlank()&&retained.frozen==shown){"ASSIGNMENT_REQUEST_CHANGED"};val operation=assignmentOperation(p,retained.date,shown)
  val forms=all(p);checkPage(p);check(forms.opt("assignment_${retained.date}")==shown){"ASSIGNMENT_REQUEST_CHANGED"};return retained.date to operation
 }
 private suspend fun loadAssignmentReviewLocked(p:PageStamp,date:String){
  checkPage(p);val day=checkedMoodDate(date);val forms=all(p);checkPage(p);val value=forms.opt("assignment_$day")
  if(value==null){assignment.value=QuestionAssignmentReview();return}
  val shown=value as? String?:""
  assignment.value=try{assignmentOperation(p,day,shown);QuestionAssignmentReview(day,shown,message="可以核对原日期的题目分配结果。原请求已保留。")}catch(_:Exception){QuestionAssignmentReview(day,shown,"UNREADABLE","无法核对旧请求的日期或账号，原记录已保留。")}
 }
 suspend fun loadAssignmentReview(p:PageStamp,date:String)=mutex.withLock{loadAssignmentReviewLocked(p,date)}
 /** Inspect this exact frozen assignment. A missing receipt never creates another question. */
 suspend fun reviewAssignment(p:PageStamp,shown:String){
  val original=mutex.withLock{val bound=originalAssignment(p,shown);assignment.value=assignment.value.copy(phase="CHECKING",message="正在核对旧请求的结果…");bound}
  try{val receipt=request(p,"GET","/api/v1/operations/${original.second}");checkPage(p)
   val acknowledged=originalReceiptDecision(receipt.status,receipt.body,"question_assignment","day:${original.first}",1)=="ACK"
   val day=if(acknowledged)request(p,"GET","/api/v2/questions?date=${original.first}")else null;checkPage(p)
   applyAssignmentReceipt(p,shown,receipt.status,receipt.body,day?.status?:0,day?.body?:JSONObject())
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))applyAssignmentReceipt(p,shown,0,JSONObject(),0,JSONObject())}
 }
 internal suspend fun applyAssignmentReceipt(p:PageStamp,shown:String,status:Int,body:JSONObject,dayStatus:Int,dayBody:JSONObject):Unit=mutex.withLock {
  val(date,_)=originalAssignment(p,shown)
  when(originalReceiptDecision(status,body,"question_assignment","day:$date",1)){
   "ACK"->{
    val valid=try{dayStatus==200&&checkedMoodDate(dayBody.getString("today"))>=date&&validateDay(p,dayBody.getJSONObject("day"),dayBody.getString("today")).let{it.getString("date")==date&&it.getString("id")=="day:$date"}}catch(_:Exception){false}
    if(!valid){assignment.value=assignment.value.copy(phase="UNCONFIRMED",message="旧请求已成功，但暂时没读到原日期的题目。原请求已保留，请稍后再核对。");return@withLock}
    acceptDayRead(p,dayBody,date,true);checkPage(p)
    val forms=all(p);checkPage(p);check(forms.opt("assignment_$date")==shown){"ASSIGNMENT_REQUEST_CHANGED"};forms.remove("assignment_$date")
    check(data.writePageCache(p.scope,key(p),forms.toString(),current={pageAccess.current(p)}));checkPage(p)
    assignment.value=QuestionAssignmentReview(date,phase="ACK",message="已核对成功，下方是原日期的题目。")
   }
   "ABSENT"->assignment.value=assignment.value.copy(phase="ABSENT",message="没有找到旧请求的成功记录，原请求已保留。今天的题目会自动分配。")
   else->{assignment.value=assignment.value.copy(phase="UNCONFIRMED",message="暂时无法确认旧请求的结果，原请求已保留，请稍后再核对。");if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body),current={pageAccess.current(p)})}
  };Unit
 }
 suspend fun enterHome(p:PageStamp){checkPage(p);check(pageAccess.value.screen==Screen.HOME);if(p.scope.accountKey!="admin")refreshHome(p)}
 suspend fun selectTab(p:PageStamp,filter:String,position:Int)=tabChanges.withLock {
  checkPage(p);val page=pageAccess.value
  check(page.screen==Screen.QUESTIONS&&p.scope.accountKey in listOf("peng","ping")&&filter in listOf("","all","incomplete"))
  val from=page.filter.takeIf{it in listOf("all","incomplete")}.orEmpty()
  if(from==filter)return@withLock
  flushPending(p)
  try{
   checkPage(p)
   val previous=view.value
   if(from.isNotEmpty()&&previous.history&&previous.phase in listOf("READY","STALE"))historyTabs[from]=previous
   if(from.isEmpty())originalTodayDate=state.value.takeIf{keepOriginal(it)}?.date?.takeIf{it.isNotBlank()}
   tabSelected(p,filter,originalTodayDate.takeIf{filter.isEmpty()},position)
   val cached=historyTabs[filter]?.takeIf{it.today==StoryReadingPolicy.today().toString()}
   if(cached!=null){checkPage(p);state.value=QuestionForm();assignment.value=QuestionAssignmentReview();view.value=cached}
   else load(p,history=filter.isNotEmpty(),incomplete=filter=="incomplete")
  }finally{cancelLeaving(p)}
 }
 suspend fun enter(p:PageStamp){
  checkPage(p);val page=pageAccess.value
  when(page.screen){
   Screen.HOME->enterHome(p)
   Screen.QUESTION_CATALOG->loadCatalog(p)
   Screen.QUESTIONS->if(p.scope.accountKey=="admin")loadCatalog(p)else load(p)
   Screen.QUESTION_DAY->load(p,checkedMoodDate(checkNotNull(page.id)))
   else->error("NOT_A_QUESTION_PAGE")
  }
 }
 /** Independent history never resets the current answer, assignment, or frozen request. */
 internal fun acceptInlineHistory(p:PageStamp,body:JSONObject,incomplete:Boolean,cursor:String?=null){
  checkPage(p);check(pageAccess.value.screen==Screen.QUESTIONS);own(p)
  val today=checkedMoodDate(body.getString("today"))
  val rows=list(body.getJSONArray("items")).map{validateDay(p,it,today).also{day->check(day.getString("date")<today)}}
  val previous=inlineHistory.value.takeIf{inlineHistoryScope.value==p&&it.incomplete==incomplete&&it.today==today}
  val combined=((if(cursor!=null)previous?.items.orEmpty()else emptyList())+rows).distinctBy{it.getString("id")}
  val total=body.getInt("total");val incompleteCount=body.getInt("incompleteCount");check(total>=combined.size&&incompleteCount>=0)
  val next=nullable(body,"nextCursor")?.also{checkedMoodDate(it);check(it!=cursor)}
  inlineHistoryScope.value=p
  inlineHistory.value=QuestionView("READY",today,items=combined,history=true,incomplete=incomplete,nextCursor=next,total=total,incompleteCount=incompleteCount)
 }
 suspend fun loadInlineHistory(p:PageStamp,incomplete:Boolean=false,cursor:String?=null,preserveLoaded:Boolean=false){
  checkPage(p);check(pageAccess.value.screen==Screen.QUESTIONS);own(p)
  val ticket=++inlineHistoryGeneration
  val previous=inlineHistory.value.takeIf{inlineHistoryScope.value==p&&it.incomplete==incomplete}?:QuestionView(history=true,incomplete=incomplete)
  inlineHistoryScope.value=p
  inlineHistory.value=if(cursor!=null||preserveLoaded)previous.copy(phase="LOADING")else QuestionView(history=true,incomplete=incomplete)
  fun current()=pageAccess.current(p)&&pageAccess.value.screen==Screen.QUESTIONS&&inlineHistoryScope.value==p&&ticket==inlineHistoryGeneration
  try{
   var next=cursor
   val pages=if(preserveLoaded)maxOf(1,(previous.items.size+19)/20)else 1
   for(index in 0 until pages){
    val response=request(p,"GET","/api/v2/questions?view=${if(incomplete)"incomplete"else"all"}"+(next?.let{"&cursor=${checkedMoodDate(it)}"}?:""))
    if(!current())return
    check(response.status==200)
    acceptInlineHistory(p,response.body,incomplete,next)
    next=inlineHistory.value.nextCursor
    if(next==null)break
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){
   if(current())inlineHistory.value=if(previous.phase in listOf("READY","STALE")||previous.items.isNotEmpty())previous.copy(phase="STALE")else QuestionView("FAILED",history=true,incomplete=incomplete)
  }
 }
 suspend fun selectInlineHistory(p:PageStamp,incomplete:Boolean,position:Int){
  checkPage(p);check(pageAccess.value.screen==Screen.QUESTIONS)
  tabSelected(p,if(incomplete)"incomplete"else"",state.value.date.takeIf{it.isNotBlank()},position)
  loadInlineHistory(p,incomplete)
 }
 /** Typing into the displayed saved answer explicitly starts a new optimistic edit. */
 fun editDisplayedAnswer(p:PageStamp,text:String):Long? {
  val f=state.value;val current=view.value
  if(f.phase in listOf("READ_ONLY","SAVED")&&pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY)&&!current.history&&current.phase=="READY"&&current.day?.optString("id")==f.assignmentId&&current.day?.optString("date")==f.date&&f.frozen==null&&!f.pending&&!f.leaving){
   state.value=f.copy(phase="EDIT",message="",remote=null)
  }
  return editVisible(p,text)
 }
 suspend fun refreshHome(p:PageStamp)=reads.withLock{
  checkPage(p);check(pageAccess.value.screen==Screen.HOME);own(p)
  val homeRead=homeReadContext();val expected=homeRead?.date?:StoryReadingPolicy.today().toString()
  if(home.value.today.isNotBlank()&&home.value.today!=expected)home.value=QuestionHome()
  fun data(j:JSONObject,phase:String):QuestionHome {
   val today=checkedMoodDate(j.getString("today"));check(today==expected){"HOME_QUESTION_DATE_UNCONFIRMED"}
   if(exhausted(j))return QuestionHome(phase,today)
   val d=j.getJSONObject("day")
   check(!d.has("answers")&&checkedMoodDate(d.getString("date"))==today&&d.getString("id").isNotBlank()&&d.getString("question").isNotBlank()&&d.getJSONArray("answered").length()==2)
   return QuestionHome(phase,today,d)
  }
  try{val r=privateReads.get(p,"/api/v2/questions/today"){if(it.optString("today")==expected&&home.value.today!=expected)home.value=data(it,"STALE")}
   if(r.status in missingPrivateRead){home.value=QuestionHome("FAILED");return@withLock};check(r.status==200)
   home.value=data(r.body,"READY")
  }catch(e:CancellationException){throw e}catch(e:Exception){if(homeRead?.failure==null)homeRead?.failure=readFailureKind(e);if(pageAccess.current(p)&&homeRead?.current?.invoke()!=false)home.value=home.value.copy(phase=if(home.value.phase in listOf("READY","STALE"))"STALE"else"FAILED")}
 }
 /** A passive read cannot replace an active answer or rebase its original revision/request. */
 internal suspend fun acceptDayRead(p:PageStamp,body:JSONObject,date:String?,preserveForm:Boolean){
  checkPage(p);check(pageAccess.value.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY));val today=checkedMoodDate(body.getString("today"))
  val day=body.optJSONObject("day")?.let{validateDay(p,it,today)};check(date==null||day==null||day.getString("date")==checkedMoodDate(date))
  val emptyToday=(date==null||date==today)&&exhausted(body)
  if(date==null||date==today)check(day?.getString("date")==today||emptyToday){"TODAY_QUESTION_UNAVAILABLE"}
  if(emptyToday){
   if(!preserveForm&&!keepOriginal(state.value))state.value=QuestionForm()
   view.value=QuestionView("READY",today,exhausted=true)
   return
  }
  if(preserveForm&&state.value.assignmentId.isNotBlank()){view.value=QuestionView("READY",today,day);return}
  if(day==null){view.value=QuestionView("READY",today);return}
  val index=own(p)
  val fresh=QuestionForm(assignmentId=day.getString("id"),date=day.getString("date"),question=day.getString("question"),text=day.getJSONObject("answers").optString(index.toString()),revision=revision(day,"ownRevision"),phase=if(day.getJSONArray("answered").getBoolean(index))"READ_ONLY"else"EDIT")
  val forms=all(p);checkPage(p);val cached=forms.optJSONObject(slot(fresh))?.let(::decode)
  val next=cached?.also{check(it.assignmentId==fresh.assignmentId&&it.date==fresh.date&&it.question==fresh.question)}?.let{it.copy(phase=if(it.frozen!=null&&it.phase in listOf("SENDING","AUTH_REQUIRED"))"PENDING"else it.phase)}?:fresh
  dateSelected(p,day.getString("date"));checkPage(p);view.value=QuestionView("READY",today,day);state.value=next
 }
 /** Refresh today's tab from the server, keeping an in-progress answer bound to its original date. */
 suspend fun resume(p:PageStamp){
  checkPage(p);if(pageAccess.value.screen==Screen.HOME){enterHome(p);return}
  if(pageAccess.value.screen==Screen.QUESTION_CATALOG||p.scope.accountKey=="admin")return
  mutex.withLock{checkPage(p);check(pageAccess.value.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY));val previous=view.value
   try{
    if(previous.history){
     val rows=mutableListOf<JSONObject>();var cursor:String?=null;var today="";var total=0;var incompleteCount=0
     val pages=maxOf(1,(previous.items.size+19)/20)
     for(index in 0 until pages){
      val r=request(p,"GET","/api/v2/questions?view=${if(previous.incomplete)"incomplete"else"all"}"+(cursor?.let{"&cursor=${checkedMoodDate(it)}"}?:""));check(r.status==200)
      val businessToday=checkedMoodDate(r.body.getString("today"));check(today.isBlank()||today==businessToday);today=businessToday
      rows+=list(r.body.getJSONArray("items")).map{validateDay(p,it,today).also{day->check(day.getString("date")<today)}}
      total=r.body.getInt("total");incompleteCount=r.body.getInt("incompleteCount");cursor=nullable(r.body,"nextCursor");if(cursor==null)break
     }
     view.value=QuestionView("READY",today,items=rows,history=true,incomplete=previous.incomplete,nextCursor=cursor,total=total,incompleteCount=incompleteCount)
    }else{
     val date=pageAccess.value.id.takeIf{pageAccess.value.screen==Screen.QUESTION_DAY}
     val r=request(p,"GET","/api/v2/questions"+(date?.let{"?date=${checkedMoodDate(it)}"}?:""));check(r.status==200)
     val form=state.value
     val nextDate=r.body.optJSONObject("day")?.optString("date")?:r.body.optString("today").takeIf{exhausted(r.body)}
     if(date==null&&form.date.isNotBlank()&&nextDate!=null&&form.date!=nextDate){
      if(keepOriginal(form)){
       val original=request(p,"GET","/api/v2/questions?date=${checkedMoodDate(form.date)}");check(original.status==200);acceptDayRead(p,original.body,form.date,true)
      }else{
       view.value=previous.copy(phase="LOADING")
       acceptDayRead(p,r.body,null,false)
      }
     }else acceptDayRead(p,r.body,date,true)
    }
   }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))view.value=previous.copy(phase=if(previous.phase in listOf("READY","STALE"))"STALE"else"FAILED")}
  }
  if(pageAccess.current(p)&&pageAccess.value.screen==Screen.QUESTIONS&&inlineHistoryScope.value==p)
   loadInlineHistory(p,inlineHistory.value.incomplete,preserveLoaded=true)
 }
 suspend fun load(p:PageStamp,date:String?=null,history:Boolean=false,incomplete:Boolean=false,cursor:String?=null)=mutex.withLock{
  checkPage(p);val previous=view.value
  if(cursor==null||!history)view.value=QuestionView(history=history,incomplete=incomplete)
  state.value=QuestionForm();assignment.value=QuestionAssignmentReview()
  try{
   val originals=all(p);checkPage(p);localDrafts.value=originals.keys().asSequence().filter{!it.startsWith("assignment_")}.map{originals.getJSONObject(it)}.toList()
   // Restoring an open editor after midnight must still find its original answer and request.
   val page=pageAccess.value
   val requestedDate=date?:page.id?.takeIf{!history&&page.screen==Screen.QUESTIONS&&localDrafts.value.singleOrNull{d->d.getString("date")==it}?.let{d->keepOriginal(decode(d))}==true}
   if(!history&&requestedDate!=null){localDrafts.value.singleOrNull{it.getString("date")==requestedDate}?.let{cached->val f=decode(cached);state.value=f.copy(phase=if(f.frozen!=null&&f.phase in listOf("SENDING","AUTH_REQUIRED"))"PENDING"else f.phase)}}
   if(!history&&requestedDate!=null&&page.filter=="assignment")loadAssignmentReviewLocked(p,requestedDate)
   val path=if(history)"/api/v2/questions?view=${if(incomplete)"incomplete"else"all"}"+(cursor?.let{"&cursor=${checkedMoodDate(it)}"}?:"")else "/api/v2/questions"+(requestedDate?.let{"?date=${checkedMoodDate(it)}"}?:"")
   val r=request(p,"GET",path);check(r.status==200);val today=checkedMoodDate(r.body.getString("today"))
   if(history){val rows=list(r.body.getJSONArray("items")).map{validateDay(p,it,today).also{d->check(d.getString("date")<today)}};view.value=QuestionView("READY",today,items=(if(cursor!=null&&previous.today==today&&previous.incomplete==incomplete)previous.items else emptyList())+rows,history=true,incomplete=incomplete,nextCursor=nullable(r.body,"nextCursor"),total=r.body.getInt("total"),incompleteCount=r.body.getInt("incompleteCount"))}
   else acceptDayRead(p,r.body,requestedDate,false)
   val forms=all(p);checkPage(p);localDrafts.value=forms.keys().asSequence().filter{!it.startsWith("assignment_")}.map{forms.getJSONObject(it)}.toList()
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))view.value=if(cursor!=null&&history)previous.copy(phase="STALE")else QuestionView("FAILED",history=history,incomplete=incomplete)}
  if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase="READY")
 }
 fun canEdit(p:PageStamp,f:QuestionForm=state.value)=pageAccess.current(p)&&pageAccess.value.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY)&&!view.value.history&&view.value.phase=="READY"&&view.value.day?.optString("id")==f.assignmentId&&view.value.day?.optString("date")==f.date&&f.date<=view.value.today&&f.phase=="EDIT"&&f.frozen==null&&!f.leaving
 fun editVisible(p:PageStamp,text:String):Long?{val f=state.value;if(!canEdit(p,f))return null;state.value=f.copy(text=text,pending=true,message="正在暂存本机…");return ++sequence}
 suspend fun persistEdit(p:PageStamp,ticket:Long)=mutex.withLock{checkPage(p);if(sequence!=ticket)return@withLock;val f=state.value;QuestionFormRuntimeProbe.persist(p);checkPage(p);save(p,f.copy(pending=false),false);if(sequence==ticket)state.value=state.value.copy(pending=false,message=if(f.text.hasDraftText())"已暂存本机，尚未提交"else"")}
 suspend fun flushPending(p:PageStamp){checkPage(p);state.value=state.value.copy(leaving=true);try{mutex.withLock{checkPage(p);if(state.value.pending){save(p,state.value.copy(pending=false),false);state.value=state.value.copy(pending=false)}}}catch(e:Exception){cancelLeaving(p);throw e}}
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p))state.value=state.value.copy(leaving=false)}
 private fun original(p:PageStamp,f:QuestionForm,shown:String):String {
  check(f.phase=="REVIEW_REQUIRED"&&f.frozen==shown){"ORIGINAL_OPERATION_CHANGED"};val op=originalOperation(p,shown,f.revision);val payload=JSONObject(shown).getJSONObject("payload")
  check(payload.getString("assignmentId")==f.assignmentId&&payload.getString("date")==f.date){"QUESTION_ORIGINAL_BINDING_CHANGED"};return op
 }
 suspend fun reopenRefused(p:PageStamp,displayedFrozen:String){
  val op=mutex.withLock{checkPage(p);original(p,state.value,displayedFrozen)}
  try{val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v1/operations/$op",a.token);applyOriginalReceipt(p,displayedFrozen,r.status,r.body)}
  catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))applyOriginalReceipt(p,displayedFrozen,0,JSONObject())}
 }
 internal suspend fun applyOriginalReceipt(p:PageStamp,shown:String,status:Int,body:JSONObject):Unit=mutex.withLock {
  checkPage(p);val f=state.value;original(p,f,shown)
  when(originalReceiptDecision(status,body,"question_answer",f.answerId,(f.revision?:0)+1)){
   "ACK"->{val result=body.getJSONObject("result");save(p,f.copy(answerId=result.getString("id"),revision=result.getLong("revision"),text=trimQuestionText(f.text),frozen=null,phase="SAVED",remote=null,message="已核对原回答保存成功；请刷新查看共享内容"));view.value=view.value.copy(phase="STALE")}
   "ABSENT"->save(p,f.copy(frozen=null,phase="EDIT",message="已核对原操作没有回执；原题、日期与回答保留，可以继续修改或删除本机暂存"))
   else->{save(p,f.copy(message="暂时无法确认原操作结果；原题、回答和原请求保留，请再次核对"));if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body))}
  };Unit
 }
 suspend fun refresh(p:PageStamp){flushPending(p);val v=view.value;load(p,state.value.date.takeIf{it.isNotBlank()},v.history,v.incomplete)}
 suspend fun beginEdit(p:PageStamp){refresh(p);mutex.withLock{checkPage(p);val f=state.value;if(f.phase=="READ_ONLY"&&view.value.phase=="READY"&&view.value.day?.optString("id")==f.assignmentId)state.value=f.copy(phase="EDIT")}}
 /** Cancel only an unsent modification of an already saved answer. Never retire a frozen request. */
 suspend fun cancelEdit(p:PageStamp)=mutex.withLock{
  checkPage(p)
  val form=state.value
  if(!canEdit(p,form))return@withLock
  val day=checkNotNull(view.value.day);val index=own(p)
  if(!day.getJSONArray("answered").getBoolean(index))return@withLock
  val original=day.getJSONObject("answers").getString(index.toString())
  sequence++;state.value=form.copy(leaving=true)
  try{
   save(p,form.copy(text=original,revision=revision(day,"ownRevision"),answerId=null,phase="READ_ONLY",pending=false,leaving=false,message="",remote=null))
  }finally{cancelLeaving(p)}
 }
 suspend fun submit(p:PageStamp)=mutex.withLock{
  checkPage(p);var f=state.value;check(!f.pending&&!f.leaving)
  if(f.frozen==null){check(canEdit(p,f)&&f.text.hasDraftText()&&trimQuestionText(f.text).length in 1..2000);f=f.copy(frozen=envelope(p,JSONObject().put("assignmentId",f.assignmentId).put("date",f.date).put("text",trimQuestionText(f.text)),f.revision),phase="PENDING");save(p,f)}
  check(f.phase=="PENDING");state.value=f.copy(phase="SENDING",message="正在提交回答…")
  try{val r=request(p,"PUT","/api/v2/question-answers",f.frozen,draftSlot=slot(f));when(r.status){
   200->{
    val result=r.body.getJSONObject("result")
    check(r.body.getInt("status")==200&&result.getString("kind")=="question_answer"&&result.getString("id").isNotBlank()&&result.getLong("revision")==((f.revision?:0)+1)&&(f.answerId==null||f.answerId==result.getString("id"))){"QUESTION_RECEIPT_MISMATCH"}
    save(p,f.copy(text=trimQuestionText(f.text),revision=result.getLong("revision"),answerId=result.getString("id"),frozen=null,phase="SAVED",remote=null,message="回答已提交"))
    val read=request(p,"GET","/api/v2/questions?date=${f.date}")
    if(read.status in missingPrivateRead){
     view.value=QuestionView("FAILED")
     if(read.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,read.body))
    }else{
     check(read.status==200)
     val day=validateDay(p,read.body.getJSONObject("day"),read.body.getString("today"))
     check(day.getString("id")==f.assignmentId)
     view.value=QuestionView("READY",read.body.getString("today"),day)
    }
   }
   401->{save(p,f.copy(phase="AUTH_REQUIRED",message="请重新登录；回答与待确认提交已保留"));data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}
   409->save(p,f.copy(phase=if(r.body.optString("code")=="REVISION_CONFLICT")"CONFLICT"else"REVIEW_REQUIRED",message="内容已变化，请核对；本机修改已保留"))
   403,412,400,404->save(p,f.copy(phase="REVIEW_REQUIRED",message="提交未被接受，请核对这道题和登录账号"))
   else->save(p,f.copy(phase="PENDING",message="提交未确认，请重试提交"))
  }}catch(e:CancellationException){throw e}catch(_:Exception){
   if(pageAccess.current(p)&&state.value.phase=="SENDING")save(p,f.copy(phase="PENDING",message="提交未确认，回答与这次提交已保留"))
   else if(pageAccess.current(p)&&state.value.phase=="SAVED"){
    val previous=view.value
    view.value=if(previous.day?.optString("id")==f.assignmentId)previous.copy(phase="STALE")else QuestionView("FAILED")
   }
  }
 }
 private fun ownBinding(p:PageStamp,day:JSONObject)=JSONObject().put("assignmentId",day.getString("id")).put("date",day.getString("date")).put("question",day.getString("question")).put("revision",day.opt("ownRevision")?:JSONObject.NULL).put("text",day.getJSONObject("answers").optString(own(p).toString()))
 suspend fun fetchConflict(p:PageStamp):JSONObject=mutex.withLock{checkPage(p);val f=state.value;check(f.phase=="CONFLICT");val r=request(p,"GET","/api/v2/questions?date=${f.date}");check(r.status==200);val d=validateDay(p,r.body.getJSONObject("day"),r.body.getString("today"));val binding=ownBinding(p,d);check(binding.getString("assignmentId")==f.assignmentId&&binding.getString("question")==f.question);save(p,f.copy(remote=binding));binding}
 suspend fun review(p:PageStamp,shown:JSONObject)=mutex.withLock{checkPage(p);val f=state.value;check(f.phase=="CONFLICT"&&f.remote?.toString()==shown.toString());val r=request(p,"GET","/api/v2/questions?date=${f.date}");check(r.status==200);val d=validateDay(p,r.body.getJSONObject("day"),r.body.getString("today"));val binding=ownBinding(p,d);if(binding.toString()!=shown.toString()){save(p,f.copy(remote=binding,message="远端再次变化，请重新核对"));return@withLock};check(binding.getString("assignmentId")==f.assignmentId&&binding.getString("date")==f.date&&binding.getString("question")==f.question);view.value=QuestionView("READY",r.body.getString("today"),d);save(p,f.copy(revision=revision(binding,"revision"),answerId=null,frozen=null,phase="EDIT",remote=binding,message="已核对，请再次提交回答"))}
 suspend fun loadCatalog(p:PageStamp)=mutex.withLock{checkPage(p);check(p.scope.accountKey=="admin");catalog.value=QuestionCatalog();try{val r=request(p,"GET","/api/v2/question-catalog");check(r.status==200);val frozen=data.readPageCache(p.scope,catalogKey(p))?.let(::JSONObject)?.takeIf{it.has("body")};checkPage(p);catalog.value=QuestionCatalog("READY",r.body.getLong("revision"),list(r.body.getJSONArray("questions")),(0 until r.body.getJSONArray("enabledTexts").length()).joinToString("\n"){r.body.getJSONArray("enabledTexts").getString(it)},frozen= frozen?.getString("body"),method=frozen?.getString("method")?:"PUT")}catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))catalog.value=QuestionCatalog("FAILED")};if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase="READY")}
 fun editCatalog(p:PageStamp,text:String){checkPage(p);check(catalog.value.phase=="READY"&&catalog.value.frozen==null);catalog.value=catalog.value.copy(text=text,message="")}
 fun catalogValues()=catalog.value.text.lines().map{trimQuestionText(it)}.filter{it.isNotEmpty()}
 suspend fun saveCatalog(p:PageStamp,questionId:String?=null,enabled:Boolean=false)=mutex.withLock{
  checkPage(p);check(p.scope.accountKey=="admin");val c=catalog.value;check(c.phase=="READY");val method=if(questionId==null)"PUT"else"PATCH";val values=catalogValues();if(questionId==null&&c.frozen==null)check(values.isNotEmpty()&&values.all{it.length in 1..200});val body=c.frozen?:envelope(p,if(questionId==null)JSONObject().put("values",JSONArray(values))else JSONObject().put("questionId",questionId).put("enabled",enabled),c.revision);val originalMethod=if(c.frozen==null)method else c.method;check(data.writePageCache(p.scope,catalogKey(p),JSONObject().put("body",body).put("method",originalMethod).toString(),current={pageAccess.current(p)}));catalog.value=c.copy(phase="SENDING",frozen=body,method=originalMethod)
  try{val r=request(p,originalMethod,"/api/v2/question-catalog",body);if(r.status==200){check(r.body.getJSONObject("result").getString("kind")=="question_catalog");check(data.writePageCache(p.scope,catalogKey(p),"{}",current={pageAccess.current(p)}));val read=request(p,"GET","/api/v2/question-catalog");check(read.status==200);val j=read.body;catalog.value=QuestionCatalog("READY",j.getLong("revision"),list(j.getJSONArray("questions")),(0 until j.getJSONArray("enabledTexts").length()).joinToString("\n"){j.getJSONArray("enabledTexts").getString(it)},"题库已保存")}else catalog.value=c.copy(phase=if(r.status==409)"CONFLICT"else"READY",frozen=body,method=originalMethod,message=if(r.status==409)"题库已变化。请重新读取核对后编辑"else"未确认，保留原题库请求") }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))catalog.value=c.copy(frozen=body,method=originalMethod,message="未确认，请重试原题库请求")}
 }
 suspend fun rereadCatalog(p:PageStamp)=mutex.withLock{
  checkPage(p);val original=catalog.value;check(original.phase=="CONFLICT"&&original.frozen!=null)
  // A fetch does not discard the rejected edit, even when the fetch succeeds.
  val r=request(p,"GET","/api/v2/question-catalog");check(r.status==200){"CATALOG_REREAD_UNCONFIRMED"};val j=r.body
  j.getLong("revision");list(j.getJSONArray("questions"));j.getJSONArray("enabledTexts")
  checkPage(p);check(catalog.value.frozen==original.frozen);catalog.value=original.copy(phase="REVIEW",review=JSONObject(j.toString()),message="请核对本机原修改和远端题库；原请求仍保留")
 }
 suspend fun discardCatalogEdit(p:PageStamp,shown:JSONObject)=mutex.withLock{
  checkPage(p);val c=catalog.value;check(c.phase=="REVIEW"&&c.frozen!=null&&c.review?.toString()==shown.toString())
  val r=request(p,"GET","/api/v2/question-catalog");check(r.status==200){"CATALOG_REVIEW_UNCONFIRMED"};val j=r.body
  if(j.toString()!=shown.toString()){catalog.value=c.copy(review=JSONObject(j.toString()),message="远端题库再次变化，请重新核对后选择");return@withLock}
  val fresh=QuestionCatalog("READY",j.getLong("revision"),list(j.getJSONArray("questions")),(0 until j.getJSONArray("enabledTexts").length()).joinToString("\n"){j.getJSONArray("enabledTexts").getString(it)},"已明确放弃本机原修改，采用核对的远端题库")
  check(data.writePageCache(p.scope,catalogKey(p),"{}",current={pageAccess.current(p)}));checkPage(p);catalog.value=fresh
 }
}
