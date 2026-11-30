package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.LocalOriginal
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** Actual controls and real ACKs. Only a uniquely marked newly created diary is edited. */
class HomeDiary1037UiTest {
 @Test fun independentEditorSaveReturnsHomeAndRecentStory()=runBlocking {journey(withPhoto=false)}
 @Test fun independentEditorPhotoSaveReturnsHomeWithOriginal()=runBlocking {
  assumeTrue("retained synthetic Android picker fixture is required for photo verification",File(C01Fixture.context.filesDir,"b1-nine-manifest.json").isFile)
  journey(withPhoto=true)
 }
 @Test fun failedSaveRetainsOriginalEditorAndRetryReturnsHome()=runBlocking {
  Home1037Ui.prepare()
  D14UiFixture.launch().use{s->
   val r=Home1037Ui.peng(s);val e=r.engine
   val before=e.db.drafts().ids("peng").associateWith{e.db.drafts().get("peng",it)}
   val protectedId="ce4a49ef-9732-449c-abb2-d8ae2add56e3"
   Home1037Ui.nav(r,"home-write",Screen.EDITOR)
   val id=checkNotNull(r.state.value.id);assertFalse(id in before);assertNotEquals(protectedId,id)
   val marker="1037-diary-network-${UUID.randomUUID()}\n保存未确认时完整原文保留。\n恢复后重试同一份内容。"
   D14UiFixture.text("editor-text",marker)
   D14UiFixture.waitUntil("isolated failure sample body durable",60){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("text")==marker}
   val original=checkNotNull(r.state.value.editor);val revision=original.row.localRevision;val date=original.fields.getString("date")
   val editorNonce=r.state.value.stamp!!.nonce
   var pending:OutboxRow?=null;var frozen:String?=null
   try{
    // Only this AVD process's MagicDNS entry is faulted. It also affects concurrent
    // process reads; the host relay, service and its network configuration remain live.
    Clarity1036Network.prepare(unreachable=true);Clarity1036Network.evictTestConnections()
    Home1037Ui.tap("submit")
    D14UiFixture.waitUntil("actual failed save remains in original editor with a pending operation",180){
     val v=r.state.value
     v.screen==Screen.EDITOR&&v.id==id&&!v.busy&&!v.formPending&&v.editor?.operation?.state=="PENDING"&&v.notice.contains("网络未确认")
    }
    val failed=r.state.value;val d=checkNotNull(failed.editor)
    assertEquals(editorNonce,failed.stamp!!.nonce);assertEquals(revision,d.row.localRevision);assertEquals(marker,d.fields.getString("text"));assertEquals(date,d.fields.getString("date"));assertNotEquals(revision,d.row.lastAckRevision)
    pending=checkNotNull(e.db.outbox().forRevision("peng",id,revision));assertEquals("PENDING",pending!!.state);assertEquals(d.operation!!.operationId,pending!!.operationId)
    frozen=D13Fixture.frozen(e,pending!!.operationId).getString("wire")
    val wire=JSONObject(frozen!!);assertEquals(pending!!.operationId,wire.getString("operationId"));assertEquals(id,wire.getJSONObject("payload").getString("entryId"));assertEquals(marker,wire.getJSONObject("payload").getString("text"));assertEquals(date,wire.getJSONObject("payload").getString("date"))
    Home1037Ui.hideIme(s);Home1037Ui.shot("diary-network-pending","save-state")
    assertTrue("pending original exposes its actual retry control",D14UiFixture.node("submit").isEnabled)
    assertTrue("pending control offers retry",D14UiFixture.visibleText("submit").contains("重试"))
   }finally{Clarity1036Network.prepare();Clarity1036Network.evictTestConnections()}
   val exact=checkNotNull(pending);val originalWire=checkNotNull(frozen)
   var retryClicked=false
   // WorkManager may acknowledge an already authorized pending submission as soon
   // as DNS is restored. Otherwise exercise the visible native retry once.
   D14UiFixture.waitUntil("actual retry click or already authorized original acknowledgement",60){
    val now=r.state.value
    if(now.screen==Screen.HOME||now.screen==Screen.EDITOR&&now.editor?.operation?.state=="ACK")true
    else if(now.screen==Screen.EDITOR&&now.editor?.operation?.state=="PENDING"&&!now.busy){
     val button=Home1037Ui.fresh("submit")
     if(button?.isVisibleToUser==true&&button.isEnabled&&D14UiFixture.visibleText("submit").contains("重试")){
      retryClicked=button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
      if(retryClicked)D14UiFixture.instrumentation.waitForIdleSync()
      retryClicked
     }else false
    }else false
   }
   Home1037Ui.ready(r,Screen.HOME)
   D14UiFixture.waitUntil("retry acknowledgement returned to Home",45){r.state.value.savedHomeEntryId==id}
   assertNotEquals("日记已保存",r.state.value.notice)
   val saved=checkNotNull(e.db.drafts().get("peng",id));assertEquals(revision,saved.localRevision);assertEquals(revision,saved.lastAckRevision)
   val acknowledged=checkNotNull(e.db.outbox().forRevision("peng",id,revision))
   assertEquals(exact.operationId,acknowledged.operationId);assertEquals(exact.snapshotCipher,acknowledged.snapshotCipher);assertEquals("ACK",acknowledged.state);assertEquals(originalWire,D13Fixture.frozen(e,exact.operationId).getString("wire"))
   assertEquals("one frozen operation for this unchanged original",1,e.db.drafts().operations("peng",id).size)
   val session=e.pageSession(r.state.value.stamp!!.scope)
   val receipt=e.api.call("GET","/api/v1/operations/${exact.operationId}",session.token);assertEquals(200,receipt.status);assertEquals(id,receipt.body.getJSONObject("result").getString("id"))
   val remote=e.api.call("GET","/api/v2/entries/$id",session.token);assertEquals(200,remote.status);assertEquals(marker,remote.body.getString("text"));assertEquals(date,remote.body.getString("date"))
   val recent=checkNotNull(r.state.value.panel).getJSONArray("entries");assertTrue((0 until recent.length()).any{recent.getJSONObject(it).getString("id")==id})
   Home1037Ui.shot("diary-network-retried-home","home-entry-$id")
   for((oldId,row)in before)assertEquals("previous local original preserved: $oldId",row,e.db.drafts().get("peng",oldId))
   assertEquals(before[protectedId],e.db.drafts().get("peng",protectedId))
   C01Fixture.safe("1037-diary-network-retry.json",JSONObject().put("id",id).put("operationId",exact.operationId).put("localRevision",revision).put("fault","AVD process DNS to TEST-NET; concurrent process reads also affected").put("faultedSaveUiClicks",1).put("failureStayedInEditor",true).put("pendingOriginalAndTextRetained",true).put("retryUiClicked",retryClicked).put("automaticWorkerAcknowledgedBeforeRetry",!retryClicked).put("exactOriginalWireRetained",true).put("receiptStatus",receipt.status).put("remoteStatus",remote.status).put("automaticReturnHome",true).put("priorDraftsUnchanged",before.size).put("protectedDraftUnchanged",true))
  }
 }
 private suspend fun journey(withPhoto:Boolean){
  Home1037Ui.prepare()
  D14UiFixture.launch().use{s->
   val r=Home1037Ui.peng(s);val e=r.engine
   val before=e.db.drafts().ids("peng").associateWith{e.db.drafts().get("peng",it)}
   val protectedId="ce4a49ef-9732-449c-abb2-d8ae2add56e3"
   val protected=before[protectedId]
   val suffix=if(withPhoto)"photo"else"text"
   val marker="1037-diary-$suffix-${UUID.randomUUID()}\n今天也想记下这一点心动。\n正文、换行与照片在保存后自动回到首页。"
   Home1037Ui.shot("diary-$suffix-home-entry","home-write")
   Home1037Ui.nav(r,"home-write",Screen.EDITOR)
   val id=checkNotNull(r.state.value.id)
   assertFalse("write creates its own ID, never opens the retained protected draft",id in before)
   assertNotEquals(protectedId,id)
   val expectedDate=checkNotNull(r.state.value.editor).fields.getString("date")
   java.time.LocalDate.parse(expectedDate)
   D14UiFixture.text("editor-text",marker)
   D14UiFixture.waitUntil("new diary body durable",60){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("text")==marker}
   Home1037Ui.shot("diary-$suffix-typing","editor-text")
   FunctionalUi.hideIme(s)
   Home1037Ui.tap("metadata-toggle")
   Home1037Ui.tap("editor-date")
   Polish31Ui.modalShot("editor-date-dialog","1037-diary-$suffix-date",listOf("editor-date-cancel","editor-date-confirm"))
   Home1037Ui.tap("editor-date-confirm")
   D14UiFixture.waitUntil("actual date dialog confirmed and original date durable",45){Polish30Ui.fresh("editor-date-dialog")==null&&!r.state.value.formPending&&r.state.value.editor?.fields?.optString("date")==expectedDate}
   Home1037Ui.tap("metadata-toggle")
   var expectedAsset:String?=null
   var expectedHash:String?=null
   var selectedOriginal:LocalOriginal?=null
   if(withPhoto){
    // Existing synthetic provider and Android document picker; no engine photo injection.
    FunctionalUi.select(0)
    Home1037Ui.afterActivity(s)
    D14UiFixture.waitUntil("selected actual photo retained in this new editor",90){r.state.value.screen==Screen.EDITOR&&r.state.value.id==id&&r.state.value.editor?.photos?.size==1&&!r.state.value.formPending}
    val selected=r.state.value.editor!!.photos.single();expectedAsset=selected.assetId;expectedHash=selected.local.sha256;selectedOriginal=selected.local
    Home1037Ui.shot("diary-$suffix-selected","editor-photo-0")
   }
   Home1037Ui.reveal("editor-text")
   D14UiFixture.text("editor-text",marker)
   D14UiFixture.waitUntil("latest visible input durable before save",60){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("text")==marker}
   // The save action remains the existing native editor action, including with the IME open.
   Home1037Ui.tap("submit")
   Home1037Ui.ready(r,Screen.HOME)
   val successTag="page-success-feedback"
   D14UiFixture.waitUntil("new acknowledgement appears once on Home",45){
    r.state.value.savedHomeEntryId==id&&Home1037Ui.fresh(successTag)?.isVisibleToUser==true
   }
   assertEquals("successful save exits the independent writer automatically",Screen.HOME,r.state.value.screen)
   assertNotEquals("日记已保存",r.state.value.notice)
   D14UiFixture.waitUntil("successful save feedback disappears without dismissal",6){Home1037Ui.fresh(successTag)==null}
   val saved=checkNotNull(e.db.drafts().get("peng",id));assertEquals(saved.localRevision,saved.lastAckRevision)
   val operation=checkNotNull(e.db.outbox().forRevision("peng",id,saved.localRevision));assertEquals("ACK",operation.state)
   val session=e.pageSession(r.state.value.stamp!!.scope)
   val remote=e.api.call("GET","/api/v2/entries/$id",session.token)
   assertEquals(200,remote.status);assertEquals(id,remote.body.getString("id"));assertEquals(marker,remote.body.getString("text"));assertEquals(expectedDate,remote.body.getString("date"))
   val photos=remote.body.optJSONArray("photos")
   if(withPhoto){assertEquals(1,photos!!.length());assertEquals(expectedAsset,photos.getJSONObject(0).getString("assetId"));D13Fixture.serverIdentity(e,checkNotNull(selectedOriginal))}else assertTrue(photos==null||photos.length()==0)
   val recent=checkNotNull(r.state.value.panel).getJSONArray("entries")
   assertTrue("the real homepage recent results include the newly acknowledged ID",(0 until recent.length()).any{recent.getJSONObject(it).getString("id")==id})
   Home1037Ui.shot("diary-$suffix-saved-home","home-entry-$id")
   assertTrue("the new story is rendered on the home page",D14UiFixture.visibleText("home-entry-$id").contains("1037-diary-$suffix-"))
   Home1037Ui.nav(r,"nav-stories",Screen.STORIES)
   Home1037Ui.nav(r,"nav-home",Screen.HOME)
   assertNull("returning to Home does not replay the successful save",Home1037Ui.fresh(successTag))
   for((oldId,original)in before)assertEquals("previous local original preserved: $oldId",original,e.db.drafts().get("peng",oldId))
   assertEquals(protected,e.db.drafts().get("peng",protectedId))
   C01Fixture.safe("1037-diary-$suffix-save-return.json",JSONObject().put("id",id).put("operationId",operation.operationId).put("localRevision",saved.localRevision).put("remoteRevision",remote.body.getLong("revision")).put("date",expectedDate).put("remoteStatus",remote.status).put("automaticReturnHome",true).put("homeRecentContainsId",true).put("newLocalOriginalOnly",true).put("priorDraftsUnchanged",before.size).put("protectedDraftUnchanged",true).put("photoPickerUsed",withPhoto).put("photoAssetId",expectedAsset?:JSONObject.NULL).put("photoOriginalSha256",expectedHash?:JSONObject.NULL).put("navigationAndSaveViaActualControls",true))
  }
 }
}
