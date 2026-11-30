package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal object Layout26Ui {
 fun demo()=JSONObject(java.io.File(C01Fixture.context.filesDir,"layout-1026-demo.json").readText())
 fun ime(s:ActivityScenario<MainActivity>):Boolean {var v=false;s.onActivity{v=it.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true};return v}
 fun home(s:ActivityScenario<MainActivity>,r:DiaryScreenModel){if(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS))Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Security1024Ui.nav(s,r,"nav-home",Screen.HOME)}
 fun ours(s:ActivityScenario<MainActivity>,r:DiaryScreenModel){if(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS))Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Security1024Ui.nav(s,r,"nav-ours",Screen.OURS)}
 fun currentMonth(s:ActivityScenario<MainActivity>,r:DiaryScreenModel){
  if(r.state.value.screen!=Screen.STORIES)Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES)
  if(r.state.value.searchOpen)Security1024Ui.click(s,"story-search-cancel")
  Security1024Ui.click(s,"stories-month");Security1024Ui.click(s,"month-"+demo().getString("month"));Security1024Ui.click(s,"stories-filters-close");D14UiFixture.waitUntil("filter modal dismissed",15){D14UiFixture.find("stories-filters-close")==null}
  if(r.state.value.reading.favoritesOnly)Security1024Ui.click(s,"stories-favorites")
  if(r.state.value.reading.calendar)Security1024Ui.click(s,"stories-list-mode")
  D14UiFixture.waitUntil("actual current month",15){r.state.value.reading.month==demo().getString("month")&&!r.state.value.reading.calendar&&!r.state.value.reading.favoritesOnly}
 }
 fun search(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,q:String,hide:Boolean=true){Core1025Ui.filter(s,r,q,hide)}
 fun open(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,id:String){currentMonth(s,r);val text=r.state.value.rows.single{it.getString("id")==id}.optString("text");if(text.isNotBlank())search(s,r,text.take(18));Security1024Ui.nav(s,r,"entry-row-$id",Screen.DETAIL)}
 fun visible(tag:String):Rect {D14UiFixture.waitUntil("$tag rendered on first screen without scrolling",15){D14UiFixture.find(tag)?.isVisibleToUser==true};val n=D14UiFixture.find(tag);assertNotNull("$tag is actually on the first screen",n);val b=Rect();n!!.getBoundsInScreen(b);assertTrue("$tag has meaningful visible bounds",b.height()>20&&b.width()>20);return b}
 private val photoTouches=org.json.JSONArray()
 fun photo(s:ActivityScenario<MainActivity>,index:Int){
  val tag="detail-photo-$index";var hit:Rect?=null;var turns=0
  var prior:Rect?=null;var stable=0
  D14UiFixture.waitUntil("actual visible detail viewport settles before scrolling",15){val node=D14UiFixture.find("entry-detail");val b=Rect();node?.getBoundsInScreen(b);stable=if(node?.isVisibleToUser==true&&b.width()>=120&&b.height()>=120&&b==prior)stable+1 else 0;prior=Rect(b);stable>=3}
  D14UiFixture.instrumentation.waitForIdleSync()
  D14UiFixture.waitUntil("ordinary scroll reaches actual photo $index",25){
   val n=D14UiFixture.find(tag);val b=Rect();n?.getBoundsInScreen(b);val viewport=Rect();D14UiFixture.find("entry-detail")?.getBoundsInScreen(viewport);val visible=Rect(b);val intersects=visible.intersect(viewport)
   if(n?.isVisibleToUser==true&&intersects&&visible.height()>=120&&visible.width()>=120){hit=visible;true}else{check(turns++<12){"PHOTO_NOT_REACHABLE_IN_TWELVE_SCROLLS"};val parent=D14UiFixture.node("entry-detail");val accepted=parent.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);if(!accepted){C01Fixture.safe("layout-photo-scroll-refused.json",JSONObject().put("tag",tag).put("turns",turns).put("targetExists",n!=null).put("targetVisible",n?.isVisibleToUser).put("targetBounds",b.toShortString()).put("viewport",viewport.toShortString()).put("parentScrollable",parent.isScrollable).put("parentActions",parent.actionList.map{it.id}.toString()));D14UiFixture.screenshot("layout-photo-scroll-refused")};assertTrue("real detail scroll refused; see native geometry",accepted);D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(200);false}
  }
  // Scroll actions may return before the Compose fling settles. Do not reuse
  // coordinates from the first transient intersection after returning from comments.
  var settled:Rect?=null;var stablePhoto=0
  D14UiFixture.waitUntil("fresh visible photo bounds settle before physical tap",15){
   val n=D14UiFixture.find(tag);val b=Rect();n?.getBoundsInScreen(b);val viewport=Rect();D14UiFixture.find("entry-detail")?.getBoundsInScreen(viewport);val clipped=Rect(b)
   val visibleNow=n?.isVisibleToUser==true&&clipped.intersect(viewport)&&clipped.height()>=120&&clipped.width()>=120
   stablePhoto=if(visibleNow&&clipped==settled)stablePhoto+1 else 0;settled=if(visibleNow)Rect(clipped)else null
   if(stablePhoto>=3){hit=Rect(clipped);true}else false
  }
  val visible=checkNotNull(hit);photoTouches.put(JSONObject().put("tag",tag).put("actualVisibleBounds",visible.toShortString()).put("ordinaryScrollActions",turns).put("freshStableSamples",stablePhoto));C01Fixture.safe("layout-photo-touches.json",JSONObject().put("events",photoTouches))
  val t=android.os.SystemClock.uptimeMillis();for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)){val event=android.view.MotionEvent.obtain(t,android.os.SystemClock.uptimeMillis(),action,visible.exactCenterX(),visible.exactCenterY(),0).apply{source=android.view.InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(D14UiFixture.instrumentation.uiAutomation.injectInputEvent(event,true))}finally{event.recycle()}}
 }
 fun pickNatural(s:ActivityScenario<MainActivity>){
  val id="layout26-0";D13Fixture.control("grant:$id");Security1024Ui.click(s,"choose-image");val u=D14UiFixture.instrumentation.uiAutomation
  D14UiFixture.waitUntil("system document picker",30){u.rootInActiveWindow?.packageName?.toString()=="com.android.documentsui"}
  fun find(n:AccessibilityNodeInfo?,p:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo?{if(n==null)return null;if(p(n))return n;for(i in 0 until n.childCount)find(n.getChild(i),p)?.let{return it};return null}
  fun named(n:AccessibilityNodeInfo)=n.text?.toString()=="known-grid.$id"||n.contentDescription?.toString()?.startsWith("known-grid.$id,")==true
  if(find(u.rootInActiveWindow,::named)==null){find(u.rootInActiveWindow){it.contentDescription?.toString()?.let{v->v.contains("Show roots",true)||v.contains("显示根",true)}==true}?.performAction(AccessibilityNodeInfo.ACTION_CLICK);var root:AccessibilityNodeInfo?=null;D14UiFixture.waitUntil("synthetic source",25){root=find(u.rootInActiveWindow){it.text?.toString()=="M1 synthetic"};root!=null};assertTrue(root!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))}
  fun scroll(n:AccessibilityNodeInfo?):Boolean{if(n==null)return false;if(n.isScrollable&&n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))return true;for(i in 0 until n.childCount)if(scroll(n.getChild(i)))return true;return false}
  var row:AccessibilityNodeInfo?=null;D14UiFixture.waitUntil("generated natural PNG in real picker",25){row=find(u.rootInActiveWindow,::named);if(row!=null)true else{scroll(u.rootInActiveWindow);false}};assertTrue(row!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
 }
 fun clearAll(s:ActivityScenario<MainActivity>,r:DiaryScreenModel){Security1024Ui.click(s,"stories-filters");Security1024Ui.click(s,"stories-clear-filters");D14UiFixture.waitUntil("clear all documented conditions",15){r.state.value.filter.isBlank()&&!r.state.value.searchOpen&&r.state.value.reading==StoryReading()}}
}

