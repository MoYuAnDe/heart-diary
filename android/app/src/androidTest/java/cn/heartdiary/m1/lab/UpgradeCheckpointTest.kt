package cn.heartdiary.m1.lab

import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@RunWith(AndroidJUnit4::class)
class UpgradeCheckpointTest {
 @Test fun freshSchema2DatabaseAlsoProtectsImmutableSnapshots()=runBlocking {
  val database=LabDatabase.open(C01Fixture.context,"fresh-schema2-${java.util.UUID.randomUUID()}.db")
  try{val row=OutboxRow(java.util.UUID.randomUUID().toString(),"peng","synthetic-entry","synthetic-device","synthetic-epoch",null,7,"synthetic immutable snapshot")
   database.outbox().insert(row);var rejected=false
   try{database.openHelper.writableDatabase.execSQL("UPDATE outbox SET submitRevision=8 WHERE operationId=?",arrayOf(row.operationId))}catch(_:android.database.SQLException){rejected=true}
   assertTrue("fresh schema2 also requires the actual immutable trigger",rejected);assertEquals(7L,database.outbox().get("peng",row.operationId)!!.submitRevision)
   C01Fixture.safe("upgrade-fresh-trigger.json",JSONObject().put("newPrivateDatabase",true).put("immutableMutationRejected",rejected).put("oldDatabaseUntouched",true))
  }finally{database.close()}
 }

 /** Host kills the process after real ALTER/ACK SQL and before Room's transaction commits. */
 @Test fun interruptAfterActualMigrationSqlBeforeCommit() {
  val database=Room.databaseBuilder(C01Fixture.context,LabDatabase::class.java,"heart-diary-lab.db")
   .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
   .addMigrations(object:Migration(1,2){override fun migrate(db:SupportSQLiteDatabase){
    Migrations.ONE_TO_TWO.migrate(db)
    C01Fixture.safe("migration-uncommitted.json",JSONObject().put("pid",android.os.Process.myPid()).put("realMigrationSqlExecuted",true).put("transactionStillOpen",db.inTransaction()))
    C01Fixture.waitFor("host-release-uncommitted-migration")
   }}).build()
  try{database.openHelper.writableDatabase;fail("host must actually kill this held migration process")}finally{database.close()}
 }
 @Test fun actualSchema2UpgradePreservesAndDecryptsFrozen1001Checkpoint()=runBlocking {
  val expected=JSONObject(File(C01Fixture.context.filesDir,"c03-upgrade-expected.json").readText())
  val checkpoint=expected.getJSONObject("checkpoint")
  val engine=LabEngine.get(C01Fixture.context)
  val sql=engine.db.openHelper.writableDatabase
  val schema=sql.query("PRAGMA user_version").use{assertTrue(it.moveToFirst());it.getInt(0)}
  assertEquals("real Room schema migration is required",2,schema)
  assertEquals(1002L,C01Fixture.context.packageManager.getPackageInfo(C01Fixture.context.packageName,0).longVersionCode)
  val id=checkpoint.getString("draftId");val opId=checkpoint.getString("operationId")
  val draft=checkNotNull(engine.db.drafts().get("peng",id));val op=checkNotNull(engine.db.outbox().get("peng",opId));val account=checkNotNull(engine.db.sessions().account("peng"))
  assertEquals(expected.getLong("localRevision"),draft.localRevision)
  assertEquals(expected.getString("draftCipherHash"),C01Fixture.hash(draft.contentCipher))
  assertEquals(expected.getString("snapshotCipherHash"),C01Fixture.hash(op.snapshotCipher))
  assertEquals(expected.getString("wrappedContentKeyHash"),C01Fixture.hash(account.wrappedKey))
  assertEquals(expected.getString("oldDeviceId"),account.deviceId)
  assertEquals(expected.getString("oldEpoch"),account.datasetEpoch)
  assertEquals("migration must preserve the old draft authority",account.deviceId,draft.sourceDeviceId);assertEquals(account.datasetEpoch,draft.sourceEpoch)
  assertEquals("PENDING",op.state)
  assertEquals(expected.getLong("submitRevision"),op.submitRevision)
  assertTrue(engine.selectDraftStamped(checkNotNull(engine.state.value.stamp),id))
  assertEquals(checkpoint.getString("textHash"),C01Fixture.hash(engine.state.value.text))
  val stamp=checkNotNull(engine.state.value.stamp);val photo=checkNotNull(engine.media.photo(stamp))
  assertEquals(checkpoint.getString("localId"),photo.local.localId)
  assertEquals(checkpoint.getString("assetId"),photo.local.assetId)
  assertEquals(checkpoint.getString("cipherSha256"),engine.originals.hash(photo.local.cipherFile))
  engine.originals.openVerified(account,photo.local,stamp).use{assertEquals(checkpoint.getString("Hlocal"),engine.originals.hash(it.file));assertEquals(checkpoint.getLong("bytes"),it.file.length())}
  val trigger=sql.query("SELECT sql FROM sqlite_master WHERE type='trigger' AND name='immutable_snapshot'").use{assertTrue(it.moveToFirst());it.getString(0)}
  var rejected=false;try{sql.execSQL("UPDATE outbox SET snapshotCipher='tampered' WHERE operationId=?",arrayOf(opId))}catch(_:android.database.SQLException){rejected=true}
  assertTrue("upgraded trigger must reject mutation of the original immutable operation",rejected)
  assertEquals(op.snapshotCipher,engine.db.outbox().get("peng",opId)!!.snapshotCipher)
  val ack=sql.query("SELECT lastAckRevision FROM drafts WHERE accountKey='peng' AND draftId=?",arrayOf(id)).use{assertTrue(it.moveToFirst());if(it.isNull(0))null else it.getLong(0)}
  assertNull("pending-only old operation must not become ACK during migration",ack)
  val ackMismatches=sql.query("SELECT count(*) FROM drafts d WHERE lastAckRevision IS NOT (SELECT max(submitRevision) FROM outbox o WHERE o.accountKey=d.accountKey AND o.draftId=d.draftId AND o.state='ACK')").use{assertTrue(it.moveToFirst());it.getInt(0)}
  assertEquals("old ACK revision must be inferred without changing old queue rows",0,ackMismatches)
  C01Fixture.safe("upgrade-after.json",JSONObject().put("versionCode",1002).put("roomSchema",schema).put("draftId",id).put("localRevision",draft.localRevision).put("operationId",opId).put("operationState",op.state).put("submitRevision",op.submitRevision).put("Hlocal",photo.local.sha256).put("bytes",photo.local.bytes).put("cipherSha256",photo.local.cipherSha256).put("wrappedKeyHash",C01Fixture.hash(account.wrappedKey)).put("draftCipherHash",C01Fixture.hash(draft.contentCipher)).put("snapshotCipherHash",C01Fixture.hash(op.snapshotCipher)).put("deviceId",account.deviceId).put("datasetEpoch",account.datasetEpoch).put("triggerPresent",trigger.contains("IMMUTABLE_SNAPSHOT")).put("immutableMutationRejected",rejected).put("oldAckMismatches",ackMismatches).put("decryptedExistingOriginal",true))
 }
}
