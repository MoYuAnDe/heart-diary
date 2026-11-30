package cn.heartdiary.m1.lab.ui

import android.os.SystemClock
import android.util.Log
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

internal data class HomeMeetingRead(val phase:String="LOADING",val date:String="",val meeting:HomeMeeting?=null,val known:Boolean=false)
internal data class TodayNoteRead(val phase:String="LOADING",val rows:List<JSONObject> = emptyList(),val date:String="",val known:Boolean=phase in setOf("READY","CACHED")){
 companion object {
  fun failure(status:Int,previous:TodayNoteRead,date:String)=when{
   status in missingPrivateRead->TodayNoteRead("UNAVAILABLE",date=date)
   date!=previous.date->TodayNoteRead("FAILED",date=date)
   else->previous.copy(phase="FAILED")
  }
 }
}

/** The date cursor advances only after a whole page is validated and merged. */
internal class HomeNotePages(private val date:String,private val actor:String){
 private val ordered=linkedMapOf<String,JSONObject>()
 private val seenCursors=mutableSetOf<String>()
 var cursor:String?=null
  private set
 var listed=false
  private set
 val rows get()=ordered.values.toList()
 val pendingDetails get()=rows.filter{it.opt("contentTruncated")==true}

 fun acceptPage(body:JSONObject,previous:List<JSONObject> = emptyList()){
  check(body.getString("today")==date&&body.optString("date",date)==date){"HOME_NOTE_DATE_UNCONFIRMED"}
  val next=body.opt("nextCursor").let{if(it==null||it==JSONObject.NULL)null else it as? String ?: error("INVALID_NOTE_CURSOR")}
  check(next==null||next.matches(Regex("[A-Za-z0-9_-]{1,640}"))&&next !in seenCursors){"INVALID_NOTE_CURSOR"}
  val array=body.getJSONArray("notes")
  val old=previous.associateBy{it.optString("id")}
  val page=homePartnerNotes((0 until array.length()).map{array.getJSONObject(it)},actor,date)
   .associateBy{checkedNoteId(it.getString("id"))}
  for((id,note) in page){
   val saved=old[id]?.takeIf{note.opt("contentTruncated")==true&&it.optLong("revision")==note.optLong("revision")&&noteHistoryBodyComplete(it)}
   ordered.putIfAbsent(id,saved?:note)
  }
  if(next!=null)seenCursors.add(next)
  cursor=next
  listed=next==null
 }

 fun acceptDetail(listing:JSONObject,detail:JSONObject?){
  val id=listing.getString("id")
  if(detail==null||!detail.isNull("deletedAt")){
   ordered.remove(id)
   return
  }
  check(detail.getString("id")==id&&detail.getString("role")==listing.getString("role")&&
   detail.getString("date")==date&&detail.getLong("revision")>=listing.getLong("revision")&&detail.opt("content") is String){"HOME_NOTE_DETAIL_MISMATCH"}
  ordered[id]=JSONObject(detail.toString()).put("contentTruncated",false)
 }
}
internal enum class HomeTrigger { ENTER, RESUME, NETWORK, RECOVERY, MANUAL, CONTENT_CHANGED, DAY }
internal data class HomeRefresh(val nonce:String="",val date:String="",val sharedFailure:Boolean=false,val retryAt:Long?=null,val manualFailure:Long?=null)

