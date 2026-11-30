package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import kotlin.coroutines.suspendCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

/** A private Room database and fabricated local accounts. No login, service, or user data. */
class DraftFeedback1033Test {
 private class Fixture:AutoCloseable {
  private val base=ApplicationProvider.getApplicationContext<Context>()
  private val databaseName="feedback1033-${UUID.randomUUID()}.db"
  val context=object:ContextWrapper(base){
   override fun getApplicationContext():Context=this
   override fun getDatabasePath(name:String)=base.getDatabasePath(databaseName)
  }
  val e=LabEngine::class.java.getDeclaredConstructor(Context::class.java).apply{isAccessible=true}.newInstance(context)
  suspend fun seed(){
   for(role in listOf("peng","ping"))e.db.sessions().put(AccountRow(role,e.protection.create(role),"feedback1033-device","","",1,"feedback1033-epoch","feedback1033-auth",true))
   e.db.sessions().scope(ScopeRow(accountKey="peng",nonce="feedback1033-scope"))
  }
  suspend fun fields(id:String):JSONObject {val a=e.db.sessions().account("peng")!!;return DraftRepository(e.db,e.protection).content(a,e.db.drafts().get("peng",id)!!)}
  suspend fun page(screen:Screen):Pair<DiaryScreenModel,PageStamp>{
   if(e.state.value.stamp==null)e.createDraft("feedback1033 fixture anchor")
   val r=DiaryScreenModel(e);val p=PageStamp(e.pageBoundary(e.state.value.stamp!!))
   setFixturePageNonce(r,p.nonce)
   r.state.value=DiaryPage(stamp=p,screen=screen,phase="READY")
   return r to p
  }
  override fun close(){e.db.close();base.deleteDatabase(databaseName)}
 }

