package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Two finite UI regressions; all content is synthetic and goes through the existing API. */
class F1UiFinishTest {
 private fun seedFile()=File(C01Fixture.context.filesDir,"ff1005-fix-cases.json")
 private fun seed()=JSONObject(seedFile().readText())
 private suspend fun remote(e:LabEngine,id:String):cn.heartdiary.m1.lab.sync.ApiReply {val a=e.db.sessions().account("peng")!!;return e.api.call("GET","/api/v2/entries/$id",e.sessions.token(a))}
 @Test fun seedIndependentExamples()=runBlocking {
  assertFalse("new fixture seed must not overwrite an earlier fixture",seedFile().exists())
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val rows=JSONArray()
  for((date,text,photos)in listOf(Triple("2026-10-23","【示例·收尾A】雨后沿着小路散步，记住这一点秋天。",listOf(0,8)),Triple("2026-10-26","【示例·收尾B】周末一起买花，晚饭煮了番茄面。",listOf(2)))){
   val id=e.createEntryDraft(D13Fixture.fields(text).put("date",date));val media=e.media
   for(i in photos){D13Fixture.control("grant:"+D13Fixture.document(i));assertTrue(media.pick(KnownImageProvider.uri(D13Fixture.document(i)),e.state.value.stamp!!))}
   assertTrue(e.reconcile(e.freezeSubmission(e.state.value.stamp!!)))
   val server=remote(e,id);assertEquals(200,server.status);rows.put(JSONObject().put("id",id).put("date",date).put("text",text).put("entry",server.body))
  }
  C01Fixture.safe("fix-cases.json",JSONObject().put("entries",rows).put("syntheticOnly",true))
 }
 private fun textNode(window:Int,value:String):AccessibilityNodeInfo? {
  fun walk(n:AccessibilityNodeInfo):AccessibilityNodeInfo?{if(n.text?.toString()==value)return n;for(i in 0 until n.childCount)n.getChild(i)?.let{walk(it)?.let{return it}};return null}
  return D14UiFixture.instrumentation.uiAutomation.windows.singleOrNull{it.id==window}?.root?.let(::walk)
 }
 private fun lightPixels(bitmap:Bitmap,rect:Rect):Int {val clipped=Rect(rect);assertTrue(clipped.intersect(0,0,bitmap.width,bitmap.height));var light=0;for(y in clipped.top until clipped.bottom)for(x in clipped.left until clipped.right){val c=bitmap.getPixel(x,y);if(Color.red(c)>190&&Color.green(c)>190&&Color.blue(c)>190)light++};return light}
 private fun navigationContrast(bitmap:Bitmap,rect:Rect):List<Double>{
  fun luminance(c:Int):Double{fun linear(v:Int):Double{val n=v/255.0;return if(n<=.04045)n/12.92 else Math.pow((n+.055)/1.055,2.4)};return .2126*linear(Color.red(c))+.7152*linear(Color.green(c))+.0722*linear(Color.blue(c))}
  val colors=mutableMapOf<Int,Int>();for(y in rect.top+8 until rect.bottom-8)for(x in rect.left+8 until rect.right-8){val c=bitmap.getPixel(x,y);colors[c]=(colors[c]?:0)+1};val bg=luminance(colors.maxBy{it.value}.key)
  return (0 until 3).map{zone->val samples=mutableListOf<Double>();for(y in rect.top+8 until rect.bottom-8)for(x in rect.left+rect.width()*zone/3+8 until rect.left+rect.width()*(zone+1)/3-8){val l=luminance(bitmap.getPixel(x,y));samples.add((maxOf(l,bg)+.05)/(minOf(l,bg)+.05))};samples.sortedDescending().getOrElse(40){1.0}}
 }
 private fun visibleHeader(index:Int,total:Int,name:String,navigationInsets:android.graphics.Insets){
  D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(350)
  val close=D14UiFixture.node("viewer-close");val count=checkNotNull(textNode(close.windowId,"${index+1} / $total · 本篇日记")){"VISIBLE_PAGE_COUNT_NODE_MISSING"}
  val closeBounds=Rect();val countBounds=Rect();close.getBoundsInScreen(closeBounds);count.getBoundsInScreen(countBounds)
  val screen=checkNotNull(D14UiFixture.instrumentation.uiAutomation.takeScreenshot());val a=lightPixels(screen,countBounds);val b=lightPixels(screen,closeBounds)
  val nav=if(navigationInsets.bottom>0)Rect(0,screen.height-navigationInsets.bottom,screen.width,screen.height)else Rect(screen.width-navigationInsets.right,0,screen.width,screen.height)
  val navLight=lightPixels(screen,nav)
  val contrast=navigationContrast(screen,nav)
  val old=android.graphics.BitmapFactory.decodeFile(File(C01Fixture.context.filesDir,"ff1101-viewer-first.png").path);assertNotNull("retained 1005 RED screenshot",old);val oldContrast=navigationContrast(old,nav);old.recycle();assertTrue("old dim system buttons must fail the same contrast check",oldContrast.any{it<4.5})
  C01Fixture.safe("viewer-contrast-$name.json",JSONObject().put("countBounds",countBounds.toShortString()).put("closeBounds",closeBounds.toShortString()).put("countLightPixels",a).put("closeLightPixels",b).put("navigationLightPixels",navLight).put("navigationContrast",JSONArray(contrast)).put("old1005NavigationContrast",JSONArray(oldContrast)).put("minimumContrast",4.5).put("navigationBounds",nav.toShortString()))
  C01Fixture.file("viewer-$name.png").outputStream().use{screen.compress(Bitmap.CompressFormat.PNG,100,it)};screen.recycle()
  assertTrue("PAGE_COUNT_NOT_VISIBLE_IN_ACTUAL_SCREEN pixels=$a",a>=100);assertTrue("CLOSE_NOT_VISIBLE_IN_ACTUAL_SCREEN pixels=$b",b>=80);assertTrue("VIEWER_SYSTEM_NAVIGATION_LOW_CONTRAST $contrast",contrast.all{it>=4.5})
 }
 @Test fun originalHeaderIsActuallyVisibleAndControlsStillWork()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val id=seed().getJSONArray("entries").getJSONObject(0).getString("id")
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("page ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.DETAIL,id)
   var nav=android.graphics.Insets.NONE;var lightBefore=false;s.onActivity{nav=it.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.navigationBars());lightBefore=androidx.core.view.WindowCompat.getInsetsController(it.window,it.window.decorView).isAppearanceLightNavigationBars}
   D14PhysicalInput.tap(s,"detail-photo-0");try{D14UiFixture.waitUntil("actual first original"){r.viewer.value?.state?.value?.phase=="ORIGINAL"};visibleHeader(0,2,"first",nav)
    FunctionalUi.textButton("下一张");D14UiFixture.waitUntil("actual second original"){r.viewer.value?.state?.value?.let{it.index==1&&it.phase=="ORIGINAL"}==true};visibleHeader(1,2,"second",nav)
    D14PhysicalInput.tap(s,"viewer-close");D14UiFixture.waitUntil("visible close returns to same entry"){r.viewer.value==null&&r.state.value.id==id&&r.state.value.screen==Screen.DETAIL}
    D14UiFixture.waitUntil("closing dark viewer restores host navigation contrast"){var restored=false;s.onActivity{restored=androidx.core.view.WindowCompat.getInsetsController(it.window,it.window.decorView).isAppearanceLightNavigationBars==lightBefore};restored}
    D14PhysicalInput.tap(s,"detail-photo-0");D14UiFixture.waitUntil("reopened original"){r.viewer.value?.state?.value?.phase=="ORIGINAL"};D14PhysicalInput.back();D14UiFixture.waitUntil("Android back exits original"){r.viewer.value==null&&r.state.value.id==id}
    C01Fixture.safe("viewer-controls.json",JSONObject().put("visibleCount",true).put("visibleClose",true).put("pngAndJpegSwitch",true).put("physicalClose",true).put("androidBack",true).put("hostNavigationRestored",true).put("sameEntry",id))
   }finally{if(r.viewer.value!=null)r.closeViewer()}
  }
 }
 private suspend fun deleteThroughUi(r:DiaryScreenModel,id:String){
  r.go(r.state.value.stamp!!,Screen.DETAIL,id);D14UiFixture.node("entry-detail");D14UiFixture.click("entry-delete");D14UiFixture.node("change-confirm");D14UiFixture.click("change-confirm");D14UiFixture.waitUntil("actual delete complete"){r.state.value.screen==Screen.TRASH&&r.state.value.phase=="READY"&&r.state.value.rows.any{it.optString("id")==id}}
 }
 private fun recognizable(cases:JSONArray,name:String="trash-list"){
  fun within(n:AccessibilityNodeInfo,tag:String):Boolean{if(n.viewIdResourceName==tag||n.viewIdResourceName?.endsWith("/$tag")==true)return n.isVisibleToUser;for(i in 0 until n.childCount)if(n.getChild(i)?.let{within(it,tag)}==true)return true;return false}
  val observed=JSONArray()
  for(i in 0 until cases.length()){val c=cases.getJSONObject(i);val tag="entry-row-${c.getString("id")}";val node=D14UiFixture.node(tag);node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   D14UiFixture.waitUntil("authorized deletion snapshot is actually shown",30){D14UiFixture.visibleText(tag).contains(c.getString("text"))}
   val images=c.getJSONObject("entry").getJSONArray("photos");val expected=(0 until minOf(3,images.length())).map{"thumbnail-ready-"+images.getJSONObject(it).getString("assetId")}
   D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   D14UiFixture.waitUntil("real decoded thumbnails visible in their own trash row",30){D14UiFixture.find(tag)?.let{row->expected.all{within(row,it)}}==true};D14UiFixture.screenshot("$name-case-$i")
   val visible=D14UiFixture.visibleText(tag);observed.put(JSONObject().put("entryId",c.getString("id")).put("actualRowText",visible).put("visibleDecodedThumbnails",JSONArray(expected)))
  }
  C01Fixture.safe("$name-displayed.json",JSONObject().put("rows",observed))
  for(i in 0 until cases.length()){val c=cases.getJSONObject(i);val date=java.time.LocalDate.parse(c.getString("date"));val visible=observed.getJSONObject(i).getString("actualRowText");assertTrue("TRASH_ORIGINAL_DATE_MISSING: $visible",visible.contains("${date.year}年${date.monthValue}月${date.dayOfMonth}日"));assertTrue("TRASH_AUTHOR_MISSING",visible.contains("成员一"));assertTrue("TRASH_PHOTO_INFORMATION_MISSING",visible.contains("${c.getJSONObject("entry").getJSONArray("photos").length()}张原照片"))}
 }
 private suspend fun restoreThroughUi(r:DiaryScreenModel,s:androidx.test.core.app.ActivityScenario<MainActivity>,c:JSONObject){
  val id=c.getString("id");r.go(r.state.value.stamp!!,Screen.TRASH,id);val revision=r.state.value.rows.single{it.getString("id")==id}.getLong("deleted_revision");recognizable(JSONArray().put(c),"restore-$id-r$revision")
  // Presentation is separate: the immutable confirmation still binds the raw tombstone.
  assertFalse(r.state.value.rows.single{it.getString("id")==id}.has("date"));val shown=r.shownChange(r.state.value);assertTrue(shown.content.contains("deleted_revision"))
  D14PhysicalInput.tap(s,"restore-entry");D14UiFixture.click("change-confirm");D14UiFixture.waitUntil("real restored detail"){r.state.value.screen==Screen.DETAIL&&r.state.value.id==id&&r.state.value.phase=="READY"}
 }
 @Test fun twoDeletedStoriesRemainRecognizable()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val cases=seed().getJSONArray("entries")
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ready"){r.state.value.phase=="READY"}
   for(i in 0 until cases.length()){val c=cases.getJSONObject(i);if(remote(e,c.getString("id")).status==200)deleteThroughUi(r,c.getString("id"))}
   recognizable(cases)
  }
 }
 @Test fun recognizeDeleteAndRestoreBothWithoutChangingTheirContents()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val cases=seed().getJSONArray("entries")
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ready"){r.state.value.phase=="READY"}
   // Retain and recover the two real RED examples, then repeat the ordinary delete/restore cycle.
   for(i in 0 until cases.length()){val c=cases.getJSONObject(i);if(remote(e,c.getString("id")).status==404)restoreThroughUi(r,s,c)}
   for(i in 0 until cases.length())deleteThroughUi(r,cases.getJSONObject(i).getString("id"))
   recognizable(cases);val beforeB=remote(e,cases.getJSONObject(1).getString("id")).status;assertEquals(404,beforeB)
   for(i in 0 until cases.length()){
    val c=cases.getJSONObject(i);restoreThroughUi(r,s,c);val actual=remote(e,c.getString("id"));assertEquals(200,actual.status)
    for(k in listOf("date","text","owner_role","photos"))assertEquals(c.getJSONObject("entry").get(k).toString(),actual.body.get(k).toString())
    if(i==0)assertEquals("restoring A must leave B deleted",404,remote(e,cases.getJSONObject(1).getString("id")).status)
    D14UiFixture.screenshot("restored-$i")
   }
   C01Fixture.safe("trash-restored.json",JSONObject().put("bothIdentifiedByOriginalFields",true).put("bothRestored",true).put("datesTextAuthorsPhotosUnchanged",true).put("restoringADidNotRestoreB",true).put("confirmationUsesOriginalTombstones",true))
  }
 }
 @Test fun final1006KeepsTheActual1005DraftsKeysOriginalsAndOperation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val before=JSONObject(File(C01Fixture.context.filesDir,"ff1006-functional-process-seed.json").readText());val a=e.db.sessions().account("peng")!!
  assertEquals(before.getString("deviceId"),a.deviceId);assertEquals(before.getString("datasetEpoch"),a.datasetEpoch);assertEquals(before.getString("wrappedKeyHash"),C01Fixture.hash(a.wrappedKey))
  val op=e.db.outbox().get("peng",before.getString("operationId"))!!;assertEquals(before.getString("snapshotHash"),C01Fixture.hash(op.snapshotCipher));assertEquals("ACK",op.state)
  val rows=e.db.attachments().ordered("peng",before.getString("entryId"));assertEquals(9,rows.size)
  for(i in rows.indices){val original=before.getJSONArray("originals").getJSONObject(i);val local=e.originals.decode(D13Fixture.meta(e,rows[i]).getJSONObject("local"));assertEquals(original.getString("attachmentId"),rows[i].attachmentId);assertEquals(original.getString("assetId"),rows[i].assetId);assertEquals(original.getString("cipherSha256"),e.originals.hash(local.cipherFile));assertEquals(original.getLong("bytes"),local.bytes)}
  assertEquals(1L,remote(e,before.getString("entryId")).body.getLong("revision"));assertNotNull(e.db.drafts().get("peng",before.getString("unconfirmedEntryId")));assertNull(e.db.outbox().forRevision("peng",before.getString("unconfirmedEntryId"),1))
  C01Fixture.safe("1005-1006-preservation.json",JSONObject().put("sameDevice",true).put("sameWrappedKey",true).put("sameEpoch",true).put("sameSnapshot",true).put("sameOperationId",op.operationId).put("nineCipherFilesUnchanged",true).put("unconfirmedDraftRetainedAndUnsent",true).put("serverRevisionStillOne",true))
 }
}