class Layout1026JourneyUiTest {
 @Test fun refreshBeforeFirstContentCannotRemainLoadingOnFailure():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val id=D14UiFixture.remote(r.engine,"独立合成资料：核对首次读取尚未完成时的重试失败。");val reply=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();var seen=0
   ReferenceReadRuntimeProbe.afterReply={_,kind,status->if(kind=="core:/api/v2/entries/$id"){assertEquals(200,status);if(++seen==1){reply.complete(Unit);release.await()}else throw java.io.IOException("Controlled consumer failure after real HTTP; no fake business response")}}
   val start=r.state.value.stamp!!;val loading=launch(Dispatchers.Default){r.go(start,Screen.DETAIL,id)}
   try{withTimeout(15000){reply.await()};r.refreshPage(r.state.value.stamp!!);C01Fixture.safe("layout-initial-refresh-error-state.json",JSONObject().put("phase",r.state.value.phase).put("refreshFailed",r.state.value.refreshFailed).put("entryShown",r.state.value.entry!=null).put("controlledConsumerFailureAfterActual200",true));D14UiFixture.screenshot("layout-initial-refresh-failed");assertEquals("first read has no readable cache; failed newer refresh must stop loading","NETWORK_ERROR",r.state.value.phase);release.complete(Unit);loading.join();assertEquals("NETWORK_ERROR",r.state.value.phase);assertNull(r.state.value.entry);C01Fixture.safe("layout-initial-refresh-error-result.json",JSONObject().put("passed",true).put("oldInitialIgnored",true))}finally{release.complete(Unit);loading.join();ReferenceReadRuntimeProbe.afterReply=null}
  }
 }
 @Test fun unfavoriteReturnsToAccurateFilteredListAndSystemBack():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"ping");val d=Layout26Ui.demo();Layout26Ui.open(s,r,d.getString("nine"));if(!r.state.value.entry!!.getBoolean("favorite")){Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("favorite selected",30){!r.state.value.busy&&r.state.value.entry!!.getBoolean("favorite")}};Layout26Ui.currentMonth(s,r);Security1024Ui.click(s,"stories-favorites");Layout26Ui.search(s,r,d.getString("query"));Security1024Ui.nav(s,r,"entry-row-"+d.getString("nine"),Screen.DETAIL);Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("favorite removed",30){!r.state.value.busy&&!r.state.value.entry!!.getBoolean("favorite")};Security1024Ui.nav(s,r,"page-back",Screen.STORIES);assertTrue(r.state.value.reading.favoritesOnly);assertEquals(d.getString("query"),r.state.value.filter);assertNull(D14UiFixture.find("entry-row-"+d.getString("nine")));assertNotNull(D14UiFixture.find("reading-clear"));D14UiFixture.screenshot("layout-final-unfavorite-filtered-return");Security1024Ui.click(s,"story-search-cancel");assertTrue(r.state.value.reading.favoritesOnly);assertEquals(d.getString("month"),r.state.value.reading.month)
   Security1024Ui.click(s,"story-search");Layout26Ui.search(s,r,"等待写下的小事",hide=false);D14PhysicalInput.back();D14UiFixture.waitUntil("system first back hides IME",15){!Layout26Ui.ime(s)&&r.state.value.searchOpen};D14PhysicalInput.back();D14UiFixture.waitUntil("system second back cancels search preserving other filters",15){!r.state.value.searchOpen&&r.state.value.filter.isBlank()&&r.state.value.reading.favoritesOnly};Layout26Ui.clearAll(s,r);C01Fixture.safe("layout-filtered-return-result.json",JSONObject().put("passed",true).put("unfavoriteRemovedFromActualList",true).put("cancelKeepsMonthAndFavorite",true).put("twoStageSystemBack",true))
  }
 }
 @Test fun administratorUsesExistingSharedFavoritePermission():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"admin");Layout26Ui.open(s,r,Layout26Ui.demo().getString("three"));val before=JSONObject(r.state.value.entry!!.toString());assertNotNull(D14UiFixture.find("detail-edit"));for(i in 0..1){Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("admin precise favorite acknowledged",30){!r.state.value.busy&&r.state.value.entry!!.getBoolean("favorite")==if(i==0)!before.getBoolean("favorite")else before.getBoolean("favorite")}};for(k in listOf("text","photos","date","owner_role"))assertEquals(before.opt(k).toString(),r.state.value.entry!!.opt(k).toString());D14UiFixture.screenshot("layout-final-admin-favorite");C01Fixture.safe("layout-admin-result.json",JSONObject().put("passed",true).put("existingSharedFavoritePermission",true).put("ownerAndBodyKept",true))
  }
 }
 @Test fun openHomeForManualReview():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.currentMonth(s,r);Layout26Ui.home(s,r);D14UiFixture.waitUntil("live moods ready for handoff",20){r.moods.home.value.phase=="READY"};D14UiFixture.screenshot("layout-final-manual-home");C01Fixture.safe("layout-manual-ready.json",JSONObject().put("passed",true).put("automaticInputEndsAfterThisTest",true).put("screen","HOME").put("storyMonth",Layout26Ui.demo().getString("month")))
  }
 }
 @Test fun historicalPureStickerAndEmojiStayReadable():Unit=runBlocking {
  val old=JSONObject(java.io.File(C01Fixture.context.filesDir,"f0221e-materials-references-result.json").readText())
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Layout26Ui.clearAll(s,r)
   val id=old.getString("pureStickerEntryId");val row=r.state.value.rows.single{it.getString("id")==id};val date=row.getString("date")
   assertEquals("",row.getString("text"));assertEquals(old.getString("stickerId"),row.getString("stickerId"))
   Security1024Ui.click(s,"stories-month");Security1024Ui.click(s,"month-${date.take(7)}");Security1024Ui.click(s,"stories-calendar-mode")
   D14UiFixture.waitUntil("actual history calendar is rendered",15){D14UiFixture.find("calendar-pick-day")?.isVisibleToUser==true||D14UiFixture.find("calendar-$date")?.isVisibleToUser==true}
   if(D14UiFixture.find("calendar-pick-day")?.isVisibleToUser==true)Security1024Ui.click(s,"calendar-pick-day")
   Security1024Ui.click(s,"calendar-$date");D14UiFixture.waitUntil("history day selected",15){r.state.value.reading.day==date}
   Status1023Ui.nav(s,r,"entry-row-$id",Screen.DETAIL);D14UiFixture.waitUntil("history reference catalog ready",20){r.state.value.catalogPhase=="READY"};Status1023Ui.bitmap(old.getString("assetId"));Layout26Ui.visible("detail-comments")
   assertEquals("",r.state.value.entry!!.getString("text"));assertEquals(old.getString("stickerId"),r.state.value.entry!!.getString("stickerId"));assertEquals(0,r.state.value.entry!!.getJSONArray("photos").length());D14UiFixture.screenshot("layout-final-historical-pure-sticker")
   val selected=CatalogRules.rows(r.state.value.catalogs,"sticker").single{it.getString("id")==old.getString("stickerId")};val enabled=CatalogRules.enabled(selected)
   Security1024Ui.nav(s,r,"page-back",Screen.STORIES);assertEquals(date,r.state.value.reading.day);Layout26Ui.home(s,r);Security1024Ui.nav(s,r,"home-write",Screen.EDITOR)
   val emoji="🍵🌿";Status1023Ui.text(s,r,"editor-text",emoji);Security1024Ui.click(s,"submit");D14UiFixture.waitUntil("emoji-only diary acknowledged",30){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};Security1024Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);assertEquals(emoji,r.state.value.entry!!.getString("text"));Layout26Ui.visible("detail-body");Layout26Ui.visible("detail-comments");D14UiFixture.screenshot("layout-final-emoji-only")
   C01Fixture.safe("layout-pure-expression-result.json",JSONObject().put("passed",true).put("historicalId",id).put("stableStickerId",old.getString("stickerId")).put("historicalStickerCurrentlyEnabled",enabled).put("actualBitmapVisible",true).put("emojiSavedThroughOrdinaryControls",true).put("emojiEntryId",r.state.value.id));Layout26Ui.home(s,r)
  }
 }
 @Test fun extremeAspectOriginalsKeepIdentityAndZoom():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val p=r.state.value.stamp!!;val auth=r.engine.pageSession(p.scope);val http=cn.heartdiary.m1.lab.media.MediaHttp();val photos=org.json.JSONArray();val hashes=mutableListOf<String>();val id="layout26-aspects"
   for((i,size)in listOf(128 to 2048,2048 to 128).withIndex()){
    val bitmap=android.graphics.Bitmap.createBitmap(size.first,size.second,android.graphics.Bitmap.Config.ARGB_8888);val canvas=android.graphics.Canvas(bitmap);canvas.drawColor(if(i==0)android.graphics.Color.rgb(231,237,228)else android.graphics.Color.rgb(243,229,231));val paint=android.graphics.Paint().apply{color=android.graphics.Color.rgb(143,80,91)};for(n in 0..15)canvas.drawRect((size.first*n/16).toFloat(),(size.second*n/16).toFloat(),(size.first*(n+1)/16).toFloat(),(size.second*(n+1)/16).toFloat(),paint);val bytes=java.io.ByteArrayOutputStream().also{bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}.toByteArray();bitmap.recycle();val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)};hashes.add(hash);val file=C01Fixture.file("aspect-$i.png").apply{writeBytes(bytes)};val asset="layout26-aspect-$i";val identity=JSONObject().put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch);val upload=http.json("/api/v1/uploads",auth.token,JSONObject(identity.toString()).put("assetId",asset).put("sha256",hash).put("bytes",bytes.size).put("mime","image/png"));if(upload.getString("state") !in listOf("verified","received","published"))http.put(upload.getString("uploadId"),auth.token,p.scope,file){};http.json("/api/v1/uploads/${upload.getString("uploadId")}/complete",auth.token,identity);photos.put(JSONObject().put("attachmentId","$id-p$i").put("assetId",asset).put("sortOrder",i))
   }
   if(r.engine.api.call("GET","/api/v2/entries/$id",auth.token).status==404){val body=JSONObject().put("entryId",id).put("date",Layout26Ui.demo().getString("date")).put("time","11:40").put("text","长图与宽图的独立合成校验样本，用于核对原图范围与缩放。").put("why","").put("mood",JSONObject.NULL).put("moodOptionId",JSONObject.NULL).put("stickerId",JSONObject.NULL).put("favorite",false).put("memorial",false).put("photos",photos).put("expectedOrderRevision",0);val command=JSONObject().put("apiVersion",2).put("operationId",java.util.UUID.randomUUID()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",body);assertEquals(200,r.engine.api.call("PUT","/api/v2/entries/$id",auth.token,command.toString()).status)}
   C01Fixture.safe("layout-aspect-preparation.json",JSONObject().put("id",id).put("preparedThroughHttp",true).put("originalHashes",org.json.JSONArray(hashes)))
   Layout26Ui.currentMonth(s,r);Security1024Ui.click(s,"stories-filters");Security1024Ui.click(s,"stories-refresh");D14UiFixture.waitUntil("ordinary refresh finds the newly HTTP-prepared geometry record",25){!r.state.value.refreshing&&r.state.value.rows.any{it.getString("id")==id}}
   Layout26Ui.open(s,r,id);Layout26Ui.photo(s,0);D14UiFixture.waitUntil("extreme tall original",40){r.viewer.value?.state?.value?.phase=="ORIGINAL"};assertEquals(2,r.viewer.value!!.photos.size);assertEquals(hashes[0],r.viewer.value!!.state.value.originalHash);D14UiFixture.screenshot("layout-final-original-extreme-tall")
   val bounds=Rect();s.onActivity{assertTrue(r.viewer.value!!.view!!.getGlobalVisibleRect(bounds))};val time=android.os.SystemClock.uptimeMillis();for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)){val event=android.view.MotionEvent.obtain(time,android.os.SystemClock.uptimeMillis(),action,bounds.exactCenterX(),bounds.exactCenterY(),0).apply{source=android.view.InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(D14UiFixture.instrumentation.uiAutomation.injectInputEvent(event,true))}finally{event.recycle()}}
   D14UiFixture.waitUntil("existing original detail zoom",25){r.viewer.value?.state?.value?.phase=="DETAIL"};D14UiFixture.screenshot("layout-final-original-zoom");Security1024Ui.click(s,"viewer-photo-1");D14UiFixture.waitUntil("extreme wide current diary original",40){r.viewer.value?.state?.value?.let{it.phase=="ORIGINAL"&&it.index==1}==true};assertEquals(hashes[1],r.viewer.value!!.state.value.originalHash);D14UiFixture.screenshot("layout-final-original-extreme-wide");Security1024Ui.click(s,"viewer-close");assertEquals(id,r.state.value.id);C01Fixture.safe("layout-aspects-result.json",JSONObject().put("passed",true).put("id",id).put("sizes","128x2048;2048x128").put("preparation","code-created synthetic geometry PNGs uploaded by HTTP, not UI upload").put("ordinaryViewerAndZoom",true).put("originalHashes",org.json.JSONArray(hashes)))
  }
 }
 @Test fun expiredSessionClearsProtectedPageAndKeepsLocalIdentity():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val e=r.engine;Layout26Ui.open(s,r,Layout26Ui.demo().getString("one"));val a=e.db.sessions().account("peng")!!;val drafts=e.db.drafts().ids("peng").associateWith{e.db.drafts().get("peng",it)!!.contentCipher};e.invalidateRemoteSessionForTest(C01Fixture.password("peng"));Security1024Ui.click(s,"detail-actions");Security1024Ui.click(s,"entry-refresh");Security1024Ui.loggedOut(e);assertNull(D14UiFixture.find("detail-body"));assertNull(D14UiFixture.find("detail-photo-0"));D14UiFixture.screenshot("layout-final-auth-expired-no-body");val next=Security1024Ui.login(s,"peng");val b=e.db.sessions().account("peng")!!;assertEquals(a.deviceId,b.deviceId);assertEquals(a.wrappedKey,b.wrappedKey);assertEquals(a.datasetEpoch,b.datasetEpoch);for((id,cipher)in drafts)assertEquals(cipher,e.db.drafts().get("peng",id)!!.contentCipher);C01Fixture.safe("layout-auth-result.json",JSONObject().put("passed",true).put("actual401",true).put("protectedPageRemoved",true).put("draftsAndIdentityKept",true));Layout26Ui.home(s,next)
  }
 }
 @Test fun longNameUsesOrdinaryProfileAndKeepsHomeActions():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.ours(s,r);Security1024Ui.nav(s,r,"edit-profile-peng",Screen.PROFILE);MonthlyMemoryUiInput.text(s,r,"profile-name","慢慢收藏日常的小小心动");D14UiFixture.waitUntil("nickname locally durable",20){r.couple.state.value.name=="慢慢收藏日常的小小心动"};Security1024Ui.click(s,"profile-save");D14UiFixture.waitUntil("nickname acknowledged",30){r.couple.state.value.phase=="SAVED"};Layout26Ui.home(s,r);D14UiFixture.waitUntil("real home moods loaded",20){r.moods.home.value.phase=="READY"};Layout26Ui.visible("home-write");Layout26Ui.visible("home-names");D14UiFixture.screenshot("layout-final-long-nickname-home");Layout26Ui.ours(s,r);Security1024Ui.nav(s,r,"edit-profile-peng",Screen.PROFILE);MonthlyMemoryUiInput.text(s,r,"profile-name","小夏");Security1024Ui.click(s,"profile-save");D14UiFixture.waitUntil("demo nickname restored through UI",30){r.couple.state.value.phase=="SAVED"};C01Fixture.safe("layout-long-name-result.json",JSONObject().put("passed",true).put("ordinaryProfileControls",true).put("nameRestored",true))
  }
 }
 @Test fun initialReadCannotUndoNewerDeletion():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val e=r.engine;val auth=e.pageSession(r.state.value.stamp!!.scope);val id="layout26-race-"+java.util.UUID.randomUUID().toString()
   val fields=JSONObject().put("entryId",id).put("date",Layout26Ui.demo().getString("date")).put("time","13:00").put("text","这是一条独立的删除顺序合成资料。").put("why","").put("mood",JSONObject.NULL).put("moodOptionId",JSONObject.NULL).put("stickerId",JSONObject.NULL).put("favorite",false).put("memorial",false).put("photos",org.json.JSONArray()).put("expectedOrderRevision",0)
   fun command(payload:JSONObject,revision:Any)=JSONObject().put("operationId",java.util.UUID.randomUUID()).put("deviceId",auth.account.deviceId).put("datasetEpoch",auth.account.datasetEpoch).put("expectedRevision",revision).put("payload",payload)
   assertEquals(200,e.api.call("PUT","/api/v2/entries/$id",auth.token,command(fields,JSONObject.NULL).put("apiVersion",2).toString()).status)
   val reply=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();var held=false
   ReferenceReadRuntimeProbe.afterReply={_,kind,status->if(!held&&kind=="core:/api/v2/entries/$id"){assertEquals(200,status);held=true;reply.complete(Unit);release.await()}}
   val start=r.state.value.stamp!!;val loading=launch(Dispatchers.Default){r.go(start,Screen.DETAIL,id)}
   try{withTimeout(15000){reply.await()};val p=r.state.value.stamp!!;assertEquals(200,e.api.call("DELETE","/api/v1/entries/$id",auth.token,command(JSONObject().put("entryId",id),1).toString()).status);r.refreshPage(p);assertEquals("NOT_FOUND",r.state.value.phase);assertNull(r.state.value.entry);release.complete(Unit);loading.join();assertEquals("old initial200 cannot undo newer actual404","NOT_FOUND",r.state.value.phase);assertNull(r.state.value.entry);C01Fixture.safe("layout-initial-read-race.json",JSONObject().put("passed",true).put("actualHttp200ThenDeleteThen404",true).put("controlledPublicationOrder",true).put("id",id))}finally{release.complete(Unit);loading.join();ReferenceReadRuntimeProbe.afterReply=null}
  }
 }
 @Test fun favoriteLostResponseRetriesOriginalOnly():Unit=runBlocking {lostResponse(false)}
 @Test fun unsentFavoriteLostResponseRemainsReviewable():Unit=runBlocking {lostResponse(true)}
 private suspend fun lostResponse(unsent:Boolean){
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Security1024Ui.nav(s,r,"new-draft",Screen.EDITOR);val text="阳光落在窗边，今天也想留下一个小小的片段。";Status1023Ui.text(s,r,"editor-text",text);Security1024Ui.pickJpeg(s);D14UiFixture.waitUntil("photo durable",30){r.state.value.editor?.photos?.size==1&&!r.state.value.editor!!.pendingSelection&&!r.state.value.formPending};Security1024Ui.click(s,"submit");D14UiFixture.waitUntil("source diary acknowledged",45){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};Security1024Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);val id=r.state.value.id!!
   if(unsent){Security1024Ui.nav(s,r,"detail-edit",Screen.EDITOR);D14UiFixture.waitUntil("source reread",25){r.state.value.catalogs!=null};Status1023Ui.text(s,r,"editor-text","这句未提交的新想法仍留在本机。");Security1024Ui.nav(s,r,"page-back",Screen.DETAIL)}
   val local=r.engine.db.drafts().get("peng",id)!!;val before=JSONObject(r.state.value.entry!!.toString());Core1025Ui.signal("favorite-loss",JSONObject().put("path","/api/v2/entries/$id/favorite"))
   val button=D14UiFixture.node("detail-favorite");assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK));button.performAction(AccessibilityNodeInfo.ACTION_CLICK);D14UiFixture.waitUntil("real lost acknowledgment is not success",35){!r.state.value.busy&&r.state.value.notice.contains("尚未确认")};val frozen=r.pendingChanges(r.state.value.stamp!!).single{it.id==id&&it.method=="PATCH"};val operation=JSONObject(frozen.envelope).getString("operationId");D14UiFixture.screenshot("layout-final-favorite-unconfirmed")
   if(unsent)assertFalse("unconfirmed page command is not an ordinary continue",r.engine.pageContinueDrafts(r.state.value.stamp!!.scope).any{it.getString("id")==id})
   if(!unsent){
    Security1024Ui.nav(s,r,"nav-trash",Screen.TRASH);Security1024Ui.click(s,"pending-changes-summary")
    var shown:AccessibilityNodeInfo?=null
    D14UiFixture.waitUntil("actual pending presentation, inline or dialog",15){
     shown=D14UiFixture.find("pending-changes-list")?.takeIf{it.isVisibleToUser}?:D14UiFixture.instrumentation.uiAutomation.windows.sortedByDescending{it.layer}.mapNotNull{it.root}.firstOrNull{root->root.packageName?.toString()==C01Fixture.context.packageName&&Polish27Ui.walk(root){it.text?.toString()=="待处理"&&it.isVisibleToUser}.isNotEmpty()};shown!=null
    }
    val loading=Polish27Ui.walk(checkNotNull(shown)){it.text?.toString()=="正在读取需核对内容"}.isNotEmpty()
    C01Fixture.safe("polish-noncore-pending-observation.json",JSONObject().put("indefiniteUnqueriedReviewLoading",loading).put("newOriginalOperationKept",r.pendingChanges(r.state.value.stamp!!).any{it.id==id&&JSONObject(it.envelope).getString("operationId")==operation}))
    D14UiFixture.screenshot("polish-noncore-pending-before-retry");assertFalse("non-core pending presentation must not show a review query that never starts",loading)
   }
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Status1023Ui.entry(s,r,id);assertEquals(before.getLong("revision")+1,r.state.value.entry!!.getLong("revision"));assertEquals(operation,JSONObject(r.pendingChanges(r.state.value.stamp!!).single{it.id==id&&it.method=="PATCH"}.envelope).getString("operationId"));delay(500)
   Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("original receipt confirms without second mutation",30){!r.state.value.busy&&r.state.value.notice.startsWith("已")};assertEquals(before.getLong("revision")+1,r.state.value.entry!!.getLong("revision"));assertTrue(r.pendingChanges(r.state.value.stamp!!).none{it.id==id&&it.method=="PATCH"});assertEquals(before.getString("text"),r.state.value.entry!!.getString("text"));assertEquals(before.getJSONArray("photos").toString(),r.state.value.entry!!.getJSONArray("photos").toString());D14UiFixture.screenshot("layout-final-favorite-original-confirmed")
   Security1024Ui.nav(s,r,"detail-edit",Screen.EDITOR);D14UiFixture.waitUntil("editor source validation",25){r.state.value.catalogs!=null}
   if(unsent){assertTrue(r.state.value.editorReviewRequired);assertEquals(local.contentCipher,r.engine.db.drafts().get("peng",id)!!.contentCipher);assertEquals("这句未提交的新想法仍留在本机。",r.state.value.editor!!.fields.getString("text"))}else{assertTrue("saved body follows proven original favorite receipt",r.state.value.editor!!.sourceCurrent&&!r.state.value.editorReviewRequired);assertTrue(r.state.value.editor!!.fields.getBoolean("favorite"))}
   C01Fixture.safe("layout-favorite-loss-result.json",JSONObject().put("passed",true).put("operationId",operation).put("unsent",unsent).put("onlyOneRevision",true).put("twoClicksAndReentryNoReplay",true).put("localBodyAndPhotosKept",true))
  }
 }
 @Test fun unsentBodyIsNeverMergedByFavorite():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Security1024Ui.nav(s,r,"new-draft",Screen.EDITOR);Status1023Ui.text(s,r,"editor-text","先把今天的阳光记下来。");Security1024Ui.click(s,"submit");D14UiFixture.waitUntil("initial body saved",40){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};val id=r.state.value.id!!
   Security1024Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);Security1024Ui.nav(s,r,"detail-edit",Screen.EDITOR);D14UiFixture.waitUntil("editable source read",25){r.state.value.catalogs!=null};Status1023Ui.text(s,r,"editor-text","这句补充只留在本机，等想好了再提交。");val row=r.engine.db.drafts().get("peng",id)!!;Security1024Ui.nav(s,r,"page-back",Screen.DETAIL);Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("favorite saved without merging draft",30){!r.state.value.busy&&r.state.value.notice.startsWith("已")}
   val after=r.engine.db.drafts().get("peng",id)!!;assertEquals(row.contentCipher,after.contentCipher);assertEquals(row.localRevision,after.localRevision);assertEquals(row.remoteRevision,after.remoteRevision)
   assertFalse(r.engine.pageContinueDrafts(r.state.value.stamp!!.scope).any{it.getString("id")==id});Security1024Ui.nav(s,r,"detail-edit",Screen.EDITOR);D14UiFixture.waitUntil("source checked",25){r.state.value.catalogs!=null};assertTrue(r.state.value.editorReviewRequired);assertEquals("这句补充只留在本机，等想好了再提交。",r.state.value.editor!!.fields.getString("text"));D14UiFixture.screenshot("layout-final-unsent-favorite-review")
   C01Fixture.safe("layout-unsent-favorite-result.json",JSONObject().put("passed",true).put("draftCipherAndBodyKept",true).put("notOfferedAsOrdinaryContinue",true).put("id",id))
  }
 }
 @Test fun lateRealResponseCannotCrossAccounts():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.home(s,r);val page=r.state.value.stamp!!;val reply=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();var held=false
   ReferenceReadRuntimeProbe.afterReply={p,kind,status->if(!held&&p==page&&kind=="core:/api/v2/home"){assertEquals(200,status);held=true;reply.complete(Unit);release.await()}}
   try{Security1024Ui.click(s,"account-menu");Security1024Ui.click(s,"core-refresh");withTimeout(15000){reply.await()};val b=Security1024Ui.login(s,"ping");val state=b.state.value;release.complete(Unit);delay(800);assertEquals("ping",b.engine.state.value.accountKey);assertEquals(state.stamp,b.state.value.stamp);assertEquals(state.rows.map{it.toString()},b.state.value.rows.map{it.toString()});assertNotSame(r,b);D14UiFixture.screenshot("layout-final-late-response-account-isolated");C01Fixture.safe("layout-late-result.json",JSONObject().put("passed",true).put("actual200HeldAfterHttp",true).put("oldResponseIgnoredAfterOrdinaryAccountSwitch",true))}finally{release.complete(Unit);ReferenceReadRuntimeProbe.afterReply=null}
  }
 }
 @Test fun visualThreePagesAndOneThreeNineSticker():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   if(LabEngine.get(C01Fixture.context).state.value.accountKey!=null){val initial=D14UiFixture.navigator(s);D14UiFixture.waitUntil("initial read page settled",30){initial.state.value.phase!="LOADING"};if(initial.state.value.screen==Screen.DETAIL){assertNull("no viewer is silently dismissed for matrix setup",initial.viewer.value);Security1024Ui.nav(s,initial,"page-back",Screen.STORIES)}}
   val r=Security1024Ui.login(s,"peng");val d=Layout26Ui.demo();Layout26Ui.home(s,r);delay(700);Layout26Ui.visible("home-write");D14UiFixture.screenshot("layout-final-matrix-home")
   Layout26Ui.currentMonth(s,r);delay(500);assertTrue(r.state.value.rows.any{D14UiFixture.find("story-excerpt-"+it.getString("id"))!=null});D14UiFixture.screenshot("layout-final-matrix-stories")
   for((key,count)in listOf("one" to 1,"three" to 3,"nine" to 9)){
    Layout26Ui.open(s,r,d.getString(key));assertEquals(count,r.state.value.entry!!.getJSONArray("photos").length());Layout26Ui.visible("detail-body");Layout26Ui.visible("detail-comments");D14UiFixture.screenshot("layout-final-matrix-detail-$key");assertNull("reading and capturing a detail must not open a viewer",r.viewer.value);Security1024Ui.nav(s,r,"page-back",Screen.STORIES)
   }
   if(!d.isNull("pureSticker")){Layout26Ui.open(s,r,d.getString("pureSticker"));D14UiFixture.waitUntil("real sticker bitmap",30){D14UiFixture.find("detail-sticker")!=null&&r.state.value.catalogs!=null};delay(600);D14UiFixture.screenshot("layout-final-matrix-pure-sticker");assertNull(r.viewer.value);Security1024Ui.nav(s,r,"page-back",Screen.STORIES)}
   C01Fixture.safe("layout-visual-matrix-result.json",JSONObject().put("passed",true).put("oneThreeNine",true).put("pureSticker",!d.isNull("pureSticker")).put("displaySettingsFromHost",true));Layout26Ui.home(s,r)
  }
 }
 @Test fun ordinaryMainJourney():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val before=r.engine.db.sessions().account("peng")!!;val demo=Layout26Ui.demo()
   Layout26Ui.home(s,r);D14UiFixture.waitUntil("home mood live response",20){r.moods.home.value.phase=="READY"};Layout26Ui.visible("home-write");Layout26Ui.visible("home-today-summary");D14UiFixture.screenshot("layout-final-home-normal")
   Layout26Ui.currentMonth(s,r);delay(400);assertTrue("story body is visible without scrolling",r.state.value.rows.any{D14UiFixture.find("story-excerpt-"+it.getString("id"))!=null});D14UiFixture.screenshot("layout-final-stories-normal")
   Layout26Ui.search(s,r,demo.getString("query"));val filter=r.state.value.reading;val query=r.state.value.filter;val scroll=r.state.value.scroll
   Security1024Ui.nav(s,r,"entry-row-"+demo.getString("nine"),Screen.DETAIL);assertEquals(9,r.state.value.entry!!.getJSONArray("photos").length());Layout26Ui.visible("detail-body");Layout26Ui.visible("detail-comments");D14UiFixture.screenshot("layout-final-detail-long-nine")
   Security1024Ui.click(s,"detail-favorite");D14UiFixture.waitUntil("direct favorite completes",30){!r.state.value.busy&&r.state.value.notice.startsWith("已")}
   Security1024Ui.nav(s,r,"detail-comments",Screen.COMMENTS);Security1024Ui.nav(s,r,"page-back",Screen.DETAIL)
   Layout26Ui.photo(s,0);D14UiFixture.waitUntil("natural portrait original",40){r.viewer.value?.state?.value?.phase=="ORIGINAL"};assertEquals(9,r.viewer.value!!.photos.size);val frame=Rect();s.onActivity{assertTrue(r.viewer.value!!.view!!.getGlobalVisibleRect(frame))};assertNotEquals("viewer uses rectangular available viewport",frame.width(),frame.height());D14UiFixture.screenshot("layout-final-original-portrait")
   Security1024Ui.click(s,"viewer-photo-1");D14UiFixture.waitUntil("natural landscape original belongs to this diary",40){r.viewer.value?.state?.value?.let{it.index==1&&it.phase=="ORIGINAL"}==true};D14UiFixture.screenshot("layout-final-original-landscape");Security1024Ui.click(s,"viewer-close")
   Security1024Ui.nav(s,r,"page-back",Screen.STORIES);assertEquals(query,r.state.value.filter);assertEquals(filter,r.state.value.reading);assertEquals(scroll,r.state.value.scroll)
   Layout26Ui.home(s,r);Security1024Ui.nav(s,r,"home-write",Screen.EDITOR)
   val text="今天的小花又长出一片新叶。窗边的光很温柔，想把它留到你回家的时候。"
   Status1023Ui.text(s,r,"editor-text",text);Layout26Ui.pickNatural(s);D14UiFixture.waitUntil("original photo and text durable",30){r.state.value.editor?.photos?.size==1&&!r.state.value.editor!!.pendingSelection&&!r.state.value.formPending};val original=r.state.value.editor!!.photos.single().local.sha256
   D14UiFixture.screenshot("layout-final-new-diary-keyboard");Security1024Ui.click(s,"submit");D14UiFixture.waitUntil("ordinary diary acknowledged",50){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};Security1024Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);val id=r.state.value.id!!;assertEquals(text,r.state.value.entry!!.getString("text"));assertEquals(1,r.state.value.entry!!.getJSONArray("photos").length());Layout26Ui.photo(s,0);D14UiFixture.waitUntil("new diary actual original",40){r.viewer.value?.state?.value?.phase=="ORIGINAL"};Security1024Ui.click(s,"viewer-close");D14UiFixture.screenshot("layout-final-saved-one-photo")
   val after=r.engine.db.sessions().account("peng")!!;assertEquals(before.wrappedKey,after.wrappedKey);assertEquals(before.deviceId,after.deviceId);assertEquals(before.datasetEpoch,after.datasetEpoch)
   C01Fixture.safe("layout-main-result.json",JSONObject().put("passed",true).put("savedId",id).put("onePhotoSha256",original).put("nineId",demo.getString("nine")).put("queryFilterScrollKept",true).put("ordinaryPickerUpload",true).put("keysIdentityEpochKept",true));Layout26Ui.home(s,r)
  }
 }
 @Test fun searchFiltersAndResponsiveCalendar():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val d=Layout26Ui.demo();Layout26Ui.currentMonth(s,r);Security1024Ui.click(s,"story-search");D14UiFixture.waitUntil("search auto focuses with real keyboard",20){Layout26Ui.ime(s)&&D14UiFixture.find("story-filter")?.isFocused==true}
   Layout26Ui.search(s,r,d.getString("query"),hide=false);val p=r.state.value.stamp!!;val session=r.state.value.searchSession;assertNotNull(D14UiFixture.find("story-excerpt-"+d.getString("nine")));D14UiFixture.screenshot("layout-final-search-keyboard")
   D14PhysicalInput.tap(s,"story-search-clear");D14UiFixture.waitUntil("clear keeps input and keyboard",15){r.state.value.searchOpen&&r.state.value.filter.isEmpty()&&Layout26Ui.ime(s)}
   Layout26Ui.search(s,r,"没有这段文字的测试关键词",hide=false);D14UiFixture.waitUntil("real combined empty result",15){D14UiFixture.find("reading-clear")!=null};Layout26Ui.visible("reading-empty");val recovery=Layout26Ui.visible("reading-clear");var keyboardTop=0;s.onActivity{keyboardTop=it.windowManager.currentWindowMetrics.bounds.bottom-it.window.decorView.rootWindowInsets!!.getInsets(android.view.WindowInsets.Type.ime()).bottom};assertTrue("empty recovery is fully above actual IME",recovery.bottom<=keyboardTop);if(r.pendingChanges(r.state.value.stamp!!).isNotEmpty())Layout26Ui.visible("stories-pending");D14UiFixture.screenshot("layout-final-search-empty-keyboard")
   D14UiFixture.instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);D14UiFixture.waitUntil("first back hides keyboard only",15){!Layout26Ui.ime(s)&&r.state.value.searchOpen}
   if(r.pendingChanges(r.state.value.stamp!!).isNotEmpty()){val query=r.state.value.filter;Security1024Ui.click(s,"stories-pending");Layout26Ui.visible("pending-changes-list");FunctionalUi.textButton("关闭");assertEquals(query,r.state.value.filter)}
   Security1024Ui.click(s,"story-search-cancel");D14UiFixture.waitUntil("cancel preserves month and removes query",15){!r.state.value.searchOpen&&r.state.value.filter.isBlank()&&r.state.value.reading.month==d.getString("month")}
   r.position(p,"obsolete input callback",0,session);assertEquals("",r.state.value.filter)
   Security1024Ui.click(s,"stories-calendar-mode");D14UiFixture.waitUntil("calendar selected",15){r.state.value.reading.calendar};D14UiFixture.screenshot("layout-final-calendar-responsive")
   val date=d.getString("date");var picker=false
   D14UiFixture.waitUntil("actual calendar control rendered",15){if(D14UiFixture.find("calendar-pick-day")?.isVisibleToUser==true){picker=true;true}else D14UiFixture.find("calendar-$date")?.isVisibleToUser==true}
   if(picker)Security1024Ui.click(s,"calendar-pick-day");Security1024Ui.click(s,"calendar-$date");D14UiFixture.waitUntil("exact date selected",15){r.state.value.reading.day==date}
   if(picker){D14UiFixture.waitUntil("day popup actually dismissed before opening again",15){D14UiFixture.find("calendar-$date")==null&&D14UiFixture.find("calendar-pick-day")?.isVisibleToUser==true};Security1024Ui.click(s,"calendar-pick-day")};Security1024Ui.click(s,"calendar-$date");D14UiFixture.waitUntil("click same date clears",15){r.state.value.reading.day==null}
   Security1024Ui.click(s,"stories-month");Security1024Ui.click(s,"month-all");D14UiFixture.waitUntil("month all explicitly opens list",15){!r.state.value.reading.calendar&&r.state.value.reading.month==null}
   Security1024Ui.click(s,"stories-favorites");Layout26Ui.search(s,r,"没有这段文字的测试关键词");D14UiFixture.waitUntil("favorite query empty has recovery",15){D14UiFixture.find("reading-clear")!=null};Layout26Ui.clearAll(s,r)
   C01Fixture.safe("layout-search-filters-result.json",JSONObject().put("passed",true).put("realKeyboard",true).put("clearCancelBack",true).put("staleInputIgnored",true).put("dayToggleAndAllMonths",true).put("allFiltersReset",true));Layout26Ui.home(s,r)
  }
 }
 @Test fun threePageRefreshKeepsReadableContent():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val d=Layout26Ui.demo()
   val replies=java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
   ReferenceReadRuntimeProbe.afterReply={p,kind,status->replies.add(JSONObject().put("at",System.currentTimeMillis()).put("kind",kind).put("status",status).put("current",r.current(p)).put("screen",r.state.value.screen.name))}
   try{
   for(step in listOf("home","stories","detail")){
    if(step=="home")Layout26Ui.home(s,r)else if(step=="stories")Layout26Ui.currentMonth(s,r)else Layout26Ui.open(s,r,d.getString("three"))
    val before=r.state.value;Core1025Ui.signal("off-$step");if(step=="detail"){Security1024Ui.click(s,"detail-actions");Security1024Ui.click(s,"entry-refresh")}else{Security1024Ui.click(s,"account-menu");Security1024Ui.click(s,"core-refresh")}
    D14UiFixture.waitUntil("real network failure retains page $step",25){r.state.value.refreshFailed&&!r.state.value.refreshing&&D14UiFixture.find("page-refresh-retry")!=null};assertEquals("READY",r.state.value.phase);assertEquals(before.entry?.toString(),r.state.value.entry?.toString());assertEquals(before.rows.map{it.toString()},r.state.value.rows.map{it.toString()});assertEquals(before.panel?.toString(),r.state.value.panel?.toString());assertFalse(r.state.value.notice.contains("原操作"));D14UiFixture.screenshot("layout-final-$step-offline-retained")
    Core1025Ui.signal("on-$step",JSONObject().put("step",step).put("path",when(step){"home"->"/api/v2/home";"stories"->"/api/v2/entries";else->"/api/v2/entries/"+d.getString("three")}));Security1024Ui.click(s,"page-refresh-retry");D14UiFixture.waitUntil("retained during real delayed refresh $step",10){r.state.value.refreshing&&r.state.value.phase=="READY"};D14UiFixture.screenshot("layout-final-$step-refresh-loading");D14UiFixture.waitUntil("retry succeeded $step",30){!r.state.value.refreshing&&!r.state.value.refreshFailed};D14UiFixture.screenshot("layout-final-$step-refresh-success");Core1025Ui.signal("done-$step")
   }
   C01Fixture.safe("layout-refresh-result.json",JSONObject().put("passed",true).put("threePages",true).put("actualTcpFailure",true).put("contentRetained",true));Layout26Ui.home(s,r)
   }finally{
    ReferenceReadRuntimeProbe.afterReply=null
    val v=r.state.value;C01Fixture.safe("layout-refresh-diagnostic.json",JSONObject().put("replies",org.json.JSONArray(replies.toList())).put("phase",v.phase).put("screen",v.screen.name).put("refreshing",v.refreshing).put("refreshFailed",v.refreshFailed).put("current",v.stamp?.let{r.current(it)}).put("engineCurrent",v.stamp?.let{r.engine.isCurrentOperation(it.scope)}).put("threads",org.json.JSONArray(Thread.getAllStackTraces().entries.map{(thread,trace)->JSONObject().put("name",thread.name).put("state",thread.state.name).put("stack",trace.take(20).joinToString("\n"))})))
   }
  }
 }
}
