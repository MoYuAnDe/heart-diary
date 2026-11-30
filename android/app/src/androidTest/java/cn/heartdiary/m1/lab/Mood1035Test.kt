package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import org.json.JSONArray
import kotlin.coroutines.suspendCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

/** Isolated encrypted Room fixtures; never contacts a service or a real account. */
class Mood1035Test {
 private class Fixture:AutoCloseable {
  private val base=ApplicationProvider.getApplicationContext<Context>()
  private val name="mood1035-${UUID.randomUUID()}.db"
  val context=object:ContextWrapper(base){override fun getApplicationContext():Context=this;override fun getDatabasePath(name:String)=base.getDatabasePath(this@Fixture.name)}
  val e=LabEngine::class.java.getDeclaredConstructor(Context::class.java).apply{isAccessible=true}.newInstance(context)
  suspend fun seed(){for(role in listOf("peng","ping","admin"))e.db.sessions().put(AccountRow(role,e.protection.create(role),"mood1035-device","","",1,"mood1035-epoch","mood1035-auth",true));e.db.sessions().scope(ScopeRow(accountKey="peng",nonce="mood1035-scope"))}
  suspend fun page(screen:Screen,filter:String=""):Pair<DiaryScreenModel,PageStamp>{if(e.state.value.stamp==null)e.createDraft("mood1035 anchor");val r=DiaryScreenModel(e);val p=PageStamp(e.pageBoundary(e.state.value.stamp!!));setFixturePageNonce(r,p.nonce);r.state.value=DiaryPage(stamp=p,screen=screen,filter=filter,phase="READY");return r to p}
  override fun close(){e.db.close();base.deleteDatabase(name)}
 }
 private val today="2026-11-04"
 private fun view(date:String=today)=MoodView("READY",date,today,options=listOf(JSONObject().put("moodKey","happy").put("emoji","🙂").put("label","开心")))
 private fun reply(date:String=today,businessToday:String=today)=JSONObject().put("date",date).put("today",businessToday).put("dailyMoods",JSONArray()).put("slots",JSONArray(listOf("peng","ping").map{JSONObject().put("role",it).put("date",date).put("id",JSONObject.NULL).put("revision",JSONObject.NULL).put("deletedAt",JSONObject.NULL)})).put("options",JSONArray(view().options))
 private suspend fun applyRead(r:DiaryScreenModel,p:PageStamp,j:JSONObject,home:Boolean)=suspendCoroutine<Unit>{continuation->
  val method=r.moods.javaClass.methods.singleOrNull{(it.name=="acceptRead"||it.name.startsWith("acceptRead$"))&&it.parameterTypes.size==5}
  if(method==null)continuation.resumeWithException(AssertionError("mood response application boundary is missing"))
  else try{val result=method.invoke(r.moods,p,j,home,true,continuation);if(result!==COROUTINE_SUSPENDED)continuation.resume(Unit)}catch(e:Throwable){continuation.resumeWithException(e.cause?:e)}
 }
 private fun questionReply(date:String=today)=JSONObject().put("today",today).put("day",JSONObject().put("id","day:$date").put("date",date).put("question","1035 original question").put("answered",JSONArray().put(false).put(false)).put("answers",JSONObject()).put("ownRevision",JSONObject.NULL))
 private suspend fun applyQuestionRead(r:DiaryScreenModel,p:PageStamp,j:JSONObject,date:String)=suspendCoroutine<Unit>{continuation->
  val method=r.questions.javaClass.methods.singleOrNull{(it.name=="acceptDayRead"||it.name.startsWith("acceptDayRead$"))&&it.parameterTypes.size==5}
  if(method==null)continuation.resumeWithException(AssertionError("safe question read boundary is missing"))
  else try{val result=method.invoke(r.questions,p,j,date,true,continuation);if(result!==COROUTINE_SUSPENDED)continuation.resume(Unit)}catch(e:Throwable){continuation.resumeWithException(e.cause?:e)}
 }

