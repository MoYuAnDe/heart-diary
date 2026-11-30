package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.os.SystemClock
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** A fresh bitmap-only comment proves first reading; the old note proves historical display only. */
class StatusHistory1023UiTest {
 private val historicalNote="note:peng:45bf9fb8-8be9-4704-a140-495781e9af84"
 private suspend fun receipts(r:DiaryScreenModel,id:String):List<JSONObject> {
  val rows=Status1023Ui.get(r,"/api/v2/read-receipts").getJSONArray("readReceipts")
  return (0 until rows.length()).map{rows.getJSONObject(it)}.filter{it.optString("contentId")==id}
 }
 private suspend fun pagePosts(r:DiaryScreenModel,p:PageStamp,id:String,revision:Long):JSONArray {
  val ledger=r.engine.readPageCache(p.scope,"notifications-ledger|${p.scope.datasetEpoch}|${p.scope.deviceId}")?.let(::JSONObject)?:JSONObject()
  val found=JSONArray()
  for(signature in ledger.keys()){
   val row=ledger.getJSONObject(signature)
   if(row.optString("path")!="/api/v2/read-receipts"||!row.optBoolean("done"))continue
   val envelope=JSONObject(row.getString("envelope"));val payload=envelope.getJSONObject("payload");val items=payload.optJSONArray("items")?:continue
   val expected=UUID.nameUUIDFromBytes((p.nonce+"|/api/v2/read-receipts|"+payload.toString()).toByteArray()).toString()
   if(signature==expected&&(0 until items.length()).any{val item=items.getJSONObject(it);item.optString("contentType")=="entry_comment"&&item.optString("contentId")==id&&item.optLong("contentRevision")==revision})
    found.put(JSONObject().put("operationId",envelope.getString("operationId")).put("revision",revision).put("done",true))
  }
  return found
 }
 private suspend fun awaitBitmapRead(r:DiaryScreenModel,id:String,revision:Long,asset:String):JSONArray {
  D14UiFixture.waitUntil("historical comment references settled",20){r.state.value.commentParentPhase=="READY"&&r.state.value.catalogPhase=="READY"}
  assertEquals("",r.comments.state.value.text);assertEquals("",r.comments.state.value.moodOptionId)
  Status1023Ui.bitmap(asset)
  val visible=D14UiFixture.visibleText("comment-editor")
  assertFalse("loaded disabled reference is not a failed catalog",visible.contains("资料读取失败")||visible.contains("历史表情资料暂缺"))
  assertNull(D14UiFixture.find("comment-parent-retry"));assertNull(D14UiFixture.find("comment-catalog-retry"))
  val page=checkNotNull(r.state.value.stamp)
  return withTimeout(15000){
   var found=pagePosts(r,page,id,revision)
   while(found.length()==0){delay(100);assertTrue(r.current(page));found=pagePosts(r,page,id,revision)}
   found
  }
 }

