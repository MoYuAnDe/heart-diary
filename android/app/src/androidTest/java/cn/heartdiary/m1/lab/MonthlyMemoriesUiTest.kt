package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.os.Bundle
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Monthly tests wait for the real IME relayout before replacing a focused field. */
internal object MonthlyMemoryUiInput {
 fun text(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,value:String){
  val nonce=r.state.value.stamp?.nonce
  var previous:Rect?=null;var stable=0;var ime=false
  try{
   D14PhysicalInput.tap(s,tag)
   D14UiFixture.waitUntil("monthly focused field and IME settled: $tag"){
    assertEquals("input must remain on its original page",nonce,r.state.value.stamp?.nonce)
    s.onActivity{ime=it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true}
    val node=D14UiFixture.find(tag);val bounds=Rect();node?.getBoundsInScreen(bounds)
    val ready=ime&&node!=null&&node.isEnabled&&node.isEditable&&node.isFocused&&node.isVisibleToUser&&!bounds.isEmpty
    stable=if(ready&&previous==bounds)stable+1 else 0;previous=if(ready)Rect(bounds)else null
    stable>=3
   }
   D14UiFixture.instrumentation.waitForIdleSync()
   val args=Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}
   D14UiFixture.waitUntil("fresh focused monthly field accepts normal text input: $tag"){
    assertEquals(nonce,r.state.value.stamp?.nonce)
    val node=D14UiFixture.find(tag)
    node!=null&&node.isEnabled&&node.isEditable&&node.isFocused&&node.isVisibleToUser&&node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)
   }
   D14UiFixture.waitUntil("monthly input is visible and durably retained: $tag"){
    assertEquals(nonce,r.state.value.stamp?.nonce)
    val f=r.monthly.state.value
    val retained=when(tag){"monthly-title"->!f.pending&&f.title==value;"monthly-body"->!f.pending&&f.body==value;"monthly-summary"->!f.pending&&f.summary==value;"monthly-date-start"->!f.pending&&f.dateStart==value;else->true}
    D14UiFixture.find(tag)?.text?.toString()==value&&retained
   }
  }catch(e:AssertionError){
   val node=D14UiFixture.find(tag);val bounds=Rect();node?.getBoundsInScreen(bounds)
   C01Fixture.safe("monthly-input-failure.json",JSONObject().put("tag",tag).put("imeVisible",ime).put("nodeFound",node!=null).put("enabled",node?.isEnabled).put("editable",node?.isEditable).put("focused",node?.isFocused).put("visible",node?.isVisibleToUser).put("bounds",bounds.toShortString()).put("actions",node?.actionList?.map{it.id}.toString()).put("pageCurrent",r.state.value.stamp?.let(r::current)).put("formPhase",r.monthly.state.value.phase).put("formPending",r.monthly.state.value.pending))
   D14UiFixture.screenshot("monthly-input-failure");throw e
  }
 }
}

