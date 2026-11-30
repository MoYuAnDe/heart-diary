package cn.heartdiary.m1.lab

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.json.JSONArray
import java.io.File

@RunWith(AndroidJUnit4::class)
class B1RoomSchemaTest {
 @Test fun captureActual1002BeforeUpgrade()=runBlocking {
  assertEquals(1002L,C01Fixture.context.packageManager.getPackageInfo(C01Fixture.context.packageName,0).longVersionCode)
  val path=C01Fixture.context.getDatabasePath("heart-diary-lab.db");assertTrue("do not create replacement old drafts",path.isFile)
  android.database.sqlite.SQLiteDatabase.openDatabase(path.path,null,android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use{old->assertEquals("the old persisted database must already be schema2",2,old.version)}
  val engine=LabEngine.get(C01Fixture.context);val sql=engine.db.openHelper.writableDatabase
  val version=sql.query("PRAGMA user_version").use{it.moveToFirst();it.getInt(0)};assertEquals(2,version)
  val all=JSONObject();for(table in listOf("accounts","drafts","outbox")){
   val rows=JSONArray();sql.query("SELECT * FROM $table ORDER BY rowid").use{c->while(c.moveToNext()){val row=JSONObject();for(i in 0 until c.columnCount)row.put(c.getColumnName(i),if(c.isNull(i))JSONObject.NULL else c.getString(i));rows.put(row)}};all.put(table,rows)
  }
  assertTrue(all.getJSONArray("drafts").length()>0);assertTrue(all.getJSONArray("outbox").length()>0)
  val originals=JSONObject();val media=File(C01Fixture.context.noBackupFilesDir,"media/drafts");if(media.exists())media.walkTopDown().filter{it.isFile&&it.name=="original.enc"}.forEach{originals.put(it.relativeTo(media).path,JSONObject().put("hash",engine.originals.hash(it)).put("bytes",it.length()))};assertTrue(originals.length()>0);all.put("originals",originals)
  val saved=File(C01Fixture.context.filesDir,"b1-upgrade-before-private.json");if(saved.exists())assertEquals("never replace the first captured baseline",saved.readText(),all.toString())else saved.writeText(all.toString())
  C01Fixture.safe("b1-upgrade-before.json",JSONObject().put("versionCode",1002).put("schema",version).put("drafts",all.getJSONArray("drafts").length()).put("operations",all.getJSONArray("outbox").length()).put("originals",originals.length()).put("privateComparisonRetained",true))
 }
 @Test fun actualRoom3Required()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context);val version=engine.db.openHelper.writableDatabase.query("PRAGMA user_version").use{it.moveToFirst();it.getInt(0)}
  assertEquals("Nine-image drafts require the real Room2 to Room3 migration",3,version)
 }
 @Test fun pauseActualTwoToThreeMigration():Unit=runBlocking {
  val migrations=Class.forName("cn.heartdiary.m1.lab.data.Migrations");val field=migrations.getDeclaredField("afterTwoToThree");field.isAccessible=true
  val pause:()->Unit={C01Fixture.safe("b1-migration-pause.json",JSONObject().put("afterSqlBeforeCommit",true));while(true)Thread.sleep(100)};field.set(null,pause)
  LabEngine.get(C01Fixture.context);error("MIGRATION_PAUSE_NOT_REACHED")
 }
 @Test fun migrationPreservesActual1002Bytes()=runBlocking {
  assertEquals(1003L,C01Fixture.context.packageManager.getPackageInfo(C01Fixture.context.packageName,0).longVersionCode)
  val before=JSONObject(File(C01Fixture.context.filesDir,"b1-upgrade-before-private.json").readText());val engine=LabEngine.get(C01Fixture.context);val sql=engine.db.openHelper.writableDatabase
  assertEquals(3,sql.query("PRAGMA user_version").use{it.moveToFirst();it.getInt(0)})
  var columns=0;for(table in listOf("accounts","drafts","outbox")){val old=before.getJSONArray(table);sql.query("SELECT * FROM $table ORDER BY rowid").use{c->assertEquals(old.length(),c.count);for(i in 0 until old.length()){assertTrue(c.moveToNext());val row=old.getJSONObject(i);for(name in row.keys()){val index=c.getColumnIndexOrThrow(name);if(row.isNull(name))assertTrue(c.isNull(index))else assertEquals("$table.$name",row.getString(name),c.getString(index));columns++}}}}
  val media=File(C01Fixture.context.noBackupFilesDir,"media/drafts");val originals=before.getJSONObject("originals");for(name in originals.keys()){val f=File(media,name);assertTrue(f.isFile);assertEquals(originals.getJSONObject(name).getLong("bytes"),f.length());assertEquals(originals.getJSONObject(name).getString("hash"),engine.originals.hash(f))}
  val accounts=before.getJSONArray("accounts");val drafts=before.getJSONArray("drafts");var validDrafts=0;var knownTampered=0;val decryptedImages=JSONArray()
  for(i in 0 until drafts.length()){
   val draft=drafts.getJSONObject(i);val account=(0 until accounts.length()).map{accounts.getJSONObject(it)}.single{it.getString("accountKey")==draft.getString("accountKey")};val role=account.getString("accountKey");val aad="draft|${draft.getString("draftId")}|${draft.getLong("localRevision")}"
   if(draft.getString("contentCipher")=="tampered"){
    // Exact historical ScopeFenceTest negative, already present in the frozen capture.
    var closed=false;try{engine.protection.decrypt(role,account.getString("wrappedKey"),aad,"tampered")}catch(e:IllegalStateException){closed=e.message=="CONTENT_AUTHENTICATION_FAILED"};assertTrue(closed);knownTampered++;continue
   }
   val content=JSONObject(engine.protection.decrypt(role,account.getString("wrappedKey"),aad,draft.getString("contentCipher")));assertTrue(content.has("text"));validDrafts++
   content.optJSONObject("photo")?.getJSONObject("local")?.let{encoded->
    val stamp=RequestStamp(role,account.getString("deviceId"),account.getLong("sessionGeneration"),"b1-upgrade-private-read-$i",account.getString("datasetEpoch"),entityId=draft.getString("draftId"),draftRevision=draft.getLong("localRevision"))
    val store=cn.heartdiary.m1.lab.media.OriginalStore(C01Fixture.context,engine.protection){it==stamp};val local=store.decode(encoded);val a=checkNotNull(engine.db.sessions().account(role));store.openLocalReview(a,local,stamp).use{read->assertEquals(local.sha256,store.hash(read.file));assertEquals(local.bytes,read.file.length());decryptedImages.put(JSONObject().put("assetId",local.assetId).put("mime",local.mime).put("Hlocal",local.sha256).put("bytes",local.bytes).put("cipherSha256",local.cipherSha256))}
   }
  }
  assertTrue("real old readable drafts remain decryptable",validDrafts>0);assertTrue("known frozen tamper negative remains present",knownTampered>0);assertTrue("real old encrypted originals decrypt",decryptedImages.length()>0)
  val snapshots=before.getJSONArray("outbox");for(i in 0 until snapshots.length()){val row=snapshots.getJSONObject(i);val a=checkNotNull(engine.db.sessions().account(row.getString("accountKey")));val plain=engine.protection.decrypt(a.accountKey,a.wrappedKey,"snapshot|${row.getString("operationId")}|${row.getLong("submitRevision")}",row.getString("snapshotCipher"));assertEquals(row.getString("operationId"),JSONObject(plain).getString("operationId"))}
  var rejected=false;try{sql.execSQL("UPDATE outbox SET snapshotCipher=snapshotCipher||'forbidden' WHERE operationId=(SELECT operationId FROM outbox LIMIT 1)")}catch(_:android.database.SQLException){rejected=true};assertTrue("immutable old operation snapshot trigger",rejected)
  assertEquals(0,sql.query("PRAGMA foreign_key_check").use{it.count});assertEquals(0,sql.query("SELECT count(*) FROM draft_attachments").use{it.moveToFirst();it.getInt(0)})
  C01Fixture.safe("b1-upgrade-after.json",JSONObject().put("versionCode",1003).put("schema",3).put("comparedColumns",columns).put("originals",originals.length()).put("keysCipherSnapshotsOperationIdsUnchanged",true).put("readableOldDrafts",validDrafts).put("knownTamperedStillRejected",knownTampered).put("decryptedSnapshotCount",snapshots.length()).put("decryptedOriginals",decryptedImages).put("immutableTriggerRejected",rejected).put("clearData",false))
 }
}
