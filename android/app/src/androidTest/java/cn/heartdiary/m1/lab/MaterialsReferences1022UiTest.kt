package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Shared-reference journey. Every business write is made through a rendered ordinary control. */
class MaterialsReferences1022UiTest {
 private fun click(s:ActivityScenario<MainActivity>,tag:String){FunctionalUi.hideIme(s);if(tag.startsWith("catalog-"))MaterialsUiChoices.clickCatalog(s,tag)else D14UiFixture.click(tag);D14UiFixture.instrumentation.waitForIdleSync()}
 private fun ready(r:DiaryScreenModel,screen:Screen)=D14UiFixture.waitUntil("shared references ready $screen",40){r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy&&r.state.value.stamp?.let(r::current)==true}
 private fun nav(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,screen:Screen){val before=r.state.value.stamp?.nonce;click(s,tag);D14UiFixture.waitUntil("shared references ordinary navigation $tag",40){r.state.value.stamp?.nonce!=before&&r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private suspend fun login(s:ActivityScenario<MainActivity>,role:String):DiaryScreenModel {
  val e=LabEngine.get(C01Fixture.context)
  if(e.state.value.accountKey!=null){val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("restored reference page settled before account switch",40){e.state.value.accountKey==null||r.state.value.phase!="LOADING"&&r.state.value.stamp?.let(r::current)==true};for(i in 0 until 20){if(e.state.value.accountKey==null||r.state.value.screen in listOf(Screen.HOME,Screen.STORIES,Screen.OURS))break;val before=r.state.value.stamp?.nonce;click(s,"page-back");D14UiFixture.waitUntil("reference draft flushed before account switch",40){e.state.value.accountKey==null||r.state.value.stamp?.nonce!=before&&r.state.value.phase!="LOADING"}}}
  FunctionalUi.login(s,e,role);return D14UiFixture.navigator(s)
 }
 private fun text(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,value:String){
  MonthlyMemoryUiInput.text(s,r,tag,value)
  D14UiFixture.waitUntil("reference input persisted $tag",40){when(tag){"comment-text"->!r.comments.state.value.pending&&r.comments.state.value.text==value;"note-text"->!r.notes.state.value.pending&&r.notes.state.value.text==value;else->!r.state.value.formPending}}
 }
 private fun bitmap(asset:String){val tag="thumbnail-ready-$asset";D14UiFixture.node(tag).performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.waitUntil("actual material bitmap displayed",40){D14UiFixture.find(tag)?.isVisibleToUser==true}}
 private fun admin(s:ActivityScenario<MainActivity>,r:DiaryScreenModel){nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"ours-catalogs",Screen.CATALOG_ADMIN);D14UiFixture.waitUntil("reference catalog loaded",40){r.catalogs.state.value.catalog!=null&&!r.catalogs.state.value.busy}}
 private fun enabled(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,kind:String,id:String,value:Boolean){
  val row=CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==id}
  if(CatalogRules.enabled(row)!=value){click(s,"catalog-toggle-$id");D14UiFixture.waitUntil("reference catalog toggle acknowledged",50){r.catalogs.state.value.form?.phase=="SAVED"&&!r.catalogs.state.value.busy};assertEquals(value,CatalogRules.enabled(CatalogRules.rows(r.catalogs.state.value.catalog,kind).single{it.getString("id")==id})) /* The next explicit operation or page return keeps the acknowledged form; no extra close is needed. */}
 }
 private fun openEntry(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,id:String){
  nav(s,r,"nav-stories",Screen.STORIES);click(s,"stories-month");click(s,"month-all");if(r.state.value.reading.favoritesOnly)click(s,"stories-favorites");if(r.state.value.filter.isNotBlank()){D14UiFixture.node("story-filter");D14PhysicalInput.type(s,"story-filter","");FunctionalUi.hideIme(s)}
  D14UiFixture.waitUntil("all dates include exact pure sticker diary",40){r.state.value.filter.isBlank()&&r.state.value.rows.any{it.optString("id")==id}&&!r.state.value.busy};nav(s,r,"entry-row-$id",Screen.DETAIL);assertEquals(id,r.state.value.entry!!.getString("id"))
 }
 private fun openComment(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,entry:String,id:String){openEntry(s,r,entry);nav(s,r,"detail-comments",Screen.COMMENTS);D14UiFixture.waitUntil("shared comment present",40){r.state.value.rows.any{it.optString("id")==id}&&!r.state.value.busy};nav(s,r,"comment-row-$id",Screen.COMMENT_EDITOR);assertEquals(id,r.comments.state.value.id)}
 private fun openNotes(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,id:String?=null){
  nav(s,r,"nav-stories",Screen.STORIES);nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"ours-notes",Screen.NOTES);click(s,"notes-refresh");D14UiFixture.waitUntil("notes explicitly refreshed",40){!r.state.value.busy}
  if(id!=null){var pages=0;while(r.state.value.rows.none{it.optString("id")==id}&&r.state.value.panel?.optString("nextCursor")?.let{it.isNotBlank()&&it!="null"}==true){check(pages++<20);click(s,"notes-more");D14UiFixture.waitUntil("next ordinary notes page",40){!r.state.value.busy}};assertTrue("saved note is in shared history",r.state.value.rows.any{it.optString("id")==id});nav(s,r,"note-row-$id",Screen.NOTE_EDITOR);assertEquals(id,r.notes.state.value.id)}
 }
 private fun commentSaved(r:DiaryScreenModel)=D14UiFixture.waitUntil("shared comment receipt acknowledged",50){r.comments.state.value.phase=="SAVED"&&!r.comments.state.value.pending&&r.comments.state.value.frozen==null}
 private fun noteSaved(r:DiaryScreenModel)=D14UiFixture.waitUntil("shared note receipt acknowledged",50){r.notes.state.value.phase=="SAVED"&&!r.notes.state.value.pending&&r.notes.state.value.frozen==null}
 private suspend fun get(r:DiaryScreenModel,path:String):JSONObject {val e=r.engine;val a=checkNotNull(e.db.sessions().account(checkNotNull(e.state.value.accountKey)));val result=e.api.call("GET",path,e.sessions.token(a));assertEquals("read-only observation $path",200,result.status);return result.body}

 @Test fun pureStickerDiaryCommentAndNoteKeepHistoricalDisabledReferences()=runBlocking {
  val file=File(C01Fixture.context.filesDir,"materials-1022-last-ui.json")
  assertTrue("run ordinary main materials journey first",file.isFile)
  val source=JSONObject(file.readText());val mood=source.getString("moodId");val sticker=source.getString("stickerId");val asset=source.getString("assetId");val label=source.getString("label");val keyword=source.getString("keyword")+"-shared"
  D14UiFixture.launch().use{s->
   var r=login(s,"admin");admin(s,r);enabled(s,r,"mood",mood,true);enabled(s,r,"sticker",sticker,true)

   r=login(s,"peng");nav(s,r,"new-draft",Screen.EDITOR);val entry=checkNotNull(r.state.value.id)
   assertEquals("pure sticker diary starts with blank text","",r.state.value.editor!!.fields.optString("text"))
   MaterialsUiChoices.choose(s,"editor-sticker",sticker);D14UiFixture.waitUntil("pure sticker choice persisted",40){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("stickerId")==sticker};bitmap(asset);D14UiFixture.screenshot("materials-refs-01-pure-sticker-draft")
   click(s,"submit");D14UiFixture.waitUntil("pure sticker diary acknowledged",50){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy&&!r.state.value.formPending};nav(s,r,"saved-entry-open",Screen.DETAIL)
   assertEquals("",r.state.value.entry!!.getString("text"));assertEquals(sticker,r.state.value.entry!!.getString("stickerId"));bitmap(asset);D14UiFixture.screenshot("materials-refs-02-pure-sticker-saved")

   nav(s,r,"detail-comments",Screen.COMMENTS);nav(s,r,"comment-new",Screen.COMMENT_EDITOR);val comment=r.comments.state.value.id
   text(s,r,"comment-text","$keyword 表情与心情一起留在留言里")
   click(s,"comment-pick-sticker");click(s,"comment-sticker-$sticker");D14UiFixture.waitUntil("comment sticker persisted"){!r.comments.state.value.pending&&r.comments.state.value.stickerId==sticker}
   click(s,"comment-pick-mood");click(s,"comment-mood-$mood");D14UiFixture.waitUntil("comment mood persisted"){!r.comments.state.value.pending&&r.comments.state.value.moodOptionId==mood};bitmap(asset)
   click(s,"comment-save");commentSaved(r);nav(s,r,"comment-done",Screen.COMMENTS);nav(s,r,"comment-row-$comment",Screen.COMMENT_EDITOR)
   assertEquals(sticker,r.comments.state.value.stickerId);assertEquals(mood,r.comments.state.value.moodOptionId);bitmap(asset);assertTrue(D14UiFixture.visibleText("comment-editor").contains(label));D14UiFixture.screenshot("materials-refs-03-comment-saved-reopened")

   openNotes(s,r);nav(s,r,"note-new",Screen.NOTE_EDITOR);val note=r.notes.state.value.id
   text(s,r,"note-text","$keyword 带着透明表情的小纸条")
   click(s,"note-pick-sticker");click(s,"note-sticker-$sticker");D14UiFixture.waitUntil("note sticker persisted"){!r.notes.state.value.pending&&r.notes.state.value.stickerId==sticker};bitmap(asset)
   click(s,"note-save");noteSaved(r);nav(s,r,"note-editor-sheet-close",Screen.NOTES);nav(s,r,"note-row-$note",Screen.NOTE_EDITOR);assertEquals(sticker,r.notes.state.value.stickerId);bitmap(asset);D14UiFixture.screenshot("materials-refs-04-note-saved-reopened")

   r=login(s,"ping");openEntry(s,r,entry);assertEquals("",r.state.value.entry!!.getString("text"));assertEquals(sticker,r.state.value.entry!!.getString("stickerId"));bitmap(asset)
   nav(s,r,"detail-comments",Screen.COMMENTS);nav(s,r,"comment-row-$comment",Screen.COMMENT_EDITOR);assertEquals(mood,r.comments.state.value.moodOptionId);assertEquals(sticker,r.comments.state.value.stickerId);assertNull("partner reads comment without editing another author's text",D14UiFixture.find("comment-text"));bitmap(asset);D14UiFixture.screenshot("materials-refs-05-partner-comment-read")
   openNotes(s,r,note);assertEquals(sticker,r.notes.state.value.stickerId);assertNull("partner reads note without editing another author's text",D14UiFixture.find("note-text"));bitmap(asset);D14UiFixture.screenshot("materials-refs-06-partner-note-read")

   r=login(s,"admin");admin(s,r);enabled(s,r,"mood",mood,false);enabled(s,r,"sticker",sticker,false)

   r=login(s,"ping");openEntry(s,r,entry);assertEquals("",r.state.value.entry!!.getString("text"));assertEquals(sticker,r.state.value.entry!!.getString("stickerId"));bitmap(asset);D14UiFixture.screenshot("materials-refs-07-disabled-pure-sticker-history")
   nav(s,r,"detail-comments",Screen.COMMENTS);nav(s,r,"comment-row-$comment",Screen.COMMENT_EDITOR);assertEquals(mood,r.comments.state.value.moodOptionId);assertEquals(sticker,r.comments.state.value.stickerId);bitmap(asset);assertTrue(D14UiFixture.visibleText("comment-editor").contains(label));D14UiFixture.screenshot("materials-refs-08-disabled-comment-history")
   openNotes(s,r,note);assertEquals(sticker,r.notes.state.value.stickerId);bitmap(asset);D14UiFixture.screenshot("materials-refs-09-disabled-note-history")

   r=login(s,"peng");openComment(s,r,entry,comment);assertEquals(sticker,r.comments.state.value.stickerId);assertEquals(mood,r.comments.state.value.moodOptionId);bitmap(asset)
   text(s,r,"comment-text","$keyword 只修改留言文字，保留原表情与心情");click(s,"comment-save");commentSaved(r);nav(s,r,"comment-done",Screen.COMMENTS);nav(s,r,"comment-row-$comment",Screen.COMMENT_EDITOR);assertEquals(sticker,r.comments.state.value.stickerId);assertEquals(mood,r.comments.state.value.moodOptionId);bitmap(asset)
   val storedComment=get(r,commentPath(comment));assertEquals(sticker,storedComment.getString("stickerId"));assertEquals(mood,storedComment.getString("moodOptionId"));D14UiFixture.screenshot("materials-refs-10-disabled-comment-unrelated-edit")
   openNotes(s,r,note);assertEquals(sticker,r.notes.state.value.stickerId);bitmap(asset);text(s,r,"note-text","$keyword 只修改纸条文字，保留原表情");click(s,"note-save");noteSaved(r);nav(s,r,"note-editor-sheet-close",Screen.NOTES);nav(s,r,"note-row-$note",Screen.NOTE_EDITOR);assertEquals(sticker,r.notes.state.value.stickerId);bitmap(asset)
   val storedNote=get(r,notePath(note));assertEquals(sticker,storedNote.getString("stickerId"));D14UiFixture.screenshot("materials-refs-11-disabled-note-unrelated-edit")
   val storedEntry=get(r,"/api/v2/entries/$entry");assertEquals("",storedEntry.getString("text"));assertEquals(sticker,storedEntry.getString("stickerId"))
   C01Fixture.safe("materials-references-result.json",JSONObject().put("passed",true).put("pureStickerEntryId",entry).put("commentId",comment).put("noteId",note).put("moodId",mood).put("stickerId",sticker).put("assetId",asset).put("ordinaryWritesOnly",true).put("partnerReadBeforeAndAfterDisable",true).put("unrelatedCommentAndNoteEditPreservesDisabledReferences",true))
  }
 }
}
