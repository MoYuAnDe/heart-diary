package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StatusExceptions1023UiTest {
 private fun signal(name:String,id:String){C01Fixture.safe("status-$name-ready.json",JSONObject().put("id",id));C01Fixture.waitFor("status-$name-active")}
 @Test fun disconnectedReferencesRecoverWithoutLosingLocalChoices():Unit=runBlocking {
  val source=Status1023Ui.sample();val parent=source.getString("entryId");val sticker=source.getString("stickerId");val mood=source.getString("moodId");val asset=source.getString("assetId")
  D14UiFixture.launch().use{s->
   var r=Status1023Ui.login(s,"admin");Status1023Ui.nav(s,r,"nav-ours",Screen.OURS);Status1023Ui.nav(s,r,"ours-catalogs",Screen.CATALOG_ADMIN)
   D14UiFixture.waitUntil("offline precondition catalog loaded",30){r.catalogs.state.value.catalog!=null&&!r.catalogs.state.value.busy}
   for((kind,option)in listOf("sticker" to sticker,"mood" to mood))if(!CatalogRules.enabled(CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==option})){MaterialsUiChoices.clickCatalog(s,"catalog-toggle-$option");D14UiFixture.waitUntil("offline precondition ordinary enable",30){r.catalogs.state.value.form?.phase=="SAVED"&&!r.catalogs.state.value.busy}}
   r=Status1023Ui.login(s,"peng");Status1023Ui.entry(s,r,parent);Status1023Ui.nav(s,r,"detail-comments",Screen.COMMENTS);Status1023Ui.nav(s,r,"comment-new",Screen.COMMENT_EDITOR);val id=r.comments.state.value.id
   val text="1023 断网也保留这份原稿。".repeat(6)
   Status1023Ui.text(s,r,"comment-text",text);D14UiFixture.screenshot("status-offline-01-keyboard-large-font");Status1023Ui.click(s,"comment-pick-sticker");Status1023Ui.click(s,"comment-sticker-$sticker");Status1023Ui.click(s,"comment-pick-mood");Status1023Ui.click(s,"comment-mood-$mood")
   D14UiFixture.waitUntil("choices durable",30){!r.comments.state.value.pending&&r.comments.state.value.stickerId==sticker&&r.comments.state.value.moodOptionId==mood}
   val warm=r.state.value.catalogs
   assertNotNull(warm)
   Status1023Ui.nav(s,r,"comment-done",Screen.COMMENTS);Status1023Ui.nav(s,r,"nav-stories",Screen.STORIES);Status1023Ui.nav(s,r,"nav-ours",Screen.OURS);Status1023Ui.nav(s,r,"ours-comment-drafts",Screen.COMMENTS)
   signal("offline",id);Status1023Ui.nav(s,r,"comment-draft-$id",Screen.COMMENT_EDITOR)
   D14UiFixture.waitUntil("failed parent leaves warm catalog available",30){r.state.value.commentParentPhase=="NETWORK_ERROR"&&r.state.value.catalogPhase=="READY"}
   assertSame(warm,r.state.value.catalogs)
   assertTrue(D14UiFixture.visibleText("comment-parent-status").contains("失败"));assertNotNull(D14UiFixture.node("comment-parent-retry"));assertNull(D14UiFixture.find("comment-catalog-retry"));assertEquals(text,r.comments.state.value.text);assertEquals(sticker,r.comments.state.value.stickerId);assertEquals(mood,r.comments.state.value.moodOptionId);assertNull(r.comments.state.value.frozen);D14UiFixture.screenshot("status-offline-02-real-parent-catalog-failure")
   signal("online",id);Status1023Ui.click(s,"comment-parent-retry");D14UiFixture.waitUntil("parent retry succeeds",30){r.state.value.commentParentPhase=="READY"};Status1023Ui.bitmap(asset)
   assertNull(D14UiFixture.find("comment-parent-retry"));assertNull(D14UiFixture.find("comment-catalog-retry"));assertEquals(text,r.comments.state.value.text);assertEquals(sticker,r.comments.state.value.stickerId);assertNull(r.comments.state.value.frozen);D14UiFixture.screenshot("status-offline-03-same-draft-recovered")
   Status1023Ui.nav(s,r,"comment-done",Screen.COMMENTS);Status1023Ui.nav(s,r,"comment-draft-$id",Screen.COMMENT_EDITOR);D14UiFixture.waitUntil("comment reentry settled",30){r.state.value.commentParentPhase=="READY"&&r.state.value.catalogPhase=="READY"};assertEquals(text,r.comments.state.value.text)
   Status1023Ui.notes(s,r);Status1023Ui.nav(s,r,"note-new",Screen.NOTE_EDITOR);val note=r.notes.state.value.id;Status1023Ui.text(s,r,"note-text","1023 纸条本机原稿保留");Status1023Ui.click(s,"note-pick-sticker");Status1023Ui.click(s,"note-sticker-$sticker");D14UiFixture.waitUntil("note local choice persisted",30){!r.notes.state.value.pending&&r.notes.state.value.stickerId==sticker}
   Status1023Ui.click(s,"note-pick-sticker");signal("note-offline",note)
   withContext(Dispatchers.Main.immediate){r.retryCatalogs(checkNotNull(r.state.value.stamp))}
   D14UiFixture.waitUntil("note catalog failed with retained references",30){r.state.value.catalogPhase=="NETWORK_ERROR"};assertSame(warm,r.state.value.catalogs);D14PhysicalInput.back();D14UiFixture.waitUntil("picker dismissed",20){D14UiFixture.find("catalog-picker-refresh")==null};assertNotNull(D14UiFixture.node("note-catalog-retry"));assertEquals(sticker,r.notes.state.value.stickerId);assertNull(r.notes.state.value.frozen);D14UiFixture.screenshot("status-offline-04-note-refresh-failed")
   signal("note-online",note);Status1023Ui.click(s,"note-catalog-retry");D14UiFixture.waitUntil("note catalog recovered",30){r.state.value.catalogPhase=="READY"};Status1023Ui.bitmap(asset);assertNull(D14UiFixture.find("note-catalog-retry"));assertEquals(sticker,r.notes.state.value.stickerId);assertNull(r.notes.state.value.frozen);D14UiFixture.screenshot("status-offline-05-note-retry-success")
   C01Fixture.safe("status-receipts-offline-result.json",JSONObject().put("passed",true).put("commentId",id).put("noteId",note).put("realRelayDisconnect",true).put("localDraftsNeverSubmitted",true).put("choicesRetained",true))
  }
 }

 @Test fun deletedParentIsDistinctAndOriginalDraftRemainsReachable():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val r=Status1023Ui.login(s,"peng");Status1023Ui.nav(s,r,"new-draft",Screen.EDITOR);Status1023Ui.text(s,r,"editor-text","1023 父日记删除状态验证 "+java.util.UUID.randomUUID().toString().take(8));Status1023Ui.click(s,"submit");D14UiFixture.waitUntil("new diary saved",40){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};Status1023Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);val parent=r.state.value.id!!
   Status1023Ui.nav(s,r,"detail-comments",Screen.COMMENTS);Status1023Ui.nav(s,r,"comment-new",Screen.COMMENT_EDITOR);val id=r.comments.state.value.id;val text="1023 原日记删除后仍保留的未发送原文 🌿";Status1023Ui.text(s,r,"comment-text",text);Status1023Ui.nav(s,r,"comment-done",Screen.COMMENTS);Status1023Ui.entry(s,r,parent)
   Status1023Ui.click(s,"entry-delete");Status1023Ui.nav(s,r,"change-confirm",Screen.TRASH)
   Status1023Ui.nav(s,r,"nav-stories",Screen.STORIES);Status1023Ui.nav(s,r,"nav-ours",Screen.OURS);Status1023Ui.nav(s,r,"ours-comment-drafts",Screen.COMMENTS);Status1023Ui.nav(s,r,"comment-draft-$id",Screen.COMMENT_EDITOR);D14UiFixture.waitUntil("real parent 404",30){r.state.value.commentParentPhase=="NOT_FOUND"}
   assertNull(r.state.value.entry);assertTrue(D14UiFixture.visibleText("comment-parent-status").contains("已删除或不存在"));assertFalse(D14UiFixture.visibleText("comment-parent-status").contains("读取失败"));assertEquals(text,r.comments.state.value.text);assertEquals(parent,r.comments.state.value.entryId);assertNull(r.comments.state.value.frozen);assertNotNull(D14UiFixture.node("comment-parent-retry"));D14UiFixture.screenshot("status-parent-deleted-local-draft")
   Status1023Ui.click(s,"comment-parent-retry");D14UiFixture.waitUntil("404 retry remains truthful",30){r.state.value.commentParentPhase=="NOT_FOUND"};assertEquals(text,r.comments.state.value.text)
   C01Fixture.safe("status-receipts-deleted-parent.json",JSONObject().put("passed",true).put("parentId",parent).put("localCommentId",id).put("parent404",true).put("draftUnsubmittedAndRetained",true))
  }
 }
}
