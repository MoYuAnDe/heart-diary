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

/** Same private encrypted database pattern as DraftBox1035Test; no network or shared data. */
class DraftClarity1036Test {
 private class Fixture:AutoCloseable {
  private val base=ApplicationProvider.getApplicationContext<Context>()
  private val name="draft-clarity1036-${UUID.randomUUID()}.db"
  val e=LabEngine::class.java.getDeclaredConstructor(Context::class.java).apply{isAccessible=true}.newInstance(object:ContextWrapper(base){override fun getApplicationContext():Context=this;override fun getDatabasePath(ignored:String)=base.getDatabasePath(name)})
  suspend fun seed(){for(role in listOf("peng","ping"))e.db.sessions().put(AccountRow(role,e.protection.create(role),"clarity-device","","",1,"clarity-epoch","clarity-auth",true));e.db.sessions().scope(ScopeRow(accountKey="peng",nonce="clarity-scope"));e.createDraft("submitted diary")}
  suspend fun page():Pair<DiaryScreenModel,PageStamp>{val r=DiaryScreenModel(e);val p=PageStamp(e.pageBoundary(e.state.value.stamp!!));setFixturePageNonce(r,p.nonce);r.state.value=DiaryPage(stamp=p,screen=Screen.DRAFTS,phase="READY");return r to p}
  suspend fun diary(id:String,role:String="peng",managed:Boolean=true,remote:Long?=null,ack:Long?=null){val a=e.db.sessions().account(role)!!;e.db.drafts().insert(DraftRow(role,id,DraftRepository(e.db,e.protection).seal(a,id,1,D13Fixture.fields(id)),1,remote,1,lastAckRevision=ack,sourceDeviceId=if(managed)a.deviceId else null,sourceEpoch=if(managed)a.datasetEpoch else null,photoSetManaged=managed))}
  suspend fun cache(p:PageStamp,prefix:String,value:String,role:String="peng",device:String=p.scope.deviceId){val a=e.db.sessions().account(role)!!;val key="$prefix|${p.scope.datasetEpoch}|$device";e.db.drafts().cache(CacheRow(role,key,1,e.protection.encrypt(role,a.wrappedKey,"ui-cache|$key",value)))}
  override fun close(){e.db.close();base.deleteDatabase(name)}
 }
 private fun form(id:String,phase:String="EDIT",frozen:String?=null)=JSONObject().put("id",id).put("text",id).put("businessDate","2026-11-04").put("phase",phase).put("frozen",frozen?:JSONObject.NULL)

 // Catches the old fallback that called every row without an outbox operation EDIT.
 @Test fun editableDiaryCountUsesHomeSelectorWhileReviewAndSentRowsRemainVisible()=runBlocking {Fixture().use{f->f.seed();val submitted=f.e.state.value.draftId!!;val op=f.e.enqueueSnapshot(submitted,1);f.e.db.outbox().pause("peng",op,"REJECTED")
  f.diary("editable");f.diary("legacy",managed=false);f.diary("unconfirmed-base",remote=2);f.diary("saved-copy",remote=1,ack=1);f.diary("other-account",role="ping")
  val(r,p)=f.page();val home=f.e.pageContinueDrafts(p.scope);val rows=r.draftBox.rows(p);val summary=draftBoxSummary(rows)
  assertEquals(listOf("editable"),home.map{it.getString("id")})
  assertEquals(setOf("editable","legacy","unconfirmed-base",submitted),rows.map{it.getString("id")}.toSet())
  assertEquals(4,summary.knownCount);assertEquals(1,summary.editableCount);assertEquals(1,summary.saveResultCount);assertEquals(2,summary.reviewCount)
  assertEquals("EDIT",rows.single{it.getString("id")=="editable"}.getString("phase"))
  assertEquals("REVIEW_REQUIRED",rows.single{it.getString("id")=="unconfirmed-base"}.getString("phase"))
  assertEquals(DraftBoxItemKind.SAVE_RESULT,draftBoxItemKind(rows.single{it.getString("id")==submitted}))
  assertEquals("查看保存结果",draftBoxPrimaryAction(rows.single{it.getString("id")==submitted}))
  assertTrue(summary.countComplete)
 }}

