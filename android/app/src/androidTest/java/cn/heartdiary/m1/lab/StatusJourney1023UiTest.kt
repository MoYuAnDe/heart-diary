package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** One continuous ordinary journey; HTTP and encrypted-cache access below only observe results. */
class StatusJourney1023UiTest {
 private fun show(tag:String){
  D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  D14UiFixture.waitUntil("main journey actual visible $tag",15){D14UiFixture.find(tag)?.isVisibleToUser==true}
 }
 private suspend fun pageReads(r:DiaryScreenModel,p:PageStamp,type:String,id:String,revision:Long):JSONArray {
  val ledger=r.engine.readPageCache(p.scope,"notifications-ledger|${p.scope.datasetEpoch}|${p.scope.deviceId}")?.let(::JSONObject)?:JSONObject()
  val found=JSONArray()
  for(signature in ledger.keys()){
   val row=ledger.getJSONObject(signature)
   if(row.optString("path")!="/api/v2/read-receipts"||!row.optBoolean("done"))continue
   val envelope=JSONObject(row.getString("envelope"));val payload=envelope.getJSONObject("payload");val items=payload.optJSONArray("items")?:continue
   val expected=UUID.nameUUIDFromBytes((p.nonce+"|/api/v2/read-receipts|"+payload.toString()).toByteArray()).toString()
   if(signature==expected&&(0 until items.length()).any{val item=items.getJSONObject(it);item.optString("contentType")==type&&item.optString("contentId")==id&&item.optLong("contentRevision")==revision})
    found.put(JSONObject().put("operationId",envelope.getString("operationId")).put("contentType",type).put("contentId",id).put("contentRevision",revision).put("done",true))
  }
  return found
 }
 private suspend fun awaitRead(r:DiaryScreenModel,type:String,id:String,revision:Long):JSONArray=withTimeout(15000){
  val page=checkNotNull(r.state.value.stamp)
  var reads=pageReads(r,page,type,id,revision)
  while(reads.length()==0){delay(100);assertTrue("visible read remains on captured page",r.current(page));reads=pageReads(r,page,type,id,revision)}
  reads
 }
 private suspend fun rows(r:DiaryScreenModel)=Status1023Ui.get(r,"/api/v2/read-receipts").getJSONArray("readReceipts").let{array->(0 until array.length()).map{array.getJSONObject(it)}}
 private fun authorStatus(r:DiaryScreenModel,type:String,id:String){
  D14UiFixture.waitUntil("current author receipt projection",15){r.notifications.receiptPhase.value=="READY"&&r.notifications.receiptPage.value==r.state.value.stamp?.nonce}
  val tag="receipt-$type-$id";show(tag)
  D14UiFixture.waitUntil("author sees actual partner read",15){D14UiFixture.find(tag)!=null&&D14UiFixture.visibleText(tag).contains("成员二已阅读已同步内容")}
 }

 @Test fun ordinaryFreshCommentAndStickerNoteHaveActualPartnerReceipts():Unit=runBlocking {
  val started=SystemClock.elapsedRealtime();val phases=JSONArray();val result=JSONObject().put("complete",false).put("ordinaryBusinessWritesOnly",true)
  fun phase(name:String,r:DiaryScreenModel,extra:JSONObject=JSONObject()){
   val p=r.state.value
   phases.put(extra.put("stage",name).put("elapsedMs",SystemClock.elapsedRealtime()-started).put("screen",p.screen.name)
    .put("nonce",p.stamp?.nonce).put("account",p.stamp?.scope?.accountKey).put("parentPhase",p.commentParentPhase).put("catalogPhase",p.catalogPhase))
  }
  try{D14UiFixture.launch().use{s->
   val sample=Status1023Ui.sample();val parent=sample.getString("entryId");val mood=sample.getString("moodId");val sticker=sample.getString("stickerId");val asset=sample.getString("assetId")
   result.put("entryId",parent).put("moodId",mood).put("stickerId",sticker).put("assetId",asset)
   var r=Status1023Ui.login(s,"admin")
   Status1023Ui.nav(s,r,"nav-ours",Screen.OURS);Status1023Ui.nav(s,r,"ours-catalogs",Screen.CATALOG_ADMIN)
   D14UiFixture.waitUntil("admin real catalog loaded",20){r.catalogs.state.value.catalog!=null&&!r.catalogs.state.value.busy}
   val originalEnabled=JSONObject()
   for((kind,id) in listOf("mood" to mood,"sticker" to sticker)){
    val before=CatalogRules.enabled(CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==id})
    originalEnabled.put(kind,before)
    if(!before){
     MaterialsUiChoices.clickCatalog(s,"catalog-toggle-$id")
     D14UiFixture.waitUntil("ordinary enable $kind acknowledged",20){r.catalogs.state.value.form?.phase=="SAVED"&&!r.catalogs.state.value.busy&&CatalogRules.enabled(CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==id})}
    }
    assertTrue(CatalogRules.enabled(CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==id}))
   }
   phase("admin-options-enabled",r,JSONObject().put("originalEnabled",originalEnabled))

