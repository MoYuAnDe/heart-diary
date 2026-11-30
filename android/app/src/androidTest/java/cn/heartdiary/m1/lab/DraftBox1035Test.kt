package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

/** Real encrypted local caches in a private database; no service or user account. */
class DraftBox1035Test {
 private class Fixture:AutoCloseable {
  private val base=ApplicationProvider.getApplicationContext<Context>()
  private val name="draftbox1035-${UUID.randomUUID()}.db"
  val e=LabEngine::class.java.getDeclaredConstructor(Context::class.java).apply{isAccessible=true}.newInstance(object:ContextWrapper(base){override fun getApplicationContext():Context=this;override fun getDatabasePath(ignored:String)=base.getDatabasePath(name)})
  suspend fun seed(activeRole:String="peng"){for(role in listOf("peng","ping","admin"))e.db.sessions().put(AccountRow(role,e.protection.create(role),"box-device","","",1,"box-epoch","box-auth",true));e.db.sessions().scope(ScopeRow(accountKey=activeRole,nonce="box-scope"));e.createDraft("box anchor")}
  suspend fun page():Pair<DiaryScreenModel,PageStamp>{val repo=DiaryScreenModel(e);val p=PageStamp(e.pageBoundary(e.state.value.stamp!!));setFixturePageNonce(repo,p.nonce);repo.state.value=DiaryPage(stamp=p,screen=Screen.DRAFTS,phase="READY");return repo to p}
  suspend fun put(p:PageStamp,prefix:String,value:String,suffix:String=""){assertTrue(e.writePageCache(p.scope,"$prefix|${p.scope.datasetEpoch}|${p.scope.deviceId}$suffix",value))}
  override fun close(){e.db.close();base.deleteDatabase(name)}
 }
 // Reflection lets these tests produce an assertion on the previous APK at RED.
 private fun box(repo:DiaryScreenModel):Any=try{Class.forName("cn.heartdiary.m1.lab.data.DraftBoxRepository").getConstructor(DiaryScreenModel::class.java).newInstance(repo)}catch(_:ClassNotFoundException){throw AssertionError("Unified Draft Box is missing")}
 private suspend fun call(target:Any,name:String,vararg args:Any):Any?=suspendCoroutine { continuation->
  val method=target.javaClass.methods.singleOrNull{(it.name==name||it.name.startsWith(name+"$"))&&it.parameterTypes.size==args.size+1}
  if(method==null)continuation.resumeWithException(AssertionError("Draft Box action is missing: $name"))
  else try{val result=method.invoke(target,*args,continuation);if(result!==COROUTINE_SUSPENDED)continuation.resume(result)}catch(e:Throwable){continuation.resumeWithException(e.cause?:e)}
 }
 @Suppress("UNCHECKED_CAST") private suspend fun rows(box:Any,p:PageStamp)=call(box,"rows",p) as List<JSONObject>
 private fun form(id:String,phase:String="EDIT")=JSONObject().put("id",id).put("text","box $id").put("title","box $id").put("date","").put("annual",false).put("meeting",false).put("endDate","").put("phase",phase).put("frozen",JSONObject.NULL)