/** Actual rendered controls; data/API access below observes results only. */
class MonthlyMemoriesUiTest {
 private fun click(s:ActivityScenario<MainActivity>,tag:String){FunctionalUi.hideIme(s);D14UiFixture.click(tag);D14UiFixture.instrumentation.waitForIdleSync()}
 private fun text(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,value:String)=MonthlyMemoryUiInput.text(s,r,tag,value)
 private fun ready(r:DiaryScreenModel,target:Screen){D14UiFixture.waitUntil("monthly page loaded $target",40){r.state.value.screen==target&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private fun nav(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,target:Screen){val before=r.state.value.stamp?.nonce;click(s,tag);D14UiFixture.waitUntil("ordinary monthly navigation $tag",40){r.state.value.stamp?.nonce!=before&&r.state.value.screen==target&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private suspend fun login(s:ActivityScenario<MainActivity>,role:String):DiaryScreenModel{
  val e=LabEngine.get(C01Fixture.context)
  if(e.state.value.accountKey!=null){val r=D14UiFixture.navigator(s);var steps=0;while(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){check(steps++<20);val before=r.state.value.stamp?.nonce;click(s,"page-back");D14UiFixture.waitUntil("leave local page durably before account change"){r.state.value.stamp?.nonce!=before&&r.state.value.phase!="LOADING"}}}
  FunctionalUi.login(s,e,role,reconfirm=false);return D14UiFixture.navigator(s)
 }
 private fun open(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,month:String){nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"ours-monthly",Screen.MONTHLY_MEMORIES);text(s,r,"monthly-month-input",month);nav(s,r,"monthly-open",Screen.MONTHLY_MEMORY);assertEquals(month,r.state.value.id)}
 private suspend fun remote(r:DiaryScreenModel,month:String):JSONObject{val e=r.engine;val a=e.db.sessions().account(e.state.value.accountKey!!)!!;val result=e.api.call("GET","/api/v2/monthly-memories?month=$month",e.sessions.token(a));assertEquals(200,result.status);return result.body}
 private fun saved(){D14UiFixture.waitUntil("explicit monthly save confirmed",40){D14UiFixture.find("monthly-done")!=null};assertNotNull(D14UiFixture.find("monthly-done"))}

 @Test fun ordinaryManualCardSummarySourceAndSharedRead()=runBlocking {
  D14UiFixture.launch().use{s->var r=login(s,"peng");val month="2022-10";val title="A month to remember "+UUID.randomUUID().toString().take(6);val body="Our synthetic photograph\nA second line kept.";open(s,r,month)
   nav(s,r,if(r.state.value.panel?.optJSONObject("localDraft")!=null)"monthly-resume"else"monthly-add-event",Screen.MONTHLY_EDITOR);text(s,r,"monthly-title",title);text(s,r,"monthly-body",body);click(s,"monthly-precision-day");text(s,r,"monthly-date-start","2022-10-19");D14UiFixture.waitUntil("date input persisted before source selection"){!r.monthly.state.value.pending};click(s,"monthly-sources-toggle")
   val sourceTag="monthly-source-album_photo-1019-boundary-001"
   if(!D14UiFixture.visibleText(sourceTag).contains("已选择 · 取消关联"))D14PhysicalInput.tap(s,sourceTag)
   D14UiFixture.waitUntil("actual source selection persisted"){!r.monthly.state.value.pending&&r.monthly.state.value.sourceRefs.contains("1019-boundary-001")};D14UiFixture.screenshot("monthly-01-editor-source")
   click(s,"monthly-save");saved();s.recreate();r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("saved monthly editor survives recreation"){r.state.value.screen==Screen.MONTHLY_EDITOR&&r.state.value.phase=="READY"&&r.monthly.state.value.phase=="SAVED"};assertEquals(title,r.monthly.state.value.title);assertNull(r.monthly.state.value.frozen);nav(s,r,"monthly-done",Screen.MONTHLY_MEMORY);val detail=remote(r,month);val events=detail.getJSONArray("events");val event=(0 until events.length()).map{events.getJSONObject(it)}.single{it.optString("title")==title};val id=event.getString("id");assertEquals(body,event.getString("body"));assertEquals("2022-10-19",event.getString("dateStart"));assertEquals("day",event.getString("datePrecision"));assertEquals("1019-boundary-001",event.getJSONArray("sourceRefs").getJSONObject(0).getString("id"));D14UiFixture.screenshot("monthly-02-saved")
   nav(s,r,"monthly-open-source-$id-album_photo-1019-boundary-001",Screen.ALBUM_DETAIL);assertEquals("1019-boundary-001",r.state.value.id);assertEquals("1019 fixture photo 001",r.state.value.entry!!.getString("caption"));click(s,"album-view-photo");D14UiFixture.waitUntil("monthly source actual original",40){r.album.viewer.value?.state?.value?.phase=="ORIGINAL"};D14UiFixture.screenshot("monthly-03-source-original");click(s,"album-viewer-close");nav(s,r,"page-back",Screen.MONTHLY_MEMORY)
   nav(s,r,"monthly-edit-summary",Screen.MONTHLY_EDITOR);text(s,r,"monthly-summary","We kept a little memory.\nOur own words stay here.");click(s,"monthly-save");saved();nav(s,r,"monthly-done",Screen.MONTHLY_MEMORY);assertEquals("We kept a little memory.\nOur own words stay here.",remote(r,month).getString("summary"));D14UiFixture.screenshot("monthly-04-summary")
   r=login(s,"ping");open(s,r,month);assertEquals(title,remote(r,month).getJSONArray("events").let{a->(0 until a.length()).map{a.getJSONObject(it)}.single{it.getString("id")==id}}.getString("title"));D14UiFixture.screenshot("monthly-05-ping-shared")
   C01Fixture.safe("monthly-main.json",JSONObject().put("month",month).put("eventId",id).put("title",title).put("sourceId","1019-boundary-001").put("body",body).put("ordinaryUi",true).put("readOnlyApiAssertions",true));
  }
 }
 @Test fun ordinaryLargeFontKeyboardEmptyMonthAndAdminRead()=runBlocking {
  D14UiFixture.launch().use{s->var r=login(s,"ping");open(s,r,"2017-07");assertEquals("empty",remote(r,"2017-07").getString("status"));D14UiFixture.screenshot("monthly-13-empty-large-font")
   nav(s,r,"monthly-add-event",Screen.MONTHLY_EDITOR);text(s,r,"monthly-title","A long memory at large font");text(s,r,"monthly-body","Long text kept with its line breaks.\n".repeat(24));click(s,"monthly-precision-unknown");D14PhysicalInput.type(s,"monthly-title"," more");D14UiFixture.waitUntil("large-font local input durable"){!r.monthly.state.value.pending};D14UiFixture.screenshot("monthly-14-keyboard-large-font");D14PhysicalInput.tap(s,"monthly-save");saved();nav(s,r,"monthly-done",Screen.MONTHLY_MEMORY);assertTrue(remote(r,"2017-07").getJSONArray("events").length()>0);D14UiFixture.screenshot("monthly-15-saved-large-font")
   r=login(s,"admin");open(s,r,"2017-07");assertNotNull(D14UiFixture.node("monthly-read-only"));assertNull(D14UiFixture.find("monthly-add-event"));assertNull(D14UiFixture.find("monthly-edit-summary"));assertTrue(remote(r,"2017-07").getJSONArray("events").length()>0);D14UiFixture.screenshot("monthly-16-admin-read-only");C01Fixture.safe("monthly-font-role.json",JSONObject().put("fontScale",1.3).put("ordinaryUnknownDateSave",true).put("keyboardActualMeasuredSaveTouch",true).put("adminReadOnly",true))
  }
 }
}