   r=Status1023Ui.login(s,"peng");Status1023Ui.entry(s,r,parent)
   Status1023Ui.nav(s,r,"detail-comments",Screen.COMMENTS);Status1023Ui.nav(s,r,"comment-new",Screen.COMMENT_EDITOR)
   val comment=r.comments.state.value.id;val text="1023 阅读主流程 "+UUID.randomUUID().toString().take(8)
   result.put("commentId",comment)
   D14UiFixture.waitUntil("new comment parent and catalog",20){r.state.value.commentParentPhase=="READY"&&r.state.value.catalogPhase=="READY"}
   Status1023Ui.text(s,r,"comment-text",text)
   Status1023Ui.click(s,"comment-pick-sticker");Status1023Ui.click(s,"comment-sticker-$sticker")
   D14UiFixture.waitUntil("comment sticker is durable",15){!r.comments.state.value.pending&&r.comments.state.value.stickerId==sticker}
   Status1023Ui.click(s,"comment-pick-mood");Status1023Ui.click(s,"comment-mood-$mood")
   D14UiFixture.waitUntil("comment mood is durable",15){!r.comments.state.value.pending&&r.comments.state.value.moodOptionId==mood}
   Status1023Ui.bitmap(asset);Status1023Ui.click(s,"comment-save")
   D14UiFixture.waitUntil("fresh rich comment acknowledged",20){r.comments.state.value.phase=="SAVED"&&!r.comments.state.value.pending&&r.comments.state.value.frozen==null}
   val commentRevision=checkNotNull(r.comments.state.value.revision);assertEquals(1L,commentRevision)
   phase("peng-rich-comment-saved",r,JSONObject().put("contentId",comment).put("revision",commentRevision))

   Status1023Ui.notes(s,r);Status1023Ui.nav(s,r,"note-new",Screen.NOTE_EDITOR)
   val note=r.notes.state.value.id;val noteText="1023 给你的表情纸条 "+UUID.randomUUID().toString().take(8);result.put("noteId",note)
   assertEquals("new note starts with no text","",r.notes.state.value.text)
   D14UiFixture.waitUntil("new note catalog ready",20){r.state.value.catalogPhase=="READY"&&r.state.value.catalogs!=null}
   Status1023Ui.click(s,"note-pick-sticker");Status1023Ui.click(s,"note-sticker-$sticker")
   D14UiFixture.waitUntil("sticker note sticker is durable",15){!r.notes.state.value.pending&&r.notes.state.value.stickerId==sticker}
   Status1023Ui.bitmap(asset);assertFalse("existing note contract requires nonblank text",r.notes.valid(r.notes.state.value));assertFalse(D14UiFixture.node("note-save").isEnabled);Status1023Ui.text(s,r,"note-text",noteText);Status1023Ui.click(s,"note-save")
   D14UiFixture.waitUntil("fresh sticker note acknowledged",20){r.notes.state.value.phase=="SAVED"&&!r.notes.state.value.pending&&r.notes.state.value.frozen==null}
   val noteRevision=checkNotNull(r.notes.state.value.revision);assertEquals(1L,noteRevision);assertEquals(noteText,r.notes.state.value.text)
   val before=rows(r).filter{it.optString("contentId") in listOf(comment,note)}
   assertTrue("both fresh entities unread before partner list/detail",before.isEmpty())
   phase("peng-before-any-partner-content",r,JSONObject().put("authorReceipts",JSONArray(before)).put("stickerNoteWithRequiredText",true))
   D14UiFixture.screenshot("status-main-01-before-partner")

