package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.UUID

/** Actual encrypted local stores with synthetic identities; no HTTP, worker replay or user database. */
class LegacyDraftAudit1040Test {
 private class Fixture:AutoCloseable {
  private val base=C01Fixture.context
  private val nonce=UUID.randomUUID().toString()
  private val dbName="draft-audit-1040-$nonce.db"
  private val privateFiles=File(base.cacheDir,"draft-audit-1040-$nonce").apply{check(mkdir())}
  val engine=LabEngine::class.java.getDeclaredConstructor(Context::class.java).apply{isAccessible=true}
   .newInstance(object:ContextWrapper(base){
    override fun getApplicationContext():Context=this
    override fun getDatabasePath(name:String):File {
     val dedicated=base.getDatabasePath(dbName)
     check(name=="heart-diary-lab.db"||name==dbName||name==dedicated.absolutePath){"DEDICATED_SYNTHETIC_DATABASE_ONLY"}
     return dedicated
    }
    override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?)=
     base.openOrCreateDatabase(getDatabasePath(name).absolutePath,mode,factory)
    override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?,errorHandler:DatabaseErrorHandler?)=
     base.openOrCreateDatabase(getDatabasePath(name).absolutePath,mode,factory,errorHandler)
    override fun getNoBackupFilesDir()=privateFiles
   })
  suspend fun draftPage():Pair<DiaryScreenModel,PageStamp>{
   val repo=DiaryScreenModel(engine);val p=PageStamp(engine.pageBoundary(engine.state.value.stamp!!))
   setFixturePageNonce(repo,p.nonce)
   repo.state.value=DiaryPage(stamp=p,screen=Screen.DRAFTS,phase="READY")
   return repo to p
  }
  override fun close(){engine.db.close();base.deleteDatabase(dbName)}
 }
 private fun bound(role:String,device:String,epoch:String,installation:String)=JSONObject()
  .put("role",role).put("deviceId",device).put("datasetEpoch",epoch).put("authGeneration","synthetic-auth")
  .put("state","bound").put("bindingGeneration",1).put("sessionGeneration",2)
  .put("sessionId","synthetic-session").put("installationId",installation).put("token","f".repeat(64))

 @Test fun sameAccountKeepsOldEncryptedRowsWithoutAdoptingTheirRequests()=runBlocking {
  Fixture().use{f->
   val e=f.engine;val old="legacy-device";val current="current-device";val epoch="synthetic-epoch";val role="peng";val other="ping"
   e.captureDeviceAuthNonce() // Initialize before the isolated legacy fixture is written.
   val key=e.protection.create(role)
   e.db.sessions().put(AccountRow(role,key,old,e.protection.encrypt(role,key,"credential|$old","a".repeat(64)),"",1,epoch,"synthetic-auth",true))
   e.db.sessions().scope(ScopeRow(accountKey=role,nonce="synthetic-legacy-scope"))
   val diary=e.createDraft("Synthetic diary fixture")
   val photo=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).let{bitmap->
    try{ByteArrayOutputStream().use{out->check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));out.toByteArray()}}finally{bitmap.recycle()}
   }
   val originalPhoto=e.originals.copyOriginal(photo.inputStream(),"image/png",e.db.sessions().account(role)!!,e.state.value.stamp!!)
   assertTrue(e.acceptPhoto(e.state.value.stamp!!,originalPhoto))
   val oldStamp=e.state.value.stamp!!;val oldRevision=oldStamp.draftRevision!!
   val wire=JSONObject().put("operationId","old-frozen-form").put("deviceId",old).put("datasetEpoch",epoch).toString()
   fun form(id:String,phase:String,frozen:String?=null)=JSONObject().put("id",id).put("text","Synthetic draft fixture").put("phase",phase).put("frozen",frozen?:JSONObject.NULL)
   val records=mapOf(
    "notes-forms" to JSONObject().put("note:$role:fixture-note",form("note:$role:fixture-note","EDIT").put("businessDate","2026-11-09")),
    "questions-forms" to JSONObject().put("q1_2026-11-09",form("q1_2026-11-09","PENDING",wire).put("assignmentId","q1").put("date","2026-11-09").put("question","Synthetic question")),
    "wishes-forms" to JSONObject().put("wish-fixture",form("wish-fixture","EDIT")),
    "comments-forms" to JSONObject().put("comment:$role:fixture-comment",form("comment:$role:fixture-comment","EDIT"))
   ).mapKeys{(prefix,_)->"$prefix|$epoch|$old"}
   for((k,v)in records)assertTrue(e.writePageCache(oldStamp,k,v.toString()))
   val homePointer="notes-forms|home|$epoch|$old"
   val pointer=JSONObject().put("id","note:$role:fixture-note").put("accountKey",role).put("deviceId",old).put("datasetEpoch",epoch).toString()
   assertTrue(e.writePageCache(oldStamp,homePointer,pointer))
   val originalPointer=e.db.drafts().cached(role,homePointer)!!.contentCipher
   val frozenId="old-frozen-diary"
   val diaryWire=JSONObject(wire).put("operationId",frozenId).toString()
   val frozenCipher=e.protection.encrypt(role,key,"snapshot|$frozenId|$oldRevision",JSONObject().put("wire",diaryWire).toString())
   e.db.outbox().insert(OutboxRow(frozenId,role,diary,old,epoch,null,oldRevision,frozenCipher,state="PENDING",contractVersion=2))
   val encrypted=records.keys.associateWith{e.db.drafts().cached(role,it)!!.contentCipher}
   val original=e.db.drafts().get(role,diary)!!
   val installation=UUID.randomUUID().toString()
   assertTrue(e.acceptDeviceSession(e.captureDeviceAuthNonce(),installation,bound(role,current,epoch,installation)))
   e.resumeVerifiedDeviceQueue() // It pauses the old device's only pending row without enqueueing work.
   val (repo,p)=f.draftPage();assertEquals(current,p.scope.deviceId)
   assertTrue(key==e.db.sessions().account(role)!!.wrappedKey)
   assertTrue(original.contentCipher==e.db.drafts().get(role,diary)!!.contentCipher)
   assertEquals(old,e.db.drafts().get(role,diary)!!.sourceDeviceId)
   assertFalse(e.pageContinueDrafts(p.scope).any{it.optString("id")==diary})
   assertTrue(e.pageReviewDraftIds(p.scope).contains(diary))
   assertEquals(diary,e.state.value.draftId)
   val review=e.reviewOldDraft(e.state.value.stamp!!)
   assertEquals("Synthetic diary fixture",review.text)
   assertEquals(1,review.originals.size);assertEquals(originalPhoto,review.originals.single().local)
   e.originals.openLocalReview(e.db.sessions().account(role)!!,review.originals.single().local,review.stamp).use{read->assertTrue(read.file.readBytes().contentEquals(photo))}
   val box=repo.draftBox.rows(p)
   assertTrue(box.any{it.optString("module")=="diary"&&it.optString("id")==diary&&it.optBoolean("protected")})
   assertFalse(box.any{it.optString("module") in listOf("notes","questions","wishes","comments")})
   for((cache,value)in records){
    assertTrue(encrypted.getValue(cache)==e.db.drafts().cached(role,cache)!!.contentCipher)
    assertTrue(e.readPageCache(p.scope,cache)==value.toString()) // Never emit payloads, even on failure.
    val newKey=cache.substringBeforeLast('|')+"|$current"
    assertNull(e.readPageCache(p.scope,newKey))
    assertTrue(runCatching{e.protection.decrypt(role,key,"ui-cache|$newKey",encrypted.getValue(cache))}.isFailure)
   }
   assertTrue(originalPointer==e.db.drafts().cached(role,homePointer)!!.contentCipher)
   assertTrue(e.readPageCache(p.scope,homePointer)==pointer.toString())
   assertNull(e.readPageCache(p.scope,"notes-forms|home|$epoch|$current"))
   try{e.retryConfirmedOperation(frozenId,p.scope);fail("old device request must not be retried")}catch(ex:IllegalStateException){assertEquals("OPERATION_REVIEW_REQUIRED",ex.message)}
   val kept=e.db.outbox().get(role,frozenId)!!
   assertEquals(old,kept.deviceId);assertEquals(epoch,kept.datasetEpoch);assertEquals(frozenId,kept.operationId);assertEquals("REVIEW_REQUIRED",kept.state);assertTrue(frozenCipher==kept.snapshotCipher)
   assertTrue(e.acceptDeviceSession(e.captureDeviceAuthNonce(),installation,bound(other,"other-device",epoch,installation)))
   val (otherRepo,otherP)=f.draftPage()
   assertTrue(otherRepo.draftBox.rows(otherP).isEmpty())
   assertTrue(records.keys.all{e.readPageCache(otherP.scope,it)==null})
   assertTrue(encrypted.all{(k,v)->e.db.drafts().cached(role,k)?.contentCipher==v})
   C01Fixture.safe("1040-legacy-draft-audit.json",JSONObject().put("synthetic",true).put("sameAccountDiaryReview",1).put("authenticatedOriginalByteMatch",1).put("retainedFormsByType",JSONObject().put("notes",1).put("questions",1).put("wishes",1).put("comments",1)).put("retainedFrozenRequests",2).put("oldHomePointerPreserved",true).put("oldRowsVisibleInNewOrdinaryForms",0).put("crossRoleVisible",0).put("wrappedContentKeyUnchanged",true).put("ciphertextUnchanged",true).put("automaticQueuePausedOldDevice",true).put("oldRetryRejectedBeforeHttp",true))
  }
 }
}
