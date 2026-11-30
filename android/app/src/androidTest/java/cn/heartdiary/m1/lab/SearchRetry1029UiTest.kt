package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real UI paths, existing synthetic service. Only the targeted HTTP GET is rejected. */
class SearchRetry1029UiTest {
 private data class Source(val id:String,val offset:Int,val bounds:Rect,val reading:StoryReading,val query:String)

 private suspend fun peng(s:ActivityScenario<MainActivity>):DiaryScreenModel {
  val e=LabEngine.get(C01Fixture.context)
  // Reuse the authenticated synthetic session; the search cases do not require
  // an unrelated logout/login before each navigation check.
  if(e.state.value.accountKey!="peng")return Security1024Ui.login(s,"peng")
  val r=D14UiFixture.navigator(s)
  D14UiFixture.waitUntil("existing peng session and restored page ready",35){
   r.state.value.phase=="READY"&&r.state.value.stamp?.let(r::current)==true
  }
  assertEquals("peng",r.state.value.stamp!!.scope.accountKey)
  return r
 }

 private fun snapshot(r:DiaryScreenModel)=r.state.value.let{s->JSONObject()
  .put("screen",s.screen).put("phase",s.phase).put("query",s.filter).put("searchOpen",s.searchOpen)
  .put("reading",StoryReadingPolicy.encode(s.reading)).put("scroll",s.scroll)
  .put("originScroll",s.searchOrigin?.scroll).put("originReading",s.searchOrigin?.reading?.let(StoryReadingPolicy::encode))
  .put("account",s.stamp?.scope?.accountKey).put("nonce",s.stamp?.nonce)}

 private fun bounds(tag:String):Rect {
  var prior:Rect?=null;var stable=0;var answer=Rect()
  D14UiFixture.waitUntil("fresh visible geometry settles: $tag",25){
   D14UiFixture.instrumentation.uiAutomation.clearCache()
   val node=D14UiFixture.find(tag);val b=Rect();node?.getBoundsInScreen(b)
   stable=if(node?.isVisibleToUser==true&&b.height()>0&&b==prior)stable+1 else 0
   prior=Rect(b);answer=b;stable>=5
  };return answer
 }

 private fun ready(r:DiaryScreenModel){
  D14UiFixture.waitUntil("actual entries and reference layout ready",35){r.state.value.phase=="READY"&&r.state.value.catalogPhase=="READY"}
  D14UiFixture.instrumentation.waitForIdleSync()
 }