/** Coordinates home reads; repositories still own content and local writes. */
internal class HomeLoads(
 private val pageAccess:PageAccess,private val privateReads:PrivateReads,
 private val noteForms:NotesRepository,private val moods:DailyMoodsRepository,private val questions:QuestionsRepository,
 private val notifications:NotificationsRepository,private val refreshPage:suspend (PageStamp)->Unit,
 private val loadCatalog:(PageStamp,Boolean,Boolean)->Unit,
){
 val meeting=MutableStateFlow(HomeMeetingRead())
 val notes=MutableStateFlow(TodayNoteRead())
 val refresh=MutableStateFlow(HomeRefresh())
 private val jobs=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 private data class Key(val nonce:String,val date:String)
 private enum class Module { BASE, MEETING, NOTES, DRAFT, MOOD, QUESTION, UNREAD }
 private data class Outcome(val fresh:Boolean,val connection:Boolean=false,val retryable:Boolean=false)
 private data class Mark(val outcome:Outcome,val at:Long)
 private val marks=mutableMapOf<Module,Mark>()
 private var key:Key?=null
 private var round:Deferred<Unit>?=null
 private var generation=0L
 private var connectionFailures=0
 private var firstConnectionFailure:Long?=null
 private var recoveryAttempts=0
 private var offline=false
 private var notePages:HomeNotePages?=null
 private fun current(p:PageStamp)=pageAccess.current(p)&&pageAccess.value.screen==Screen.HOME
 fun setOffline(value:Boolean){offline=value}
 fun pause(){
  generation++;round?.cancel();round=null
  if(notePages!=null)marks.remove(Module.NOTES)
 }
 fun leave(){
  generation++;round?.cancel();round=null;key=null;marks.clear();notePages=null
  connectionFailures=0;firstConnectionFailure=null;recoveryAttempts=0;refresh.value=HomeRefresh()
 }
 fun close(){leave();jobs.cancel()}

 suspend fun all(p:PageStamp,trigger:HomeTrigger=HomeTrigger.ENTER)=withContext(Dispatchers.Main.immediate){
  if(!current(p))return@withContext
  loadCatalog(p,trigger==HomeTrigger.MANUAL,offline&&trigger in setOf(HomeTrigger.ENTER,HomeTrigger.RESUME,HomeTrigger.DAY))
  val wanted=Key(p.nonce,StoryReadingPolicy.today().toString())
  if(key!=wanted){
   leave();key=wanted
   if(meeting.value.date!=wanted.date)meeting.value=HomeMeetingRead(date=wanted.date)
   if(notes.value.date!=wanted.date)notes.value=TodayNoteRead(date=wanted.date)
  }
  while(true){
   val running=round?.takeIf{!it.isCompleted}?:break
   running.await()
   // A confirmed write must invalidate a read that may predate the write.
   if(trigger!=HomeTrigger.CONTENT_CHANGED&&
    !(trigger==HomeTrigger.MANUAL&&notes.value.phase in setOf("FAILED","UNAVAILABLE")))return@withContext
  }
  if(!current(p)||key!=wanted)return@withContext
  val now=SystemClock.elapsedRealtime()
  val retryAt=refresh.value.retryAt
  val selected=Module.entries.filter{m->
   val last=marks[m]
   when {
    trigger in setOf(HomeTrigger.MANUAL,HomeTrigger.CONTENT_CHANGED,HomeTrigger.DAY)->true
    last==null->true
    last.outcome.fresh->trigger==HomeTrigger.RESUME&&now-last.at>=30_000
    trigger==HomeTrigger.RECOVERY->last.outcome.retryable&&retryAt!=null&&now>=retryAt
    trigger==HomeTrigger.NETWORK->last.outcome.retryable
    else->retryAt==null||now>=retryAt
   }
  }
  if(selected.isEmpty())return@withContext
  if(trigger in setOf(HomeTrigger.MANUAL,HomeTrigger.NETWORK,HomeTrigger.RESUME)&&recoveryAttempts>=retryDelays.size)recoveryAttempts=0
  val ticket=++generation
  val cacheOnly=offline&&trigger in setOf(HomeTrigger.ENTER,HomeTrigger.RESUME,HomeTrigger.DAY)
  fun active()=current(p)&&key==wanted&&generation==ticket&&StoryReadingPolicy.today().toString()==wanted.date
  val work=jobs.async(start=CoroutineStart.LAZY){
   val started=SystemClock.elapsedRealtime()
   val results=supervisorScope{
    if(!offline||cacheOnly||Module.BASE !in selected)
     selected.map{module->async{module to read(p,module,wanted.date,trigger,ticket,cacheOnly,::active)}}.awaitAll().toMap()
    else {
     // After an unsuccessful device check, probe through one scoped read
     // before retrying the other cards against the same origin.
     val base=read(p,Module.BASE,wanted.date,trigger,ticket,false,::active)
     mapOf(Module.BASE to base)+selected.filter{it!=Module.BASE}.map{module->async{module to read(p,module,wanted.date,trigger,ticket,base.connection,::active)}}.awaitAll().toMap()
    }
   }
   if(!active())return@async
   val finished=SystemClock.elapsedRealtime()
   for((module,result)in results)marks[module]=Mark(result,finished)
   val shared=cacheOnly||results.values.count{it.connection}>=2||
    (offline&&results[Module.BASE]?.connection==true)||
    (refresh.value.sharedFailure&&results.values.any{it.connection}&&marks.values.count{it.outcome.connection}>=2)
   if(shared){
    connectionFailures++
    if(firstConnectionFailure==null)firstConnectionFailure=started
   }else{connectionFailures=0;firstConnectionFailure=null}
   val visible=shared&&(cacheOnly||refresh.value.sharedFailure||connectionFailures>=2||finished-(firstConnectionFailure?:finished)>=2_000)
   if(trigger==HomeTrigger.RECOVERY)recoveryAttempts++
   if(marks.values.none{it.outcome.retryable})recoveryAttempts=0
   val next=if(marks.values.any{it.outcome.retryable})retryDelays.getOrNull(recoveryAttempts)?.let{finished+it}else null
   refresh.value=HomeRefresh(p.nonce,wanted.date,visible,next,
    ticket.takeIf{trigger==HomeTrigger.MANUAL&&results.values.any{!it.fresh}})
  }
  round=work
  work.start()
  work.await()
 }

 private suspend fun read(p:PageStamp,module:Module,date:String,trigger:HomeTrigger,ticket:Long,cacheOnly:Boolean,active:()->Boolean):Outcome{
  val context=HomeReadContext(active,cacheOnly,date)
  val started=SystemClock.elapsedRealtime()
  var result="cancelled"
  var cached=false
  try{
   val (fresh,hasCache)=withContext(context){
    context.check()
    when(module){
     Module.BASE->{refreshPage(p);val s=pageAccess.value;(s.panel!=null&&!s.refreshFailed) to (s.panel!=null)}
     Module.MEETING->{loadMeeting(p,date);(meeting.value.phase=="READY") to meeting.value.known}
     Module.NOTES->{loadNotes(p,date,trigger);(notes.value.phase=="READY") to notes.value.known}
     Module.DRAFT->{if(p.scope.accountKey in listOf("peng","ping"))noteForms.loadHome(p);(p.scope.accountKey=="admin"||noteForms.homeLoad.value.phase=="READY") to noteForms.ownsHome(p)}
     Module.MOOD->{moods.enterHome(p);val v=moods.home.value;(v.phase=="READY"&&v.date==date) to (v.date==date)}
     Module.QUESTION->{questions.enterHome(p);val v=questions.home.value;(p.scope.accountKey=="admin"||v.phase=="READY"&&v.today==date) to (v.today==date)}
     Module.UNREAD->{notifications.refreshUnreadCount(p);val v=notifications.unread.value;(p.scope.accountKey=="admin"||v.phase=="READY") to (v.visibleCount(notifications.unreadOwner(p))!=null)}
    }
   }
   context.check()
   cached=hasCache
   result=context.failure?:context.status?.toString()?:if(fresh)"local"else"unavailable"
   val remote=module!=Module.DRAFT
   return Outcome(fresh,remote&&context.connectionFailure,remote&&context.retryable)
  }catch(e:CancellationException){throw e}catch(e:Exception){
   result=readFailureKind(e)
   return Outcome(false,context.connectionFailure,context.retryable)
  }finally{
   Log.d("HomeResume","trigger=$trigger page=${p.nonce.take(8)} scope=${p.scope.scopeNonce.take(8)} date=$date round=$ticket module=$module cached=$cached http=${context.status?:0} result=$result ms=${SystemClock.elapsedRealtime()-started}")
  }
 }

 private suspend fun loadMeeting(p:PageStamp,today:String){
  fun data(body:JSONObject,phase:String)=HomeMeetingRead(phase,today,HomeOverviewPolicy.nearestMeeting(today,body.getJSONArray("events")),known=true)
  try{
   val r=privateReads.get(p,"/api/v2/events",{current(p)}){if(!meeting.value.known)meeting.value=data(it,"CACHED")}
   ReferenceReadRuntimeProbe.reply(p,"home-meeting",r.status)
   homeReadContext()?.check()
   meeting.value=when{
    r.status==200->data(r.body,"READY")
    r.status in missingPrivateRead->HomeMeetingRead("FAILED",today)
    else->meeting.value.copy(phase="FAILED")
   }
  }catch(e:CancellationException){throw e}catch(e:Exception){homeReadContext()?.let{if(it.failure==null)it.failure=readFailureKind(e)};if(current(p))meeting.value=meeting.value.copy(phase="FAILED")}
 }
 private suspend fun loadNotes(p:PageStamp,today:String,trigger:HomeTrigger){
  if(p.scope.accountKey !in listOf("peng","ping")){
   notes.value=TodayNoteRead("READY",date=today)
   return
  }
  val previous=notes.value
  val progress=notePages?.takeUnless{trigger==HomeTrigger.CONTENT_CHANGED}?:HomeNotePages(today,p.scope.accountKey)
  notePages=progress
  fun publish(phase:String){
   val rows=progress.rows
   val display=if(progress.listed)rows else (rows+notes.value.rows).distinctBy{it.getString("id")}
   notes.value=TodayNoteRead(phase,display,today,known=display.isNotEmpty()||progress.listed||notes.value.known)
  }
  fun failed(status:Int,cursor:String?=null){
   if(status==409&&cursor!=null){
    notePages=null
    publish("FAILED")
    return
   }
   if(status in missingPrivateRead)notePages=null
   notes.value=TodayNoteRead.failure(status,notes.value,today)
  }
  publish("LOADING")
  try{
   while(!progress.listed){
    val cursor=progress.cursor
    val path="/api/v2/small-notes?date=$today"+(cursor?.let{"&cursor=$it"}?:"")
    val reply=privateReads.get(p,path,{current(p)}){cached->
     if(cursor==null&&!notes.value.known&&cached.optString("today")==today){
      val preview=HomeNotePages(today,p.scope.accountKey)
      preview.acceptPage(cached)
      notes.value=TodayNoteRead("CACHED",preview.rows,today)
     }
    }
    homeReadContext()?.check()
    if(reply.status!=200){failed(reply.status,cursor);return}
    progress.acceptPage(reply.body,previous.rows)
    publish("LOADING")
   }
   // Request one detail at a time. A retry resumes at the first incomplete body.
   for(note in progress.pendingDetails){
    val reply=privateReads.get(p,notePath(note.getString("id")),{current(p)})
    homeReadContext()?.check()
    if(reply.status !in setOf(200,404)){failed(reply.status);return}
    progress.acceptDetail(note,reply.body.takeIf{reply.status==200})
    publish("LOADING")
   }
   notePages=null
   publish("READY")
  }catch(e:CancellationException){throw e}catch(e:Exception){
   homeReadContext()?.let{if(it.failure==null)it.failure=readFailureKind(e)}
   if(current(p)&&homeReadContext()?.current?.invoke()!=false)publish("FAILED")
  }
 }
 private companion object {val retryDelays=listOf(2_000L,6_000L,15_000L,30_000L,60_000L)}
}
