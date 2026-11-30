package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Capture actual current bytes; compare after a same-signature overlay without clearing data. */
@RunWith(AndroidJUnit4::class) class D13UpgradeTest {
 private fun saved()=C01Fixture.file("d13-upgrade-before-private.json")
 @Test fun captureExistingUpgradeInput()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val sql=e.db.openHelper.writableDatabase;assertEquals(3,sql.version)
  val out=JSONObject().put("actualFromApkSha256",e.originals.hash(File(C01Fixture.context.applicationInfo.sourceDir)));for(table in listOf("accounts","drafts","outbox","draft_attachments")){val rows=JSONArray();sql.query("SELECT * FROM $table ORDER BY rowid").use{c->while(c.moveToNext()){val r=JSONObject();for(i in 0 until c.columnCount)r.put(c.getColumnName(i),if(c.isNull(i))JSONObject.NULL else c.getString(i));rows.put(r)}};out.put(table,rows)}
  val originals=JSONObject();val root=File(C01Fixture.context.noBackupFilesDir,"media/drafts");root.walkTopDown().filter{it.isFile&&it.name=="original.enc"}.forEach{originals.put(it.relativeTo(root).path,JSONObject().put("sha256",e.originals.hash(it)).put("bytes",it.length()))};assertTrue(originals.length()>0);out.put("originals",originals)
  check(!saved().exists()){ "UPGRADE_CAPTURE_ALREADY_EXISTS" };saved().writeText(out.toString());C01Fixture.safe("d13-upgrade-before.json",JSONObject().put("schema",3).put("drafts",out.getJSONArray("drafts").length()).put("outbox",out.getJSONArray("outbox").length()).put("originals",originals.length()).put("privateCapture",true))
 }
 @Test fun currentCandidatePreservesUpgradeBytes()=runBlocking {
  val before=JSONObject(saved().readText());val e=LabEngine.get(C01Fixture.context);val sql=e.db.openHelper.writableDatabase;assertEquals(3,sql.version);var fields=0
  for(table in listOf("accounts","drafts","outbox","draft_attachments")){val rows=before.getJSONArray(table);sql.query("SELECT * FROM $table ORDER BY rowid").use{c->assertEquals(rows.length(),c.count);for(i in 0 until rows.length()){assertTrue(c.moveToNext());val old=rows.getJSONObject(i);for(name in old.keys()){val col=c.getColumnIndexOrThrow(name);if(old.isNull(name))assertTrue(c.isNull(col))else assertEquals("$table.$name",old.getString(name),c.getString(col));fields++}}}}
  val root=File(C01Fixture.context.noBackupFilesDir,"media/drafts");val originals=before.getJSONObject("originals");for(name in originals.keys()){val f=File(root,name);assertEquals(originals.getJSONObject(name).getLong("bytes"),f.length());assertEquals(originals.getJSONObject(name).getString("sha256"),e.originals.hash(f))}
  val historical=JSONObject(File(C01Fixture.context.filesDir,"b1-upgrade-before-private.json").readText());var legacyDrafts=0;var legacyOperations=0
  for(i in 0 until historical.getJSONArray("accounts").length()){val old=historical.getJSONArray("accounts").getJSONObject(i);assertEquals(old.getString("wrappedKey"),e.db.sessions().account(old.getString("accountKey"))!!.wrappedKey)}
  for(i in 0 until historical.getJSONArray("drafts").length()){val old=historical.getJSONArray("drafts").getJSONObject(i);val row=e.db.drafts().get(old.getString("accountKey"),old.getString("draftId"))!!;assertEquals(old.getString("contentCipher"),row.contentCipher);assertEquals(old.getLong("localRevision"),row.localRevision);legacyDrafts++}
  for(i in 0 until historical.getJSONArray("outbox").length()){val old=historical.getJSONArray("outbox").getJSONObject(i);val row=e.db.outbox().get(old.getString("accountKey"),old.getString("operationId"))!!;assertEquals(old.getString("snapshotCipher"),row.snapshotCipher);assertEquals(1,row.contractVersion);legacyOperations++}
  var rejected=false;try{sql.execSQL("UPDATE outbox SET snapshotCipher=snapshotCipher||'forbidden' WHERE operationId=(SELECT operationId FROM outbox LIMIT 1)")}catch(_:android.database.SQLException){rejected=true};assertTrue(rejected);assertEquals(0,sql.query("PRAGMA foreign_key_check").use{it.count})
  C01Fixture.safe("d13-upgrade-after.json",JSONObject().put("fromSchema",3).put("toSchema",3).put("actualFromApkSha256",before.getString("actualFromApkSha256")).put("actualToApkSha256",e.originals.hash(File(C01Fixture.context.applicationInfo.sourceDir))).put("comparedFields",fields).put("originals",originals.length()).put("legacy1002Drafts",legacyDrafts).put("legacy1002Operations",legacyOperations).put("keysCiphertextsOperationIdsPreserved",true).put("immutableSnapshotTrigger",rejected).put("uninstall",false).put("clearData",false).put("currentUpdate","same-signature overlay; current schema3 data preservation"))
 }
}
