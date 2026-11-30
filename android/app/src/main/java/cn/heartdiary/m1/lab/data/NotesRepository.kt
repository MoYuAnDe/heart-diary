package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONArray
import java.time.LocalDate
import java.util.UUID
import java.io.IOException

data class NoteForm(val id:String="",val text:String="",val stickerId:String="",val businessDate:String="",val revision:Long?=null,val frozen:String?=null,val method:String="PUT",val phase:String="EDIT",val message:String="",val remote:JSONObject?=null,val pending:Boolean=false,val leaving:Boolean=false)
fun checkedNoteId(id:String)=id.also{require(it.length in 1..160&&it.none{c->c=='/'||c=='\\'||c.isISOControl()})}
fun notePath(id:String)="/api/v2/small-notes/"+java.net.URLEncoder.encode(checkedNoteId(id),"UTF-8").replace("+","%20")

internal object NoteFormRuntimeProbe {
 @Volatile var beforePersist:(suspend (PageStamp)->Unit)?=null
 @Volatile var beforeHomeRead:(suspend (PageStamp)->Unit)?=null
 suspend fun persist(p:PageStamp){if(BuildConfig.DEBUG)beforePersist?.invoke(p)}
}

internal data class HomeNoteLoad(val nonce:String="",val phase:String="LOADING",val date:String="")

