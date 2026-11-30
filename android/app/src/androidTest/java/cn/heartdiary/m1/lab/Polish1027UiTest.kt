package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test

/** Ordinary controls and bounded observation of actual rendered images. No injected UI state. */
internal object Polish27Ui {
 fun root(anchor:String):AccessibilityNodeInfo=generateSequence(D14UiFixture.node(anchor)){it.parent}.last()
 fun walk(n:AccessibilityNodeInfo?,predicate:(AccessibilityNodeInfo)->Boolean):List<AccessibilityNodeInfo>{
  if(n==null)return emptyList();val out=mutableListOf<AccessibilityNodeInfo>();if(predicate(n))out.add(n)
  for(i in 0 until n.childCount)out.addAll(walk(n.getChild(i),predicate));return out
 }
 fun ready(parent:String,asset:String?=null){
  D14UiFixture.waitUntil("current visible bitmap, not placeholder: $parent/$asset",35){
   val node=D14UiFixture.find(parent);walk(node){n->n.isVisibleToUser&&n.viewIdResourceName?.contains("thumbnail-ready-")==true&&(asset==null||n.viewIdResourceName?.endsWith(asset)==true)}.any{n->val b=Rect();n.getBoundsInScreen(b);b.width()>0&&b.height()>0}
  }
 }
 fun fast(tag:String){val n=D14UiFixture.node(tag);assertTrue("ordinary accessible click $tag",n.performAction(AccessibilityNodeInfo.ACTION_CLICK))}
 fun photoReady(index:Int,asset:String){
  val tag="detail-photo-$index";D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  ready(tag,asset)
 }
 fun timing(start:Long)=((System.nanoTime()-start)/1_000_000.0)
 fun originalReady(s:ActivityScenario<MainActivity>,r:DiaryScreenModel):Rect {
  var bounds=Rect();var density=1f
  D14UiFixture.waitUntil("current original has actually drawn in its native viewport",35){var ready=false;s.onActivity{a->density=a.resources.displayMetrics.density;val view=r.viewer.value?.view;val rect=Rect();ready=view!=null&&view.lastDrawnVariant=="original"&&view.getGlobalVisibleRect(rect);if(ready)bounds=rect};ready}
  assertTrue("original viewport >=96dp",bounds.height()/density>=96);return bounds
 }
 fun beforeAfter(r:DiaryScreenModel)=JSONObject().put("screen",r.state.value.screen.name).put("entryId",r.state.value.id).put("pageNonce",r.state.value.stamp?.nonce).put("viewerPresent",r.viewer.value!=null).put("viewerIndex",r.viewer.value?.state?.value?.index)
}

class Polish1027UiTest {
 @Test fun alreadyAuthenticatedFreshActivityToReadableHome(){
  val start=System.nanoTime()
  D14UiFixture.launch().use{s->var repository:DiaryScreenModel?=null
   D14UiFixture.waitUntil("saved authenticated session opens actual home without login preparation",45){s.onActivity{repository=it.navigator};repository?.state?.value?.let{it.screen==Screen.HOME&&it.phase=="READY"&&D14UiFixture.find("home-write")?.isVisibleToUser==true}==true}
   val elapsed=Polish27Ui.timing(start);D14UiFixture.screenshot("polish-authenticated-start-home")
   C01Fixture.safe("polish-authenticated-start.json",JSONObject().put("passed",true).put("activityLaunchToReadableHomeMs",elapsed).put("loginPreparationIncluded",false).put("instrumentationProcessSetupIncluded",false).put("cacheCleared",false).put("definition","fresh process is established by host force-stop before this case; metric begins at real ActivityScenario launch, not instrumentation process creation"))
  }
 }

