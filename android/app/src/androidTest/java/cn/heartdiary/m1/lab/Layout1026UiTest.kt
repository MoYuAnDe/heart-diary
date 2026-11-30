package cn.heartdiary.m1.lab

import android.graphics.Rect
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Layout1026UiTest {
 @Test fun finalHomeContinuesLatestOrdinaryUnsentDraft():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Security1024Ui.nav(s,r,"new-draft",Screen.EDITOR);val text="今天先记到这里，照片和没写完的话都留在本机。";Status1023Ui.text(s,r,"editor-text",text);Layout26Ui.pickNatural(s);D14UiFixture.waitUntil("unsent text and original durable",30){!r.state.value.formPending&&r.state.value.editor?.photos?.size==1&&!r.state.value.editor!!.pendingSelection};val before=r.state.value.editor!!;val id=r.state.value.id!!;val hash=before.photos.single().local.sha256;Layout26Ui.home(s,r);D14UiFixture.waitUntil("current latest ordinary draft is offered",20){r.state.value.homeDrafts.firstOrNull()?.optString("id")==id};D14UiFixture.screenshot("layout-final-continue-real-draft");Security1024Ui.nav(s,r,"home-continue",Screen.EDITOR);assertEquals(id,r.state.value.id);assertEquals(text,r.state.value.editor!!.fields.getString("text"));assertEquals(hash,r.state.value.editor!!.photos.single().local.sha256);assertNull(r.state.value.editor!!.operation);assertEquals(before.row.localRevision,r.state.value.editor!!.row.localRevision);C01Fixture.safe("layout-final-continue-result.json",JSONObject().put("passed",true).put("sameDraftId",id).put("samePhotoSha256",hash).put("automaticallySent",false));Layout26Ui.home(s,r)
  }
 }
 @Test fun savedOwnFavoriteKeepsOrdinaryEditingAndPhoto():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Security1024Ui.nav(s,r,"new-draft",Screen.EDITOR)
   val text="今天也想把这样平常的一刻留下来。窗边的新叶子，让人想起慢慢长大的日子。"
   Status1023Ui.text(s,r,"editor-text",text);Security1024Ui.pickJpeg(s);D14UiFixture.waitUntil("own photo durable",25){r.state.value.editor?.photos?.size==1&&!r.state.value.editor!!.pendingSelection&&!r.state.value.formPending}
   val hash=r.state.value.editor!!.photos.single().local.sha256
   Security1024Ui.click(s,"submit");D14UiFixture.waitUntil("own diary acknowledged",45){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};val localRevision=r.state.value.editor!!.row.localRevision
   Security1024Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);val id=r.state.value.id!!;val favorite=r.state.value.entry!!.getBoolean("favorite")
   Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("own direct favorite acknowledged",30){!r.state.value.busy&&r.state.value.entry?.getBoolean("favorite")!=favorite}
   Security1024Ui.nav(s,r,"detail-edit",Screen.EDITOR);D14UiFixture.waitUntil("editor source and catalog reread completed",25){r.state.value.catalogs!=null}
   C01Fixture.safe("layout-own-favorite-editor.json",JSONObject().put("id",id).put("sourceCurrent",r.state.value.editor!!.sourceCurrent).put("editorReviewRequired",r.state.value.editorReviewRequired).put("samePhoto",r.state.value.editor!!.photos.single().local.sha256==hash))
   assertTrue("favorite-only acknowledgment must not make a fully synced body require conflict review",r.state.value.editor!!.sourceCurrent&&!r.state.value.editorReviewRequired)
   assertEquals(text,r.state.value.editor!!.fields.getString("text"));assertEquals(!favorite,r.state.value.editor!!.fields.getBoolean("favorite"));assertEquals(localRevision,r.state.value.editor!!.row.localRevision);assertEquals(hash,r.state.value.editor!!.photos.single().local.sha256)
   C01Fixture.safe("layout-own-favorite-editor-result.json",JSONObject().put("passed",true).put("id",id).put("textAndPhotoKept",true).put("localBodyRevisionUnchanged",true))
  }
 }
 @Test fun favoriteIsDirectAndNeverRewritesBody():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"ping");val id=Core1025Ui.last().getString("entryId");Status1023Ui.entry(s,r,id);val before=JSONObject(r.state.value.entry!!.toString())
   D14UiFixture.screenshot("layout-direct-favorite-entry")
   assertNotNull("a direct favorite control must exist without entering editor",D14UiFixture.find("detail-favorite"))
   Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("precise favorite acknowledged",30){!r.state.value.busy&&r.state.value.entry?.optBoolean("favorite")!=before.getBoolean("favorite")}
   val after=r.state.value.entry!!;for(key in listOf("text","why","date","time","mood","moodOptionId","stickerId","photos","owner_role"))assertEquals("favorite preserves $key",before.opt(key).toString(),after.opt(key).toString())
   assertEquals(Screen.DETAIL,r.state.value.screen);Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("cancel favorite acknowledged",30){!r.state.value.busy&&r.state.value.entry?.optBoolean("favorite")==before.getBoolean("favorite")}
   C01Fixture.safe("layout-favorite-result.json",JSONObject().put("passed",true).put("partnerDirectFavorite",true).put("bodyAndPhotosKept",true).put("entryId",id))
  }
 }
 @Test fun homeResumesOriginalTextAndPhotoDraft():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val observation=java.io.File(C01Fixture.context.filesDir,"layout-1026-resume-draft.json");val text="把窗边的小花挪近了一点，傍晚的光刚好落在叶子上。等你回来，一起给它浇水。"
   var id:String
   if(!observation.exists()){
    Security1024Ui.nav(s,r,"new-draft",Screen.EDITOR);Status1023Ui.text(s,r,"editor-text",text);Security1024Ui.pickJpeg(s);D14UiFixture.waitUntil("photo and text are locally durable",25){!r.state.value.formPending&&r.state.value.editor?.photos?.size==1&&!r.state.value.editor!!.pendingSelection};id=r.state.value.id!!;observation.writeText(JSONObject().put("entryId",id).put("text",text).toString());Security1024Ui.nav(s,r,"page-back",Screen.STORIES)
   }else id=JSONObject(observation.readText()).getString("entryId")
   Layout26Ui.home(s,r);D14UiFixture.screenshot("layout-home-resume-entry")
   assertNotNull("home offers real current-account unfinished diary",D14UiFixture.find("home-continue"))
   Security1024Ui.nav(s,r,"home-continue",Screen.EDITOR);assertEquals(id,r.state.value.id);assertEquals(text,r.state.value.editor!!.fields.getString("text"));assertEquals(1,r.state.value.editor!!.photos.size);assertNull(r.state.value.editor!!.operation)
   C01Fixture.safe("layout-draft-result.json",JSONObject().put("passed",true).put("sameDraftId",id).put("textAndPhotoKept",true).put("automaticallySent",false))
  }
 }
 @Test fun recordBeforeWithSameData():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val last=Core1025Ui.last()
   Layout26Ui.home(s,r);delay(500);D14UiFixture.screenshot("layout-before-home-1025")
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Core1025Ui.all(s,r);Core1025Ui.filter(s,r,last.getString("keyword"));D14UiFixture.screenshot("layout-before-stories-1025")
   Security1024Ui.nav(s,r,"entry-row-"+last.getString("entryId"),Screen.DETAIL);D14UiFixture.screenshot("layout-before-detail-1025")
   C01Fixture.safe("layout-before.json",JSONObject().put("passed",true).put("entryId",last.getString("entryId")).put("query",last.getString("keyword")).put("ordinaryControls",true))
  }
 }
 @Test fun keyboardMustLeaveRealResultsAndNoCollapsedWriter():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Core1025Ui.all(s,r);Core1025Ui.filter(s,r,Core1025Ui.last().getString("keyword"),hide=false);delay(1000)
   val list=Rect();D14UiFixture.find("stories-list")?.getBoundsInScreen(list);val writer=Rect();D14UiFixture.find("new-draft")?.getBoundsInScreen(writer)
   val search=Rect();D14UiFixture.node("story-filter").getBoundsInScreen(search);var density=1f;s.onActivity{density=it.resources.displayMetrics.density}
   C01Fixture.safe("layout-search-geometry.json",JSONObject().put("resultBounds",list.toShortString()).put("resultHeightDp",list.height()/density).put("writerBounds",writer.toShortString()).put("writerHeightDp",writer.height()/density).put("searchBounds",search.toShortString()).put("density",density).put("query",r.state.value.filter))
   D14UiFixture.screenshot("layout-search-keyboard-geometry")
   assertTrue("real result area must remain at least 96dp above keyboard",list.height()/density>=96)
   assertTrue("new-entry action must be hidden or remain a real 48dp control",writer.isEmpty||writer.height()/density>=48)
  }
 }
}