 // Intended RED: the old resume path reloads the form and lacks this preserving boundary.
 @Test fun questionResumeReadPreservesPendingInputRevisionAndScrollOrigin()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.QUESTION_DAY)
  r.state.value=r.state.value.copy(id="2026-11-03",scroll=327)
  val form=QuestionForm("day:2026-11-03","2026-11-03","1035 original question","1035 latest visible answer",revision=7,pending=true)
  r.questions.state.value=form
  applyQuestionRead(r,p,questionReply("2026-11-03"),"2026-11-03")
  assertEquals(form,r.questions.state.value);assertEquals(327,r.state.value.scroll);assertEquals("2026-11-03",r.state.value.id)
 }}

 @Test fun questionResumeReadCannotRetargetFrozenOriginalToAnotherAssignment()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.QUESTION_DAY)
  val original=QuestionForm("day:2026-11-03","2026-11-03","1035 original question","1035 frozen answer",revision=3,frozen="1035 frozen original",phase="PENDING")
  r.questions.state.value=original
  applyQuestionRead(r,p,questionReply(),today)
  assertEquals(original,r.questions.state.value)
  assertTrue(runCatching{applyQuestionRead(r,p,questionReply(),"2026-11-03")}.isFailure)
  assertEquals(original,r.questions.state.value)
 }}

 @Test fun failedPassiveQuestionResumeKeepsHistoryAndNeverAssigns()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.QUESTIONS,"incomplete")
  r.state.value=r.state.value.copy(scroll=444)
  val item=questionReply("2026-11-03").getJSONObject("day")
  r.questions.view.value=QuestionView("READY",today,items=listOf(item),history=true,incomplete=true,total=1,incompleteCount=1)
  val original=QuestionForm("day:2026-11-03","2026-11-03","1035 original question","1035 unsent answer",pending=true)
  r.questions.state.value=original
  // This fabricated account cannot decrypt a token; no HTTP request can start.
  r.questions.resume(p)
  assertEquals(original,r.questions.state.value)
  assertEquals("STALE",r.questions.view.value.phase);assertEquals(listOf(item),r.questions.view.value.items)
  assertTrue(r.questions.view.value.history);assertTrue(r.questions.view.value.incomplete)
  assertEquals("incomplete",r.state.value.filter);assertEquals(444,r.state.value.scroll)
  assertNull(f.e.readPageCache(p.scope,"questions-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"))
 }}

 @Test fun resumeReadKeepsPendingChoiceAndOriginalRevision()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.MOODS)
  r.moods.view.value=view();r.moods.state.value=MoodForm(today,"peng","happy",revision=7,pending=true)
  applyRead(r,p,reply(),false)
  assertEquals("happy",r.moods.state.value.moodKey);assertEquals(7L,r.moods.state.value.revision);assertTrue(r.moods.state.value.pending)
 }}

 @Test fun businessDayCrossingPreservesUnsentDateAndFrozenEnvelope()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.MOODS)
  r.moods.view.value=view();r.moods.state.value=MoodForm(today,"peng","happy")
  applyRead(r,p,reply(today,"2026-11-05"),false)
  assertEquals(today,r.moods.state.value.date);assertEquals("happy",r.moods.state.value.moodKey);assertEquals("DAY_CHANGED",r.moods.state.value.phase);assertFalse(r.moods.canEdit(p,r.moods.state.value))
  val original="mood1035-original-envelope";r.moods.state.value=r.moods.state.value.copy(phase="PENDING",frozen=original)
  applyRead(r,p,reply(today,"2026-11-05"),false)
  assertEquals(today,r.moods.state.value.date);assertEquals(original,r.moods.state.value.frozen);assertEquals("PENDING",r.moods.state.value.phase)
 }}

 @Test fun staleResponseCannotPublishAfterPageBoundary()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.HOME)
  r.moods.home.value=view();val before=r.moods.home.value
  setFixturePageNonce(r,"mood1035-another-page")
  assertTrue(runCatching{applyRead(r,p,reply("2026-11-05","2026-11-05"),true)}.isFailure)
  assertEquals(before,r.moods.home.value)
 }}

 @Test fun newAccountCannotReusePreviousActorsReadOrForm()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.HOME)
  applyRead(r,p,reply(),true);r.moods.state.value=MoodForm(today,"peng","happy")
  f.e.db.sessions().scope(ScopeRow(accountKey="ping",nonce="mood1035-ping-scope"));f.e.createDraft("mood1035 ping anchor")
  val next=PageStamp(f.e.pageBoundary(f.e.state.value.stamp!!))
  setFixturePageNonce(r,next.nonce)
  r.state.value=DiaryPage(stamp=next,screen=Screen.HOME,phase="READY")
  assertFalse(r.moods.owns(next));assertFalse(r.moods.canEdit(next,r.moods.state.value.copy(role="ping")))
  applyRead(r,next,reply(),true)
  assertEquals("",r.moods.state.value.date);assertTrue(r.moods.owns(next))
  assertTrue(runCatching{applyRead(r,p,reply(),true)}.isFailure)
  assertEquals("",r.moods.state.value.date)
 }}

 // Before 1035, HOME cannot edit its actor's today form at all.
 @Test fun homeCanSelectOwnTodayMoodWithoutAllowingOtherRole()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.HOME)
  r.moods.home.value=view();r.moods.state.value=MoodForm(today,"peng")
  assertTrue(r.moods.canEdit(p,r.moods.state.value))
  val ticket=r.moods.editVisible(p,"happy")!!;assertEquals("happy",r.moods.state.value.moodKey)
  r.moods.persistEdit(p,ticket)
  assertFalse(r.moods.state.value.pending)
  val stored=JSONObject(f.e.readPageCache(p.scope,"moods-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}")!!).getJSONObject("2026-11-04_peng")
  assertEquals("happy",stored.getString("moodKey"));assertTrue(stored.isNull("frozen"))
  assertFalse(r.moods.canEdit(p,r.moods.state.value.copy(role="ping")))
 }}

 @Test fun frozenRetryRejectsDateMismatchBeforeSending()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.HOME)
  r.moods.home.value=view()
  val original=JSONObject().put("operationId","mood1035-mismatch").put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",JSONObject().put("date","2026-11-03").put("moodKey","happy")).toString()
  r.moods.state.value=MoodForm(today,"peng","happy",frozen=original,phase="PENDING")
  assertTrue(runCatching{r.moods.submit(p)}.isFailure)
  assertEquals(original,r.moods.state.value.frozen);assertEquals("PENDING",r.moods.state.value.phase)
 }}

 // Before 1035, the same date remains editable on the history route.
 @Test fun independentHistoryRouteHasNoMutationEvenWhenViewingToday()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.MOODS,"history")
  r.moods.view.value=view();r.moods.state.value=MoodForm(today,"peng")
  assertFalse(r.moods.canEdit(p,r.moods.state.value));assertNull(r.moods.editVisible(p,"happy"))
  assertFalse(r.moods.state.value.pending)
  r.moods.state.value=r.moods.state.value.copy(moodKey="happy",frozen="mood1035-history-original",phase="PENDING")
  assertTrue(runCatching{r.moods.submit(p)}.isFailure)
  assertEquals("mood1035-history-original",r.moods.state.value.frozen)
 }}

 @Test fun adminMaintenanceRetainsPastRolesAndRejectsFutureEditing()=runBlocking {Fixture().use{f->f.seed()
  f.e.db.sessions().scope(ScopeRow(accountKey="admin",nonce="mood1035-admin-scope"))
  val(r,p)=f.page(Screen.MOODS,"maintenance");r.moods.view.value=view("2026-11-03")
  for(role in listOf("peng","ping"))assertTrue(r.moods.canEdit(p,MoodForm("2026-11-03",role)))
  r.moods.view.value=view("2026-11-05")
  assertFalse(r.moods.canEdit(p,MoodForm("2026-11-05","peng")))
 }}

 @Test fun historicalDraftCannotBeRetargetedOrDeletedWhenOriginalUnknown()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.MOODS)
  val frozen=JSONObject().put("operationId","mood1035-original").put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",JSONObject().put("date","2026-11-03").put("moodKey","happy")).toString()
  val original=MoodForm("2026-11-03","peng","happy",frozen=frozen,phase="PENDING")
  r.moods.view.value=view("2026-11-03");r.moods.state.value=original
  val key="moods-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
  f.e.writePageCache(p.scope,key,JSONObject().put("2026-11-03_peng",JSONObject().put("date",original.date).put("role","peng").put("moodKey","happy").put("frozen",frozen).put("phase","PENDING")).toString())
  assertFalse(r.moods.canEdit(p,original));assertNull(r.moods.editVisible(p,"happy"))
  assertFalse(r.moods.deleteLocalDraft(p,"2026-11-03_peng"))
  assertEquals(frozen,r.moods.state.value.frozen);assertEquals("2026-11-03",r.moods.state.value.date)
 }}

 @Test fun originalDraftStillOpensWhenRemoteReadCannotStart()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page(Screen.MOODS,"draft")
  val original="mood1035-offline-original"
  val form=JSONObject().put("date","2026-11-03").put("role","peng").put("moodKey","happy").put("frozen",original).put("phase","PENDING")
  f.e.writePageCache(p.scope,"moods-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}",JSONObject().put("2026-11-03_peng",form).toString())
  // Fabricated accounts have no session ciphertext, so pageSession fails before HTTP is possible.
  r.moods.load(p,"2026-11-03")
  assertEquals("FAILED",r.moods.view.value.phase)
  assertEquals("2026-11-03",r.moods.state.value.date);assertEquals("happy",r.moods.state.value.moodKey)
  assertEquals(original,r.moods.state.value.frozen);assertEquals("PENDING",r.moods.state.value.phase)
 }}
}
