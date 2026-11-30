package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import android.view.KeyEvent
import cn.heartdiary.m1.lab.media.MediaHttp
import java.util.UUID

/** 1019: ordinary controls and keyboard; repository access only observes results. */
class Finishing1019UiTest {
 private fun ready(r:DiaryScreenModel,s:Screen)=D14UiFixture.waitUntil("1019 ready $s",40){r.state.value.screen==s&&r.state.value.phase=="READY"&&!r.state.value.busy}
 private fun click(s:ActivityScenario<MainActivity>,tag:String){FunctionalUi.hideIme(s)
  // A 37-photo grid is longer than the old generic helper's alternating search.
  // Traverse the actual album viewport towards the requested bottom record.
  if(tag.startsWith("album-photo-")||tag=="album-more"){
   var steps=0;while(D14UiFixture.find(tag)==null){assertTrue("album target reachable within bounded real scrolls: $tag",steps++<24);swipeAlbum()}
  }
  D14UiFixture.click(tag);D14UiFixture.instrumentation.waitForIdleSync()
 }
 private fun swipeAlbum(){
  val bounds=Rect();D14UiFixture.node("album-screen").getBoundsInScreen(bounds);assertTrue(bounds.height()>100)
  val u=D14UiFixture.instrumentation.uiAutomation;val start=android.os.SystemClock.uptimeMillis();val x=bounds.exactCenterX();val from=bounds.top+bounds.height()*0.85f;val to=bounds.top+bounds.height()*0.2f
  for(step in 0..16){val action=when(step){0->android.view.MotionEvent.ACTION_DOWN;16->android.view.MotionEvent.ACTION_UP;else->android.view.MotionEvent.ACTION_MOVE};val event=android.view.MotionEvent.obtain(start,android.os.SystemClock.uptimeMillis(),action,x,from+(to-from)*step/16,0).apply{source=android.view.InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(u.injectInputEvent(event,true))}finally{event.recycle()};Thread.sleep(20)}
  D14UiFixture.instrumentation.waitForIdleSync()
 }
 private fun nav(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,target:Screen){val old=r.state.value.stamp?.nonce;click(s,tag);D14UiFixture.waitUntil("1019 navigation and list read settled $tag",40){r.state.value.stamp?.nonce!=old&&r.state.value.screen==target&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private suspend fun start(s:ActivityScenario<MainActivity>):DiaryScreenModel {
  val e=LabEngine.get(C01Fixture.context)
  if(e.state.value.accountKey!=null){val r=D14UiFixture.navigator(s);var steps=0;while(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){check(steps++<20);val old=r.state.value.stamp?.nonce;click(s,"page-back");D14UiFixture.waitUntil("back settled"){r.state.value.stamp?.nonce!=old&&r.state.value.phase!="LOADING"}}}
  FunctionalUi.login(s,e,"peng",reconfirm=false);return D14UiFixture.navigator(s)
 }
 private fun snapshot(label:String,tag:String){
  val windows=JSONArray();val u=D14UiFixture.instrumentation.uiAutomation
  fun walk(n:AccessibilityNodeInfo,out:JSONArray){val id=n.viewIdResourceName;if(id!=null&&(id==tag||id.endsWith("/$tag")||id.endsWith("story-search")||id.startsWith("album-precision-"))){val b=Rect();n.getBoundsInScreen(b);out.put(JSONObject().put("id",id).put("text",n.text).put("enabled",n.isEnabled).put("visible",n.isVisibleToUser).put("editable",n.isEditable).put("focused",n.isFocused).put("bounds",b.toShortString()).put("actions",JSONArray(n.actionList.map{it.id})))};for(i in 0 until n.childCount)n.getChild(i)?.let{walk(it,out)}}
  for(w in u.windows){val root=w.root?:continue;val nodes=JSONArray();if(root.packageName?.toString()==C01Fixture.context.packageName)walk(root,nodes);windows.put(JSONObject().put("window",w.id).put("type",w.type).put("active",w.isActive).put("focused",w.isFocused).put("package",root.packageName).put("nodes",nodes))}
  C01Fixture.safe("album-input-$label.json",JSONObject().put("windows",windows).put("tag",tag));D14UiFixture.screenshot("1019-$label")
 }
 private fun replace(s:ActivityScenario<MainActivity>,tag:String,value:String){
  D14PhysicalInput.tap(s,tag);val i=D14UiFixture.instrumentation
  D14UiFixture.waitUntil("focused input and keyboard ready before selection: $tag"){var ime=false;s.onActivity{ime=it.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true};ime&&D14UiFixture.find(tag)?.isFocused==true};i.waitForIdleSync()
  val length=checkNotNull(D14UiFixture.find(tag)?.text).length;check(length<=200)
  i.sendKeyDownUpSync(KeyEvent.KEYCODE_MOVE_END)
  repeat(length){i.sendKeyDownUpSync(KeyEvent.KEYCODE_DEL)}
  D14UiFixture.waitUntil("normal end/backspace cleared field: $tag"){D14UiFixture.find(tag)?.text?.toString()==""}
  if(value.isNotEmpty())D14PhysicalInput.type(s,tag,value)
  D14UiFixture.waitUntil("physical keyboard text visible: $tag"){D14UiFixture.find(tag)?.text?.toString()==value}
 }
 private fun filter(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,date:String){click(s,"album-filter-day");replace(s,"album-filter-value",date);val old=r.state.value.stamp!!.nonce;click(s,"album-filter-apply");D14UiFixture.waitUntil("real date filter loaded"){r.state.value.stamp?.nonce!=old&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 @Test fun ordinaryStorySearchHitEmptyClearAndReturn()=runBlocking {
  D14UiFixture.launch().use{s->val r=start(s);click(s,"stories-month");click(s,"month-all");if(r.state.value.reading.favoritesOnly)click(s,"stories-favorites");if(D14UiFixture.find("story-filter")==null)click(s,"story-search")
   val known=r.state.value.rows.single{it.optString("text").contains("da5be5")};val id=known.getString("id")
   replace(s,"story-filter","da5be5");FunctionalUi.hideIme(s);assertNotNull(D14UiFixture.node("entry-row-$id"));D14UiFixture.screenshot("1019-search-hit")
   nav(s,r,"entry-row-$id",Screen.DETAIL);assertEquals(id,r.state.value.id);nav(s,r,"page-back",Screen.STORIES);replace(s,"story-filter","zz1019nomatch");FunctionalUi.hideIme(s)
   assertEquals(0,StoryReadingPolicy.select(r.state.value.rows.map{ReadingRow(it.getString("id"),it.opt("date") as? String,it.optBoolean("favorite"),it.optString("text"),it.opt("time") as? String)},r.state.value.reading,r.state.value.filter).size);assertEquals("当前范围没有匹配的日记",D14UiFixture.visibleText("reading-empty"));D14UiFixture.screenshot("1019-search-empty")
   replace(s,"story-filter","");FunctionalUi.hideIme(s);assertNotNull(D14UiFixture.node("entry-row-$id"));D14UiFixture.screenshot("1019-search-cleared")
   nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"nav-stories",Screen.STORIES);if(D14UiFixture.find("story-filter")==null)click(s,"story-search");replace(s,"story-filter","da5be5");FunctionalUi.hideIme(s);assertNotNull(D14UiFixture.node("entry-row-$id"));D14UiFixture.screenshot("1019-search-reentered")
   C01Fixture.safe("album-search-result.json",JSONObject().put("knownEntry",id).put("keyword","da5be5").put("uniqueHit",true).put("emptyResult",true).put("clearRestores",true).put("reenterInput",true).put("input","measured touch, End/Backspace per existing character and normal keyboard key events"))
  }
 }
 @Test fun ordinaryAlbumTwoPhotoDateSaveReopen()=runBlocking {
  D14UiFixture.launch().use{s->val r=start(s);nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"ours-album",Screen.ALBUM)
   for(i in 0..1){FunctionalUi.select(i,if(i==0)"album-add"else"album-choose");D14UiFixture.waitUntil("selected original durable"){r.album.state.value.forms.size==i+1&&!r.album.state.value.busy&&r.album.state.value.forms.last().local!=null}}
   val id=r.album.state.value.forms[0].id;val unknown=r.album.state.value.forms[1].id;val batch=r.album.state.value.batchId
   click(s,"album-precision-$id-day");replace(s,"album-date-$id","2024-02-29");replace(s,"album-caption-$id","1019 normal date input");replace(s,"album-caption-$unknown","1019 unknown stays unknown");click(s,"page-back");ready(r,Screen.ALBUM)
   click(s,"album-drafts-summary");nav(s,r,"album-draft-$batch",Screen.ALBUM_EDITOR);assertEquals("2024-02-29",r.album.state.value.forms.first{it.id==id}.date)
   click(s,"album-precision-$id-month");replace(s,"album-date-$id","2024-06");click(s,"album-precision-$id-day");replace(s,"album-date-$id","2024-02-29");FunctionalUi.hideIme(s);D14UiFixture.waitUntil("album form durable"){!r.album.state.value.pending};D14UiFixture.screenshot("1019-date-reentered")
   click(s,"album-save");D14UiFixture.waitUntil("explicit upload confirmed",90){!r.album.state.value.busy&&r.album.state.value.forms.all{it.phase=="SAVED"}};nav(s,r,"album-open-saved-$id",Screen.ALBUM_DETAIL);assertEquals("2024-02-29",r.state.value.entry!!.getString("photoDate"));assertEquals("day",r.state.value.entry!!.getString("datePrecision"));assertEquals("1019 normal date input",D14UiFixture.visibleText("album-detail-caption"));D14UiFixture.screenshot("1019-date-saved-detail")
   nav(s,r,"page-back",Screen.ALBUM_EDITOR);nav(s,r,"album-open-saved-$unknown",Screen.ALBUM_DETAIL);assertTrue(r.state.value.entry!!.isNull("photoDate"));assertEquals("unknown",r.state.value.entry!!.getString("datePrecision"));D14UiFixture.screenshot("1019-date-unknown-detail")
   C01Fixture.safe("album-date-result.json",JSONObject().put("id",id).put("unknownId",unknown).put("date","2024-02-29").put("precision","day").put("leaveReenterInput",true).put("monthThenDay",true).put("twoPhotoPage",true).put("serverConfirmed",true).put("missingDateStaysNull",true))
  }
 }
 /** Fixture preparation through the existing HTTP upload and album endpoints, never UI upload proof. */
 @Test fun prepareThirtySevenDistinctSameDayOriginals()=runBlocking {
  D14UiFixture.launch().use{s->val r=start(s);val e=r.engine;val p=r.state.value.stamp!!;val auth=e.pageSession(p.scope);val manifest=JSONArray();val http=MediaHttp()
   for(n in 1..39){val id="1019-boundary-"+n.toString().padStart(3,'0');val asset="f019boundary"+n.toString().padStart(3,'0');val date=if(n<=37)"2022-10-19"else if(n==38)"2022-10-20"else null;val caption="1019 fixture photo "+n.toString().padStart(3,'0')
    val bitmap=android.graphics.Bitmap.createBitmap(640,480,android.graphics.Bitmap.Config.ARGB_8888);val canvas=android.graphics.Canvas(bitmap);canvas.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(n*9f%360,0.4f,0.85f)));val paint=android.graphics.Paint().apply{color=android.graphics.Color.BLACK;textSize=72f;isAntiAlias=true};canvas.drawText("1019 / $n",65f,240f,paint);val file=C01Fixture.file("album-fixture-$n.png");file.outputStream().use{bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle();val hash=java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
    val before=e.api.call("GET",albumPath(id),auth.token)
    if(before.status==404){val identity=JSONObject().put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch);val begin=http.json("/api/v1/uploads",auth.token,JSONObject(identity.toString()).put("assetId",asset).put("sha256",hash).put("bytes",file.length()).put("mime","image/png"));val upload=begin.getString("uploadId");if(begin.getString("state") !in listOf("verified","received","published"))http.put(upload,auth.token,p.scope,file){};http.json("/api/v1/uploads/$upload/complete",auth.token,identity)
     val payload=JSONObject().put("albumId",id).put("assetId",asset).put("photoDate",date?:JSONObject.NULL).put("datePrecision",if(date==null)"unknown"else"day").put("caption",caption).put("originalFilename","1019-$n.png").put("originalTakenAt",JSONObject.NULL);val request=JSONObject(identity.toString()).put("operationId",UUID.randomUUID().toString()).put("expectedRevision",JSONObject.NULL).put("payload",payload);assertEquals(200,e.api.call("PUT",albumPath(id),auth.token,request.toString()).status)
    }else assertEquals(200,before.status)
    val row=e.api.call("GET",albumPath(id),auth.token);assertEquals(200,row.status);assertEquals(caption,row.body.getString("caption"));assertEquals(asset,row.body.getString("assetId"));val downloaded=http.get(asset,"original",auth.token){_,etag,_,input->val actual=java.security.MessageDigest.getInstance("SHA-256").digest(input.readBytes()).joinToString(""){"%02x".format(it)};assertEquals(hash,etag);assertEquals(hash,actual);actual};manifest.put(JSONObject(row.body.toString()).put("originalSha256",downloaded).put("fixtureNumber",n));C01Fixture.safe("album-pagination-fixture.json",JSONObject().put("method","existing HTTP upload and album commands, not UI upload").put("photos",manifest))
   }
   var cursor:String?=null;val ordered=JSONArray();do{val response=e.api.call("GET","/api/v2/album?date=2022-10-19"+(cursor?.let{"&cursor=$it"}?:""),auth.token);assertEquals(200,response.status);val rows=response.body.getJSONArray("photos");for(i in 0 until rows.length())ordered.put(rows.getJSONObject(i).getString("id"));cursor=albumString(response.body,"nextCursor")}while(cursor!=null)
   assertEquals(37,ordered.length());C01Fixture.safe("album-pagination-order.json",JSONObject().put("date","2022-10-19").put("ids",ordered).put("records",manifest).put("preparationOnly",true))
  }
 }
 @Test fun ordinaryPaginationSameDayBoundaryAndOriginals()=runBlocking {
  val source=JSONObject(C01Fixture.context.filesDir.resolve("f01920-album-pagination-order.json").readText());val ids=source.getJSONArray("ids").let{a->(0 until a.length()).map{a.getString(it)}};val records=source.getJSONArray("records").let{a->(0 until a.length()).map{a.getJSONObject(it)}}.associateBy{it.getString("id")};assertEquals(37,ids.size)
  D14UiFixture.launch().use{s->val r=start(s);nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"ours-album",Screen.ALBUM);filter(s,r,"2022-10-19");assertEquals(ids.take(36),r.state.value.rows.map{it.getString("id")});assertNotNull(albumString(r.state.value.panel!!,"nextCursor"));assertTrue(r.state.value.rows.all{it.getString("photoDate")=="2022-10-19"&&it.getString("datePrecision")=="day"})
   val seen=linkedSetOf<String>();val viewports=JSONArray()
   fun sample(){val page=D14UiFixture.node("album-screen");val viewport=Rect();page.getBoundsInScreen(viewport);val at=JSONArray();fun walk(n:AccessibilityNodeInfo){val tag=n.viewIdResourceName.orEmpty().substringAfterLast('/');if(tag.startsWith("album-photo-")){val b=Rect();n.getBoundsInScreen(b);if(n.isVisibleToUser&&Rect.intersects(b,viewport)){val id=tag.removePrefix("album-photo-");seen.add(id);at.put(id)}};for(i in 0 until n.childCount)n.getChild(i)?.let(::walk)};walk(page);viewports.put(at)}
   for(step in 0..24){sample();val more=D14UiFixture.find("album-more");if(more?.isVisibleToUser==true){val b=Rect();more.getBoundsInScreen(b);val screen=Rect();D14UiFixture.node("album-screen").getBoundsInScreen(screen);if(screen.contains(b))break};assertTrue("bounded ordinary scrolling reaches more",step<24);D14UiFixture.node("album-screen").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(100)}
   assertEquals("all first-page images actually encountered in order",ids.take(36),seen.toList());D14UiFixture.screenshot("1019-page-first-36");click(s,"album-more");D14UiFixture.waitUntil("second page appends one real row"){!r.state.value.busy&&r.state.value.rows.size==37};D14UiFixture.node("album-screen").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);D14UiFixture.instrumentation.waitForIdleSync();sample();assertEquals(ids,seen.toList());assertEquals(ids,r.state.value.rows.map{it.getString("id")});assertNull(albumString(r.state.value.panel!!,"nextCursor"));D14UiFixture.screenshot("1019-page-36-37")
   fun detail(id:String){assertEquals(id,r.state.value.entry!!.getString("id"));assertEquals(records.getValue(id).getString("caption"),D14UiFixture.visibleText("album-detail-caption"));assertEquals("2022-10-19",D14UiFixture.visibleText("album-detail-date"));assertEquals(records.getValue(id).getString("assetId"),r.state.value.entry!!.getString("assetId"))}
   fun viewer(id:String){D14UiFixture.waitUntil("exact original displayed $id",60){r.album.viewer.value?.state?.value?.let{it.phase=="ORIGINAL"&&it.photos[it.index].getString("id")==id}==true};assertEquals(records.getValue(id).getString("originalSha256"),r.album.viewer.value!!.state.value.originalHash)}
   val a=ids[35];val b=ids[36];nav(s,r,"album-photo-$a",Screen.ALBUM_DETAIL);detail(a);D14UiFixture.screenshot("1019-detail-36");click(s,"album-view-photo");viewer(a);D14UiFixture.waitUntil("same-day first page selection stable"){r.album.viewer.value!!.state.value.index==35};D14UiFixture.screenshot("1019-original-36");click(s,"album-viewer-next");viewer(b);assertEquals(36,r.album.viewer.value!!.state.value.index);assertEquals(ids,r.album.viewer.value!!.state.value.photos.map{it.getString("id")});assertFalse(D14UiFixture.node("album-viewer-next").isEnabled);D14UiFixture.screenshot("1019-original-37-last");click(s,"album-viewer-previous");viewer(a);click(s,"album-viewer-next");viewer(b);click(s,"album-viewer-close");detail(a);nav(s,r,"page-back",Screen.ALBUM);assertEquals("day:2022-10-19",r.state.value.filter)
   // Returning reloads the current filter's first page by the existing design.
   assertEquals("back reloads actual first page before more",ids.take(36),r.state.value.rows.map{it.getString("id")});click(s,"album-more");D14UiFixture.waitUntil("reload next page after back"){r.state.value.rows.size==37&&!r.state.value.busy}
   nav(s,r,"album-photo-$b",Screen.ALBUM_DETAIL);detail(b);click(s,"album-view-photo");viewer(b);assertEquals(36,r.album.viewer.value!!.state.value.index);D14UiFixture.screenshot("1019-original-opened-37");click(s,"album-viewer-close");detail(b);nav(s,r,"page-back",Screen.ALBUM)
   filter(s,r,"2022-10-20");assertEquals(listOf("1019-boundary-038"),r.state.value.rows.map{it.getString("id")});D14UiFixture.screenshot("1019-other-day");filter(s,r,"2022-10-19");assertEquals(ids.take(36),r.state.value.rows.map{it.getString("id")});nav(s,r,"page-back",Screen.OURS);nav(s,r,"ours-album",Screen.ALBUM);filter(s,r,"2022-10-19");click(s,"album-more");D14UiFixture.waitUntil("reentry same order"){!r.state.value.busy&&r.state.value.rows.size==37};assertEquals(ids,r.state.value.rows.map{it.getString("id")});nav(s,r,"album-photo-$b",Screen.ALBUM_DETAIL);detail(b);D14UiFixture.screenshot("1019-reentered-detail-37")
   C01Fixture.safe("album-pagination-ui.json",JSONObject().put("date","2022-10-19").put("orderedIds",JSONArray(ids)).put("actuallyVisibleIds",JSONArray(seen.toList())).put("viewports",viewports).put("boundary36",records.getValue(a)).put("boundary37",records.getValue(b)).put("originalHashBothSides",true).put("viewerNextPreviousLast",true).put("filterChangeAndReenter",true).put("returnReloadsFirstPageThenMore",true).put("unknownExcludedFromExactDay",true))
  }
 }
 @Test fun diagnoseStoryActionAndNormalKeyboard()=runBlocking {
  D14UiFixture.launch().use{s->val r=start(s);click(s,"stories-month");click(s,"month-all");if(r.state.value.reading.favoritesOnly)click(s,"stories-favorites")
   if(D14UiFixture.find("story-filter")==null)click(s,"story-search");D14UiFixture.waitUntil("search actual field available"){D14UiFixture.find("story-filter")!=null};snapshot("story-before","story-filter")
   var legacy=true;try{D14UiFixture.text("story-filter","1017")}catch(_:AssertionError){legacy=false};snapshot("story-after-old-action","story-filter")
   if(D14UiFixture.find("story-filter")==null)click(s,"story-search");D14PhysicalInput.type(s,"story-filter","1019");snapshot("story-physical-keyboard","story-filter")
   C01Fixture.safe("album-story-diagnosis.json",JSONObject().put("oldActionAccepted",legacy).put("physicalFilter",r.state.value.filter).put("deviceId",r.state.value.stamp!!.scope.deviceId).put("epoch",r.state.value.stamp!!.scope.datasetEpoch))
   assertTrue("normal key events reach actual search",r.state.value.filter.contains("1019"))
  }
 }
 @Test fun diagnoseAlbumDateActionAndNormalKeyboard()=runBlocking {
  D14UiFixture.launch().use{s->val r=start(s);nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"ours-album",Screen.ALBUM)
   for(i in 0..1){FunctionalUi.select(i,if(i==0)"album-add"else"album-choose");D14UiFixture.waitUntil("two originals durable"){r.album.state.value.forms.size==i+1&&!r.album.state.value.busy&&r.album.state.value.forms.last().local!=null}}
   val id=r.album.state.value.forms.first().id;click(s,"album-precision-$id-day");snapshot("date-before","album-date-$id")
   var legacy=true;try{D14UiFixture.text("album-date-$id","2024-02-29")}catch(_:AssertionError){legacy=false};snapshot("date-after-old-action","album-date-$id")
   if(r.album.state.value.forms.first().precision!="day")click(s,"album-precision-$id-day")
   D14PhysicalInput.type(s,"album-date-$id","2025-01-19");snapshot("date-physical-keyboard","album-date-$id")
   C01Fixture.safe("album-date-diagnosis.json",JSONObject().put("oldActionAccepted",legacy).put("id",id).put("precision",r.album.state.value.forms.first().precision).put("date",r.album.state.value.forms.first().date))
   assertTrue(r.album.state.value.forms.first().date.contains("2025-01-19"))
  }
 }
}
