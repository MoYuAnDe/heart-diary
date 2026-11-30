package cn.heartdiary.m1.lab

import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Existing UIAutomation + real isolated service, no injected page state. */
class Native1028UiTest {
 @Test fun compactMenusAndHistory():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.open(s,r,Layout26Ui.demo().getString("nine"))
   assertTrue("named per-entry action replaces one-step refresh",D14UiFixture.find("detail-actions")?.isVisibleToUser==true)
   Security1024Ui.click(s,"detail-actions");D14UiFixture.waitUntil("per-entry actions visible",15){D14UiFixture.find("entry-history")!=null};assertTrue(D14UiFixture.visibleText("entry-history").contains("修改历史"));assertNotNull(D14UiFixture.find("entry-refresh"));assertNull(r.viewer.value)
   D14UiFixture.screenshot("1028-entry-actions");FunctionalUi.textButton("关闭")
   Security1024Ui.click(s,"account-menu");D14UiFixture.waitUntil("global actions visible",15){D14UiFixture.find("nav-pending")!=null};assertNotNull(D14UiFixture.find("nav-ours"));assertNull(D14UiFixture.find("entry-history"));assertNull(D14UiFixture.find("entry-delete"));assertNull(D14UiFixture.find("core-refresh"));assertNull(D14UiFixture.find("logout"));assertNull(r.viewer.value)
   D14UiFixture.screenshot("1028-core-more");FunctionalUi.textButton("关闭")
   Security1024Ui.click(s,"detail-actions");Security1024Ui.nav(s,r,"entry-history",Screen.HISTORY);D14UiFixture.screenshot("1028-modification-history");Security1024Ui.nav(s,r,"page-back",Screen.DETAIL)
   val entryId=r.state.value.id;Security1024Ui.nav(s,r,"detail-edit",Screen.EDITOR);assertNotNull(r.state.value.editor);Security1024Ui.nav(s,r,"page-back",Screen.DETAIL);assertEquals(entryId,r.state.value.id)
   if(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.fontScale<=1.15f){
    Security1024Ui.click(s,"detail-actions");Security1024Ui.click(s,"entry-delete");D14UiFixture.waitUntil("existing delete confirmation visible",20){D14UiFixture.find("change-confirm")!=null};D14UiFixture.screenshot("1028-delete-confirmation-not-executed");FunctionalUi.textButton("取消");assertEquals(entryId,r.state.value.id)
   }
   C01Fixture.safe("1028-menu-result.json",JSONObject().put("passed",true).put("viewerMisopen",false).put("actualHistoryRoute",true).put("editReturnSameEntry",true).put("deleteWasNotExecuted",true))
  }
 }
 @Test fun unchangedSearchCancelRestoresListOffset():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.clearAll(s,r)
   assertTrue(D14UiFixture.node("stories-list").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD));D14UiFixture.waitUntil("source offset captured",15){r.state.value.scroll>0};var previous=-1;var stable=0;D14UiFixture.waitUntil("source scroll animation settled before capture",15){val now=r.state.value.scroll;stable=if(now==previous)stable+1 else 0;previous=now;stable>=4};val offset=r.state.value.scroll
   Security1024Ui.click(s,"story-search");D14UiFixture.text("story-filter",Layout26Ui.demo().getString("query"));FunctionalUi.hideIme(s);Security1024Ui.click(s,"story-search-cancel")
   D14UiFixture.waitUntil("cancel exits search",15){!r.state.value.searchOpen};assertEquals("unchanged filters restore pre-search source position",offset,r.state.value.scroll)
   C01Fixture.safe("1028-unchanged-search-result.json",JSONObject().put("passed",true).put("sourceOffset",offset).put("returnedOffset",r.state.value.scroll))
  }
 }
 @Test fun searchLatestFiltersAndTwoClickCalendar():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.clearAll(s,r);val d=Layout26Ui.demo();val month=d.getString("month")
   Security1024Ui.click(s,"story-search");D14UiFixture.text("story-filter",d.getString("query"));FunctionalUi.hideIme(s)
   Security1024Ui.click(s,"stories-filters");Security1024Ui.click(s,"stories-month");Security1024Ui.click(s,"month-$month");Security1024Ui.click(s,"stories-favorites")
   assertNotNull("ordinary conditions stay open",D14UiFixture.find("stories-filters-close"));assertTrue(r.state.value.reading.favoritesOnly);assertEquals(month,r.state.value.reading.month)
   Security1024Ui.click(s,"stories-filters-close");assertEquals(d.getString("query"),r.state.value.filter)
   Security1024Ui.click(s,"story-search-clear");assertTrue(r.state.value.searchOpen);assertNotNull(D14UiFixture.find("story-filter"));assertEquals("",r.state.value.filter)
   D14UiFixture.text("story-filter","1028 deliberately unmatched keyword");D14UiFixture.waitUntil("unmatched keyword and actual empty result rendered",15){r.state.value.filter=="1028 deliberately unmatched keyword"&&D14UiFixture.find("reading-empty")!=null};FunctionalUi.hideIme(s);assertNotNull(D14UiFixture.find("reading-empty"))
   Security1024Ui.click(s,"story-search-cancel");assertFalse(r.state.value.searchOpen);assertEquals(month,r.state.value.reading.month);assertTrue(r.state.value.reading.favoritesOnly);assertEquals(0,r.state.value.scroll)
   D14UiFixture.screenshot("1028-cancel-latest-filters")
   Security1024Ui.click(s,"stories-filters");Security1024Ui.click(s,"filter-calendar-mode");D14UiFixture.waitUntil("exactly second click enters calendar with no panel",15){r.state.value.reading.calendar&&D14UiFixture.find("stories-filters-close")==null};assertTrue(r.state.value.reading.favoritesOnly)
   D14UiFixture.screenshot("1028-two-click-calendar-list")
   Security1024Ui.click(s,"stories-filters");Security1024Ui.click(s,"filter-list-mode");assertNull(D14UiFixture.find("stories-filters-close"))
   Security1024Ui.click(s,"story-search");D14UiFixture.text("story-filter",d.getString("query"));D14PhysicalInput.tap(s,"stories-filters");D14UiFixture.waitUntil("calendar option visible after first tap",15){D14UiFixture.find("filter-calendar-mode")!=null}
   D14PhysicalInput.tap(s,"filter-calendar-mode");D14UiFixture.waitUntil("search second click exits and enters calendar",15){r.state.value.reading.calendar&&!r.state.value.searchOpen&&r.state.value.filter.isBlank()&&D14UiFixture.find("stories-filters-close")==null};assertTrue(r.state.value.reading.favoritesOnly);assertEquals(month,r.state.value.reading.month)
   D14UiFixture.screenshot("1028-two-click-calendar-search");Layout26Ui.clearAll(s,r)
   val row=r.state.value.rows.single{it.getString("id")==d.getString("nine")};Layout26Ui.search(s,r,row.getString("text").take(18),hide=false);D14UiFixture.screenshot("1028-real-search-keyboard");FunctionalUi.hideIme(s)
   val keyword=r.state.value.filter;val reading=r.state.value.reading;Security1024Ui.nav(s,r,"entry-row-"+d.getString("nine"),Screen.DETAIL);Security1024Ui.nav(s,r,"page-back",Screen.STORIES);assertTrue(r.state.value.searchOpen);assertEquals(keyword,r.state.value.filter);assertEquals(reading,r.state.value.reading)
   C01Fixture.safe("1028-search-calendar-result.json",JSONObject().put("passed",true).put("listCalendarClicks",2).put("searchCalendarClicks",2).put("latestMonth",month).put("emptyResultPreserved",true).put("actualKeyboard",true).put("searchDetailReturn",true))
  }
 }
 @Test fun nativePortraitSourcesAndWarmOriginals():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val d=Layout26Ui.demo();Layout26Ui.home(s,r);D14UiFixture.waitUntil("home content",25){D14UiFixture.find("home-write")!=null}
   D14UiFixture.screenshot("1028-native-home");val entries=r.state.value.panel!!.getJSONArray("entries");assertTrue(entries.length()>0);val homeId=entries.getJSONObject(0).getString("id");D14UiFixture.node("home-entry-$homeId").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.instrumentation.waitForIdleSync();D14UiFixture.screenshot("1028-home-story-before-open");val homeOffset=r.state.value.scroll
   Security1024Ui.nav(s,r,"home-entry-$homeId",Screen.DETAIL);Security1024Ui.nav(s,r,"page-back",Screen.HOME);assertEquals(homeOffset,r.state.value.scroll)
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Layout26Ui.clearAll(s,r);D14UiFixture.screenshot("1028-native-stories")
   for(key in listOf("one","three","nine")){
    Layout26Ui.open(s,r,d.getString(key));val id=r.state.value.id;val photos=r.state.value.entry!!.getJSONArray("photos");val indices=if(key=="nine")listOf(0,photos.length()-1)else (0 until photos.length()).toList()
    for(i in indices){val asset=photos.getJSONObject(i).getString("assetId");Polish27Ui.photoReady(i,asset);D14UiFixture.screenshot("1028-$key-detail-$i-complete");val offset=r.state.value.scroll;Layout26Ui.photo(s,i);D14UiFixture.waitUntil("actual original verified",40){r.viewer.value?.state?.value?.phase=="ORIGINAL"};Polish27Ui.originalReady(s,r)
     assertEquals(id,r.state.value.id);assertEquals(photos.length(),r.viewer.value!!.photos.size);D14UiFixture.screenshot("1028-$key-original-$i-complete");Security1024Ui.click(s,"viewer-close");assertEquals(id,r.state.value.id);assertEquals(offset,r.state.value.scroll)
    }
    Security1024Ui.click(s,"detail-actions");assertNull(r.viewer.value);D14UiFixture.screenshot("1028-$key-actions");FunctionalUi.textButton("关闭");Security1024Ui.nav(s,r,"page-back",Screen.STORIES);assertTrue(r.state.value.searchOpen)
   }
   C01Fixture.safe("1028-native-portrait-result.json",JSONObject().put("passed",true).put("homeSourceReturn",true).put("oneThreeNine",true).put("actualOriginalDrawWait",true).put("rotation","removed by user"))
  }
 }

 @Test fun upgradeProtectedRepresentativeSnapshot():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("saved authentication opens without entering credentials",40){r.state.value.phase=="READY"};val role=checkNotNull(r.engine.state.value.accountKey);val a=r.engine.db.sessions().account(role)!!
   if(r.state.value.screen!=Screen.HOME)Layout26Ui.home(s,r)
   val draft=r.state.value.homeDrafts.firstOrNull{it.optInt("photos")>0&&it.optString("text").isNotBlank()}?:error("NEED_EXISTING_REPRESENTATIVE_TEXT_PHOTO_DRAFT")
   Security1024Ui.nav(s,r,"nav-drafts",Screen.DRAFTS);Security1024Ui.nav(s,r,"entry-row-"+draft.getString("id"),Screen.EDITOR);val present=r.state.value.editor!!
   fun hash(v:String)=java.security.MessageDigest.getInstance("SHA-256").digest(v.toByteArray()).joinToString(""){"%02x".format(it)}
   C01Fixture.safe("1028-upgrade-protected.json",JSONObject().put("account",role).put("deviceId",a.deviceId).put("epoch",a.datasetEpoch).put("wrappedKeySha256",hash(a.wrappedKey)).put("draftId",present.row.draftId).put("draftRevision",present.row.localRevision).put("textSha256",hash(present.fields.getString("text"))).put("photos",org.json.JSONArray(present.photos.map{it.local.sha256})).put("originalOperation",present.operation?.operationId).put("credentialsReentered",false))
  }
 }
 @Test fun ourAccountHandoffAndAdminAuthorization():Unit=runBlocking {
  val results=org.json.JSONArray()
  for(role in listOf("peng","ping","admin"))D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,role);Security1024Ui.nav(s,r,"nav-ours",Screen.OURS);assertNotNull(D14UiFixture.find("logout"));assertNull(D14UiFixture.find("ours-account-security"));assertNotNull(D14UiFixture.find("ours-comment-drafts"));assertEquals(role!="admin",D14UiFixture.find("ours-notifications")!=null)
   val row=JSONObject().put("role",role).put("logoutReachable",true).put("notifications",role!="admin").put("security",false)
   if(role=="admin"){
    for(tag in listOf("ours-catalogs","ours-questions","ours-account-admin"))assertNotNull(D14UiFixture.node(tag))
    Security1024Ui.nav(s,r,"ours-suggestions",Screen.SUGGESTIONS);val suggestion=r.state.value.rows.firstOrNull()?:error("NO_EXISTING_SYNTHETIC_SUGGESTION");val id=suggestion.getString("id");Security1024Ui.nav(s,r,"suggestion-row-$id",Screen.SUGGESTION_EDITOR);val form=r.suggestions.state.value;assertNotNull(form.remote);assertEquals(form.remote!!.getBoolean("canChangeStatus"),form.canChangeStatus);val visible=D14UiFixture.find("suggestion-status-idea")!=null;assertEquals("UI follows actual returned authority",form.canChangeStatus,visible);row.put("suggestionId",id).put("canChangeStatus",form.canChangeStatus).put("maintenanceControl",visible);D14UiFixture.screenshot("1028-admin-suggestion-actual-authority")
   }
   results.put(row);C01Fixture.safe("1028-role-handoff.json",JSONObject().put("roles",results).put("passed",true))
  }
 }

 @Test fun clearThenCancelRestoresRenderedPosition():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.clearAll(s,r)
   assertTrue(D14UiFixture.node("stories-list").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD));D14UiFixture.waitUntil("source list scroll is saved",15){r.state.value.scroll>0};D14UiFixture.instrumentation.waitForIdleSync()
   val excerpt=Polish27Ui.walk(D14UiFixture.node("stories-list")){it.isVisibleToUser&&it.viewIdResourceName?.contains("story-excerpt-")==true}.first();val tag=excerpt.viewIdResourceName!!.substringAfterLast('/');val before=android.graphics.Rect();excerpt.getBoundsInScreen(before);val offset=r.state.value.scroll
   D14PhysicalInput.tap(s,"story-search");D14UiFixture.text("story-filter",Layout26Ui.demo().getString("query"));D14PhysicalInput.tap(s,"story-search-clear");D14UiFixture.waitUntil("empty query has actually recomposed",15){r.state.value.filter.isBlank()&&D14UiFixture.find("story-filter")?.text?.toString()==""};D14UiFixture.screenshot("1028-cleared-before-cancel");assertTrue(r.state.value.searchOpen);D14PhysicalInput.tap(s,"story-search-cancel");D14UiFixture.waitUntil("search and real IME closed",15){!r.state.value.searchOpen&&!Layout26Ui.ime(s)};D14UiFixture.instrumentation.waitForIdleSync()
   val after=android.graphics.Rect();D14UiFixture.node(tag).getBoundsInScreen(after);C01Fixture.safe("1028-rendered-return.json",JSONObject().put("sourceOffset",offset).put("repositoryOffset",r.state.value.scroll).put("tag",tag).put("before",before.toShortString()).put("after",after.toShortString()).put("sameRenderedY",before.top==after.top));D14UiFixture.screenshot("1028-clear-cancel-rendered-position")
   assertEquals("rendered excerpt must restore its actual source Y after clear then cancel",before.top,after.top);assertEquals(offset,r.state.value.scroll)
  }
 }

 @Test fun homeContinueSurvivesOurLogoutAndPlainListReturns():Unit=runBlocking {
  fun freshSettledBounds(tag:String):android.graphics.Rect {
   var previous:android.graphics.Rect?=null;var stable=0;var answer=android.graphics.Rect()
   D14UiFixture.waitUntil("actual refreshed accessibility geometry settled: $tag",20){D14UiFixture.instrumentation.uiAutomation.clearCache();val node=D14UiFixture.find(tag);val bounds=android.graphics.Rect();node?.getBoundsInScreen(bounds);stable=if(node!=null&&bounds==previous)stable+1 else 0;previous=android.graphics.Rect(bounds);answer=bounds;stable>=4};return answer
  }
  D14UiFixture.launch().use{s->var r=Security1024Ui.login(s,"peng");Layout26Ui.home(s,r)
   val countDiagnostic=JSONObject().put("scopeCurrent",r.current(r.state.value.stamp!!));try{val stamp=r.state.value.stamp!!;val ids=r.engine.pageOperations(stamp.scope).filter{it.state!="PENDING"}.map{it.draftId}.toMutableSet();ids.addAll(r.engine.pageReviewDraftIds(stamp.scope));countDiagnostic.put("metadataReviewCount",ids.size).put("metadataOperationCount",r.pendingChanges(stamp,forCurrentEntry=false).size)}catch(error:Exception){countDiagnostic.put("errorClass",error.javaClass.simpleName).put("error",error.message)};countDiagnostic.put("buttonDescription",D14UiFixture.find("core-pending-inline")?.contentDescription);C01Fixture.safe("1028-count-diagnostic.json",countDiagnostic)
   D14UiFixture.waitUntil("real metadata counts finished without clearing pending",30){D14UiFixture.find("core-pending-inline")!=null&&!D14UiFixture.visibleText("core-pending-inline").contains("待读取")}
   val pending=D14UiFixture.visibleText("core-pending-inline");D14UiFixture.screenshot("1028-home-real-pending-counts");D14PhysicalInput.tap(s,"core-pending-inline");D14UiFixture.waitUntil("two distinct pending groups visible",15){D14UiFixture.find("pending-changes-list")!=null};D14UiFixture.screenshot("1028-real-pending-groups");FunctionalUi.textButton("关闭")
   Security1024Ui.nav(s,r,"home-continue",Screen.EDITOR);val before=r.state.value.editor!!;val id=r.state.value.id!!;val text=before.fields.getString("text");val photos=before.photos.map{it.local.sha256};assertTrue(photos.isNotEmpty());assertNull(before.operation)
   Layout26Ui.ours(s,r);D14PhysicalInput.tap(s,"logout");Security1024Ui.loggedOut(r.engine);r=Security1024Ui.login(s,"peng");Layout26Ui.home(s,r);Security1024Ui.nav(s,r,"home-continue",Screen.EDITOR)
   assertEquals(id,r.state.value.id);assertEquals(text,r.state.value.editor!!.fields.getString("text"));assertEquals(photos,r.state.value.editor!!.photos.map{it.local.sha256});assertEquals(before.row.localRevision,r.state.value.editor!!.row.localRevision);assertNull(r.state.value.editor!!.operation);D14UiFixture.screenshot("1028-home-continue-after-our-logout")
   Security1024Ui.nav(s,r,"page-back",Screen.HOME);Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Layout26Ui.clearAll(s,r);val entry=Layout26Ui.demo().getString("nine");D14UiFixture.waitUntil("source reference catalog loaded before measuring",30){r.state.value.catalogPhase=="READY"};D14UiFixture.node("entry-row-$entry").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);Polish27Ui.ready("entry-row-$entry")
   var previous=-1;var stable=0;D14UiFixture.waitUntil("ordinary list source scroll settled",15){val now=r.state.value.scroll;stable=if(now==previous)stable+1 else 0;previous=now;stable>=4};val bounds=freshSettledBounds("story-excerpt-$entry");val offset=r.state.value.scroll;val filters=r.state.value.reading;D14UiFixture.screenshot("1028-plain-list-source-loaded")
   val visibleCard=D14UiFixture.node("entry-row-$entry");assertTrue(visibleCard.isVisibleToUser);assertTrue("ordinary click without a second automatic scroll",visibleCard.performAction(AccessibilityNodeInfo.ACTION_CLICK));D14UiFixture.waitUntil("clicked ordinary list card opens detail",25){r.state.value.screen==Screen.DETAIL&&r.state.value.phase=="READY"};Security1024Ui.nav(s,r,"page-back",Screen.STORIES);val firstReturnCatalogPhase=r.state.value.catalogPhase;D14UiFixture.waitUntil("returned reference catalog loaded before measuring",30){r.state.value.catalogPhase=="READY"};Polish27Ui.ready("entry-row-$entry");val returned=freshSettledBounds("story-excerpt-$entry");D14UiFixture.screenshot("1028-plain-list-return-loaded");C01Fixture.safe("1028-plain-list-measurement.json",JSONObject().put("freshAccessibilityCache",true).put("firstReturnCatalogPhase",firstReturnCatalogPhase).put("measuredCatalogPhase",r.state.value.catalogPhase).put("sourceOffset",offset).put("returnedOffset",r.state.value.scroll).put("sourceY",bounds.top).put("returnedY",returned.top));assertFalse(r.state.value.searchOpen);assertEquals(filters,r.state.value.reading);assertEquals(offset,r.state.value.scroll);assertEquals(bounds.top,returned.top);D14UiFixture.screenshot("1028-plain-list-source-return")
   C01Fixture.safe("1028-draft-logout-list-result.json",JSONObject().put("passed",true).put("draftId",id).put("sameTextAndPhotos",true).put("sameRevision",true).put("automaticallySubmitted",false).put("pending",pending).put("listOffset",offset).put("beforeY",bounds.top).put("afterY",returned.top))
  }
 }

}