 @Test fun disabledReferencesRemainReadableAcrossRecreationWithoutDuplicateReceipts():Unit=runBlocking {
  val started=SystemClock.elapsedRealtime();val stages=JSONArray();val result=JSONObject().put("complete",false).put("ordinaryBusinessWritesOnly",true)
  fun stage(name:String,r:DiaryScreenModel,extra:JSONObject=JSONObject()){
   val page=r.state.value
   stages.put(extra.put("stage",name).put("elapsedMs",SystemClock.elapsedRealtime()-started).put("screen",page.screen.name)
    .put("nonce",page.stamp?.nonce).put("account",page.stamp?.scope?.accountKey).put("parentPhase",page.commentParentPhase).put("catalogPhase",page.catalogPhase))
  }
  try{D14UiFixture.launch().use{s->
   val sample=Status1023Ui.sample();val parent=sample.getString("entryId");val sticker=sample.getString("stickerId");val mood=sample.getString("moodId");val asset=sample.getString("assetId")
   result.put("parentId",parent).put("stickerId",sticker).put("moodId",mood).put("assetId",asset).put("historicalNoteId",historicalNote)
   var r=Status1023Ui.login(s,"peng")
   val catalog=Status1023Ui.get(r,"/api/v2/catalogs")
   for((kind,id) in listOf("sticker" to sticker,"mood" to mood))assertTrue("run after main journey with enabled $kind",CatalogRules.enabled(CatalogRules.rows(catalog,kind).single{it.getString("id")==id}))
   stage("catalog-enabled-precondition",r)
   Status1023Ui.entry(s,r,parent);Status1023Ui.nav(s,r,"detail-comments",Screen.COMMENTS);Status1023Ui.nav(s,r,"comment-new",Screen.COMMENT_EDITOR)
   val comment=r.comments.state.value.id;result.put("freshPureCommentId",comment)
   D14UiFixture.waitUntil("fresh pure comment references ready",20){r.state.value.commentParentPhase=="READY"&&r.state.value.catalogPhase=="READY"}
   assertEquals("",r.comments.state.value.text);assertEquals("",r.comments.state.value.moodOptionId)
   Status1023Ui.click(s,"comment-pick-sticker");Status1023Ui.click(s,"comment-sticker-$sticker")
   D14UiFixture.waitUntil("pure comment sticker durable",15){!r.comments.state.value.pending&&r.comments.state.value.stickerId==sticker}
   Status1023Ui.bitmap(asset);Status1023Ui.click(s,"comment-save")
   D14UiFixture.waitUntil("pure comment acknowledged",20){r.comments.state.value.phase=="SAVED"&&!r.comments.state.value.pending&&r.comments.state.value.frozen==null}
   val revision=checkNotNull(r.comments.state.value.revision);assertEquals(1L,revision)
   assertTrue("fresh pure comment is unread before admin/partner views",receipts(r,comment).isEmpty())
   stage("fresh-pure-comment-unread-baseline",r,JSONObject().put("revision",revision).put("textEmpty",true).put("moodAbsent",true))

   r=Status1023Ui.login(s,"admin");Status1023Ui.nav(s,r,"nav-ours",Screen.OURS);Status1023Ui.nav(s,r,"ours-catalogs",Screen.CATALOG_ADMIN)
   D14UiFixture.waitUntil("admin catalog loaded for disable",20){r.catalogs.state.value.catalog!=null&&!r.catalogs.state.value.busy}
   for((kind,id) in listOf("mood" to mood,"sticker" to sticker)){
    if(CatalogRules.enabled(CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==id})){
     MaterialsUiChoices.clickCatalog(s,"catalog-toggle-$id")
     D14UiFixture.waitUntil("ordinary disable $kind acknowledged",20){r.catalogs.state.value.form?.phase=="SAVED"&&!r.catalogs.state.value.busy&&!CatalogRules.enabled(CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==id})}
    }
    assertFalse(CatalogRules.enabled(CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==id}))
   }
   stage("admin-disabled-existing-ids",r)
   Status1023Ui.comments(s,r,parent,comment)
   D14UiFixture.waitUntil("admin disabled bitmap references ready",20){r.state.value.commentParentPhase=="READY"&&r.state.value.catalogPhase=="READY"}
   Status1023Ui.bitmap(asset);delay(600)
   assertEquals(0,pagePosts(r,r.state.value.stamp!!,comment,revision).length())
   assertTrue("admin viewing actual bitmap does not create couple receipt",receipts(r,comment).isEmpty())
   stage("admin-actual-bitmap-still-unread",r);D14UiFixture.screenshot("status-history-01-admin-no-receipt")