 // Catches accidental account/device mixing, frozen EDIT claims, or hiding failed rows.
 @Test fun mixedModuleRowsKeepFailuresAndExcludeOnlyCompletedCopiesInCurrentScope()=runBlocking {Fixture().use{f->f.seed();val(r,p)=f.page()
  val notes=JSONObject().put("editable-note",form("editable-note")).put("frozen-note",form("frozen-note",frozen="original-request")).put("failed-note",form("failed-note","FORBIDDEN","failed-request")).put("saved-note",form("saved-note","SAVED")).put("broken-note",42)
  f.cache(p,"notes-forms",notes.toString());f.cache(p,"events-forms","invalid-json")
  f.cache(p,"notes-forms",JSONObject().put("foreign-note",form("foreign-note")).toString(),role="ping")
  f.cache(p,"notes-forms",JSONObject().put("other-device",form("other-device")).toString(),device="another-device")
  val rows=r.draftBox.rows(p);val summary=draftBoxSummary(rows)
  assertEquals(setOf("editable-note","frozen-note","failed-note","broken-note"),rows.filter{it.optString("module")=="notes"}.map{it.getString("id")}.toSet())
  assertEquals(5,summary.knownCount);assertEquals(2,summary.editableCount);assertEquals(2,summary.saveResultCount);assertEquals(1,summary.unreadableCount);assertEquals(1,summary.incompleteSources);assertFalse(summary.countComplete)
  assertEquals("继续编辑",draftBoxPrimaryAction(rows.single{it.optString("id")=="editable-note"}))
  assertEquals("查看保存结果",draftBoxPrimaryAction(rows.single{it.optString("id")=="frozen-note"}))
  assertEquals("UNREADABLE",rows.single{it.optString("id")=="broken-note"}.getString("phase"))
  assertTrue(rows.any{it.optString("module")=="events"&&it.optString("readFailure")=="SOURCE"})
  assertTrue(summary.hasReadFailures);assertTrue(summary.readFailureMessage.contains("1份记录"));assertTrue(summary.readFailureMessage.contains("1处"))
  assertEquals(notes.toString(),f.e.readPageCache(p.scope,"notes-forms|clarity-epoch|clarity-device"))
 }}

 // Catches reclassifying undecryptable legacy data as an empty list or a whole-list failure.
 @Test fun lockedDiaryStaysCountedBesideHealthyRowsAndCannotBeOpenedOrDeleted()=runBlocking {Fixture().use{f->f.seed();f.diary("locked")
  assertEquals(1,f.e.db.drafts().metadata("peng","locked","corrupt-cipher",1))
  val(r,p)=f.page();val rows=r.draftBox.rows(p);val summary=draftBoxSummary(rows);val locked=rows.single{it.optString("id")=="locked"}
  assertEquals(2,summary.knownCount);assertEquals(1,summary.editableCount);assertEquals(1,summary.unreadableCount);assertEquals(0,summary.incompleteSources);assertTrue(summary.countComplete);assertTrue(summary.hasReadFailures)
  assertFalse(locked.getBoolean("canOpen"));assertEquals("REVIEW_REQUIRED",r.draftBox.localDraftDeletion(p,"diary","locked").status);assertFalse(r.draftBox.deleteLocalDraft(p,"diary","locked"));assertNotNull(f.e.db.drafts().get("peng","locked"))
 }}

 @Test fun readRetryIsAbsentForNormalAndEmptyResultsAndSavedCopyIsNotAnUnsentDraft(){
  val empty=draftBoxSummary(emptyList());assertFalse(empty.hasReadFailures);assertTrue(empty.countComplete)
  val partial=draftBoxSummary(listOf(JSONObject().put("phase","UNREADABLE").put("readFailure","SOURCE")))
  assertTrue(partial.hasReadFailures);assertFalse(partial.countComplete)
  assertFalse(partial.countLabel.contains("共"));assertTrue(partial.readFailureMessage.contains("数量尚未确认"))
  assertEquals("保存失败",draftBoxStatus(JSONObject().put("phase","REJECTED")))
  assertEquals("保存结果待确认",draftBoxStatus(JSONObject().put("phase","PENDING")))
  val ordinary=JSONObject().put("phase","EDIT");assertFalse(draftBoxSummary(listOf(ordinary)).hasReadFailures)
  val saved=JSONObject().put("phase","SAVED");assertEquals(DraftBoxItemKind.SAVED_COPY,draftBoxItemKind(saved));assertEquals("查看已保存内容",draftBoxPrimaryAction(saved));assertEquals(0,draftBoxSummary(listOf(saved)).editableCount)
 }
}