 @Test fun combinesOriginalCachesWithoutLoadingEditorsOrIncludingAcknowledgedCopies()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page();val id=f.e.state.value.draftId!!
  f.e.db.drafts().remoteRevision("peng",id,1);f.e.db.drafts().acknowledge("peng",id,1)
  for(module in listOf("notes","comments","events","wishes","suggestions"))f.put(p,"$module-forms",JSONObject().put("shared",form("shared")).put("done",form("done","SAVED")).toString())
  val unchanged=form("unchanged").put("version",1).put("batchId","unchanged").put("date","").put("precision","unknown").put("caption","").put("revision",1).put("remote",JSONObject().put("id","unchanged").put("revision",1).put("photoDate",JSONObject.NULL).put("datePrecision","unknown").put("caption",JSONObject.NULL))
  f.put(p,"album-forms-v1",JSONObject().put("photo",form("photo").put("version",1).put("precision","unknown").put("batchId","batch").put("caption","photo caption")).put("unchanged",unchanged).toString())
  f.put(p,"moods-forms",JSONObject().put("2026-11-04_peng",form("mood").put("date","2026-11-04").put("role","peng").put("moodKey","happy")).toString())
  f.put(p,"questions-forms",JSONObject().put("day-1_2026-11-04",form("answer").put("assignmentId","day-1").put("date","2026-11-04").put("question","Question?")).toString())
  f.put(p,"couple-form",form("ignored").put("target","peng").put("name","box profile").toString(),"|peng")
  f.put(p,"catalogs-forms-v1",JSONObject().put("version",1).put("forms",JSONArray().put(form("catalog").put("key","catalog").put("kind","mood").put("action","create").put("enabled",true).put("revision",0).put("ids",JSONArray()).put("label","box catalog"))).toString())
  f.e.writePageCache(p.scope,"notes-forms|old-epoch|box-device",JSONObject().put("wrong",form("wrong")).toString())
  f.e.writePageCache(p.scope,"notes-forms|box-epoch|other-device",JSONObject().put("wrong-device",form("wrong-device")).toString())
  val other=f.e.db.sessions().account("ping")!!;val foreignKey="notes-forms|box-epoch|box-device"
  f.e.db.drafts().cache(CacheRow("ping",foreignKey,0,f.e.protection.encrypt("ping",other.wrappedKey,"ui-cache|$foreignKey",JSONObject().put("foreign",form("foreign")).toString())))
  val before=f.e.readPageCache(p.scope,"notes-forms|box-epoch|box-device");val note=r.notes.state.value;val album=r.album.state.value
  val result=rows(box(r),p)
  assertEquals(setOf("notes","comments","events","wishes","suggestions","album","moods","questions","couple","catalogs"),result.map{it.getString("module")}.toSet())
  assertEquals(10,result.size);assertFalse(result.any{it.optString("id") in listOf("done","wrong","wrong-device","foreign","unchanged",id)})
  assertEquals(before,f.e.readPageCache(p.scope,"notes-forms|box-epoch|box-device"));assertEquals(note,r.notes.state.value);assertEquals(album,r.album.state.value)
  assertEquals("batch",result.single{it.getString("module")=="album"}.getString("targetId"))
  assertEquals("2026-11-04",result.single{it.getString("module")=="questions"}.getString("targetId"))
 }}

 @Test fun malformedEntriesAndPendingQuestionAssignmentStayVisibleBesideHealthyDrafts()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page()
  f.put(p,"notes-forms",JSONObject().put("good",form("good")).put("broken",42).toString());f.put(p,"events-forms","not-json")
  val envelope=JSONObject().put("operationId","assignment-op").put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("payload",JSONObject().put("date","2026-11-04"))
  f.put(p,"questions-forms",JSONObject().put("assignment_2026-11-04",envelope.toString()).toString())
  val result=rows(box(r),p)
  assertTrue(result.any{it.optString("module")=="notes"&&it.optString("id")=="good"})
  assertTrue(result.any{it.optString("module")=="notes"&&it.optString("id")=="broken"&&it.optString("phase")=="UNREADABLE"})
  assertTrue(result.any{it.optString("module")=="events"&&it.optString("phase")=="UNREADABLE"})
  assertTrue(result.any{it.optString("module")=="questions"&&it.optString("id")=="assignment_2026-11-04"&&it.optString("phase")=="PENDING"})
  val assignment=result.single{it.optString("module")=="questions"&&it.optString("id")=="assignment_2026-11-04"}
  assertEquals(Screen.QUESTION_DAY.name,assignment.getString("targetScreen"));assertEquals("2026-11-04",assignment.getString("targetId"));assertEquals("assignment",assignment.getString("targetFilter"))
  val decision=call(box(r),"localDraftDeletion",p,"notes","broken") as LocalDraftDeletion
  assertEquals("REVIEW_REQUIRED",decision.status);assertEquals(false,call(box(r),"deleteLocalDraft",p,"notes","broken"))
 }}

 @Test fun oldMoodDraftsKeepTheirOriginalDateAndRestrictOpeningToOwnerOrAdmin()=runBlocking {
  for(role in listOf("peng","ping","admin"))Fixture().use{f->f.seed(role);val(r,p)=f.page();val b=box(r);val date="2020-02-29"
   val original=JSONObject()
   for(owner in listOf("peng","ping"))original.put("${date}_$owner",form("mood","DAY_CHANGED").put("date",date).put("role",owner).put("moodKey","happy"))
   f.put(p,"moods-forms",original.toString())
   val result=rows(b,p).filter{it.optString("module")=="moods"}
   assertEquals("an exceptional draft for either role stays discoverable",2,result.size)
   for(item in result){val owner=item.getString("role");assertEquals(date,item.getString("targetId"));assertEquals(Screen.MOODS.name,item.getString("targetScreen"));assertEquals("draft",item.getString("targetFilter"));assertEquals(role=="admin"||role==owner,item.getBoolean("canOpen"))
    if(role!="admin"&&role!=owner){var rejected=false;try{call(b,"open",p,"moods",item.getString("id"))}catch(_:IllegalStateException){rejected=true};assertTrue("a member cannot open the other role's draft",rejected);assertTrue(r.current(p));assertEquals(Screen.DRAFTS,r.state.value.screen)}
   }
   assertEquals(original.toString(),f.e.readPageCache(p.scope,"moods-forms|box-epoch|box-device"))
  }
 }

 private fun assignmentWire(p:PageStamp,date:String)=JSONObject().put("operationId","original-assignment-op").put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",JSONObject().put("date",date)).toString()
 private fun assignmentAck(date:String)=JSONObject().put("status",200).put("result",JSONObject().put("kind","question_assignment").put("id","day:$date").put("revision",1))
 private fun assignmentDay(date:String)=JSONObject().put("today","2026-11-04").put("day",JSONObject().put("id","day:$date").put("date",date).put("question","Original assigned question").put("answered",JSONArray().put(false).put(false)).put("answers",JSONObject()).put("ownRevision",JSONObject.NULL))

 @Test fun oldAssignmentReceiptRetiresOnlyTheExactRequestAfterReadingItsOriginalDay()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page();val date="2020-02-29";val shown=assignmentWire(p,date)
  r.state.value=r.state.value.copy(screen=Screen.QUESTION_DAY,id=date,filter="assignment");f.put(p,"questions-forms",JSONObject().put("assignment_$date",shown).put("unrelated",form("keep")).toString())
  call(r.questions,"loadAssignmentReview",p,date)
  call(r.questions,"applyAssignmentReceipt",p,shown,200,assignmentAck(date),503,JSONObject())
  assertTrue("a receipt alone cannot hide a request whose original day has not been read",JSONObject(f.e.readPageCache(p.scope,"questions-forms|box-epoch|box-device")!!).has("assignment_$date"))
  call(r.questions,"applyAssignmentReceipt",p,shown,200,assignmentAck(date),200,assignmentDay(date))
  val retained=JSONObject(f.e.readPageCache(p.scope,"questions-forms|box-epoch|box-device")!!)
  assertFalse(retained.has("assignment_$date"));assertEquals("keep",retained.getJSONObject("unrelated").getString("id"))
  assertEquals(date,r.questions.view.value.day!!.getString("date"));assertEquals("Original assigned question",r.questions.view.value.day!!.getString("question"))
 }}

 @Test fun absentOrMismatchedOldAssignmentReceiptsKeepTheOriginalRequest()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page();val date="2020-02-29";val shown=assignmentWire(p,date);val original=JSONObject().put("assignment_$date",shown).toString()
  r.state.value=r.state.value.copy(screen=Screen.QUESTION_DAY,id=date,filter="assignment");r.questions.view.value=QuestionView("READY","2026-11-04");f.put(p,"questions-forms",original);call(r.questions,"loadAssignmentReview",p,date)
  call(r.questions,"applyAssignmentReceipt",p,shown,404,JSONObject().put("code","NOT_FOUND"),0,JSONObject())
  assertEquals("ABSENT",r.questions.assignment.value.phase);assertEquals(date,r.questions.assignment.value.date);assertEquals(shown,r.questions.assignment.value.frozen)
  assertEquals(original,f.e.readPageCache(p.scope,"questions-forms|box-epoch|box-device"));assertNull(r.questions.view.value.day)
  call(r.questions,"applyAssignmentReceipt",p,shown,200,assignmentAck("2026-11-04"),200,assignmentDay(date))
  assertEquals(original,f.e.readPageCache(p.scope,"questions-forms|box-epoch|box-device"));assertNull(r.questions.view.value.day)
 }}

 @Test fun assignmentReviewRejectsWrongScopeAndLateReceiptsWithoutRemovingOriginals()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page();val date="2020-02-29"
  r.state.value=r.state.value.copy(screen=Screen.QUESTION_DAY,id=date,filter="assignment")
  val wrong=JSONObject(assignmentWire(p,date)).put("deviceId","another-device").toString();val original=JSONObject().put("assignment_$date",wrong).toString();f.put(p,"questions-forms",original)
  call(r.questions,"loadAssignmentReview",p,date);assertEquals("UNREADABLE",r.questions.assignment.value.phase)
  var rejected=false;try{call(r.questions,"applyAssignmentReceipt",p,wrong,200,assignmentAck(date),200,assignmentDay(date))}catch(_:IllegalStateException){rejected=true};assertTrue(rejected);assertEquals(original,f.e.readPageCache(p.scope,"questions-forms|box-epoch|box-device"))
  val shown=assignmentWire(p,date);val valid=JSONObject().put("assignment_$date",shown).toString();f.put(p,"questions-forms",valid);call(r.questions,"loadAssignmentReview",p,date)
  val next=PageStamp(p.scope);setFixturePageNonce(r,next.nonce);r.state.value=r.state.value.copy(stamp=next,screen=Screen.OURS)
  rejected=false;try{call(r.questions,"applyAssignmentReceipt",p,shown,200,assignmentAck(date),200,assignmentDay(date))}catch(_:IllegalStateException){rejected=true};assertTrue("a late receipt cannot publish or clear the old page's request",rejected);assertEquals(valid,f.e.readPageCache(p.scope,"questions-forms|box-epoch|box-device"));assertEquals(Screen.OURS,r.state.value.screen)
 }}

 @Test fun localDeletionRechecksFrozenStateAndKeepsOtherModuleSameId()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page();val b=box(r)
  f.put(p,"notes-forms",JSONObject().put("same",form("same")).toString());f.put(p,"comments-forms",JSONObject().put("same",form("same")).toString())
  assertEquals("DELETABLE",(call(b,"localDraftDeletion",p,"notes","same") as LocalDraftDeletion).status)
  f.put(p,"notes-forms",JSONObject().put("same",form("same","PENDING").put("frozen","original request")).toString())
  assertEquals(false,call(b,"deleteLocalDraft",p,"notes","same"))
  f.put(p,"notes-forms",JSONObject().put("same",form("same")).toString())
  assertEquals(true,call(b,"deleteLocalDraft",p,"notes","same"));assertFalse(r.current(p))
  val next=r.state.value.stamp!!;assertTrue(r.current(next))
  assertFalse(JSONObject(f.e.readPageCache(next.scope,"notes-forms|box-epoch|box-device")!!).has("same"))
  assertTrue(JSONObject(f.e.readPageCache(next.scope,"comments-forms|box-epoch|box-device")!!).has("same"))
  var rejected=false;try{rows(b,p)}catch(_:IllegalStateException){rejected=true};assertTrue("old page cannot restore a deleted row",rejected)
 }}

 @Test fun suspendedRefreshCannotPublishIntoAnotherPage()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page();val b=box(r)
  val gate=LabEngine::class.java.getDeclaredField("mutex").apply{isAccessible=true}.get(f.e) as Mutex
  gate.lock();val work=async(start=CoroutineStart.UNDISPATCHED){try{call(b,"load",p)}catch(_:IllegalStateException){null}}
  val next=PageStamp(p.scope);setFixturePageNonce(r,next.nonce);r.state.value=DiaryPage(stamp=next,screen=Screen.OURS,phase="READY",notice="keep current page")
  gate.unlock();work.await();assertEquals(Screen.OURS,r.state.value.screen);assertEquals("keep current page",r.state.value.notice);assertTrue(r.state.value.rows.isEmpty())
 }}
}
