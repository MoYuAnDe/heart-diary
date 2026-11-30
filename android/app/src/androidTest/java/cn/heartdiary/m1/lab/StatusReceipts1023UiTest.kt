package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Ordinary controls perform business actions. Repository/HTTP observations never write receipts. */
internal object Status1023Ui {
 fun click(s:ActivityScenario<MainActivity>,tag:String){FunctionalUi.hideIme(s);if(tag.startsWith("entry-row-"))card(tag)else D14UiFixture.click(tag);D14UiFixture.instrumentation.waitForIdleSync()}
 private fun card(tag:String){
  val action=android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id
  D14UiFixture.node(tag).performAction(action)
  var last="";var stable=0
  D14UiFixture.waitUntil("ordinary story card fully reachable $tag",25){
   val n=D14UiFixture.find(tag);val viewport=android.graphics.Rect();D14UiFixture.find("stories-list")?.getBoundsInScreen(viewport)
   val bounds=android.graphics.Rect();n?.getBoundsInScreen(bounds);val visible=android.graphics.Rect(bounds);visible.intersect(viewport)
   if(n==null||visible.height()<160){stable=0;D14UiFixture.find("stories-list")?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);false}
   else{stable=if(last==bounds.toShortString())stable+1 else 0;last=bounds.toShortString();stable>=3&&n.isVisibleToUser}
  }
  val n=checkNotNull(D14UiFixture.find(tag));assertTrue("actual visible story card click accepted",n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
 }
 fun ready(r:DiaryScreenModel,screen:Screen)=D14UiFixture.waitUntil("1023 ready $screen",40){r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy&&r.state.value.stamp?.let(r::current)==true}
 fun nav(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,screen:Screen){val nonce=r.state.value.stamp?.nonce;click(s,tag);D14UiFixture.waitUntil("1023 ordinary $tag",40){r.state.value.stamp?.nonce!=nonce&&r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 suspend fun login(s:ActivityScenario<MainActivity>,role:String):DiaryScreenModel {
  val e=LabEngine.get(C01Fixture.context)
  FunctionalUi.login(s,e,role);return D14UiFixture.navigator(s)
 }
 fun entry(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,id:String){
  Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Layout26Ui.clearAll(s,r)
  val row=r.state.value.rows.single{it.optString("id")==id};val query=row.optString("text").trim().take(24)
  if(query.isNotBlank())Core1025Ui.filter(s,r,query)else{
   val date=row.getString("date");Security1024Ui.click(s,"stories-filters");Security1024Ui.click(s,"stories-month");Security1024Ui.click(s,"month-${date.take(7)}");Security1024Ui.click(s,"filter-calendar-mode")
   if(D14UiFixture.find("calendar-pick-day")!=null)Security1024Ui.click(s,"calendar-pick-day")
   Security1024Ui.click(s,"calendar-$date");D14UiFixture.waitUntil("actual selected day",15){r.state.value.reading.day==date}
  }
  Security1024Ui.nav(s,r,"entry-row-$id",Screen.DETAIL);assertEquals(id,r.state.value.entry!!.getString("id"))
 }

 fun comments(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,entry:String,id:String){entry(s,r,entry);nav(s,r,"detail-comments",Screen.COMMENTS);nav(s,r,"comment-row-$id",Screen.COMMENT_EDITOR)}
 fun notes(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,id:String?=null){nav(s,r,"nav-stories",Screen.STORIES);nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"ours-notes",Screen.NOTES);click(s,"notes-refresh");D14UiFixture.waitUntil("notes refresh",40){!r.state.value.busy};if(id!=null){var count=0;while(r.state.value.rows.none{it.optString("id")==id}&&r.state.value.panel?.optString("nextCursor")?.let{it.isNotBlank()&&it!="null"}==true){check(count++<30);click(s,"notes-more");D14UiFixture.waitUntil("next notes",40){!r.state.value.busy}};nav(s,r,"note-row-$id",Screen.NOTE_EDITOR)}}
 fun bitmap(asset:String){val tag="thumbnail-ready-$asset";D14UiFixture.node(tag).performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.waitUntil("actual material displayed",40){D14UiFixture.find(tag)?.isVisibleToUser==true}}
 fun text(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,value:String){MonthlyMemoryUiInput.text(s,r,tag,value);D14UiFixture.waitUntil("1023 input durable",40){when(tag){"comment-text"->!r.comments.state.value.pending&&r.comments.state.value.text==value;"note-text"->!r.notes.state.value.pending&&r.notes.state.value.text==value;else->!r.state.value.formPending}}}
 suspend fun get(r:DiaryScreenModel,path:String):JSONObject {val e=r.engine;val a=checkNotNull(e.db.sessions().account(checkNotNull(e.state.value.accountKey)));val reply=e.api.call("GET",path,e.sessions.token(a));assertEquals("read-only HTTP $path",200,reply.status);return reply.body}
 fun sample()=JSONObject(File(C01Fixture.context.filesDir,"materials-1022-last-ui.json").readText())
}

class StatusReceipts1023UiTest {
 @Test fun freshCommentDetailConfirmsActualRead():Unit=runBlocking {
  val parent="f74a80e5-b655-43cc-923b-cb5ae80013ed";val text="1023 新留言详情阅读 "+java.util.UUID.randomUUID().toString().take(8)
  D14UiFixture.launch().use{s->
   var r=Status1023Ui.login(s,"peng");Status1023Ui.entry(s,r,parent);Status1023Ui.nav(s,r,"detail-comments",Screen.COMMENTS);Status1023Ui.nav(s,r,"comment-new",Screen.COMMENT_EDITOR);val id=r.comments.state.value.id
   Status1023Ui.text(s,r,"comment-text",text);Status1023Ui.click(s,"comment-save");D14UiFixture.waitUntil("fresh comment saved",40){r.comments.state.value.phase=="SAVED"}
   val before=Status1023Ui.get(r,"/api/v2/read-receipts").getJSONArray("readReceipts");assertFalse((0 until before.length()).any{before.getJSONObject(it).optString("contentId")==id})
   r=Status1023Ui.login(s,"ping");if(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("delayParent")=="true"){C01Fixture.safe("status-delay-ready.json",JSONObject().put("parentId",parent));C01Fixture.waitFor("status-delay-active")};Status1023Ui.comments(s,r,parent,id);D14UiFixture.waitUntil("actual parent reply",40){r.state.value.entry?.optString("id")==parent};D14UiFixture.node("comment-full-text").performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);delay(1400)
   val p=r.state.value.stamp!!;val ledger=r.engine.readPageCache(p.scope,"notifications-ledger|${p.scope.datasetEpoch}|${p.scope.deviceId}")?.let(::JSONObject)?:JSONObject()
   val sent=ledger.keys().asSequence().map{ledger.getJSONObject(it)}.filter{it.optString("path")=="/api/v2/read-receipts"&&JSONObject(it.getString("envelope")).getJSONObject("payload").optJSONArray("items")?.let{a->(0 until a.length()).any{a.getJSONObject(it).optString("contentId")==id}}==true}.toList()
   val detailSent=sent.any{c->val payload=JSONObject(c.getString("envelope")).getJSONObject("payload");val signature=java.util.UUID.nameUUIDFromBytes((p.nonce+"|/api/v2/read-receipts|"+payload.toString()).toByteArray()).toString();ledger.optJSONObject(signature)?.optBoolean("done")==true}
   D14UiFixture.screenshot("status-03-fresh-detail");val observation=JSONObject().put("commentId",id).put("parentId",parent).put("unreadBefore",true).put("anyClientReadOperation",sent.isNotEmpty()).put("detailReadOperationDone",detailSent).put("detailParentLoaded",true)
   r=Status1023Ui.login(s,"peng");val rows=Status1023Ui.get(r,"/api/v2/read-receipts").getJSONArray("readReceipts");val found=(0 until rows.length()).map{rows.getJSONObject(it)}.filter{it.optString("contentId")==id}
   observation.put("authorServerReceipts",JSONArray(found));C01Fixture.safe("status-receipts-fresh-detail.json",observation)
   assertTrue("fresh visible detail must deliver its own version-bound read, independent of list",detailSent);assertTrue("author service must confirm actual partner read",found.any{it.optString("readerRole")=="ping"&&it.optLong("contentRevision")==1L})
  }
 }
 @Test fun settledReferencesDoNotKeepStaleFailureLabels():Unit=runBlocking {
  val entry="f74a80e5-b655-43cc-923b-cb5ae80013ed";val comment="b1861e5d-78e8-4fd9-8b96-4472db90455e";val note="note:peng:45bf9fb8-8be9-4704-a140-495781e9af84";val asset=Status1023Ui.sample().getString("assetId")
  val observations=JSONArray();val timeline=JSONArray()
  D14UiFixture.launch().use{s->
   val r=Status1023Ui.login(s,"ping")
   val watch=launch(Dispatchers.Default){r.state.collect{v->synchronized(timeline){timeline.put(JSONObject().put("atElapsedMs",android.os.SystemClock.elapsedRealtime()).put("page",v.screen.name).put("nonce",v.stamp?.nonce).put("account",v.stamp?.scope?.accountKey).put("epoch",v.stamp?.scope?.datasetEpoch).put("phase",v.phase).put("id",v.id).put("parentId",v.entry?.optString("id")).put("catalogLoaded",v.catalogs!=null).put("formId",r.comments.state.value.id))}}}
   try{
    Status1023Ui.comments(s,r,entry,comment);D14UiFixture.waitUntil("parent and catalog GET finished",40){r.state.value.entry?.optString("id")==entry&&r.state.value.catalogs!=null};Status1023Ui.bitmap(asset);delay(700)
    val body=D14UiFixture.visibleText("comment-editor");val staleParent=body.contains("原日记暂不可读");val staleCatalog=D14UiFixture.find("comment-catalog-retry")!=null
    observations.put(JSONObject().put("page","comment").put("parentGetSucceeded",true).put("catalogGetSucceeded",true).put("bitmapVisible",true).put("staleParentWarning",staleParent).put("staleCatalogRetry",staleCatalog));D14UiFixture.screenshot("status-01-comment-settled")
    Status1023Ui.notes(s,r,note);D14UiFixture.waitUntil("note catalog GET finished",40){r.state.value.catalogs!=null};Status1023Ui.bitmap(asset);delay(700)
    val staleNote=D14UiFixture.find("note-catalog-retry")!=null;observations.put(JSONObject().put("page","note").put("catalogGetSucceeded",true).put("bitmapVisible",true).put("staleCatalogRetry",staleNote));D14UiFixture.screenshot("status-02-note-settled")
    C01Fixture.safe("status-receipts-baseline.json",JSONObject().put("ordinaryReadsOnly",true).put("alreadyReadHistoricalSamples",true).put("observations",observations).put("timeline",timeline))
    assertFalse("readable parent must refresh without editing or reentering",staleParent);assertFalse("loaded comment catalog must not retain failure retry",staleCatalog);assertFalse("loaded note catalog must not retain failure retry",staleNote)
   }finally{watch.cancelAndJoin();C01Fixture.safe("status-receipts-timeline.json",JSONObject().put("observations",observations).put("timeline",timeline))}
  }
 }
}
