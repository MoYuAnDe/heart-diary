package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/** Hold successful real responses before publication; business actions remain ordinary UI controls. */
class StatusOrder1023UiTest {
 private val parentId="f74a80e5-b655-43cc-923b-cb5ae80013ed"
 private val commentId="b1861e5d-78e8-4fd9-8b96-4472db90455e"
 private val noteId="note:peng:45bf9fb8-8be9-4704-a140-495781e9af84"
 private class Hold {
  private val taken=AtomicBoolean(false)
  val entered=CompletableDeferred<PageStamp>()
  val release=CompletableDeferred<Unit>()
  val finished=CompletableDeferred<Unit>()
  @Volatile var status=0
  suspend fun response(p:PageStamp,code:Int){
   if(!taken.compareAndSet(false,true))return
   status=code;entered.complete(p)
   try{release.await()}finally{finished.complete(Unit)}
  }
  suspend fun reached():PageStamp=withTimeout(20000){entered.await()}
  fun open(){release.complete(Unit)}
 }
 private fun record(events:JSONArray,label:String,r:DiaryScreenModel){
  val page=r.state.value
  synchronized(events){events.put(JSONObject().put("event",label).put("elapsedMs",SystemClock.elapsedRealtime())
   .put("screen",page.screen.name).put("nonce",page.stamp?.nonce).put("account",page.stamp?.scope?.accountKey)
   .put("pageId",page.id).put("parentId",page.entry?.optString("id")).put("parentPhase",page.commentParentPhase)
   .put("catalogPhase",page.catalogPhase).put("catalogLoaded",page.catalogs!=null).put("commentFormId",r.comments.state.value.id))}
 }
 private fun show(tag:String){
  D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  D14UiFixture.waitUntil("1023 actual visible $tag",15){D14UiFixture.find(tag)?.isVisibleToUser==true}
 }

 @Test fun warmCatalogAndCommentStayVisibleWhileParentLoads():Unit=runBlocking {
  val parent=Hold();val events=JSONArray()
  try{D14UiFixture.launch().use{s->
   val r=Status1023Ui.login(s,"ping")
   Status1023Ui.entry(s,r,parentId);Status1023Ui.nav(s,r,"detail-comments",Screen.COMMENTS)
   D14UiFixture.waitUntil("catalog already warm before editor",20){r.state.value.catalogs!=null&&r.state.value.catalogPhase=="READY"}
   val warm=r.state.value.catalogs
   ReferenceReadRuntimeProbe.afterReply={p,kind,status->
    if(r.current(p)&&r.state.value.screen==Screen.COMMENT_EDITOR&&r.state.value.id==commentId){
     record(events,"real-$kind-response-$status",r)
     if(kind=="parent")parent.response(p,status)
    }
   }
   Status1023Ui.nav(s,r,"comment-row-$commentId",Screen.COMMENT_EDITOR)
   val page=parent.reached();assertEquals(200,parent.status)
   assertEquals(commentId,r.comments.state.value.id);assertNotNull(r.comments.state.value.remote)
   assertEquals("LOADING",r.state.value.commentParentPhase);assertNull(r.state.value.entry)
   assertEquals("READY",r.state.value.catalogPhase);assertSame(warm,r.state.value.catalogs)
   show("comment-full-text");show("comment-parent-status")
   val loading=D14UiFixture.visibleText("comment-parent-status")
   assertTrue("parent is visibly loading",loading.contains("读取"))
   assertFalse("loading is not a failed parent",loading.contains("失败")||loading.contains("不可读"))
   assertNull(D14UiFixture.find("comment-parent-retry"));record(events,"body-visible-parent-held",r)
   D14UiFixture.screenshot("status-order-01-parent-held")
   parent.open()
   D14UiFixture.waitUntil("real parent updates same editor",20){r.state.value.entry?.optString("id")==parentId&&r.state.value.commentParentPhase=="READY"}
   assertEquals(page.nonce,r.state.value.stamp!!.nonce);assertSame(warm,r.state.value.catalogs)
   show("comment-parent-status")
   assertTrue(D14UiFixture.visibleText("comment-parent-status").contains("所属日记"))
   assertNull(D14UiFixture.find("comment-parent-retry"));assertNull(D14UiFixture.find("comment-catalog-retry"))
   assertNull(D14UiFixture.find("comment-catalog-retry-loading"))
   assertFalse(D14UiFixture.visibleText("comment-editor").contains("表情资料读取失败"))
   Status1023Ui.bitmap(Status1023Ui.sample().getString("assetId"))
   D14UiFixture.waitUntil("Compose removes settled reference retry",15){D14UiFixture.find("comment-catalog-retry")==null&&D14UiFixture.find("comment-parent-retry")==null&&D14UiFixture.find("comment-catalog-retry-loading")==null}
   assertEquals(page.nonce,r.state.value.stamp!!.nonce);assertEquals(commentId,r.comments.state.value.id)
   assertFalse(D14UiFixture.visibleText("comment-editor").contains("原日记暂不可读"))
   record(events,"same-page-parent-and-bitmap-visible",r);D14UiFixture.screenshot("status-order-03-complete")
  }}finally{
   parent.open();ReferenceReadRuntimeProbe.afterReply=null
   C01Fixture.safe("status-order-response-sequence.json",JSONObject().put("controlledRealHttpResponses",true).put("events",events))
  }
 }