 private fun tap(tag:String){
  // Fresh, settled native node; do not use the legacy helper's implicit
  // "open filters if month is missing" while the dialog window is appearing.
  bounds(tag)
  assertTrue("actual native UI click: $tag",D14UiFixture.find(tag)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
  D14UiFixture.instrumentation.waitForIdleSync()
 }

 private fun source(s:ActivityScenario<MainActivity>,r:DiaryScreenModel):Source {
  if(r.state.value.screen!=Screen.STORIES)Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES)
  if(r.state.value.searchOpen)tap("story-search-cancel")
  tap("stories-filters");tap("stories-clear-filters")
  D14UiFixture.waitUntil("default list conditions actually applied",15){r.state.value.reading==StoryReading()&&!r.state.value.searchOpen&&r.state.value.filter.isBlank()}
  ready(r)
  assertTrue("perform an actual source-list scroll",D14UiFixture.node("stories-list").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
  D14UiFixture.waitUntil("actual source scroll published",15){r.state.value.scroll>0}
  val id=Layout26Ui.demo().getString("nine")
  val row=r.state.value.rows.single{it.getString("id")==id}
  D14UiFixture.node("entry-row-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  Polish27Ui.ready("entry-row-$id")
  val b=bounds("story-excerpt-$id");val offset=r.state.value.scroll
  assertTrue("ordinary source must be scrolled",offset>0)
  D14UiFixture.screenshot("1029-01-list-source")
  C01Fixture.safe("1029-source.json",snapshot(r).put("entry",id).put("visibleExcerpt",row.getString("text").take(60)).put("bounds",b.toShortString()))
  return Source(id,offset,b,r.state.value.reading,row.getString("text").take(18))
 }

 private fun signal(stage:String){
  C01Fixture.safe("1029-$stage-ready.json",JSONObject().put("stage",stage).put("path","/api/v2/entries"))
  D14UiFixture.waitUntil("host targeted HTTP control acknowledged: $stage",25){C01Fixture.file("1029-$stage-active").exists()}
 }

 private fun searchDetail(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,from:Source,changed:Boolean){
  tap("story-search");D14UiFixture.text("story-filter",from.query);FunctionalUi.hideIme(s)
  D14UiFixture.waitUntil("keyword actually rendered",20){r.state.value.filter==from.query&&D14UiFixture.find("entry-row-${from.id}")?.isVisibleToUser==true}
  if(changed){
   val month=Layout26Ui.demo().getString("month")
   tap("stories-filters");tap("stories-month");tap("month-$month")
   // Dropdown dismissal briefly changes the active accessibility window. Keep
   // the same assertion, but observe the completed month change and outer panel.
   C01Fixture.safe("1029-month-selected.json",snapshot(r))
   D14UiFixture.screenshot("1029-month-filter-remains-open")
   D14UiFixture.waitUntil("month applied and outer filter remains open",15){
    D14UiFixture.instrumentation.uiAutomation.clearCache()
    r.state.value.reading.month==month&&D14UiFixture.find("stories-filters-close")!=null
   }
   assertNotNull(D14UiFixture.find("stories-filters-close"))
   tap("stories-filters-close")
   D14UiFixture.waitUntil("filter close keeps keyword and latest month",15){D14UiFixture.find("stories-filters-close")==null&&r.state.value.filter==from.query&&r.state.value.reading.month==month}
  }
  Security1024Ui.nav(s,r,"entry-row-${from.id}",Screen.DETAIL)
 }

 private fun retry(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,from:Source){
  signal("off")
  Security1024Ui.click(s,"page-back")
  D14UiFixture.waitUntil("actual search-result request failed",20){r.state.value.screen==Screen.STORIES&&r.state.value.phase=="NETWORK_ERROR"&&D14UiFixture.find("page-error")!=null}
  assertTrue(r.state.value.searchOpen);assertEquals(from.query,r.state.value.filter)
  assertNotNull("back itself still has source before retry",r.state.value.searchOrigin)
  C01Fixture.safe("1029-failed-read.json",snapshot(r));D14UiFixture.screenshot("1029-02-search-read-failed")
  signal("on")
  FunctionalUi.textButton("重试读取")
 }

 private fun verifyCancel(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,from:Source,changed:Boolean,clear:Boolean){
  ready(r);assertTrue(r.state.value.searchOpen);assertEquals(from.query,r.state.value.filter)
  C01Fixture.safe("1029-retried.json",snapshot(r));D14UiFixture.screenshot("1029-03-retry-success")
  if(clear){
   tap("story-search-clear")
   D14UiFixture.waitUntil("empty keyword recomposed but search remains",20){r.state.value.filter.isBlank()&&D14UiFixture.find("story-filter")?.text?.toString()==""}
   assertTrue(r.state.value.searchOpen);assertNotNull(D14UiFixture.find("story-filter"))
   D14UiFixture.screenshot("1029-cleared-search-kept");FunctionalUi.hideIme(s)
  }
  tap("story-search-cancel")
  D14UiFixture.waitUntil("cancel exits input and real keyboard",20){!r.state.value.searchOpen&&r.state.value.filter.isBlank()&&!Layout26Ui.ime(s)}
  ready(r)
  if(!changed){
   // Measure what is currently visible without node() auto-scrolling to the expected target.
   val actual=bounds("stories-list");D14UiFixture.instrumentation.uiAutomation.clearCache()
   val node=D14UiFixture.find("story-excerpt-${from.id}");val returned=Rect();node?.getBoundsInScreen(returned)
   val proof=snapshot(r).put("sourceOffset",from.offset).put("sourceBounds",from.bounds.toShortString())
    .put("returnedBounds",returned.toShortString()).put("entryVisible",node?.isVisibleToUser==true).put("viewport",actual.toShortString())
   C01Fixture.safe("1029-returned.json",proof);D14UiFixture.screenshot("1029-04-cancel-returned")
   assertEquals("unchanged filters must restore saved source offset",from.offset,r.state.value.scroll)
   assertTrue("same source excerpt is actually visible",node?.isVisibleToUser==true)
   assertEquals("stable actual source rectangle restored",from.bounds,returned)
   assertEquals(from.reading,r.state.value.reading)
  }else{
   val month=Layout26Ui.demo().getString("month")
   assertEquals(month,r.state.value.reading.month);assertFalse(r.state.value.reading.favoritesOnly)
   val first=r.state.value.rows.filter{it.optString("date").startsWith("$month-")}.sortedWith(compareByDescending<JSONObject>{it.optString("date")}.thenByDescending{it.optString("time")}).first().getString("id")
   val top=bounds("entry-row-$first");val viewport=bounds("stories-list")
   C01Fixture.safe("1029-returned.json",snapshot(r).put("expectedFirstEntry",first).put("firstBounds",top.toShortString()).put("viewport",viewport.toShortString()))
   D14UiFixture.screenshot("1029-04-latest-filter-top")
   assertEquals("changed filter must use new result top",0,r.state.value.scroll)
   assertTrue("first filtered card actually starts in the list viewport",top.top>=viewport.top&&top.top-viewport.top<80)
  }
  assertNull(r.state.value.searchOrigin)
  C01Fixture.safe("1029-result.json",JSONObject().put("passed",true).put("changed",changed).put("clearBeforeCancel",clear))
 }

 private fun flow(failure:Boolean,changed:Boolean=false,clear:Boolean=false):Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=peng(s)
   try{val from=source(s,r);searchDetail(s,r,from,changed)
    if(failure)retry(s,r,from)else Security1024Ui.nav(s,r,"page-back",Screen.STORIES)
    verifyCancel(s,r,from,changed,clear)
   }catch(error:Throwable){C01Fixture.safe("1029-attempt-failure.json",snapshot(r).put("message",error.message));D14UiFixture.screenshot("1029-attempt-failed");throw error}
  }
 }
 @Test fun failedReturnRetryCancelRestoresVisibleList()=flow(true)
 @Test fun changedMonthSurvivesFailedReturnRetryCancel()=flow(true,changed=true)
 @Test fun clearAfterFailedReturnRetryKeepsInputThenRestoresList()=flow(true,clear=true)
 @Test fun normalSearchDetailCancelStillRestoresVisibleList()=flow(false)