 @Test fun realPendingGroupsRemainReachableAboveSearchKeyboard():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.home(s,r);val p=r.state.value.stamp!!
   val operations=r.pendingChanges(p);val reviewIds=r.engine.pageOperations(p.scope).filter{it.state!="PENDING"}.map{it.draftId}.toMutableSet();reviewIds.addAll(r.engine.pageReviewDraftIds(p.scope));assertTrue("retained fixture has genuine pending or review records",operations.isNotEmpty()||reviewIds.isNotEmpty())
   D14UiFixture.waitUntil("one actual pending entry",20){D14UiFixture.find("core-pending-inline")?.isVisibleToUser==true};Polish27Ui.fast("core-pending-inline")
   D14UiFixture.waitUntil("separate real units, not combined total",20){val root=Polish27Ui.root("pending-changes-list");val texts=Polish27Ui.walk(root){it.text!=null}.map{it.text.toString()};"操作待确认 · ${operations.size} 项" in texts&&"内容待核对 · ${reviewIds.size} 份" in texts}
   D14UiFixture.screenshot("polish-pending-real-groups");FunctionalUi.textButton("关闭")
   assertEquals(operations.map{it.envelope},r.pendingChanges(r.state.value.stamp!!).map{it.envelope})
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Core1025Ui.all(s,r);Layout26Ui.search(s,r,Layout26Ui.demo().getString("query"),hide=false)
   D14UiFixture.waitUntil("real keyboard and pending entry",20){Layout26Ui.ime(s)&&D14UiFixture.find("stories-pending")?.isVisibleToUser==true}
   val bounds=Rect();D14UiFixture.node("stories-list").getBoundsInScreen(bounds);var density=1f;s.onActivity{density=it.resources.displayMetrics.density};assertTrue("search keeps >=96dp real results",bounds.height()/density>=96)
   assertEquals("更多与账户",D14UiFixture.node("account-menu").contentDescription?.toString());D14UiFixture.screenshot("polish-search-keyboard-and-pending")
   Polish27Ui.fast("stories-pending");Layout26Ui.visible("pending-changes-list");D14UiFixture.screenshot("polish-search-pending-groups");FunctionalUi.textButton("关闭")
   assertEquals(Layout26Ui.demo().getString("query"),r.state.value.filter)
   C01Fixture.safe("polish-pending-result.json",JSONObject().put("passed",true).put("operations",operations.size).put("reviewDrafts",reviewIds.size).put("unitsNotSummed",true).put("originalOperationsUnchanged",true).put("searchResultHeightDp",bounds.height()/density).put("talkBackActualTest",false))
  }
 }

 @Test fun compactAvatarFailureIsStableAndActuallyRetries():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.home(s,r)
   val profiles=r.state.value.panel!!.getJSONObject("couple").getJSONArray("profiles");val asset=profiles.getJSONObject(0).getString("avatarAssetId")
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Core1025Ui.signal("avatar-fail",JSONObject().put("path","/api/v1/media/$asset/thumb"))
   Security1024Ui.nav(s,r,"nav-home",Screen.HOME);val tag="thumbnail-retry-$asset";D14UiFixture.waitUntil("actual failed avatar has explicit retry",30){D14UiFixture.find(tag)?.isVisibleToUser==true}
   val box=Rect();D14UiFixture.node(tag).getBoundsInScreen(box);var density=1f;s.onActivity{density=it.resources.displayMetrics.density};assertTrue(box.width()/density>=48&&box.height()/density>=48)
   assertTrue(D14UiFixture.node(tag).contentDescription?.toString()?.contains("加载失败，点击重试")==true)
   assertFalse("no cramped multiline placeholder",Polish27Ui.walk(D14UiFixture.node(tag)){it.text?.toString()?.contains("照片加载中")==true}.isNotEmpty())
   D14UiFixture.screenshot("polish-avatar-real-http-failure");Security1024Ui.click(s,tag);Polish27Ui.ready("home-screen",asset)
   assertNull(D14UiFixture.find(tag));D14UiFixture.screenshot("polish-avatar-retry-bitmap-ready")
   C01Fixture.safe("polish-avatar-result.json",JSONObject().put("passed",true).put("assetId",asset).put("retryBounds",box.toShortString()).put("actualHttpFailureAndExplicitRetry",true));Core1025Ui.signal("avatar-done")
  }
 }

 @Test fun singleReadFailureMessageAndRecovery():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Core1025Ui.signal("off-home")
   Security1024Ui.click(s,"nav-home");D14UiFixture.waitUntil("actual offline first read",25){r.state.value.screen==Screen.HOME&&r.state.value.phase=="NETWORK_ERROR"}
   D14UiFixture.screenshot("polish-first-read-real-failure")
   val texts=Polish27Ui.walk(Polish27Ui.root("page-error")){it.text?.toString()=="暂时无法读取，请重试"}
   C01Fixture.safe("polish-read-message-count.json",JSONObject().put("exactVisibleReadMessages",texts.count{it.isVisibleToUser}).put("phase",r.state.value.phase))
   assertEquals("one primary read explanation, no duplicate repository notice",1,texts.count{it.isVisibleToUser})
   Core1025Ui.signal("on-home");FunctionalUi.textButton("重试读取")
   D14UiFixture.waitUntil("successful retry removes old read error",30){r.state.value.phase=="READY"&&D14UiFixture.find("page-error")==null}
   assertEquals(0,Polish27Ui.walk(Polish27Ui.root("home-write")){it.text?.toString()=="暂时无法读取，请重试"}.size)
   D14UiFixture.screenshot("polish-first-read-recovered");Core1025Ui.signal("done-home")
  }
 }

 @Test fun stableMoreHasOneActionName():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.home(s,r)
   val home=D14UiFixture.node("account-menu").contentDescription?.toString()
   D14UiFixture.screenshot("polish-menu-home")
   assertEquals("stable action independent of review count or role","更多与账户",home)
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES)
   assertEquals("更多与账户",D14UiFixture.node("account-menu").contentDescription?.toString())
   C01Fixture.safe("polish-stable-menu-result.json",JSONObject().put("passed",true))
  }
 }

 @Test fun loggedInReadMeasurementsAndMenuOriginalPath():Unit=runBlocking {
  D14UiFixture.launch().use{s->var r=Security1024Ui.login(s,"peng");val demo=Layout26Ui.demo();val results=JSONArray();val path=JSONArray()
   for(i in 0..2){
    Layout26Ui.home(s,r);D14UiFixture.waitUntil("home actual text",25){D14UiFixture.find("home-write")?.isVisibleToUser==true}
    val homeEntries=r.state.value.panel!!.getJSONArray("entries");if(homeEntries.length()>0&&homeEntries.getJSONObject(0).optJSONArray("photos")?.length()?.let{it>0}==true)Polish27Ui.ready("home-entry-"+homeEntries.getJSONObject(0).getString("id"))
    if(i==0)D14UiFixture.screenshot("polish-readable-home")
    var t=System.nanoTime();s.recreate();D14UiFixture.waitUntil("authenticated activity recreation to readable home",35){r=D14UiFixture.navigator(s);r.state.value.screen==Screen.HOME&&r.state.value.phase=="READY"&&D14UiFixture.find("home-write")?.isVisibleToUser==true};val launch=Polish27Ui.timing(t)
    t=System.nanoTime();Polish27Ui.fast("nav-stories");D14UiFixture.waitUntil("stories read",25){r.state.value.screen==Screen.STORIES&&r.state.value.phase=="READY"&&D14UiFixture.find("stories-list")!=null};val stories=Polish27Ui.timing(t)
    Core1025Ui.all(s,r);Layout26Ui.search(s,r,r.state.value.rows.single{it.getString("id")==demo.getString("one")}.getString("text").take(18))
    val card="entry-row-"+demo.getString("one");Polish27Ui.ready(card)
    t=System.nanoTime();Polish27Ui.fast(card);D14UiFixture.waitUntil("detail body actually readable",30){r.state.value.screen==Screen.DETAIL&&r.state.value.phase=="READY"&&D14UiFixture.find("detail-body")?.isVisibleToUser==true};val body=Polish27Ui.timing(t)
    val asset=r.state.value.entry!!.getJSONArray("photos").getJSONObject(0).getString("assetId")
    Polish27Ui.photoReady(0,asset);val thumb=Polish27Ui.timing(t)
    if(i==0)D14UiFixture.screenshot("polish-one-bitmap-complete")
    t=System.nanoTime();Polish27Ui.fast("detail-photo-0");D14UiFixture.waitUntil("current original verified and shown",40){r.viewer.value?.state?.value?.phase=="ORIGINAL"};val original=Polish27Ui.timing(t);Polish27Ui.originalReady(s,r);val originalDrawn=Polish27Ui.timing(t)
    assertEquals(demo.getString("one"),r.state.value.id)
    if(i==0)D14UiFixture.screenshot("polish-one-original-complete")
    Security1024Ui.click(s,"viewer-close");D14UiFixture.waitUntil("viewer closed",10){r.viewer.value==null}
    val event=JSONObject().put("sample",i).put("before",Polish27Ui.beforeAfter(r));D14PhysicalInput.tap(s,"account-menu")
    D14UiFixture.waitUntil("original more control opens menu without photo session",10){D14UiFixture.find("nav-stories")?.isVisibleToUser==true||r.viewer.value!=null}
    event.put("afterMenu",Polish27Ui.beforeAfter(r));path.put(event);C01Fixture.safe("polish-original-menu-path.json",JSONObject().put("samples",path))
    assertNull("f02674 original path must not open photo viewer",r.viewer.value);assertTrue(D14UiFixture.node("nav-stories").isVisibleToUser)
    val touch=D14PhysicalInput.tap(s,"nav-stories");event.put("storiesTouch",touch)
    D14UiFixture.waitUntil("menu navigation reaches exact stories",25){r.state.value.screen==Screen.STORIES&&r.state.value.phase=="READY"};assertNull(r.viewer.value)
    event.put("afterNavigation",Polish27Ui.beforeAfter(r))
    results.put(JSONObject().put("sample",i).put("authenticatedActivityRecreateHomeMs",launch).put("homeToStoriesMs",stories).put("detailBodyMs",body).put("detailThumbVisibleMs",thumb).put("clickToVerifiedOriginalMs",original).put("clickToActuallyDrawnOriginalMs",originalDrawn))
    C01Fixture.safe("polish-read-measurements.json",JSONObject().put("samples",results).put("startDefinition","authenticated Activity recreation; process and media caches retained; NOT process cold start").put("loginAndFixturePreparationExcluded",true).put("dataRows",r.state.value.rows.size))
   }
   C01Fixture.safe("polish-original-menu-path.json",JSONObject().put("samples",path).put("boundedAttempts",3).put("unexpectedViewer",false).put("originalCause","not determined by absence of reproduction"))
  }
 }
}