 @Test fun lateParentReplyAndPreviousAccountsCatalogAreDiscarded():Unit=runBlocking {
  val parent=Hold();val events=JSONArray()
  try{D14UiFixture.launch().use{s->
   var r=Status1023Ui.login(s,"ping")
   Status1023Ui.entry(s,r,parentId);Status1023Ui.nav(s,r,"detail-comments",Screen.COMMENTS)
   val parentRepo=r
   ReferenceReadRuntimeProbe.afterReply={p,kind,status->
    if(kind=="parent"&&parentRepo.current(p)&&parentRepo.state.value.screen==Screen.COMMENT_EDITOR&&parentRepo.state.value.id==commentId){
     record(events,"real-parent-held-before-leave",parentRepo);parent.response(p,status)
    }
   }
   Status1023Ui.nav(s,r,"comment-row-$commentId",Screen.COMMENT_EDITOR)
   val oldPage=parent.reached();assertEquals(200,parent.status)
   Status1023Ui.nav(s,r,"nav-stories",Screen.STORIES)
   val destination=r.state.value.stamp!!.nonce;val notice=r.state.value.notice
   assertFalse(r.current(oldPage));assertNull(r.state.value.entry)
   record(events,"ordinary-page-leave-before-release",r);parent.open()
   withTimeout(10000){parent.finished.await()};delay(400);D14UiFixture.instrumentation.waitForIdleSync()
   assertEquals(destination,r.state.value.stamp!!.nonce);assertEquals(Screen.STORIES,r.state.value.screen)
   assertNull("late parent cannot populate destination entry",r.state.value.entry)
   assertEquals(notice,r.state.value.notice);assertNotNull(D14UiFixture.find("stories-list"))
   assertNull(D14UiFixture.find("comment-parent-status"));record(events,"late-parent-discarded",r)
   D14UiFixture.screenshot("status-order-04-late-parent-discarded")

   val catalogRepo=r
   ReferenceReadRuntimeProbe.afterReply=null
   Status1023Ui.notes(s,r,noteId)
   D14UiFixture.waitUntil("catalog available to note editor",20){r.state.value.catalogs!=null&&r.state.value.catalogPhase=="READY"}
   val oldAccountPage=checkNotNull(r.state.value.stamp)
   val oldObservation=r.engine.referenceCatalogs.observe(oldAccountPage.scope)
   assertNotNull(oldObservation.value.snapshot)
   assertNull(D14UiFixture.find("note-catalog-retry"))
   r=Status1023Ui.login(s,"peng")
   assertNotSame(catalogRepo,r);assertFalse(catalogRepo.current(oldAccountPage))
   assertEquals("peng",r.state.value.stamp!!.scope.accountKey);assertEquals(Screen.STORIES,r.state.value.screen)
   assertNull(r.state.value.entry)
   assertNull("previous observers must lose access to the catalog after logout",oldObservation.value.snapshot)
   assertNull("a stale scope cannot bind a catalog",r.engine.referenceCatalogs.observe(oldAccountPage.scope).value.snapshot)
   assertNotNull(D14UiFixture.find("stories-list"));assertNull(D14UiFixture.find("note-catalog-retry"))
   record(events,"previous-catalog-account-discarded",r);D14UiFixture.screenshot("status-order-05-late-account-discarded")
  }}finally{
   parent.open();ReferenceReadRuntimeProbe.afterReply=null
   C01Fixture.safe("status-order-late-response.json",JSONObject().put("controlledRealHttpResponses",true).put("events",events))
  }
 }
}
