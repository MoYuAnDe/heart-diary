package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

/** Uses ordinary rendered controls and Android's document picker; repository access observes only. */
class AlbumUiTest {
 private fun ready(r:DiaryScreenModel,screen:Screen){D14UiFixture.waitUntil("album page $screen ready"){r.state.value.screen==screen&&r.state.value.phase=="READY"}}
 private fun click(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String){FunctionalUi.hideIme(s);if(tag=="album-save")D14UiFixture.waitUntil("album visible fields durably saved"){!r.album.state.value.pending};D14UiFixture.click(tag)}
 private fun bounds(tag:String)=Rect().also{D14UiFixture.node(tag).getBoundsInScreen(it)}
 private fun login(s:ActivityScenario<MainActivity>,e:LabEngine,role:String){
  if(e.state.value.accountKey!=null){val r=D14UiFixture.navigator(s);FunctionalUi.hideIme(s)
   // Leave editable album pages through the ordinary back action. This flushes
   // the visible local caption and restores the account menu before switching.
   var steps=0
   while(e.state.value.accountKey!=null&&r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){
    check(steps++<20){"ALBUM_TEST_NAVIGATION_DID_NOT_REACH_ACCOUNT_MENU"};val nonce=r.state.value.stamp!!.nonce;click(s,r,"page-back");D14UiFixture.waitUntil("album back navigation settles before account switch"){e.state.value.accountKey==null||r.state.value.stamp?.nonce!=nonce&&r.state.value.phase!="LOADING"}
   }
  }
  FunctionalUi.login(s,e,role,reconfirm=androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("confirmDevice")=="true")
 }
 private fun open(s:ActivityScenario<MainActivity>,r:DiaryScreenModel){click(s,r,"nav-ours");ready(r,Screen.OURS);click(s,r,"ours-album");ready(r,Screen.ALBUM)}
 private fun add(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,count:Int=1):List<String>{for(i in 0 until count){FunctionalUi.select(i,if(i==0)"album-add"else"album-choose");ready(r,Screen.ALBUM_EDITOR);D14UiFixture.waitUntil("picked album original $i durable"){r.album.state.value.forms.size==i+1&&!r.album.state.value.busy&&r.album.state.value.forms.last().local!=null}};return r.album.state.value.forms.map{it.id}}
 private fun date(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,id:String,value:String,precision:String="day"){click(s,r,"album-precision-$id-$precision");D14UiFixture.text("album-date-$id",value)}
 private fun save(s:ActivityScenario<MainActivity>,r:DiaryScreenModel){click(s,r,"album-save");D14UiFixture.waitUntil("album individual authoritative acknowledgements",seconds=90){!r.album.state.value.busy&&r.album.state.value.forms.all{it.phase=="SAVED"}};assertEquals("本批照片已全部同步到纪念册",D14UiFixture.visibleText("album-editor-status"))}
 private fun filter(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,value:String,precision:String="day"){click(s,r,"album-filter-$precision");D14UiFixture.text("album-filter-value",value);val old=r.state.value.stamp!!.nonce;click(s,r,"album-filter-apply");D14UiFixture.waitUntil("album exact filter loaded"){r.state.value.stamp!!.nonce!=old&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 @Test fun ordinaryTwoPhotoJourneyDateCaptionFindAndOriginal()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");val r=D14UiFixture.navigator(s);open(s,r);val ids=add(s,r,2)
   assertTrue(r.album.state.value.forms.all{it.date.isEmpty()&&it.precision=="unknown"});date(s,r,ids[0],"2024-02-29");D14UiFixture.text("album-caption-${ids[0]}","那天的第一张照片");date(s,r,ids[1],"2024-02-29");D14UiFixture.text("album-caption-${ids[1]}","null");save(s,r)
   val originalHash=r.album.state.value.forms.first().local!!.sha256;D14UiFixture.screenshot("album-01-two-uploaded");click(s,r,"album-open-saved-${ids[0]}");ready(r,Screen.ALBUM_DETAIL);assertEquals(ids[0],r.state.value.entry!!.getString("id"));assertEquals("那天的第一张照片",D14UiFixture.visibleText("album-detail-caption"))
   assertNull(D14UiFixture.find("album-original"))
   D14PhysicalInput.tap(s,"album-view-photo")
   D14UiFixture.waitUntil("album actual original bytes drawn",seconds=60){r.album.viewer.value?.state?.value?.phase=="ORIGINAL"};assertEquals(originalHash,r.album.viewer.value!!.state.value.originalHash);D14UiFixture.waitUntil("same-day viewer found both new photographs"){r.album.viewer.value!!.state.value.photos.map{it.getString("id")}.containsAll(ids)};assertTrue(r.album.viewer.value!!.state.value.photos.all{it.optString("photoDate")=="2024-02-29"});D14UiFixture.screenshot("album-02-original");click(s,r,"album-viewer-close");click(s,r,"page-back");ready(r,Screen.ALBUM_EDITOR);click(s,r,"album-done");ready(r,Screen.ALBUM);filter(s,r,"2024-02-29");assertTrue(ids.all{id->r.state.value.rows.any{it.optString("id")==id}});D14UiFixture.screenshot("album-03-exact-date")
   click(s,r,"album-photo-${ids[1]}");ready(r,Screen.ALBUM_DETAIL);assertEquals("null",D14UiFixture.visibleText("album-detail-caption"));click(s,r,"album-edit");ready(r,Screen.ALBUM_EDITOR);assertEquals("literal text null must survive remote form hydration", "null",r.album.state.value.forms.single().caption);date(s,r,ids[1],"2024-03-01");save(s,r);click(s,r,"album-open-saved-${ids[1]}");ready(r,Screen.ALBUM_DETAIL);assertEquals("2024-03-01",r.state.value.entry!!.getString("photoDate"));assertEquals("date-only edit must preserve exact caption", "null",r.state.value.entry!!.getString("caption"));assertEquals("null",D14UiFixture.visibleText("album-detail-caption"));D14UiFixture.screenshot("album-03b-literal-null-date-edit")
  }
 }
 @Test fun uploaderAndAdminCanMaintainOtherRoleOnlyReads()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(s,r);val id=add(s,r).single();date(s,r,id,"2023",precision="year");D14UiFixture.text("album-caption-$id","只记得那一年");save(s,r);click(s,r,"album-open-saved-$id");ready(r,Screen.ALBUM_DETAIL)
   login(s,e,"ping");r=D14UiFixture.navigator(s);open(s,r);filter(s,r,"2023","year");click(s,r,"album-photo-$id");ready(r,Screen.ALBUM_DETAIL);assertNull(D14UiFixture.find("album-edit"));assertNull(D14UiFixture.find("album-delete"));assertEquals("year",r.state.value.entry!!.getString("datePrecision"));assertEquals("2023",r.state.value.entry!!.getString("photoDate"));D14UiFixture.screenshot("album-04-other-role-read")
   login(s,e,"admin");r=D14UiFixture.navigator(s);open(s,r);filter(s,r,"2023","year");click(s,r,"album-photo-$id");ready(r,Screen.ALBUM_DETAIL)
   val dateBounds=bounds("album-detail-date")
   val editBounds=bounds("album-edit")
   val photoBounds=bounds("album-view-photo")
   val deleteBounds=bounds("album-delete")
   val minTouchPx=(48*C01Fixture.context.resources.displayMetrics.density).roundToInt()
   assertTrue("edit follows the date on the same line",editBounds.left>=dateBounds.right&&editBounds.centerY() in dateBounds.top..dateBounds.bottom)
   assertTrue("delete sits inside the lower-right of the photo",photoBounds.contains(deleteBounds)&&deleteBounds.centerX()>photoBounds.centerX()&&deleteBounds.centerY()>photoBounds.centerY())
   assertTrue("delete has a 48dp touch target",deleteBounds.width()>=minTouchPx&&deleteBounds.height()>=minTouchPx)
   D14UiFixture.screenshot("album-detail-contextual-actions")
   D14PhysicalInput.tap(s,"album-edit");ready(r,Screen.ALBUM_EDITOR)
   D14PhysicalInput.back();ready(r,Screen.ALBUM_DETAIL)
   assertEquals(id,r.state.value.entry!!.getString("id"))
   assertEquals("2023",r.state.value.entry!!.getString("photoDate"))
   click(s,r,"album-edit");ready(r,Screen.ALBUM_EDITOR);date(s,r,id,"2023-05","month");D14UiFixture.text("album-caption-$id","管理员核对后的五月");save(s,r);click(s,r,"album-open-saved-$id");ready(r,Screen.ALBUM_DETAIL)
   assertEquals("2023-05",r.state.value.entry!!.getString("photoDate"))
   assertEquals("管理员核对后的五月",D14UiFixture.visibleText("album-detail-caption"))
   assertEquals("peng",r.state.value.entry!!.getString("uploaderRole"))
   D14PhysicalInput.tap(s,"album-delete")
   assertTrue(D14UiFixture.visibleText("album-delete-dialog").contains("无法撤销"))
   assertNull("touching the delete overlay must not open the viewer",r.album.viewer.value)
   D14PhysicalInput.back()
   D14UiFixture.waitUntil("cancel returns to the same photo"){D14UiFixture.find("album-delete-dialog")==null&&r.state.value.entry?.optString("id")==id}
   D14PhysicalInput.tap(s,"album-delete")
   click(s,r,"album-delete-confirm");D14UiFixture.waitUntil("album delete acknowledged"){r.state.value.entry==null};assertEquals("",r.state.value.notice);D14UiFixture.screenshot("album-05-deleted")
  }
 }
 @Test fun unfinishedDraftSurvivesBackRecreateAndAccountSwitchWithoutSending()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(s,r);val id=add(s,r).single();D14UiFixture.text("album-caption-$id","未点击上传，保留本机原稿");val batch=r.album.state.value.batchId;click(s,r,"album-done");ready(r,Screen.ALBUM);click(s,r,"album-drafts-summary");assertNotNull(D14UiFixture.node("album-draft-$batch"));s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.ALBUM)
   login(s,e,"ping");r=D14UiFixture.navigator(s);open(s,r);assertTrue((r.state.value.panel!!.getJSONArray("drafts")).let{a->(0 until a.length()).none{a.getJSONObject(it).getString("id")==id}})
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(s,r);click(s,r,"album-drafts-summary");click(s,r,"album-draft-$batch");ready(r,Screen.ALBUM_EDITOR);val f=r.album.state.value.forms.single{it.id==id};assertEquals("未点击上传，保留本机原稿",f.caption);assertEquals("unknown",f.precision);assertEquals("",f.date);assertNull(f.frozen);assertFalse(f.verified);assertNotNull(f.local);D14UiFixture.screenshot("album-06-durable-account-original")
  }
 }
 @Test fun actualBatchKeepsTwelveOriginalsAndDoesNotInheritDiaryNineLimit()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"admin");val r=D14UiFixture.navigator(s);open(s,r)
   for(i in 0 until 12){FunctionalUi.select(i%9,if(i==0)"album-add"else"album-choose");ready(r,Screen.ALBUM_EDITOR);D14UiFixture.waitUntil("album picker keeps original ${i+1}",seconds=60){r.album.state.value.forms.size==i+1&&!r.album.state.value.busy&&r.album.state.value.forms.all{it.local!=null}}}
   assertEquals(12,r.album.state.value.forms.size);assertEquals(12,r.album.state.value.forms.map{it.local!!.assetId}.distinct().size);assertNull("at twelve no add control offers a thirteenth",D14UiFixture.find("album-choose"));assertTrue(r.album.state.value.forms.all{it.revision==null&&it.frozen==null});val batch=r.album.state.value.batchId;click(s,r,"page-back");ready(r,Screen.ALBUM);assertEquals(12,r.state.value.panel!!.getJSONArray("drafts").let{a->(0 until a.length()).count{a.getJSONObject(it).getString("batchId")==batch}});D14UiFixture.screenshot("album-10-admin-twelve-durable")
  }
 }
 @Test fun conflictReviewUsesBusinessFieldsAndKeepsLocalWholeCaption()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(s,r);val id=add(s,r).single();date(s,r,id,"2025-03-08");D14UiFixture.text("album-caption-$id","最初已同步照片说明");save(s,r);click(s,r,"album-open-saved-$id");ready(r,Screen.ALBUM_DETAIL);click(s,r,"album-edit");ready(r,Screen.ALBUM_EDITOR);val local="  本机完整说明\n保留空白  ";D14UiFixture.text("album-caption-$id",local);FunctionalUi.hideIme(s)
   login(s,e,"admin");r=D14UiFixture.navigator(s);open(s,r);filter(s,r,"2025-03-08");click(s,r,"album-photo-$id");ready(r,Screen.ALBUM_DETAIL);click(s,r,"album-edit");ready(r,Screen.ALBUM_EDITOR);D14UiFixture.text("album-caption-$id","管理员后来核对的新说明");save(s,r)
   login(s,e,"peng");r=D14UiFixture.navigator(s);open(s,r);filter(s,r,"2025-03-08");click(s,r,"album-photo-$id");ready(r,Screen.ALBUM_DETAIL);click(s,r,"album-edit");ready(r,Screen.ALBUM_EDITOR);assertEquals(local,r.album.state.value.forms.single().caption);click(s,r,"album-save");D14UiFixture.waitUntil("album CAS retains local and frozen request"){r.album.state.value.forms.single().phase=="CONFLICT"};assertNotNull(r.album.state.value.forms.single().frozen);click(s,r,"album-review-$id");assertTrue(D14UiFixture.visibleText("album-review-synced").contains("管理员后来核对的新说明"));assertTrue(D14UiFixture.visibleText("album-review-local").contains(local));assertFalse(D14UiFixture.visibleText("album-review-dialog").contains("\"createdAt\""));D14UiFixture.screenshot("album-11-business-conflict");click(s,r,"album-review-confirm");D14UiFixture.waitUntil("album explicit review unlocks without sending"){r.album.state.value.forms.single().phase=="EDIT"};assertEquals(local,r.album.state.value.forms.single().caption);assertNull(r.album.state.value.forms.single().frozen);save(s,r)
  }
 }
 @Test fun font130AndImeKeepDateCaptionAndSaveReachable()=runBlocking {
  fun shell(command:String)=ParcelFileDescriptor.AutoCloseInputStream(D14UiFixture.instrumentation.uiAutomation.executeShellCommand(command)).use{it.readBytes().toString(Charsets.UTF_8).trim()}
  val previous=shell("settings get system font_scale");try{shell("settings put system font_scale 1.3");val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");val r=D14UiFixture.navigator(s);open(s,r);val id=add(s,r).single();date(s,r,id,"2024-06","month");D14UiFixture.text("album-caption-$id","较大字体与键盘下仍能完整编辑照片说明");D14UiFixture.screenshot("album-07-font130-ime")
   D14UiFixture.waitUntil("font130 visible input durable"){!r.album.state.value.pending}
   val bounds=android.graphics.Rect();var safe=android.graphics.Rect();var imeVisible=false
   D14UiFixture.node("album-save").performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   D14UiFixture.waitUntil("font130 ordinary scrolling puts enabled save wholly above open keyboard"){
    val node=D14UiFixture.find("album-save");node?.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);node?.getBoundsInScreen(bounds)
    s.onActivity{activity->val window=activity.windowManager.currentWindowMetrics.bounds;val insets=activity.window.decorView.rootWindowInsets;imeVisible=insets.isVisible(android.view.WindowInsets.Type.ime());val blocked=insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime());safe=android.graphics.Rect(window.left+blocked.left,window.top+blocked.top,window.right-blocked.right,window.bottom-blocked.bottom)}
    val minimum=(48*C01Fixture.context.resources.displayMetrics.density).toInt();imeVisible&&node!=null&&node.isEnabled&&node.isVisibleToUser&&bounds.width()>=minimum&&bounds.height()>=minimum&&safe.contains(bounds)
   }
   D14UiFixture.screenshot("album-08-font130-save-above-ime");C01Fixture.safe("album-font130-ime-bounds.json",JSONObject().put("imeVisible",imeVisible).put("saveBounds",bounds.toShortString()).put("safeBounds",safe.toShortString()).put("minimumTargetDp",48).put("ordinaryScroll",true))
   FunctionalUi.hideIme(s);assertTrue(D14UiFixture.node("album-save").isEnabled);D14UiFixture.screenshot("album-08-font130-save");click(s,r,"album-done");ready(r,Screen.ALBUM)}}finally{shell("settings put system font_scale ${previous.takeIf{it.toFloatOrNull()!=null}?:"1.0"}")}
 }
 /** Root fault controller gates one successful server commit whose response is lost. */
 @Test fun lostResponseChecksReceiptAndRetriesFrozenOperationAfterRecreate()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");var r=D14UiFixture.navigator(s);open(s,r);val id=add(s,r).single();D14UiFixture.text("album-caption-$id","原操作重试，不能重复新增照片");FunctionalUi.hideIme(s);D14UiFixture.waitUntil("retry draft durable"){!r.album.state.value.pending};C01Fixture.safe("album-loss-request.json",JSONObject().put("albumId",id));C01Fixture.waitFor("album-loss-ready");click(s,r,"album-save");D14UiFixture.waitUntil("album lost response frozen",seconds=60){r.album.state.value.forms.single().let{it.phase=="PENDING"&&it.frozen!=null}&&!r.album.state.value.busy};val frozen=r.album.state.value.forms.single().frozen!!;C01Fixture.safe("album-loss-received.json",JSONObject().put("albumId",id).put("operationId",JSONObject(frozen).getString("operationId")));C01Fixture.waitFor("album-loss-online-ready");s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.ALBUM_EDITOR);assertEquals(frozen,r.album.state.value.forms.single().frozen);save(s,r);assertEquals(1L,r.album.state.value.forms.single().revision);C01Fixture.safe("album-loss-result.json",JSONObject().put("albumId",id).put("operationId",JSONObject(frozen).getString("operationId")).put("revision",1));D14UiFixture.screenshot("album-09-retry-one-receipt")}
 }
 @Test fun partialBatchFailureKeepsOnlyFailedPhotoPendingAndRetriesItsOriginalOperation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");val r=D14UiFixture.navigator(s);open(s,r);val ids=add(s,r,2);C01Fixture.safe("album-partial-request.json",JSONObject().put("failAlbumId",ids[0]).put("successAlbumId",ids[1]));C01Fixture.waitFor("album-partial-ready");click(s,r,"album-save");D14UiFixture.waitUntil("one photo succeeded while other remains pending",seconds=90){val f=r.album.state.value.forms;!r.album.state.value.busy&&f[0].phase=="PENDING"&&f[1].phase=="SAVED"};val pending=r.album.state.value.forms.first();assertNotNull(pending.frozen);assertTrue(pending.verified);assertEquals(1L,r.album.state.value.forms.last().revision);C01Fixture.safe("album-partial-received.json",JSONObject().put("operationId",JSONObject(pending.frozen!!).getString("operationId")).put("failAlbumId",ids[0]).put("successAlbumId",ids[1]));D14UiFixture.screenshot("album-12-partial-preserved");C01Fixture.waitFor("album-partial-online-ready");save(s,r);assertTrue(r.album.state.value.forms.all{it.revision==1L});D14UiFixture.screenshot("album-13-partial-retry")}
 }
 @Test fun restoredAlbumCanReadIndependentBackup()=runBlocking {
  val target=JSONObject(java.io.File(C01Fixture.context.filesDir,"f018a0-album-restore-target.json").readText())
  val id=target.getString("albumId");val photoDate=target.getString("photoDate");val precision=target.getString("datePrecision");val caption=target.getString("caption");val sha=target.getString("originalSha256")
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->login(s,e,"peng");val r=D14UiFixture.navigator(s);open(s,r);filter(s,r,photoDate,precision);assertTrue("restored independent album appears in its exact date range",r.state.value.rows.any{it.getString("id")==id});click(s,r,"album-photo-$id");ready(r,Screen.ALBUM_DETAIL)
   val photo=r.state.value.entry!!;assertEquals(id,photo.getString("id"));assertEquals(photoDate,photo.getString("photoDate"));assertEquals(precision,photo.getString("datePrecision"));assertEquals(caption,photo.getString("caption"));assertEquals(caption,D14UiFixture.visibleText("album-detail-caption"));click(s,r,"album-view-photo");D14UiFixture.waitUntil("restored independent original bytes decoded",seconds=60){r.album.viewer.value?.state?.value?.phase=="ORIGINAL"};assertEquals(sha,r.album.viewer.value!!.state.value.originalHash);D14UiFixture.screenshot("album-restored-original");C01Fixture.safe("album-restore-result.json",JSONObject().put("albumId",id).put("photoDate",photoDate).put("datePrecision",precision).put("caption",caption).put("originalSha256",sha).put("ordinaryUiRead",true));click(s,r,"album-viewer-close")
  }
 }
}