 @Test fun newOrdinaryDraftInitializesShanghaiDateAndMinuteOnce()=runBlocking {
  val timezone=TimeZone.getDefault()
  try{TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));Fixture().use{f->f.seed()
   val before=ZonedDateTime.now(ZoneId.of("Asia/Shanghai"))
   val id=f.e.createDraft("feedback1033 new diary")
   val content=f.fields(id);val after=ZonedDateTime.now(ZoneId.of("Asia/Shanghai"))
   assertTrue(content.getString("date") in listOf(before.toLocalDate().toString(),after.toLocalDate().toString()))
   val format=DateTimeFormatter.ofPattern("HH:mm")
   assertTrue("new diary must initialize its local minute",content.optString("time") in listOf(before.format(format),after.format(format)))
   f.e.persistEntryFields(f.e.state.value.stamp!!,JSONObject().put("text","feedback1033 later edit"))
   assertEquals(content.getString("time"),f.fields(id).getString("time"))
  }}finally{TimeZone.setDefault(timezone)}
 }

 @Test fun acknowledgedUnchangedDraftLeavesUnfinishedListButLaterEditReturns()=runBlocking {Fixture().use{f->f.seed()
  val id=f.e.createDraft("feedback1033 acknowledged")
  f.e.db.drafts().remoteRevision("peng",id,1)
  f.e.db.drafts().acknowledge("peng",id,1)
  val scope=f.e.state.value.stamp!!
  assertFalse("fully acknowledged unchanged draft is not unfinished",f.e.pageDrafts(scope).any{it.getString("id")==id})
  assertEquals("acknowledged rows are excluded from the badge too",f.e.pageDrafts(scope).size,f.e.pageDraftCount(scope))
  assertEquals(0,f.e.pageDraftCount(scope))
  f.e.persistEntryFields(scope,JSONObject().put("text","feedback1033 new unsent change"))
  val edited=f.e.state.value.stamp!!
  assertTrue(f.e.pageDrafts(edited).any{it.getString("id")==id})
  assertEquals("a later unsent edit returns to both list and badge",f.e.pageDrafts(edited).size,f.e.pageDraftCount(edited))
  assertEquals(1,f.e.pageDraftCount(edited))
 }}

 @Test fun calendarCreationKeepsChosenDateWhileImportedNullTimeStaysUnknown()=runBlocking {Fixture().use{f->f.seed()
  val before=ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("HH:mm"))
  val fresh=f.e.createEntryDraft(JSONObject().put("date","2004-02-29").put("text","feedback1033 calendar date"))
  assertEquals("2004-02-29",f.fields(fresh).getString("date"))
  val after=ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("HH:mm"))
  assertTrue(f.fields(fresh).optString("time") in listOf(before,after))
  val remote=JSONObject().put("id","feedback1033-imported").put("revision",1).put("owner_role","peng").put("date","1998-03-02").put("time",JSONObject.NULL).put("text","feedback1033 old unknown time")
  val imported=f.e.importRemoteDraft(f.e.state.value.stamp!!,remote,emptyList()){true}
  assertTrue(f.e.selectDraftStamped(f.e.state.value.stamp!!,imported))
  assertTrue(f.e.draftPresentation(f.e.state.value.stamp!!,imported).fields.isNull("time"))
  f.e.persistEntryFields(f.e.state.value.stamp!!,JSONObject().put("text","feedback1033 edit imported old diary"))
  assertTrue(f.fields(imported).isNull("time"));assertEquals("1998-03-02",f.fields(imported).getString("date"))
 }}

 // Reflection keeps this regression runnable against the previous APK/source at RED.
 private suspend fun call(target:Any,name:String,vararg args:Any):Any?=suspendCoroutine { continuation->
  val method=target.javaClass.methods.singleOrNull{(it.name==name||it.name.startsWith(name+"$"))&&it.parameterTypes.size==args.size+1}
  if(method==null)continuation.resumeWithException(AssertionError("guarded local deletion is missing: $name"))
  else try{val result=method.invoke(target,*args,continuation);if(result!==COROUTINE_SUSPENDED)continuation.resume(result)}catch(e:Throwable){continuation.resumeWithException(e.cause?:e)}
 }
 @Test fun deletingUnsentDiaryCancelsQueueAndRejectsLateSaveWithoutCrossingAccounts()=runBlocking {Fixture().use{f->f.seed()
  val id=f.e.createDraft("feedback1033 unsent queued diary");val stamp=f.e.state.value.stamp!!
  val own=f.e.db.drafts().get("peng",id)!!
  f.e.db.drafts().insert(own.copy(accountKey="ping"))
  val op=f.e.enqueueSnapshot(id,1)
  assertEquals("another account's same id is excluded from the badge",1,f.e.pageDraftCount(stamp))
  assertEquals(f.e.pageDrafts(stamp).size,f.e.pageDraftCount(stamp))
  assertEquals(true,call(f.e,"deleteLocalDraft",stamp,id))
  assertNull(f.e.db.drafts().get("peng",id));assertNotNull(f.e.db.drafts().get("ping",id))
  assertEquals("SUPERSEDED",f.e.db.outbox().get("peng",op)!!.state)
  assertEquals("a scheduler retry cannot send a removed draft",SubmissionDelivery.PAUSED,f.e.deliverSubmitted(op))
  assertFalse(f.e.persistDraftStamped(stamp,"feedback1033 late save",2))
  assertNull(f.e.db.drafts().get("peng",id));assertFalse(f.e.state.value.draftIds.contains(id))
  val after=f.e.state.value.stamp!!
  assertEquals("the other account's retained row cannot keep this badge nonzero",0,f.e.pageDraftCount(after))
  assertEquals(f.e.pageDrafts(after).size,f.e.pageDraftCount(after))
 }}

 @Test fun everyFormModuleDeletesOnlyUnfrozenLocalCopyAndPreservesUnknownSend()=runBlocking {Fixture().use{f->f.seed()
  data class Module(val screen:Screen,val prefix:String,val select:(DiaryScreenModel)->Any)
  val modules=listOf(Module(Screen.NOTES,"notes-forms"){it.notes},Module(Screen.EVENTS,"events-forms"){it.events},Module(Screen.WISHES,"wishes-forms"){it.wishes},Module(Screen.ALBUM,"album-forms-v1"){it.album},Module(Screen.SUGGESTIONS,"suggestions-forms"){it.suggestions},Module(Screen.COMMENTS,"comments-forms"){it.comments},Module(Screen.MOODS,"moods-forms"){it.moods},Module(Screen.QUESTIONS,"questions-forms"){it.questions},Module(Screen.MONTHLY_MEMORIES,"monthly-forms-v1"){it.monthly})
  for(m in modules){val(r,p)=f.page(m.screen);val key="${m.prefix}|${p.scope.datasetEpoch}|${p.scope.deviceId}";val id="feedback1033-local"
   val frozen=JSONObject().put("id",id).put("phase","PENDING").put("frozen","feedback1033-unknown-operation")
   val originals=JSONObject().put(id,frozen).put("feedback1033-other",JSONObject().put("phase","EDIT"))
   f.e.writePageCache(p.scope,key,originals.toString())
   val module=m.select(r);val eligibility=call(module,"localDraftDeletion",p,id)!!
   assertEquals(m.prefix,"REVIEW_REQUIRED",eligibility.javaClass.getMethod("getStatus").invoke(eligibility))
   assertEquals(false,call(module,"deleteLocalDraft",p,id))
   assertEquals(originals.toString(),f.e.readPageCache(p.scope,key))
   originals.put(id,JSONObject().put("id",id).put("phase","EDIT").put("frozen",JSONObject.NULL))
   f.e.writePageCache(p.scope,key,originals.toString())
   assertEquals(true,call(module,"deleteLocalDraft",p,id))
   val next=r.state.value.stamp!!
   assertFalse("deleted page must reject queued saves",r.current(p))
   val remaining=JSONObject(f.e.readPageCache(next.scope,key)!!)
   assertFalse(m.prefix,remaining.has(id));assertTrue(remaining.has("feedback1033-other"))
  }
 }}

 @Test fun olderOrStartedDiarySubmissionRequiresReviewAndKeepsFrozenSnapshot()=runBlocking {Fixture().use{f->f.seed()
  val id=f.e.createDraft("feedback1033 unknown sent diary");val op=f.e.enqueueSnapshot(id,1)
  val frozen=f.e.db.outbox().get("peng",op)!!.snapshotCipher
  val scope=f.e.state.value.stamp!!
  f.e.db.drafts().removeCache("peng","draft-send|$op")
  assertEquals("REVIEW_REQUIRED",f.e.localDraftDeletion(scope,id).status)
  assertEquals("an unknown submission stays in both list and badge",f.e.pageDrafts(scope).size,f.e.pageDraftCount(scope))
  assertEquals(1,f.e.pageDraftCount(scope))
  assertFalse(f.e.deleteLocalDraft(scope,id));assertNotNull(f.e.db.drafts().get("peng",id))
  val account=f.e.db.sessions().account("peng")!!
  f.e.db.drafts().cache(CacheRow("peng","draft-send|$op",1,f.e.protection.encrypt("peng",account.wrappedKey,"draft-send|$op","STARTED")))
  assertEquals("REVIEW_REQUIRED",f.e.localDraftDeletion(scope,id).status)
  assertEquals(f.e.pageDrafts(scope).size,f.e.pageDraftCount(scope))
  assertFalse(f.e.deleteLocalDraft(scope,id));assertEquals(frozen,f.e.db.outbox().get("peng",op)!!.snapshotCipher)
  assertEquals(1,f.e.db.drafts().metadata("peng",id,"feedback1033-unlockable-content",1))
  val retained=f.e.pageDrafts(scope)
  assertTrue(retained.single().optBoolean("locked"))
  assertEquals("damaged local content remains counted",retained.size,f.e.pageDraftCount(scope))
  assertTrue("counting rejects an obsolete account fence",runCatching{f.e.pageDraftCount(scope.copy(scopeNonce="feedback1033-obsolete"))}.isFailure)
 }}

 @Test fun deletionWaitsForInFlightNoteSaveThenInvalidatesQueuedOldPage()=runBlocking {Fixture().use{f->f.seed()
  val(r,p)=f.page(Screen.NOTE_EDITOR);val id="note:peng:feedback1033-async"
  r.state.value=r.state.value.copy(id=id);r.notes.state.value=NoteForm(id=id,text="feedback1033 original",businessDate="2026-01-01")
  val key="notes-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
  f.e.writePageCache(p.scope,key,JSONObject().put(id,JSONObject().put("id",id).put("phase","EDIT").put("frozen",JSONObject.NULL)).toString())
  val ticket=r.notes.editVisible(p,text="feedback1033 pending local save")!!
  val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  NoteFormRuntimeProbe.beforePersist={entered.complete(Unit);release.await()}
  try{
   val save=launch{r.notes.persistEdit(p,ticket)};entered.await()
   val removal=async{r.notes.deleteLocalDraft(p,id)}
   release.complete(Unit);save.join();assertTrue(removal.await())
   assertFalse(r.current(p));assertFalse(JSONObject(f.e.readPageCache(r.state.value.stamp!!.scope,key)!!).has(id))
   assertTrue(runCatching{r.notes.persistEdit(p,ticket)}.isFailure)
   assertFalse(JSONObject(f.e.readPageCache(r.state.value.stamp!!.scope,key)!!).has(id))
  }finally{release.complete(Unit);NoteFormRuntimeProbe.beforePersist=null}
 }}

 @Test fun profileAndCatalogLocalRemovalKeepsOtherFormsAndUnknownCommands()=runBlocking {Fixture().use{f->f.seed()
  val(profile,p)=f.page(Screen.PROFILE);val profileKey="couple-form|${p.scope.datasetEpoch}|${p.scope.deviceId}|peng"
  f.e.writePageCache(p.scope,profileKey,JSONObject().put("target","peng").put("phase","PENDING").put("frozen","feedback1033-unknown").toString())
  assertFalse(profile.couple.deleteLocalDraft(p,"peng"))
  f.e.writePageCache(p.scope,profileKey,JSONObject().put("target","peng").put("phase","EDIT").put("frozen",JSONObject.NULL).toString())
  assertTrue(profile.couple.deleteLocalDraft(p,"peng"));assertNull(f.e.readPageCache(profile.state.value.stamp!!.scope,profileKey))
  val a=f.e.db.sessions().account("peng")!!
  f.e.db.sessions().put(a.copy(accountKey="admin",wrappedKey=f.e.protection.create("admin")))
  f.e.db.sessions().scope(ScopeRow(accountKey="admin",nonce="feedback1033-admin-scope"))
  f.e.createDraft("feedback1033 admin anchor")
  val(catalog,c)=f.page(Screen.CATALOG_ADMIN);val key="catalogs-forms-v1|${c.scope.datasetEpoch}|${c.scope.deviceId}"
  val forms=org.json.JSONArray().put(JSONObject().put("key","feedback1033-delete").put("phase","EDIT").put("frozen",JSONObject.NULL)).put(JSONObject().put("key","feedback1033-retain").put("phase","PENDING").put("frozen","feedback1033-pending"))
  f.e.writePageCache(c.scope,key,JSONObject().put("forms",forms).put("selected","feedback1033-delete").toString())
  assertTrue(catalog.catalogs.deleteLocalDraft(c,"feedback1033-delete"))
  val next=catalog.state.value.stamp!!;val saved=JSONObject(f.e.readPageCache(next.scope,key)!!)
  assertEquals(1,saved.getJSONArray("forms").length());assertTrue(saved.isNull("selected"))
  assertFalse(catalog.catalogs.deleteLocalDraft(next,"feedback1033-retain"))
 }}

 @Test fun changingDayStartsAtTopAndClearingFiltersKeepsKeywordSearch()=runBlocking {Fixture().use{f->f.seed()
  val(r,p)=f.page(Screen.STORIES);val reading=StoryReading(calendar=true,month="2026-01",day="2026-01-01",favoritesOnly=true)
  r.state.value=r.state.value.copy(reading=reading,scroll=340,searchOpen=true,filter="feedback1033",searchOrigin=StorySearchOrigin(reading,120))
  r.reading(p,reading.copy(day="2026-01-02"));assertEquals(0,r.state.value.scroll)
  val origin=r.state.value.searchOrigin;r.clearReading(p)
  assertEquals("feedback1033",r.state.value.filter);assertTrue(r.state.value.searchOpen);assertEquals(origin,r.state.value.searchOrigin);assertEquals(StoryReading(),r.state.value.reading)
  r.searching(p,false);assertEquals(0,r.state.value.scroll)
 }}

 @Test fun receiptOnlyReviewKeepsUnknownAndUnfreezesOnlyExplicitAbsenceOrBoundAck()=runBlocking {Fixture().use{f->f.seed()
  for(module in listOf("moods","questions","couple")){
   val(r,p)=f.page(when(module){"moods"->Screen.MOODS;"questions"->Screen.QUESTIONS;else->Screen.PROFILE})
   val payload=when(module){"moods"->JSONObject().put("date","2026-01-01");"questions"->JSONObject().put("date","2026-01-01").put("assignmentId","day:2026-01-01");else->JSONObject().put("name","feedback1033")}
   val frozen=JSONObject().put("operationId","feedback1033-receipt-$module").put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",2).put("payload",payload).toString()
   fun seed(){when(module){"moods"->r.moods.state.value=MoodForm("2026-01-01","peng","happy",id="feedback1033-mood",revision=2,frozen=frozen,phase="REVIEW_REQUIRED");"questions"->r.questions.state.value=QuestionForm("day:2026-01-01","2026-01-01","feedback1033 question","feedback1033 local answer",revision=2,answerId="feedback1033-answer",frozen=frozen,phase="REVIEW_REQUIRED");else->r.couple.state.value=CoupleForm(target="peng",name="feedback1033",revision=2,frozen=frozen,phase="REVIEW_REQUIRED")}}
   fun currentFrozen()=when(module){"moods"->r.moods.state.value.frozen;"questions"->r.questions.state.value.frozen;else->r.couple.state.value.frozen}
   fun phase()=when(module){"moods"->r.moods.state.value.phase;"questions"->r.questions.state.value.phase;else->r.couple.state.value.phase}
   val repo=when(module){"moods"->r.moods;"questions"->r.questions;else->r.couple}
   seed();call(repo,"applyOriginalReceipt",p,frozen,404,JSONObject().put("code","ROUTE_NOT_FOUND"));assertEquals(module,frozen,currentFrozen())
   call(repo,"applyOriginalReceipt",p,frozen,503,JSONObject());assertEquals(module,frozen,currentFrozen())
   call(repo,"applyOriginalReceipt",p,frozen,200,JSONObject().put("status",200).put("result",JSONObject().put("kind","wrong").put("id","wrong").put("revision",3)));assertEquals(module,frozen,currentFrozen())
   call(repo,"applyOriginalReceipt",p,frozen,404,JSONObject().put("code","NOT_FOUND"));assertNull(currentFrozen());assertEquals("EDIT",phase())
   seed();val kind=when(module){"moods"->"daily_mood";"questions"->"question_answer";else->"profile"};val id=when(module){"moods"->"feedback1033-mood";"questions"->"feedback1033-answer";else->"peng"}
   call(repo,"applyOriginalReceipt",p,frozen,200,JSONObject().put("status",200).put("result",JSONObject().put("kind",kind).put("id",id).put("revision",3)))
   assertNull(currentFrozen());assertEquals(module,"SAVED",phase())
  }
 }}

 @Test fun catalogHistoryAlreadyReviewedDoesNotBlockDeletingCurrentUnsentForm() {
  val row=JSONObject().put("phase","EDIT").put("frozen",JSONObject.NULL).put("previousOperations",org.json.JSONArray().put("feedback1033-reviewed-rejection"))
  assertEquals("DELETABLE",localFormDeletion(row).status)
 }
}
