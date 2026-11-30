package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import cn.heartdiary.m1.lab.ui.ThumbnailRuntimeProbe
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Ordinary rendered controls. Repository/engine access observes durable results only. */
class MainFlow1017UiTest {
 private fun ready(r:DiaryScreenModel,s:Screen){D14UiFixture.waitUntil("1017 ready $s",40){r.state.value.screen==s&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private fun hide(){D14UiFixture.instrumentation.waitForIdleSync();D14UiFixture.find("hide-keyboard")?.performAction(AccessibilityNodeInfo.ACTION_CLICK);Thread.sleep(250)}
 private fun click(tag:String){hide();D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.instrumentation.waitForIdleSync();D14UiFixture.waitUntil("1017 ordinary click $tag"){
  val n=D14UiFixture.find(tag);val b=android.graphics.Rect();n?.getBoundsInScreen(b)
  if(n!=null&&n.isEnabled&&n.isVisibleToUser&&!b.isEmpty)n.performAction(AccessibilityNodeInfo.ACTION_CLICK)else{n?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);false}
 };D14UiFixture.instrumentation.waitForIdleSync()}
 private fun nav(r:DiaryScreenModel,tag:String,s:Screen){val before=r.state.value.stamp?.nonce;click(tag);D14UiFixture.waitUntil("1017 navigation $tag",40){r.state.value.stamp?.nonce!=before&&r.state.value.screen==s&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private fun login(s:ActivityScenario<MainActivity>,e:LabEngine,role:String="peng"):DiaryScreenModel{hide();FunctionalUi.login(s,e,role);return D14UiFixture.navigator(s)}
 private fun shot(name:String){hide();Thread.sleep(600);D14UiFixture.screenshot("1017-$name")}
 private fun text(r:DiaryScreenModel,tag:String,value:String){D14UiFixture.text(tag,value);hide();D14UiFixture.waitUntil("1017 input settled"){!r.state.value.formPending}}
 private fun ours(r:DiaryScreenModel){nav(r,"nav-stories",Screen.STORIES);nav(r,"nav-ours",Screen.OURS)}
 private fun allStories(r:DiaryScreenModel){click("stories-month");click("month-all");D14UiFixture.waitUntil("all months"){r.state.value.reading.month==null&&!r.state.value.reading.calendar};if(r.state.value.reading.favoritesOnly)click("stories-favorites");if(r.state.value.filter.isNotEmpty())text(r,"story-filter","");D14UiFixture.waitUntil("all story filters cleared"){!r.state.value.reading.favoritesOnly&&r.state.value.filter.isEmpty()}}
 /** Reuse the reading batch's visible-viewport touch approach for a bottom-row date. */
 private fun calendarDay(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,date:String){
  var quiet=0;D14UiFixture.waitUntil("calendar IME settled"){D14UiFixture.find("hide-keyboard")?.performAction(AccessibilityNodeInfo.ACTION_CLICK);val ime=D14UiFixture.instrumentation.uiAutomation.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD};quiet=if(!ime)quiet+1 else 0;quiet>=3}
  D14UiFixture.waitUntil("calendar state applied"){r.state.value.reading.calendar};val tag="calendar-$date";var last=android.graphics.Rect();var stable=0
  D14UiFixture.waitUntil("calendar date fully within reading viewport"){
   val n=D14UiFixture.node(tag);val list=D14UiFixture.node("stories-list");val viewport=android.graphics.Rect();list.getBoundsInScreen(viewport);val bar=android.graphics.Rect();D14UiFixture.find("nav-stories")?.getBoundsInScreen(bar);if(!bar.isEmpty)viewport.bottom=minOf(viewport.bottom,bar.top)
   val b=android.graphics.Rect();n.getBoundsInScreen(b)
   if(n.isVisibleToUser&&viewport.contains(b)){stable=if(b==last)stable+1 else 1;last=b;stable>=2}else{stable=0;list.performAction(if(b.top<viewport.top)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(400);false}
  };D14PhysicalInput.tap(s,tag);D14UiFixture.waitUntil("ordinary date selected"){r.state.value.reading.day==date}
 }

 @Test fun unsentSuggestionDraftUsesAccurateStatus()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e);ours(r);nav(r,"ours-suggestions",Screen.SUGGESTIONS);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR)
   D14UiFixture.text("suggestion-title","【1017示例】还想一起散步");D14UiFixture.text("suggestion-description","这是一份本机草稿，尚未提交。🌿");hide();D14UiFixture.waitUntil("suggestion durable"){!r.suggestions.state.value.pending};val id=r.suggestions.state.value.id
   s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.SUGGESTION_EDITOR);shot("suggestion-restored-draft")
   assertNull(r.suggestions.state.value.frozen);assertNull(r.suggestions.state.value.revision);assertEquals("已恢复本机草稿，尚未提交。",r.suggestions.state.value.message)
   assertFalse(D14UiFixture.visibleText("suggestion-editor").contains("原请求"));C01Fixture.safe("main-flow-draft.json",JSONObject().put("draftId",id).put("unsent",true).put("frozen",false).put("message",r.suggestions.state.value.message))
  }
 }

 @Test fun stickerOnlyDiaryIsReadableInDetail()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e);nav(r,"new-draft",Screen.EDITOR)
   D14UiFixture.waitUntil("real catalog loaded"){r.state.value.catalogs?.optJSONArray("stickers")?.length()?.let{it>0}==true}
   val sticker=r.state.value.catalogs!!.getJSONArray("stickers").getJSONObject(0);val asset=sticker.optString("assetId",sticker.optString("asset_id"));assertTrue(asset.isNotBlank());click("extra-toggle");FunctionalUi.textButton(sticker.getString("label"))
   D14UiFixture.waitUntil("selected sticker durable"){r.state.value.editor?.fields?.optString("stickerId")==sticker.getString("id")&&!r.state.value.formPending}
   click("submit");D14UiFixture.waitUntil("sticker-only actual save",60){r.state.value.editor?.operation?.state=="ACK"};val id=r.state.value.id!!
   nav(r,"nav-stories",Screen.STORIES);allStories(r);nav(r,"entry-row-$id",Screen.DETAIL);shot("sticker-only-detail")
   assertEquals("",r.state.value.entry!!.getString("text"));assertNotNull("pure-sticker entry must display its real sticker",D14UiFixture.find("detail-sticker"));D14UiFixture.node("thumbnail-ready-"+asset)
   r=login(s,e,"ping");allStories(r)
   suspend fun activity():JSONObject {val p=r.state.value.stamp!!;val a=e.pageSession(p.scope);val response=e.api.call("GET","/api/v2/notifications?scope=all",a.token);assertEquals(200,response.status);val rows=response.body.getJSONArray("notifications");return (0 until rows.length()).map{rows.getJSONObject(it)}.single{it.optString("entityId")==id&&it.optString("type")=="entry_created"}}
   assertTrue(activity().isNull("readAt"));val held=AtomicBoolean(false);val release=CompletableDeferred<Unit>()
   ThumbnailRuntimeProbe.beforePublish={page,asset->if(page.scope.accountKey=="ping"&&asset==asset){held.set(true);release.await()}}
   try{nav(r,"entry-row-$id",Screen.DETAIL);D14UiFixture.waitUntil("real bitmap held before display"){held.get()};Thread.sleep(1200);assertTrue("empty text and image still loading do not mark activity read",activity().isNull("readAt"));shot("sticker-before-bitmap")
    release.complete(Unit);D14UiFixture.node("thumbnail-ready-"+asset);D14UiFixture.waitUntil("actually displayed sticker marks only activity"){runBlocking{!activity().isNull("readAt")}}
    val p=r.state.value.stamp!!;val receipt=e.api.call("GET","/api/v2/read-receipts",e.pageSession(p.scope).token);assertEquals(200,receipt.status);assertFalse("diaries have no third content-receipt type",receipt.body.toString().contains(id));shot("sticker-visible-peer")
   }finally{release.complete(Unit);ThumbnailRuntimeProbe.beforePublish=null}
   C01Fixture.safe("main-flow-sticker.json",JSONObject().put("entryId",id).put("stickerId",sticker.getString("id")).put("assetId",asset).put("ordinaryUi",true).put("bitmapHoldIsObservationOnly",true).put("noActivityReadBeforeBitmap",true).put("noNewContentReceipt",true))
  }
 }

 @Test fun ordinarySavedPhotoStoryJourney()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->val r=login(s,e);nav(r,"nav-home",Screen.HOME);shot("01-home")
   nav(r,"home-write",Screen.EDITOR);val body="【1017示例】一起走过的晴天，想把照片和这一刻都留下来。🌿";text(r,"editor-text",body)
   for(i in 0..1){FunctionalUi.select(i);D14UiFixture.waitUntil("ordinary selected original $i",40){r.state.value.editor?.photos?.size==i+1&&!r.state.value.editor!!.pendingSelection}}
   click("extra-toggle");click("editor-favorite");D14UiFixture.waitUntil("favorite durable"){r.state.value.editor?.fields?.optBoolean("favorite")==true&&!r.state.value.formPending}
   click("editor-mood-open")
   val mood=r.state.value.catalogs!!.getJSONArray("moods").getJSONObject(0);click("editor-mood-option-"+mood.getString("id"));D14UiFixture.waitUntil("mood durable"){r.state.value.editor?.fields?.optString("moodOptionId")==mood.getString("id")&&!r.state.value.formPending};click("extra-toggle")
   shot("02-editor-two-photos");click("submit");D14UiFixture.waitUntil("actual photo diary saved",90){r.state.value.editor?.operation?.state=="ACK"};val id=r.state.value.id!!;val date=r.state.value.editor!!.fields.getString("date");val ordered=r.state.value.editor!!.photos.map{it.attachmentId};shot("03-saved-read-entry")
   nav(r,"saved-entry-open",Screen.DETAIL);assertEquals(id,r.state.value.id);assertEquals(body,r.state.value.entry!!.getString("text"));D14UiFixture.waitUntil("catalog mood visible"){D14UiFixture.find("detail-flags")?.text?.toString()?.contains(mood.getString("label"))==true};shot("04-detail")
   click("detail-photo-0");D14UiFixture.waitUntil("first actual original",60){r.viewer.value?.state?.value?.phase=="ORIGINAL"};shot("05-original");FunctionalUi.textButton("下一张");D14UiFixture.waitUntil("second current entry original",60){r.viewer.value?.state?.value?.index==1&&r.viewer.value?.state?.value?.phase=="ORIGINAL"};assertEquals(ordered,r.viewer.value!!.photos.map{it.attachmentId});click("viewer-close")
   nav(r,"page-back",Screen.EDITOR);nav(r,"nav-stories",Screen.STORIES);allStories(r);if(D14UiFixture.find("story-filter")==null)click("story-search");text(r,"story-filter","1017示例");click("stories-favorites");D14UiFixture.waitUntil("real favorite filter"){r.state.value.reading.favoritesOnly};shot("06-stories-search-favorite");nav(r,"entry-row-$id",Screen.DETAIL);nav(r,"page-back",Screen.STORIES);assertTrue(r.state.value.reading.favoritesOnly);assertEquals("1017示例",r.state.value.filter)
   click("stories-calendar-mode");calendarDay(s,r,date);shot("07-calendar-day");nav(r,"entry-row-$id",Screen.DETAIL);nav(r,"page-back",Screen.STORIES);assertEquals(date,r.state.value.reading.day)
   nav(r,"nav-ours",Screen.OURS);shot("08-ours");C01Fixture.safe("main-flow-ordinary.json",JSONObject().put("entryId",id).put("date",date).put("ordinaryLogin",true).put("systemPicker",true).put("photoCount",2).put("savedThenRead",true).put("searchFavoriteCalendarReturn",true).put("orderedAttachments",org.json.JSONArray(ordered)))
  }
 }

 @Test fun oursEntrancesAndKeySaves()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->val r=login(s,e);ours(r);assertNull(D14UiFixture.find("edit-start"));nav(r,"edit-profile-peng",Screen.PROFILE)
   val name=r.couple.state.value.name;D14UiFixture.text("profile-name",name.ifBlank{"成员一"});hide();click("profile-save");D14UiFixture.waitUntil("profile saved"){r.couple.state.value.phase=="SAVED"};nav(r,"profile-done",Screen.OURS)
   nav(r,"ours-events",Screen.EVENTS);nav(r,"event-new",Screen.EVENT_EDITOR);D14UiFixture.text("event-title","【1017示例】周末散步");D14UiFixture.text("event-date","2026-11-02");hide();click("event-save");D14UiFixture.waitUntil("event saved"){r.events.state.value.phase=="SAVED"};val eventId=r.events.state.value.id;shot("ours-event-saved");nav(r,"event-done",Screen.EVENTS);assertTrue(r.state.value.rows.any{it.optString("id")==eventId});nav(r,"page-back",Screen.OURS)
   nav(r,"ours-wishes",Screen.WISHES);nav(r,"wish-new",Screen.WISH_EDITOR);D14UiFixture.text("wish-text","【1017示例】一起找一家喜欢的小店");hide();click("wish-save");D14UiFixture.waitUntil("wish saved"){r.wishes.state.value.phase=="SAVED"};val wishId=r.wishes.state.value.id;shot("ours-wish-saved");nav(r,"page-back",Screen.WISHES);assertTrue(r.state.value.rows.any{it.optString("id")==wishId});nav(r,"page-back",Screen.OURS)
   nav(r,"ours-moods",Screen.MOODS);click("mood-today");D14UiFixture.waitUntil("today mood read"){r.moods.view.value.phase=="READY"};if(r.moods.state.value.phase in listOf("SAVED","DELETED"))click("mood-edit-again");val option=r.moods.view.value.options.first();click("mood-option-"+option.getString("moodKey"));D14UiFixture.waitUntil("mood choice durable"){!r.moods.state.value.pending};click("mood-save");D14UiFixture.waitUntil("today mood saved"){r.moods.state.value.phase=="SAVED"};shot("ours-mood-saved");nav(r,"page-back",Screen.OURS)
   nav(r,"ours-questions",Screen.QUESTIONS);D14UiFixture.waitUntil("question read"){r.questions.view.value.phase=="READY"};if(D14UiFixture.find("question-assign")!=null)click("question-assign");D14UiFixture.waitUntil("question assigned"){r.questions.state.value.assignmentId.isNotBlank()};if(D14UiFixture.find("question-edit-again")!=null)click("question-edit-again");D14UiFixture.text("question-text","【1017示例】想把平常的小事好好告诉你。🌿");hide();D14UiFixture.waitUntil("answer durable"){!r.questions.state.value.pending};click("question-save");D14UiFixture.waitUntil("answer saved"){r.questions.state.value.phase=="SAVED"};shot("ours-question-saved");nav(r,"page-back",Screen.OURS)
   nav(r,"ours-suggestions",Screen.SUGGESTIONS);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR);D14UiFixture.text("suggestion-title","【1017示例】保留温柔的日常");hide();D14UiFixture.waitUntil("suggestion durable"){!r.suggestions.state.value.pending};click("suggestion-save");D14UiFixture.waitUntil("suggestion saved"){r.suggestions.state.value.phase=="SAVED"};shot("ours-suggestion-saved");nav(r,"suggestion-done",Screen.SUGGESTIONS);nav(r,"page-back",Screen.OURS)
   C01Fixture.safe("main-flow-ours.json",JSONObject().put("ordinaryProfileEventWishMoodQuestionSuggestionSaves",true).put("normalAccountNoStartManagement",true).put("eventId",eventId).put("wishId",wishId))
  }
 }

 @Test fun largeFontChangedPagesAndAdminEntrance()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"admin");ours(r);assertNotNull(D14UiFixture.node("edit-start"));assertNull(D14UiFixture.find("ours-note-write"));nav(r,"ours-questions",Screen.QUESTION_CATALOG);shot("font130-admin-question-catalog");nav(r,"page-back",Screen.OURS)
   val original=mutableMapOf<String,String>();for(role in listOf("peng","ping")){nav(r,"edit-profile-$role",Screen.PROFILE);original[role]=r.couple.state.value.name;D14UiFixture.text("profile-name",if(role=="peng")"陪你慢慢走过每一个晴天"else"和你一起记下每一份心动");hide();click("profile-save");D14UiFixture.waitUntil("long profile saved"){r.couple.state.value.phase=="SAVED"};nav(r,"profile-done",Screen.OURS)}
   nav(r,"nav-home",Screen.HOME);shot("font130-home-long-names");val bounds=org.json.JSONArray();for(role in listOf("peng","ping")){val n=D14UiFixture.node("home-name-$role");val b=android.graphics.Rect();n.getBoundsInScreen(b);assertTrue("long name stays within phone width",b.left>=0&&b.right<=C01Fixture.context.resources.displayMetrics.widthPixels);bounds.put(JSONObject().put("role",role).put("bounds",b.toShortString()).put("text",n.text?.toString()))};assertTrue(C01Fixture.context.resources.configuration.fontScale>=1.29f);assertTrue(D14UiFixture.visibleText("home-questions").contains("维护每日一问的题目"));assertFalse(D14UiFixture.visibleText("home-questions").contains("读取失败"));nav(r,"home-questions-open",Screen.QUESTION_CATALOG);nav(r,"page-back",Screen.HOME)
   nav(r,"nav-ours",Screen.OURS);for(role in listOf("peng","ping")){nav(r,"edit-profile-$role",Screen.PROFILE);D14UiFixture.text("profile-name",original.getValue(role));hide();click("profile-save");D14UiFixture.waitUntil("original profile restored via UI"){r.couple.state.value.phase=="SAVED"};nav(r,"profile-done",Screen.OURS)}
   r=login(s,e,"peng");nav(r,"nav-home",Screen.HOME);nav(r,"home-write",Screen.EDITOR);D14UiFixture.text("editor-text","【1017示例】大字输入与键盘都在这里。🌿");D14PhysicalInput.tap(s,"editor-text");D14UiFixture.waitUntil("actual editor IME"){D14UiFixture.instrumentation.uiAutomation.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD}};D14UiFixture.screenshot("1017-font130-editor-ime");assertTrue(D14UiFixture.node("submit").isVisibleToUser);hide();nav(r,"nav-stories",Screen.STORIES);allStories(r);shot("font130-stories");val material=r.state.value.rows.first{it.optString("date")==java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()&&it.optString("stickerId").let{v->v.isNotBlank()&&v!="null"}};nav(r,"entry-row-"+material.getString("id"),Screen.DETAIL);D14UiFixture.node("detail-sticker");shot("font130-detail-sticker");nav(r,"page-back",Screen.STORIES);nav(r,"nav-ours",Screen.OURS);shot("font130-ours");nav(r,"ours-notifications",Screen.NOTIFICATIONS);shot("font130-notifications");nav(r,"page-back",Screen.OURS);nav(r,"ours-suggestions",Screen.SUGGESTIONS);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR);D14UiFixture.text("suggestion-title","【1017示例】大字草稿");hide();s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.SUGGESTION_EDITOR);shot("font130-suggestion-draft");assertNull(r.suggestions.state.value.frozen)
   C01Fixture.safe("main-flow-font130.json",JSONObject().put("fontScale",C01Fixture.context.resources.configuration.fontScale).put("nameBounds",bounds).put("originalNamesRestoredThroughUi",true).put("adminQuestionCatalogAndRestrictedStart",true))
  }
 }

 @Test fun networkFailureThenOrdinaryRetry()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->val r=login(s,e);nav(r,"nav-home",Screen.HOME);C01Fixture.safe("main-flow-offline-request.json",JSONObject().put("ordinaryHome",true));C01Fixture.waitFor("main-flow-offline-ready");click("nav-ours");D14UiFixture.waitUntil("real network error page"){r.state.value.screen==Screen.OURS&&r.state.value.phase=="NETWORK_ERROR"};shot("network-failure");assertNotNull(D14UiFixture.find("page-error"));C01Fixture.safe("main-flow-offline-shown.json",JSONObject().put("phase",r.state.value.phase));C01Fixture.waitFor("main-flow-online-ready");FunctionalUi.textButton("重试读取");ready(r,Screen.OURS);shot("network-recovered");C01Fixture.safe("main-flow-network.json",JSONObject().put("connectionClosedByExistingOfflineControl",true).put("ordinaryRetryRecovered",true))}
 }

 @Test fun unansweredQuestionHistoryKeepsPeerAnswerOnServer()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->val r=login(s,e,"ping");ours(r);nav(r,"ours-questions",Screen.QUESTIONS);click("question-today");D14UiFixture.waitUntil("real today question read"){r.questions.view.value.phase=="READY"&&r.questions.view.value.day!=null};val day=r.questions.view.value.day!!;val date=day.getString("date")
   assertFalse("peer answer is absent from the actual service projection",day.getJSONObject("answers").has("0"));assertNotNull(D14UiFixture.node("question-peer-locked"));shot("question-today-locked")
   nav(r,"question-history",Screen.QUESTIONS);D14UiFixture.waitUntil("actual past history loaded"){r.questions.view.value.history&&r.questions.view.value.items.isNotEmpty()};shot("question-history");val historicalDate=r.questions.view.value.items.first{!it.getJSONArray("answered").getBoolean(1)}.getString("date");nav(r,"question-day-$historicalDate",Screen.QUESTION_DAY);assertEquals(historicalDate,r.questions.view.value.day!!.getString("date"));assertFalse(r.questions.view.value.day!!.getJSONObject("answers").has("0"));assertNotNull(D14UiFixture.node("question-peer-locked"));shot("question-history-correct-locked-day")
   C01Fixture.safe("main-flow-question-history.json",JSONObject().put("today",date).put("historicalDate",historicalDate).put("originalQuestionHistoryTarget",true).put("unansweredPeerBodyAbsentFromServiceProjection",true))
  }
 }
}