 private fun isolation(account:Boolean):Unit=runBlocking {
  val release=CompletableDeferred<Unit>();val received=CompletableDeferred<Pair<PageStamp,Job>>();var held=false
  try{D14UiFixture.launch().use{s->val r=peng(s);val from=source(s,r);searchDetail(s,r,from,false)
   // The final retry makes a real 200 request. Hold only its delivery at the existing debug boundary.
   ReferenceReadRuntimeProbe.afterReply={p,kind,status->if(!held&&kind=="core:/api/v2/entries"&&status==200){held=true;received.complete(p to currentCoroutineContext().job);release.await()}}
   retry(s,r,from);val (retryPage,retryJob)=withTimeout(20000){received.await()}
   assertTrue(r.current(retryPage));assertEquals("LOADING",r.state.value.phase)
   tap("story-search-cancel");Security1024Ui.nav(s,r,"nav-home",Screen.HOME)
   val next=if(account){
    Security1024Ui.nav(s,r,"nav-ours",Screen.OURS)
    D14UiFixture.node("logout").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    tap("logout");Security1024Ui.loggedOut(r.engine)
    D14UiFixture.waitUntil("actual login form replaces retired account",20){D14UiFixture.instrumentation.uiAutomation.clearCache();D14UiFixture.find("password")?.isVisibleToUser==true}
    Security1024Ui.login(s,"ping")
   }else r
   val destination=next.state.value;assertFalse(r.current(retryPage))
   var rejected=false
   try{r.go(retryPage,Screen.STORIES,filter=from.query,scroll=from.offset,push=false,reading=from.reading,searchOpen=true,searchOrigin=StorySearchOrigin(from.reading,from.offset))}catch(_:IllegalStateException){rejected=true}
   assertTrue("stale retry stamp rejected at normal navigation boundary",rejected)
   release.complete(Unit)
   withTimeout(15000){retryJob.join()}
   assertTrue("real retry action finished after held response release",retryJob.isCompleted)
   assertEquals(destination.stamp,next.state.value.stamp);assertEquals(destination.screen,next.state.value.screen)
   assertEquals(if(account)"ping"else"peng",next.engine.state.value.accountKey)
   assertNull(next.state.value.searchOrigin);assertFalse(next.state.value.searchOpen);assertEquals("",next.state.value.filter)
   if(account){assertNotSame(r,next);assertFalse(r.current(retryPage))}
   D14UiFixture.screenshot(if(account)"1029-stale-account-isolated"else"1029-stale-page-isolated")
   C01Fixture.safe("1029-isolation.json",JSONObject().put("passed",true).put("accountSwitch",account).put("actual200Held",true).put("staleGoRejected",rejected).put("destination",snapshot(next)))
  }}finally{release.complete(Unit);ReferenceReadRuntimeProbe.afterReply=null}
 }
 @Test fun retryResponseCannotRestoreOldPage()=isolation(false)
 @Test fun retryResponseCannotRestoreOldAccount()=isolation(true)
}