   r=Status1023Ui.login(s,"ping");Status1023Ui.entry(s,r,parent);Status1023Ui.nav(s,r,"detail-comments",Screen.COMMENTS)
   show("comment-row-$comment");assertTrue(D14UiFixture.visibleText("comment-row-$comment").contains(text))
   val listReads=awaitRead(r,"entry_comment",comment,commentRevision)
   phase("ping-comment-list-content-actually-visible",r,JSONObject().put("doneContentPostsForThisPage",listReads).put("receiptMayBeginInList",true))
   D14UiFixture.screenshot("status-main-02-comment-list")
   Status1023Ui.nav(s,r,"comment-row-$comment",Screen.COMMENT_EDITOR)
   D14UiFixture.waitUntil("partner detail parent and references ready",20){r.state.value.commentParentPhase=="READY"&&r.state.value.entry?.optString("id")==parent&&r.state.value.catalogPhase=="READY"}
   assertEquals(text,r.comments.state.value.text);assertEquals(sticker,r.comments.state.value.stickerId);assertEquals(mood,r.comments.state.value.moodOptionId)
   assertNull("partner cannot edit author's text",D14UiFixture.find("comment-text"))
   show("comment-full-text");Status1023Ui.bitmap(asset)
   phase("ping-comment-detail-actually-visible",r,JSONObject().put("doneContentPostsForThisPage",awaitRead(r,"entry_comment",comment,commentRevision)).put("listAlreadyRead",true).put("bitmapVisible",true))
   D14UiFixture.screenshot("status-main-03-comment-detail")

   Status1023Ui.notes(s,r);show("note-row-$note")
   phase("ping-note-list-before-detail",r,JSONObject().put("doneContentPostsForThisPage",pageReads(r,r.state.value.stamp!!,"small_note",note,noteRevision)))
   Status1023Ui.nav(s,r,"note-row-$note",Screen.NOTE_EDITOR)
   D14UiFixture.waitUntil("partner sticker note references ready",20){r.state.value.catalogPhase=="READY"&&r.state.value.catalogs!=null}
   assertEquals(noteText,r.notes.state.value.text);assertEquals(sticker,r.notes.state.value.stickerId)
   assertNull("partner sticker note is read-only",D14UiFixture.find("note-text"));Status1023Ui.bitmap(asset)
   phase("ping-sticker-note-detail-bitmap-visible",r,JSONObject().put("doneContentPostsForThisPage",awaitRead(r,"small_note",note,noteRevision)).put("stickerNoteWithRequiredText",true).put("bitmapVisible",true))
   D14UiFixture.screenshot("status-main-04-sticker-note")

   r=Status1023Ui.login(s,"peng")
   val confirmed=rows(r).filter{it.optString("contentId") in listOf(comment,note)}
   assertEquals("one current persistent receipt per fresh content",2,confirmed.size)
   for((type,id,revision) in listOf(Triple("entry_comment",comment,commentRevision),Triple("small_note",note,noteRevision))){
    val receipt=confirmed.single{it.optString("contentType")==type&&it.optString("contentId")==id}
    assertEquals("ping",receipt.getString("readerRole"));assertEquals(revision,receipt.getLong("contentRevision"));assertTrue(receipt.getString("readAt").isNotBlank())
   }
   result.put("authorServerReceipts",JSONArray(confirmed))
   phase("peng-server-confirms-both-current-versions",r,JSONObject().put("receipts",JSONArray(confirmed)))
   Status1023Ui.comments(s,r,parent,comment)
   D14UiFixture.waitUntil("author comment parent ready",20){r.state.value.commentParentPhase=="READY"}
   authorStatus(r,"entry_comment",comment);phase("peng-comment-read-status-visible",r);D14UiFixture.screenshot("status-main-05-author-comment")
   Status1023Ui.notes(s,r,note);authorStatus(r,"small_note",note)
   phase("peng-note-read-status-visible",r);D14UiFixture.screenshot("status-main-06-author-note")
   result.put("complete",true).put("commentRevision",commentRevision).put("noteRevision",noteRevision).put("adminCatalogReadsDidNotSupplyPartnerReceipts",true)
  }}finally{
   result.put("elapsedMs",SystemClock.elapsedRealtime()-started).put("phases",phases)
   C01Fixture.safe("status-receipts-main-result.json",result)
  }
 }
}