/** Encrypted PageCache only; no Room migration and no diary outbox changes. */
class NotesRepository internal constructor(private val data:PageData,private val pageAccess:PageAccess,private val privateReads:PrivateReads,private val refreshCatalogs:suspend (PageStamp,Boolean)->Unit,private val catalogSelectionRejected:(PageStamp)->Unit) {
 val state=MutableStateFlow(NoteForm())
 internal val homeLoad=MutableStateFlow(HomeNoteLoad())
 private val mutex=Mutex()
 private var editSequence=0L
 private var newEditor:Pair<String,String>?=null
 private var homeScope:String?=null
 private var homeNonce=""
 private var homeId=""
 private fun key(p:PageStamp)="notes-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun homeKey(p:PageStamp)="notes-forms|home|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 fun ownsHome(p:PageStamp)=pageAccess.current(p)&&pageAccess.value.screen==Screen.HOME&&homeNonce==p.nonce&&homeScope==p.scope.scopeNonce&&homeId.isNotBlank()&&state.value.id==homeId
 private fun checkHome(p:PageStamp){check(pageAccess.current(p)&&pageAccess.value.screen==Screen.HOME&&p.scope.accountKey in listOf("peng","ping")){"STALE_NOTE_PAGE"}}
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)&&(pageAccess.value.screen in listOf(Screen.OURS,Screen.NOTES,Screen.NOTE_EDITOR)||ownsHome(p))){"STALE_NOTE_PAGE"}}
 private fun encode(f:NoteForm)=JSONObject().put("id",f.id).put("text",f.text).put("stickerId",f.stickerId).put("businessDate",f.businessDate).put("revision",f.revision?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL).put("method",f.method).put("phase",f.phase).put("message",f.message).put("remote",f.remote?:JSONObject.NULL)
 private fun decode(j:JSONObject)=NoteForm(id=checkedNoteId(j.getString("id")),text=j.optString("text"),stickerId=j.optString("stickerId"),businessDate=j.optString("businessDate"),revision=if(j.isNull("revision"))null else j.getLong("revision"),frozen=if(j.isNull("frozen"))null else j.getString("frozen"),method=j.optString("method","PUT"),phase=j.optString("phase","EDIT"),message=j.optString("message"),remote=j.optJSONObject("remote"))
 val today=MutableStateFlow("")
 suspend fun refreshToday(p:PageStamp):String {checkPage(p);val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/small-notes",a.token);checkPage(p);if(r.status!=200){protectReadFailure(p,r.status,r.body);error("NOTE_DATE_UNCONFIRMED")};today.value=r.body.getString("today");return today.value}
 private val historyMutex=Mutex()
 private var history:DiaryPage?=null
 private fun pageRows(j:JSONObject)=j.getJSONArray("notes").let{a->check(a.length()<=20);(0 until a.length()).map{a.getJSONObject(it).also{row->checkedNoteId(row.getString("id"))}}}
 private fun cursor(j:JSONObject)=j.optString("nextCursor").takeUnless{it.isBlank()||it=="null"}?.also{require(it.matches(Regex("[A-Za-z0-9_-]{1,640}")))}
 fun positionHistory(p:PageStamp,scroll:Int){if(pageAccess.current(p)&&pageAccess.value.screen==Screen.NOTES){pageAccess.value=pageAccess.value.copy(scroll=scroll.coerceAtLeast(0));history=pageAccess.value}}
 suspend fun loadHistory(p:PageStamp,refresh:Boolean=false,more:Boolean=false,preservePosition:Boolean=false)=historyMutex.withLock {
  checkPage(p);check(pageAccess.value.screen==Screen.NOTES)
  val drafts=drafts(p)
  if(!refresh&&!more&&history!=null){val saved=checkNotNull(history);val displayed=pageAccess.value;pageAccess.value=saved.copy(stamp=p,phase="READY",busy=false,panel=JSONObject(saved.panel?.toString()?:"{}").put("drafts",JSONArray(drafts)),catalogs=displayed.catalogs,catalogPhase=displayed.catalogPhase,catalogRefreshing=displayed.catalogRefreshing);history=pageAccess.value}
  val before=pageAccess.value
  val keepPosition=preservePosition||(!refresh&&!more&&history!=null)
  val next=if(more)before.panel?.let(::cursor)?:return@withLock else null
  pageAccess.value=before.copy(phase="READY",busy=true,panel=JSONObject(before.panel?.toString()?:"{}").put("drafts",JSONArray(drafts)))
  try{
   val a=data.pageSession(p.scope);checkPage(p)
   val path="/api/v2/small-notes"+(next?.let{"?cursor="+java.net.URLEncoder.encode(it,"UTF-8")}?:"")
   var r=data.api.call("GET",path,a.token);checkPage(p)
   if(r.status!=200){pageAccess.value=pageAccess.value.copy(busy=false,notice=when(r.status){401->"需要重新登录；已查看历史和本机原稿保留";403->"无权继续读取历史；已查看内容和本机原稿保留";409,412->"历史位置或资料空间有变化；已查看内容保留，请明确刷新";else->"读取更多历史未确认；已查看内容保留，请重试"});if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body));return@withLock}
   val incoming=pageRows(r.body);val nextCursor=cursor(r.body)
   val businessToday=checkedMoodDate(r.body.getString("today"))
   var rows=if(more)(before.rows+incoming).distinctBy{it.getString("id")}else incoming
   var endCursor=nextCursor
   if(keepPosition){val seen=mutableSetOf<String>();while(rows.size<before.rows.size&&endCursor!=null){val c=checkNotNull(endCursor);check(seen.add(c));val nextReply=data.api.call("GET","/api/v2/small-notes?cursor="+java.net.URLEncoder.encode(c,"UTF-8"),a.token);checkPage(p);if(nextReply.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,nextReply.body),current={pageAccess.current(p)});checkPage(p);check(nextReply.status==200){"NOTES_REFRESH_UNCONFIRMED"};check(nextReply.body.getString("today")==businessToday){"NOTES_REFRESH_DAY_CHANGED"};rows=(rows+pageRows(nextReply.body)).distinctBy{it.getString("id")};endCursor=cursor(nextReply.body)}}
   if(!more||pageAccess.value.catalogs==null){refreshCatalogs(p,false);checkPage(p)}
   val panel=JSONObject().put("today",businessToday).put("nextCursor",endCursor?:JSONObject.NULL).put("drafts",JSONArray(drafts))
   val shown=pageAccess.value.copy(phase="READY",busy=false,rows=rows,panel=panel,scroll=if(more||keepPosition)pageAccess.value.scroll else 0,notice="")
   today.value=businessToday
   pageAccess.value=shown;history=shown
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase="READY",busy=false,notice="读取历史未确认；已查看内容与本机原稿保留，请重试")}
 }
 private suspend fun all(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p),id){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  removeLocalForm(data,pageAccess,p,key(p),id){editSequence++;if(state.value.id==id)state.value=NoteForm()}
 }
 private suspend fun save(p:PageStamp,f:NoteForm,publish:Boolean=true){
  checkPage(p);val forms=all(p);checkPage(p)
  // An authoritative ACK retires only the local completed form. Shared history
  // stays on the server; every unfinished draft and frozen request stays here.
  for(id in forms.keys().asSequence().toList())if(forms.getJSONObject(id).optString("phase") in listOf("SAVED","DELETED"))forms.remove(id)
  if(f.phase in listOf("SAVED","DELETED"))forms.remove(f.id)else forms.put(f.id,encode(f))
  check(data.writePageCache(p.scope,key(p),forms.toString(),current={pageAccess.current(p)}))
  if(publish&&pageAccess.current(p))state.value=f
 }
 suspend fun drafts(p:PageStamp):List<JSONObject>{checkPage(p);val forms=all(p);checkPage(p);return forms.keys().asSequence().map{forms.getJSONObject(it)}.filter{it.optString("phase") !in listOf("SAVED","DELETED")}.toList()}
 suspend fun load(p:PageStamp,id:String)=mutex.withLock {
  checkPage(p);val cached=all(p).optJSONObject(id)?.let(::decode);checkPage(p)
  if(cached==null&&newEditor==(p.scope.scopeNonce to id)&&state.value.id==id&&state.value.phase=="EDIT"&&state.value.revision==null){
   state.value=state.value.copy(leaving=false)
   return@withLock true
  }
  if(cached!=null&&cached.phase !in listOf("SAVED","DELETED")){
   state.value=cached.copy(phase=when(cached.phase){"SENDING","AUTH_REQUIRED"->if(cached.frozen!=null)"PENDING"else"EDIT";else->cached.phase},message="本机未完成的修改已保留；请核对后继续")
   try{
    if(cached.revision!=null&&cached.remote==null&&cached.frozen==null&&cached.phase in listOf("EDIT","DAY_CHANGED")){
     val auth=data.pageSession(p.scope)
     val result=data.api.call("GET",notePath(id),auth.token)
     checkPage(p)
     if(result.status==200&&result.body.optString("id")==id)save(p,state.value.copy(remote=result.body))
     if(result.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,result.body),current={pageAccess.current(p)})
    }
    refreshToday(p)
    val f=state.value
    if(p.scope.accountKey in listOf("peng","ping")&&(f.revision==null||f.remote?.optString("role")==p.scope.accountKey)&&f.businessDate!=today.value&&f.frozen==null&&f.phase=="EDIT")
     save(p,f.copy(phase="DAY_CHANGED",message="旧日原稿保留；请明确另写今天"))
   }catch(e:CancellationException){throw e}catch(_:Exception){}
   return@withLock true
  }
  var offline=false
  val path=notePath(id)
  var cachedNote:JSONObject?=null
  val r=try{privateReads.get(p,path){cachedNote=it}}catch(e:IOException){
   val body=cachedNote?.takeIf{it.optString("role")!=p.scope.accountKey&&it.isNull("deletedAt")}?:throw e
   offline=true
   cn.heartdiary.m1.lab.sync.ApiReply(200,body)
  }
  checkPage(p)
  if(r.status!=200){if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body));if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404->"NOT_FOUND";409,412->"CHANGED";else->"NETWORK_ERROR"});return@withLock false};val j=r.body;check(j.getString("id")==id)
  if(!offline)refreshToday(p)
  state.value=NoteForm(id=id,text=j.optString("content").takeUnless{it=="null"}?:"",stickerId=j.optString("stickerId").takeUnless{it=="null"}?:"",businessDate=j.optString("date").takeUnless{it=="null"}?:"",revision=j.getLong("revision"),phase=if(!j.isNull("deletedAt"))"REMOTE_DELETED"else"EDIT",message=if(!j.isNull("deletedAt"))"原内容已删除，无法查看正文或表情包"else"",remote=j)
  true
 }
 /** Home resumes only its explicit pointer. Other editor/history drafts stay independent. */
 suspend fun loadHome(p:PageStamp)=mutex.withLock {
  checkHome(p)
  val homeRead=homeReadContext()
  val date=homeRead?.date?:StoryReadingPolicy.today().toString()
  today.value=date
  val previous=homeLoad.value
  // Page ownership must be observable even when a restored form equals the last
  // value emitted by StateFlow. Reuse a complete same-scope local snapshot.
  val reuse=homeScope==p.scope.scopeNonce&&homeId.isNotBlank()&&state.value.id==homeId
  // A new home page owns editing again after the old page finished flushing.
  // Same-page refreshes must keep the leaving guard until navigation completes.
  if(reuse&&homeNonce!=p.nonce)state.value=state.value.copy(leaving=false)
  if(reuse&&previous.phase=="READY"&&previous.date==date&&!(state.value.businessDate==date&&state.value.phase=="DAY_CHANGED"&&state.value.frozen==null)){
   homeNonce=p.nonce
   homeLoad.value=HomeNoteLoad(p.nonce,"READY",date)
   return@withLock
  }
  homeLoad.value=HomeNoteLoad(p.nonce,"LOADING",date)
  try{
   if(BuildConfig.DEBUG)NoteFormRuntimeProbe.beforeHomeRead?.invoke(p)
   homeRead?.check()
   checkHome(p)
   if(reuse){
    homeNonce=p.nonce
   val f=state.value
   if(f.businessDate!=date&&f.frozen==null&&f.phase=="EDIT"&&!hasFormDraftContent("notes",encode(f))){
    createHomeLocked(p,date)
   }else if(f.businessDate!=date&&f.frozen==null&&f.phase=="EDIT"){
    editSequence++
    val dated=f.copy(phase="DAY_CHANGED",message="原日期的小纸条留在本机；请明确另写今天")
    state.value=dated.copy(pending=true)
    save(p,dated.copy(pending=false))
   }else if(f.businessDate!=date&&f.phase in listOf("SAVED","DELETED")){
    createHomeLocked(p,date)
   }else if(f.businessDate==date&&f.phase=="DAY_CHANGED"&&f.frozen==null&&f.revision==null&&f.remote==null){
    save(p,f.copy(phase="EDIT",message="本机原稿已保留"))
   }
   }else restoreHomeLocked(p,date)
   checkHome(p)
   homeLoad.value=HomeNoteLoad(p.nonce,"READY",date)
  }catch(e:CancellationException){
   if(pageAccess.current(p))homeLoad.value=previous
   throw e
  }catch(_:Exception){if(pageAccess.current(p))homeLoad.value=HomeNoteLoad(p.nonce,"FAILED",date)}
 }
 private suspend fun restoreHomeLocked(p:PageStamp,date:String){
  homeNonce="";homeId="";homeScope=null;editSequence++;state.value=NoteForm()
  val pointer=data.readPageCache(p.scope,homeKey(p))?.let(::JSONObject);checkHome(p)
  val forms=all(p);checkHome(p)
  val pointed=pointer?.takeIf{it.optString("accountKey")==p.scope.accountKey&&it.optString("deviceId")==p.scope.deviceId&&it.optString("datasetEpoch")==p.scope.datasetEpoch}?.optString("id")
  val cached=pointed?.let{forms.optJSONObject(it)}?.let(::decode)?.takeIf{it.phase !in listOf("SAVED","DELETED")}
  if(cached!=null){
   check(cached.id==pointed&&cached.id.startsWith("note:${p.scope.accountKey}:")&&cached.revision==null&&cached.method=="PUT"){"HOME_NOTE_SCOPE_MISMATCH"}
   cached.remote?.let{remote->check(cached.phase in listOf("CONFLICT","REMOTE_DELETED")&&remote.optString("id")==cached.id&&remote.optString("role")==p.scope.accountKey){"HOME_NOTE_SCOPE_MISMATCH"}}
   cached.frozen?.let{body->val j=JSONObject(body);check(j.getString("deviceId")==p.scope.deviceId&&j.getString("datasetEpoch")==p.scope.datasetEpoch&&j.getJSONObject("payload").getString("noteId")==cached.id){"HOME_NOTE_SCOPE_MISMATCH"}}
   val restored=cached.copy(phase=when(cached.phase){"SENDING","AUTH_REQUIRED"->if(cached.frozen!=null)"PENDING"else"EDIT";else->cached.phase},message="首页未发送的文字和表情包已保留")
   homeNonce=p.nonce;homeId=restored.id;homeScope=p.scope.scopeNonce
   state.value=if(restored.businessDate!=date&&restored.frozen==null&&restored.phase=="EDIT")restored.copy(phase="DAY_CHANGED",message="原日期的小纸条留在本机；请明确另写今天")else restored
  }else createHomeLocked(p,date)
 }
 private suspend fun createHomeLocked(p:PageStamp,date:String){
  checkHome(p)
  val fresh=NoteForm(id="note:${p.scope.accountKey}:${UUID.randomUUID()}",businessDate=checkedMoodDate(date),pending=true)
  // Pin the composer identity separately from its content.
  val pointer=JSONObject().put("id",fresh.id).put("accountKey",p.scope.accountKey).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch)
  check(data.writePageCache(p.scope,homeKey(p),pointer.toString(),current={pageAccess.current(p)}));checkHome(p)
  homeNonce=p.nonce;homeId=fresh.id;homeScope=p.scope.scopeNonce;state.value=fresh
  save(p,fresh.copy(pending=false))
 }
 /** Starting a further note is explicit; frozen or unfinished originals are never replaced. */
 suspend fun writeHomeToday(p:PageStamp)=mutex.withLock {
  checkHome(p);check(ownsHome(p));val f=state.value
  check(f.phase in listOf("SAVED","DELETED","DAY_CHANGED")&&!f.pending&&!f.leaving)
  // DAY_CHANGED preserves the original dated form and frozen request in the map.
  createHomeLocked(p,StoryReadingPolicy.today().toString())
 }
 suspend fun create(p:PageStamp):String=mutex.withLock {checkPage(p);check(p.scope.accountKey in listOf("peng","ping"));val date=refreshToday(p);val fresh=NoteForm(id="note:${p.scope.accountKey}:${UUID.randomUUID()}",businessDate=date);save(p,fresh);newEditor=p.scope.scopeNonce to fresh.id;fresh.id}
 suspend fun writeToday(p:PageStamp):String{checkPage(p);check(state.value.phase=="DAY_CHANGED"||state.value.businessDate!=today.value);return create(p)}
 fun canEdit(p:PageStamp,f:NoteForm)=if(pageAccess.value.screen==Screen.HOME)ownsHome(p)&&f.id==homeId&&f.id.startsWith("note:${p.scope.accountKey}:")&&p.scope.accountKey in listOf("peng","ping")&&f.revision==null&&f.remote==null&&f.method=="PUT" else if(f.revision==null)p.scope.accountKey in listOf("peng","ping")else f.remote?.optBoolean("canEdit")==true
 /** Called synchronously from the UI before any coroutine launch, so IME never sees an old value. */
 fun editVisible(p:PageStamp,text:String?=null,stickerId:String?=null):Long? {
  if(!pageAccess.current(p)||(pageAccess.value.screen!=Screen.NOTE_EDITOR&&!ownsHome(p)))return null
  val f=state.value;if(!canEdit(p,f)||f.phase!="EDIT"||f.leaving||f.frozen!=null||f.phase in listOf("REMOTE_DELETED","DELETED","SAVED","SENDING"))return null
  state.value=f.copy(text=text?:f.text,stickerId=stickerId?:f.stickerId,phase="EDIT",message="正在暂存本机…",pending=true)
  return ++editSequence
 }
 suspend fun persistEdit(p:PageStamp,sequence:Long)=mutex.withLock {
  checkPage(p);if(sequence!=editSequence)return@withLock
  val shown=state.value;check(shown.frozen==null);NoteFormRuntimeProbe.persist(p);checkPage(p)
  save(p,shown.copy(pending=false),publish=false)
  if(pageAccess.current(p)&&sequence==editSequence)state.value=state.value.copy(pending=false,message=draftMessage(shown))
 }
 /** Keep the old nonce valid until its last visible snapshot is durable, then navigation may leave. */
 suspend fun flushPending(p:PageStamp){
  if(pageAccess.current(p)&&pageAccess.value.screen==Screen.HOME&&!ownsHome(p))return
  checkPage(p);state.value=state.value.copy(leaving=true)
  try{mutex.withLock {
   checkPage(p);state.value=state.value.copy(leaving=true)
   if(state.value.pending){val latest=state.value;save(p,latest.copy(pending=false),publish=false);checkPage(p);state.value=state.value.copy(pending=false,message=draftMessage(latest))}
  }}catch(e:Exception){cancelLeaving(p);throw e}
 }
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p))state.value=state.value.copy(leaving=false)}
 fun graphemes(text:String):Int {val b=android.icu.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT);b.setText(text);var n=0;while(b.next()!=android.icu.text.BreakIterator.DONE)n++;return n}
 private fun draftMessage(f:NoteForm)=if(hasFormDraftContent("notes",encode(f)))"已暂存本机，尚未同步"else""
 fun valid(f:NoteForm):Boolean=f.text.hasDraftText()&&graphemes(f.text)<=5000
 suspend fun submit(p:PageStamp,delete:Boolean=false,expectedId:String?=null)=mutex.withLock {
  checkPage(p);var f=state.value
  if(expectedId!=null&&f.id!=expectedId)return@withLock
  // Two queued UI clicks must not turn one ACK into a second revision/request.
  if(f.phase in listOf("SAVED","DELETED","SENDING"))return@withLock
  check(!f.pending&&!f.leaving){"VISIBLE_NOTE_FIELDS_NOT_PERSISTED"};check(f.phase in listOf("EDIT","PENDING"))
  if(pageAccess.value.screen==Screen.HOME)check(!delete&&f.id==homeId&&f.id.startsWith("note:${p.scope.accountKey}:")&&f.revision==null&&f.remote==null&&f.method=="PUT")
  if(f.frozen==null){require(if(delete)p.scope.accountKey=="admin"&&f.remote?.optBoolean("canDelete")==true else valid(f)&&canEdit(p,f));val payload=JSONObject().put("noteId",f.id);if(!delete)payload.put("content",f.text).put("stickerId",f.stickerId.ifBlank{null}?:JSONObject.NULL).put("businessDate",f.businessDate)
   val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload).toString()
   f=f.copy(frozen=envelope,method=if(delete)"DELETE"else"PUT",phase="PENDING");state.value=f.copy(pending=true);save(p,f)
  }
  checkPage(p);state.value=f.copy(phase="SENDING",message="正在同步…")
  var classified:NoteForm?=null
  try{val a=data.pageSession(p.scope);val r=data.api.call(f.method,notePath(f.id),a.token,f.frozen,draftSubmission=data.preparePrivateFormSubmission(p.scope,key(p),f.id));checkPage(p)
   if(r.status in setOf(400,404,409)&&r.body.optString("code")=="STICKER_UNAVAILABLE")catalogSelectionRejected(p)
   when(r.status){
    200->{val result=r.body.getJSONObject("result");check(r.body.getInt("status")==200&&result.getString("kind")=="small_note"&&result.getString("id")==f.id&&result.getLong("revision")==((f.revision?:0)+1)){"NOTE_RECEIPT_MISMATCH"};save(p,f.copy(frozen=null,revision=result.getLong("revision"),phase=if(f.method=="DELETE")"DELETED"else"SAVED",message=if(f.method=="DELETE")"已删除小纸条"else"已同步到双方小纸条"));history=null}
    409->{if(r.body.optString("code")=="DAY_CHANGED"){classified=f.copy(phase="DAY_CHANGED",message="已跨日：原日期、原稿和原请求保留。不会自动改投今天");save(p,classified!!);refreshToday(p)}else if(r.body.optString("code") in listOf("STICKER_UNAVAILABLE")){classified=f.copy(phase="REVIEW_REQUIRED",message="表情包已不可用，请核对后重新选择或取消表情包");save(p,classified!!)}else {classified=f.copy(phase="IDENTITY_CHANGED",message="资料空间或身份已变化；原请求保留，不会改投");if(r.body.optString("code") in listOf("REVISION_CONFLICT","NOTE_DELETED")){classified=f.copy(phase="CONFLICT",remote=null,message="远端内容已变化，请核对完整远端版本");save(p,f.copy(phase="CONFLICT",remote=null,message="远端内容已变化。本机内容和原请求保留，请核对完整远端版本"));val remote=data.api.call("GET",notePath(f.id),a.token);checkPage(p);if(remote.status==200)save(p,f.copy(phase="CONFLICT",remote=remote.body,message="远端内容已变化。本机内容和原请求保留，请核对完整远端版本"))else protectReadFailure(p,remote.status,remote.body)}else save(p,f.copy(phase="IDENTITY_CHANGED",remote=null,message="资料空间或身份已变化；原请求保留在原身份空间，不会改投"))}}
    401->{classified=f.copy(phase="AUTH_REQUIRED",message="请重新登录，本机内容和原请求保留");save(p,classified!!);data.applyUnauthorized(CapturedResponse(p.scope,401,r.body))}
    403->{classified=f.copy(phase="FORBIDDEN",message="当前身份无权维护纸条，本机内容和原请求保留");save(p,classified!!);if(p.scope.accountKey in listOf("peng","ping")&&(f.revision==null||f.remote?.optString("role")==p.scope.accountKey)){refreshToday(p);if(f.businessDate!=today.value){classified=f.copy(phase="DAY_CHANGED",message="本人纸条已跨日，不能修改原日期。原稿与原请求保留；可以明确另写今天");save(p,classified!!)}}}
    412->{classified=f.copy(phase="IDENTITY_CHANGED",message="资料空间已变化，原请求保留且不会改投");save(p,classified!!)}
    400,404->{classified=f.copy(phase="REVIEW_REQUIRED",message=if(r.body.optString("code") in listOf("STICKER_UNAVAILABLE"))"表情包已不可用；请核对原内容后重新选择或取消表情包"else"服务未接受原请求，请核对；本机内容和原请求保留");save(p,classified!!)}
    else->save(p,f.copy(phase="PENDING",message="同步未确认；联网后重试同一操作"))
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p)){val protected=state.value.takeIf{it.phase in listOf("CONFLICT","AUTH_REQUIRED","FORBIDDEN","IDENTITY_CHANGED","REVIEW_REQUIRED","DAY_CHANGED")}?:classified;if(protected!=null)save(p,protected)else save(p,f.copy(phase="PENDING",message="同步未确认；本机保留原请求，可重试"))}}
 }
 /** Only a definitive rejection plus an absent receipt permits explicit editing of a new request. */
 suspend fun reopenRefused(p:PageStamp,displayedFrozen:String)=mutex.withLock {
  checkPage(p);val f=state.value;check(f.phase=="REVIEW_REQUIRED"&&f.frozen==displayedFrozen);val envelope=JSONObject(displayedFrozen)
  check(envelope.getString("deviceId")==p.scope.deviceId&&envelope.getString("datasetEpoch")==p.scope.datasetEpoch&&envelope.getJSONObject("payload").getString("noteId")==f.id)
  val a=data.pageSession(p.scope);val reply=data.api.call("GET","/api/v1/operations/${envelope.getString("operationId")}",a.token);checkPage(p)
  when {
   reply.status==404&&reply.body.optString("code")=="NOT_FOUND"->save(p,f.copy(frozen=null,method="PUT",phase="EDIT",message="已核对：原操作未提交。可以修改本机内容，再明确保存；版本与原数据空间保持。"))
   reply.status==401->{save(p,f.copy(phase="AUTH_REQUIRED",message="请重新登录。原请求保留，尚未解冻"));data.applyUnauthorized(CapturedResponse(p.scope,401,reply.body))}
   reply.status==403->save(p,f.copy(phase="FORBIDDEN",message="无权核对原操作；本机内容和原请求保留"))
   reply.status==409->save(p,f.copy(phase="IDENTITY_CHANGED",message="原操作身份或数据空间已变化；原请求保留，不会改投"))
   else->save(p,f.copy(message=if(reply.status==200)"原操作已有服务回执，不能直接解冻。请刷新小纸条核对；原请求保留。"else"暂时无法确认原操作未提交；原请求保留，请稍后再次核对。"))
  }
 }
 private suspend fun protectReadFailure(p:PageStamp,status:Int,body:JSONObject){
  if(status !in listOf(401,403,409,412))return
  val next=state.value.copy(phase=when(status){401->"AUTH_REQUIRED";403->"FORBIDDEN";else->"IDENTITY_CHANGED"},message=when(status){401->"请重新登录，本机内容和原请求保留";403->"当前账号无权核对，本机内容和原请求保留";else->"资料空间或身份变化，原请求保留且不会改投"})
  save(p,next);if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body))
 }
 /** Re-fetch without rebasing until user has seen and explicitly approved this exact row. */
 suspend fun fetchConflict(p:PageStamp)=mutex.withLock {checkPage(p);val f=state.value;check(f.phase=="CONFLICT");val a=data.pageSession(p.scope);val r=data.api.call("GET",notePath(f.id),a.token);checkPage(p);protectReadFailure(p,r.status,r.body);check(r.status==200);save(p,f.copy(remote=r.body))}
 suspend fun review(p:PageStamp,displayed:JSONObject,asNew:Boolean=false):String?=mutex.withLock {
  checkPage(p);val f=state.value;check(f.phase in listOf("CONFLICT","REMOTE_DELETED")&&f.remote?.toString()==displayed.toString());val a=data.pageSession(p.scope);val r=data.api.call("GET",notePath(f.id),a.token);checkPage(p)
  protectReadFailure(p,r.status,r.body)
  if(r.status!=200||r.body.toString()!=displayed.toString()){if(r.status==200)save(p,f.copy(remote=r.body,message="远端再次变化，请重新查看完整版本"));error("NOTE_CHANGED_AGAIN")}
  val deleted=!displayed.isNull("deletedAt");check(deleted==asNew);check(if(asNew)p.scope.accountKey in listOf("peng","ping") else displayed.optBoolean("canEdit"))
  if(asNew){val next=f.copy(id="note:${p.scope.accountKey}:${UUID.randomUUID()}",businessDate=refreshToday(p),revision=null,frozen=null,method="PUT",phase="EDIT",remote=null,message="已另存新ID；请明确保存并同步");save(p,next);next.id}
  else {save(p,f.copy(revision=displayed.getLong("revision"),frozen=null,phase="EDIT",remote=displayed,message=if(f.method=="DELETE")"已核对。若仍要删除，请再次点击删除并确认"else"已核对。请再次点击保存并同步"));null}
 }
}
