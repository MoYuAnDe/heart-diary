package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import androidx.work.WorkInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ScopeFenceTest {
 @Test fun queuedEditorEventsCannotCreateOrEditAfterScopeSwitch()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val draft=e.createDraft("synthetic editor A");val op=e.enqueueSnapshot(draft,1);val response=e.sendSnapshot(op)
  val other=e.createDraft("synthetic second local draft");assertTrue(e.selectDraftStamped(response.stamp,draft));assertTrue(e.state.value.draftId==draft)
  assertTrue(e.persistDraftStamped(response.stamp.copy(entityId=other),"synthetic late edit to other draft",2));assertTrue("late edit must not change selected entry",e.state.value.draftId==draft)
  assertTrue(e.login("ping",C01Fixture.password("ping")));val b=e.createDraft("synthetic editor B");val before=C01Fixture.hash(e.loadDraft(b).text)
  assertNull(e.createDraftStamped("synthetic stale A event",response.stamp));assertFalse(e.persistDraftStamped(response.stamp,"synthetic stale A event",2))
  assertFalse(e.selectDraftStamped(response.stamp,draft))
  assertTrue(C01Fixture.hash(e.loadDraft(b).text)==before);assertTrue(e.state.value.accountKey=="ping")
 }
 @Test fun lateGetAckAndReal401CannotCrossBOrReturnToA()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val draft=e.createDraft("synthetic account A "+UUID.randomUUID());val op=e.enqueueSnapshot(draft,1);val ack=e.sendSnapshot(op);assertEquals(200,ack.status)
  val get=e.fetchEntry(draft);assertEquals(200,get.status)
  e.invalidateRemoteSessionForTest(C01Fixture.password("peng"));val unauthorized=e.fetchEntry(draft);assertEquals(401,unauthorized.status)
  val nonce=ack.stamp.scopeNonce;assertTrue(e.login("ping",C01Fixture.password("ping")))
  val b=e.createDraft("synthetic account B "+UUID.randomUUID());val bHash=C01Fixture.hash(e.loadDraft(b).text)
  fun bCounts():JSONObject {val result=JSONObject();for(table in listOf("drafts","outbox","remote_cache")){val count=e.db.openHelper.readableDatabase.query("SELECT count(*) FROM $table WHERE accountKey='ping'").use{it.moveToFirst();it.getInt(0)};result.put(table,count)};return result}
  val bBefore=bCounts()
  for(r in listOf(ack,get,unauthorized)){val applied=when(r){ack->e.applyAck(r);get->e.applyGet(r);else->e.applyUnauthorized(r)};assertFalse("stale A callback must be rejected",applied)}
  assertTrue(e.state.value.accountKey=="ping");assertTrue(C01Fixture.hash(e.loadDraft(b).text)==bHash)
  val bAfter=bCounts();assertTrue("B Room/cache/queue counts must remain unchanged",bBefore.toString()==bAfter.toString())
  assertTrue(e.login("peng",C01Fixture.password("peng")))
  assertFalse(e.applyAck(ack));assertFalse(e.applyGet(get));assertFalse(e.applyUnauthorized(unauthorized));assertTrue(e.state.value.accountKey=="peng")
  assertTrue(e.state.value.stamp?.scopeNonce!=nonce);assertTrue(e.outbox(op).state=="PENDING")
  assertTrue(e.reconcile(op));assertTrue(e.outbox(op).operationId==op);assertEquals(1L,e.loadDraft(draft).remoteRevision)
  assertTrue(e.applyGet(e.fetchEntry(draft)))
  C01Fixture.safe("scope-evidence.json",JSONObject().put("aDraft",draft).put("bDraft",b).put("operationId",op).put("originalNonce",nonce).put("newANonce",e.state.value.stamp?.scopeNonce).put("bCountsBefore",bBefore).put("bCountsAfter",bAfter).put("bTextHashBefore",bHash).put("bTextHashAfter",bHash).put("lateGetAck401Rejected",true).put("ABARejected",true).put("bUnchanged",true).put("currentGetAccepted",true))
 }
 @Test fun rev7AckPreservesRev8AndImmutableSnapshot()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val draft=e.createDraft("synthetic revision1");for(rev in 2L..7L)e.persistDraft(draft,"synthetic revision$rev",rev)
  val op=e.enqueueSnapshot(draft,7);val ack=e.sendSnapshot(op);e.persistDraft(draft,"synthetic revision8",8);assertTrue(e.applyAck(ack))
  val current=e.loadDraft(draft);assertEquals(8L,current.localRevision);assertTrue(current.text=="synthetic revision8");assertEquals(7L,e.outbox(op).submitRevision);assertTrue(e.state.value.ackRevision==7L)
  var rejected=false;try{e.db.openHelper.writableDatabase.execSQL("UPDATE outbox SET snapshotCipher='tampered' WHERE operationId=?",arrayOf(op))}catch(_:android.database.SQLException){rejected=true};assertTrue("snapshot UPDATE must be rejected by real SQLite",rejected)
  assertEquals(7L,e.outbox(op).submitRevision)
  C01Fixture.safe("ack-revision-evidence.json",JSONObject().put("draftId",draft).put("operationId",op).put("submitRevision",7).put("localRevision",8).put("ackRevision",7).put("immutableSqlRejected",true))
  val next=e.enqueueSnapshot(draft,8);assertTrue(e.reconcile(next));assertEquals(2L,e.loadDraft(draft).remoteRevision)
  assertTrue(e.applyAck(ack));assertEquals("older ACK must not regress remote base",2L,e.loadDraft(draft).remoteRevision)
 }
 @Test fun roomContentsAreProtectedAndTamperDoesNotRecreateDraft()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val marker="synthetic-protection-"+UUID.randomUUID();val draft=e.createDraft(marker);val op=e.enqueueSnapshot(draft,1)
  val query=e.db.openHelper.readableDatabase.query("SELECT contentCipher FROM drafts WHERE draftId=?",arrayOf(draft));val cipher=query.use{assertTrue(it.moveToFirst());it.getString(0)};assertFalse(cipher.contains(marker))
  val databaseFile=C01Fixture.context.getDatabasePath("heart-diary-lab.db");for(f in listOf(databaseFile,java.io.File(databaseFile.path+"-wal"))){if(f.exists())assertFalse("plaintext must not appear in database or WAL",f.readBytes().toString(Charsets.ISO_8859_1).contains(marker))}
  e.db.openHelper.writableDatabase.execSQL("UPDATE drafts SET contentCipher='tampered' WHERE draftId=?",arrayOf(draft))
  var failed=false;try{e.loadDraft(draft)}catch(_:Exception){failed=true};assertTrue("tamper must fail closed",failed)
  val count=e.db.openHelper.readableDatabase.query("SELECT count(*) FROM drafts WHERE draftId=?",arrayOf(draft)).use{it.moveToFirst();it.getInt(0)};assertEquals(1,count);assertTrue(e.outbox(op).state=="PENDING")
 }
 @Test fun realWorkManagerSubmitsItsOriginalOperation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val draft=e.createDraft("synthetic scheduled work");val op=e.enqueueSnapshot(draft,1);val work=e.enqueueWorker(op)
  val manager=WorkManager.getInstance(C01Fixture.context);val deadline=System.nanoTime()+20_000_000_000
  var info=manager.getWorkInfoById(work).get();while(info==null||!info.state.isFinished){check(System.nanoTime()<deadline){"WORK_TIMEOUT"};Thread.sleep(100);info=manager.getWorkInfoById(work).get()}
  assertTrue(info.state==WorkInfo.State.SUCCEEDED);assertTrue(e.outbox(op).state=="ACK");assertEquals(1L,e.loadDraft(draft).remoteRevision)
  C01Fixture.safe("worker-evidence.json",JSONObject().put("workId",work.toString()).put("operationId",op).put("draftId",draft).put("state",info.state.name).put("remoteRevision",1))
 }
}