   r=Status1023Ui.login(s,"ping");Status1023Ui.comments(s,r,parent,comment)
   stage("ping-disabled-pure-bitmap-first-visit",r,JSONObject().put("doneContentPostsForThisPage",awaitBitmapRead(r,comment,revision,asset)).put("freshUnreadBaseline",true))
   D14UiFixture.screenshot("status-history-02-partner-disabled-bitmap")
   val firstNonce=r.state.value.stamp!!.nonce
   s.recreate();r=D14UiFixture.navigator(s);Status1023Ui.ready(r,Screen.COMMENT_EDITOR)
   assertEquals(comment,r.comments.state.value.id);assertNotEquals(firstNonce,r.state.value.stamp!!.nonce)
   stage("ping-recreated-disabled-pure-bitmap",r,JSONObject().put("doneContentPostsForThisPage",awaitBitmapRead(r,comment,revision,asset)))
   Status1023Ui.nav(s,r,"comment-done",Screen.COMMENTS);Status1023Ui.nav(s,r,"comment-row-$comment",Screen.COMMENT_EDITOR)
   stage("ping-reopened-disabled-pure-bitmap",r,JSONObject().put("doneContentPostsForThisPage",awaitBitmapRead(r,comment,revision,asset)))
   D14UiFixture.screenshot("status-history-03-recreated-and-reopened")

   Status1023Ui.notes(s,r,historicalNote)
   D14UiFixture.waitUntil("old note disabled reference catalog ready",20){r.state.value.catalogPhase=="READY"&&r.state.value.catalogs!=null}
   assertEquals(sticker,r.notes.state.value.stickerId);Status1023Ui.bitmap(asset)
   assertNull(D14UiFixture.find("note-catalog-retry"))
   val oldBody=D14UiFixture.visibleText("note-editor")
   assertFalse(oldBody.contains("资料读取失败")||oldBody.contains("历史表情资料暂缺"))
   stage("historical-note-disabled-bitmap-only",r,JSONObject().put("historicalSample",true).put("notEvidenceOfFirstReading",true).put("bitmapVisible",true))
   D14UiFixture.screenshot("status-history-04-old-note-disabled-reference")

   r=Status1023Ui.login(s,"peng")
   val confirmed=receipts(r,comment);assertEquals("repeated current reads persist one receipt",1,confirmed.size)
   val receipt=confirmed.single();assertEquals("entry_comment",receipt.getString("contentType"));assertEquals("ping",receipt.getString("readerRole"));assertEquals(revision,receipt.getLong("contentRevision"))
   result.put("freshCommentReceiptBeforeEdit",JSONArray(confirmed))
   stage("author-one-current-receipt-after-three-visits",r,JSONObject().put("receipts",JSONArray(confirmed)))
   Status1023Ui.comments(s,r,parent,comment)
   D14UiFixture.waitUntil("author keeps disabled current reference",20){r.state.value.commentParentPhase=="READY"&&r.state.value.catalogPhase=="READY"}
   assertEquals(sticker,r.comments.state.value.stickerId);assertEquals("",r.comments.state.value.moodOptionId)
   Status1023Ui.text(s,r,"comment-text","1023 只修改文字，保留原表情 "+UUID.randomUUID().toString().take(8))
   Status1023Ui.click(s,"comment-save")
   D14UiFixture.waitUntil("unrelated text edit acknowledged",20){r.comments.state.value.phase=="SAVED"&&r.comments.state.value.revision==revision+1&&!r.comments.state.value.pending&&r.comments.state.value.frozen==null}
   val edited=Status1023Ui.get(r,commentPath(comment))
   assertEquals(sticker,edited.getString("stickerId"));assertTrue(edited.isNull("moodOptionId"));assertEquals(revision+1,edited.getLong("revision"))
   assertTrue("new comment revision awaits a new partner read",receipts(r,comment).isEmpty())
   stage("author-v2-edit-retains-disabled-sticker",r,JSONObject().put("revision",revision+1).put("stickerId",sticker).put("moodAbsentPreserved",true).put("newRevisionUnread",true))
   D14UiFixture.screenshot("status-history-05-disabled-reference-edit-saved")
   result.put("complete",true).put("threeCurrentReadVisits",true).put("v1PersistentReceiptCount",1).put("v2NewRevisionUnread",true)
  }}finally{
   result.put("elapsedMs",SystemClock.elapsedRealtime()-started).put("stages",stages)
   C01Fixture.safe("status-receipts-history-result.json",result)
  }
 }
}
