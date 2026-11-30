package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import android.view.accessibility.AccessibilityNodeInfo
import java.util.UUID

/** Rendered ordinary controls only. Repository access observes state. */
class SuggestionsUiTest {
 private fun ready(r:DiaryScreenModel,s:Screen){observed=r;D14UiFixture.waitUntil("suggestions ready $s"){r.state.value.screen==s&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private fun hideIme(){D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(350);var quiet=0;D14UiFixture.waitUntil("suggestion IME settled"){
  D14UiFixture.find("hide-keyboard")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
  val ime=D14UiFixture.instrumentation.uiAutomation.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD}
  quiet=if(!ime&&D14UiFixture.find("hide-keyboard")==null)quiet+1 else 0;quiet>=3
 }}
 private var observed:DiaryScreenModel?=null
 private fun click(tag:String){
  hideIme()
  var bounds=android.graphics.Rect();val samples=org.json.JSONArray()
  try{
   // Existing fixture reveals ordinary menus/scroll containers. Resolve the
   // tagged node again after reveal: accessibility targets its action directly,
   // so a scroll animation cannot redirect a coordinate tap to a sibling chip.
   D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   D14UiFixture.instrumentation.waitForIdleSync()
   D14UiFixture.waitUntil("visible ordinary accessibility action $tag"){
    val n=D14UiFixture.find(tag);bounds=android.graphics.Rect();n?.getBoundsInScreen(bounds)
    val usable=n!=null&&n.isEnabled&&n.isVisibleToUser&&!bounds.isEmpty
    if(samples.length()<30)samples.put(JSONObject().put("bounds",bounds.toShortString()).put("enabled",n?.isEnabled).put("visible",n?.isVisibleToUser).put("actions",n?.actionList?.map{it.id}.toString()))
    if(usable)n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    else{n?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);false}
   }
   D14UiFixture.instrumentation.waitForIdleSync()
  }catch(t:Throwable){val r=observed;val f=r?.suggestions?.state?.value;val j=JSONObject().put("tag",tag).put("screen",r?.state?.value?.screen?.name).put("pagePhase",r?.state?.value?.phase).put("account",r?.state?.value?.stamp?.scope?.accountKey).put("formId",f?.id).put("formPhase",f?.phase).put("status",f?.status).put("pending",f?.pending).put("leaving",f?.leaving).put("bounds",bounds.toShortString()).put("samples",samples);C01Fixture.safe("suggestions-click-failure.json",j);println("SUGGESTIONS_CLICK_DIAGNOSTIC $j");D14UiFixture.screenshot("suggestions-click-failure");throw t}
 }
 private fun chooseStatus(r:DiaryScreenModel,status:String){
  click("suggestion-status-$status")
  try{D14UiFixture.waitUntil("ordinary status chip selected $status before save"){r.suggestions.state.value.status==status&&!r.suggestions.state.value.pending};assertEquals(status,r.suggestions.state.value.status)}
  catch(t:Throwable){val f=r.suggestions.state.value;val j=JSONObject().put("expected",status).put("actual",f.status).put("suggestionId",f.id).put("phase",f.phase).put("pending",f.pending);C01Fixture.safe("suggestions-status-action-failure.json",j);println("SUGGESTIONS_STATUS_ACTION_DIAGNOSTIC $j");D14UiFixture.screenshot("suggestions-status-action-failure");throw t}
 }
 private fun nav(r:DiaryScreenModel,tag:String,s:Screen){observed=r;val before=r.state.value.stamp?.nonce;click(tag);D14UiFixture.waitUntil("suggestion navigation $tag"){r.state.value.stamp?.nonce!=before&&r.state.value.screen==s&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 private fun returnToTabs(r:DiaryScreenModel){
  var attempts=0
  while(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){
   check(attempts++<8){"SUGGESTION_TEST_PARENT_ROUTE_MISSING"}
   val before=r.state.value.stamp?.nonce
   click("page-back")
   D14UiFixture.waitUntil("ordinary parent navigation"){r.state.value.stamp?.nonce!=before&&r.state.value.phase=="READY"&&!r.state.value.busy}
  }
 }
 private fun login(s:ActivityScenario<MainActivity>,e:LabEngine,role:String):DiaryScreenModel{
  hideIme()
  if(e.state.value.accountKey!=null){ours(D14UiFixture.navigator(s));click("logout");D14UiFixture.waitUntil("ordinary logout through Our page"){e.state.value.accountKey==null}}
  D14UiFixture.waitUntil("actual login or device access gate"){D14UiFixture.find("password")!=null||D14UiFixture.find("device-access-check")!=null}
  if(D14UiFixture.find("password")==null){
   if(D14UiFixture.find("device-access-legacy")==null){
    click("device-access-check")
    D14UiFixture.waitUntil("synthetic service exposes its existing login entry"){D14UiFixture.find("device-access-legacy")!=null}
   }
   click("device-access-legacy")
  }
  Security1024Ui.loginAttempt(s,e,role,C01Fixture.password(role),true)
  val r=D14UiFixture.navigator(s);returnToTabs(r)
  if(r.state.value.screen!=Screen.STORIES)nav(r,"nav-stories",Screen.STORIES)else ready(r,Screen.STORIES)
  return r
 }
 private fun ours(r:DiaryScreenModel){returnToTabs(r);if(r.state.value.screen!=Screen.OURS)nav(r,"nav-ours",Screen.OURS)else ready(r,Screen.OURS)}
 private fun open(r:DiaryScreenModel,id:String?=null){ours(r);nav(r,"ours-suggestions",Screen.SUGGESTIONS);if(id!=null)nav(r,"suggestion-row-$id",Screen.SUGGESTION_EDITOR)}
 private fun center(r:DiaryScreenModel){ours(r);nav(r,"ours-notifications",Screen.NOTIFICATIONS);D14UiFixture.waitUntil("suggestion center settled"){!r.state.value.busy&&r.state.value.panel!=null}}
 private fun save(r:DiaryScreenModel){hideIme();D14UiFixture.waitUntil("visible suggestion durable"){!r.suggestions.state.value.pending};click("suggestion-save");D14UiFixture.waitUntil("suggestion saved"){r.suggestions.state.value.phase=="SAVED"}}
 private fun create(r:DiaryScreenModel,title:String,description:String=""):String{open(r);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR);D14UiFixture.text("suggestion-title",title);if(description.isNotEmpty())D14UiFixture.text("suggestion-description",description);save(r);return r.suggestions.state.value.id}
 private fun card(r:DiaryScreenModel,id:String,type:String)=r.state.value.rows.first{it.optString("entityId")==id&&it.optString("type")==type}
 @Test fun extendedGraphemeValidation(){
  assertEquals("尚未完成",cn.heartdiary.m1.lab.ui.suggestionCompletionLabel(JSONObject().put("status","idea").put("completedAt",JSONObject.NULL)))
  assertEquals("尚未完成",cn.heartdiary.m1.lab.ui.suggestionCompletionLabel(JSONObject().put("status","doing").put("completedAt",JSONObject.NULL)))
  assertEquals("完成时间：未知（旧资料未记载）",cn.heartdiary.m1.lab.ui.suggestionCompletionLabel(JSONObject().put("status","done").put("completedAt",JSONObject.NULL)))
  assertEquals("2026-10-31 00:30（北京时间）",cn.heartdiary.m1.lab.ui.suggestionTimeLabel("2026-10-30T16:30:00Z"))
  assertEquals("2026-10-31 00:30（北京时间）",cn.heartdiary.m1.lab.ui.suggestionTimeLabel("2026-10-30T17:30:00+01:00"))
  assertEquals("完成时间：2026-10-31 00:30（北京时间）",cn.heartdiary.m1.lab.ui.suggestionCompletionLabel(JSONObject().put("status","done").put("completedAt","2026-10-30T16:30:00Z")))
  assertEquals("未知（旧资料未记载）",cn.heartdiary.m1.lab.ui.suggestionTimeLabel(null))
  assertEquals("旧资料原时间",cn.heartdiary.m1.lab.ui.suggestionTimeLabel("旧资料原时间"))
  assertEquals("暂不实施",cn.heartdiary.m1.lab.ui.suggestionStatusLabel("wont_do"))
  assertEquals(1,SuggestionRules.count("e\u0301"));assertEquals(1,SuggestionRules.count("👨‍👩‍👧‍👦"))
  assertTrue(SuggestionRules.valid("👨‍👩‍👧‍👦".repeat(100),""));assertFalse(SuggestionRules.valid("a".repeat(101),""));assertFalse(SuggestionRules.valid("  ",""))
  assertTrue(SuggestionRules.valid("想法","e\u0301".repeat(5000)));assertFalse(SuggestionRules.valid("想法","a".repeat(5001)))
 }
 @Test fun ordinarySuggestionNotificationJourney()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");val title="让小空间更贴心 1016 "+UUID.randomUUID().toString().take(6);val id=create(r,title,"想为我们的回忆补充一个小想法。");D14UiFixture.screenshot("suggestions-01-peng-created")
   r=login(s,e,"ping");center(r);val created=card(r,id,"suggestion_created");D14UiFixture.screenshot("suggestions-02-ping-center");nav(r,"notification-row-${created.getString("id")}",Screen.SUGGESTION_EDITOR);assertEquals(id,r.suggestions.state.value.id);assertEquals(title,r.suggestions.state.value.title);assertNull(D14UiFixture.find("suggestion-description"));assertEquals("ordinary detail title appears once",1,D14UiFixture.visibleText("suggestion-editor").split(title).size-1);assertFalse("ordinary detail omits reconciliation revision",D14UiFixture.visibleText("suggestion-editor").contains("版本："));assertEquals("待评估",D14UiFixture.visibleText("suggestion-current-state"));assertNull("unfinished status does not need a duplicate completion label",D14UiFixture.find("suggestion-completion"));val displayTime=D14UiFixture.visibleText("suggestion-created-time");assertTrue("ordinary created time is Beijing business time",displayTime.contains("（北京时间）"));assertFalse("ordinary created time is formatted",displayTime.contains("T"));D14UiFixture.screenshot("suggestions-03-ping-same-detail")
   r=login(s,e,"admin");open(r,id);chooseStatus(r,"doing");save(r);D14UiFixture.screenshot("suggestions-04-admin-processed")
   r=login(s,e,"peng");center(r);val changed=card(r,id,"suggestion_status_changed");D14UiFixture.screenshot("suggestions-05-peng-center");nav(r,"notification-row-${changed.getString("id")}",Screen.SUGGESTION_EDITOR);assertEquals(id,r.suggestions.state.value.id);assertEquals("doing",r.suggestions.state.value.status);D14UiFixture.screenshot("suggestions-06-peng-same-detail")
  }
 }
 @Test fun pingProposesPengProcessesAndPingSeesResult()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->
   var r=login(s,e,"ping")
   val id=create(r,"周末一起做早餐","试试一起做一顿简单的早餐。")
   assertEquals("待评估",D14UiFixture.visibleText("suggestion-current-state"))
   assertNull(D14UiFixture.find("suggestion-status-doing"))
   D14UiFixture.screenshot("1038-ping-proposed")
   r=login(s,e,"peng");open(r,id)
   assertEquals("待评估",D14UiFixture.visibleText("suggestion-current-state"))
   assertFalse(r.suggestions.state.value.canEditDescription)
   val choices=linkedMapOf("idea" to "待评估","backlog" to "已列入计划","doing" to "进行中","done" to "已完成","wont_do" to "暂不实施")
   for((status,label) in choices){
    val tag="suggestion-status-$status"
    assertTrue(D14UiFixture.node(tag).isEnabled)
    assertEquals(label,D14UiFixture.visibleText(tag))
   }
   chooseStatus(r,"doing")
   D14UiFixture.text("suggestion-processing-note","先选两道菜，周六早上一起做。")
   save(r)
   assertEquals("进行中",D14UiFixture.visibleText("suggestion-current-state"))
   assertEquals("处理说明：先选两道菜，周六早上一起做。",D14UiFixture.visibleText("suggestion-processing-note-display"))
   D14UiFixture.screenshot("1038-peng-processed")
   r=login(s,e,"ping");open(r,id)
   assertEquals("进行中",D14UiFixture.visibleText("suggestion-current-state"))
   assertEquals("处理说明：先选两道菜，周六早上一起做。",D14UiFixture.visibleText("suggestion-processing-note-display"))
   assertTrue(r.suggestions.state.value.canEditDescription)
   assertFalse(r.suggestions.state.value.canChangeStatus)
   assertNull(D14UiFixture.find("suggestion-status-doing"))
   assertNull(D14UiFixture.find("suggestion-processing-note"))
   D14UiFixture.screenshot("1038-ping-reviewed-progress")
   r=login(s,e,"peng");open(r,id)
   chooseStatus(r,"done");save(r)
   r=login(s,e,"ping");open(r,id)
   assertEquals("已完成",D14UiFixture.visibleText("suggestion-current-state"))
   val completion=D14UiFixture.visibleText("suggestion-completion")
   assertTrue(completion.startsWith("完成时间：")&&completion.endsWith("（北京时间）"))
   assertFalse(completion.contains("未知"))
   assertFalse(r.suggestions.state.value.canChangeStatus)
   assertNull(D14UiFixture.find("suggestion-status-done"))
   D14UiFixture.screenshot("suggestions-ping-completed")
  }
 }
 @Test fun validationAndRolePermissions()=runBlocking {val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");open(r);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR);assertFalse(D14UiFixture.find("suggestion-save")!!.isEnabled);D14UiFixture.text("suggestion-title","e\u0301".repeat(100));save(r);val id=r.suggestions.state.value.id;nav(r,"suggestion-done",Screen.SUGGESTIONS);nav(r,"suggestion-row-$id",Screen.SUGGESTION_EDITOR);assertNull(D14UiFixture.find("suggestion-title"));assertTrue(D14UiFixture.node("suggestion-status-doing").isEnabled);D14UiFixture.text("suggestion-description","作者补充");save(r)
  r=login(s,e,"ping");open(r,id);assertNull(D14UiFixture.find("suggestion-description"));assertNull(D14UiFixture.find("suggestion-save"));r=login(s,e,"admin");open(r);assertNull(D14UiFixture.find("suggestion-new"));nav(r,"suggestion-row-$id",Screen.SUGGESTION_EDITOR);assertNotNull(D14UiFixture.find("suggestion-description"));assertTrue("admin done chip exists through ordinary scroll",D14UiFixture.node("suggestion-status-done").isEnabled)}}
 @Test fun localDraftSurvivesRecreateAndAccountSwitch()=runBlocking {val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");open(r);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR);D14UiFixture.text("suggestion-title","尚未发送的想法");D14UiFixture.text("suggestion-description","保留末段 👨‍👩‍👧‍👦");hideIme();D14UiFixture.waitUntil("draft durable"){!r.suggestions.state.value.pending};val id=r.suggestions.state.value.id;s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.SUGGESTION_EDITOR);assertEquals("保留末段 👨‍👩‍👧‍👦",r.suggestions.state.value.description);r=login(s,e,"ping");open(r);assertFalse(r.state.value.panel!!.getJSONArray("drafts").toString().contains(id));r=login(s,e,"peng");open(r);nav(r,"suggestion-draft-$id",Screen.SUGGESTION_EDITOR);assertEquals("尚未发送的想法",r.suggestions.state.value.title);assertNull(r.suggestions.state.value.frozen)}}
 @Test fun conflictKeepsLocalAndRequiresReview()=runBlocking {val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");val id=create(r,"核对完整建议 "+UUID.randomUUID().toString().take(6));nav(r,"suggestion-done",Screen.SUGGESTIONS);nav(r,"suggestion-row-$id",Screen.SUGGESTION_EDITOR);D14UiFixture.text("suggestion-description","作者本机保留");hideIme();r=login(s,e,"admin");open(r,id);chooseStatus(r,"done");save(r);r=login(s,e,"peng");open(r,id);click("suggestion-save");D14UiFixture.waitUntil("suggestion CAS conflict"){r.suggestions.state.value.phase=="CONFLICT"};assertEquals("作者本机保留",r.suggestions.state.value.description);assertNotNull(r.suggestions.state.value.frozen);click("suggestion-review");assertTrue("reconciliation preserves explicit remote revision",D14UiFixture.visibleText("suggestion-review-revision").contains("版本："));D14UiFixture.screenshot("suggestions-conflict-complete");click("suggestion-review-confirm");assertEquals("作者本机保留",r.suggestions.state.value.description);D14UiFixture.waitUntil("explicit review"){r.suggestions.state.value.frozen==null};save(r);assertEquals("done",r.suggestions.state.value.status)}}
 @Test fun lostResponseRetriesOriginalAfterRecreate()=runBlocking {val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");open(r);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR);D14UiFixture.text("suggestion-title","原操作重试 "+UUID.randomUUID().toString().take(6));hideIme();D14UiFixture.waitUntil("draft persisted"){!r.suggestions.state.value.pending};C01Fixture.safe("suggestions-loss-request.json",JSONObject().put("suggestionId",r.suggestions.state.value.id));C01Fixture.waitFor("suggestions-loss-ready");click("suggestion-save");D14UiFixture.waitUntil("unconfirmed frozen request"){r.suggestions.state.value.phase=="PENDING"&&r.suggestions.state.value.frozen!=null};val frozen=r.suggestions.state.value.frozen!!;C01Fixture.safe("suggestions-loss-received.json",JSONObject(frozen));C01Fixture.waitFor("suggestions-loss-online-ready");s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.SUGGESTION_EDITOR);assertEquals(frozen,r.suggestions.state.value.frozen);save(r);assertEquals(1L,r.suggestions.state.value.revision)}}

 @Test fun listFailureKeepsDrafts()=runBlocking {val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->val r=login(s,e,"peng");open(r);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR);D14UiFixture.text("suggestion-title","离线列表仍保留本机");hideIme();val draft=r.suggestions.state.value.id;nav(r,"page-back",Screen.SUGGESTIONS);C01Fixture.safe("suggestions-list-failure-request.json",JSONObject().put("suggestionId",draft));C01Fixture.waitFor("suggestions-list-failure-ready");nav(r,"suggestions-refresh",Screen.SUGGESTIONS);assertTrue(r.state.value.notice.isNotBlank());nav(r,"suggestion-draft-$draft",Screen.SUGGESTION_EDITOR);assertEquals("离线列表仍保留本机",r.suggestions.state.value.title);D14UiFixture.screenshot("suggestions-list-failure-draft");C01Fixture.safe("suggestions-list-failed.json",JSONObject().put("draftId",draft));C01Fixture.waitFor("suggestions-list-recovered")}}
 @Test fun missingBetweenTargetAndDetailScrubsBody()=runBlocking {val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");val id=create(r,"目标读取间隔保护 "+UUID.randomUUID().toString().take(6));r=login(s,e,"ping");center(r);val j=card(r,id,"suggestion_created");C01Fixture.safe("suggestions-missing-request.json",JSONObject().put("suggestionId",id).put("notificationId",j.getString("id")));C01Fixture.waitFor("suggestions-missing-ready");click("notification-row-${j.getString("id")}");D14UiFixture.waitUntil("missing suggestion safe"){r.state.value.screen==Screen.SUGGESTION_EDITOR&&r.state.value.phase=="NOT_FOUND"};assertNull(r.suggestions.state.value.remote);assertNull(D14UiFixture.find("suggestion-full-body"));D14UiFixture.screenshot("suggestions-missing-safe")}}
 @Test fun lateResponseCannotPublishAfterNavigation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->
   var r=login(s,e,"peng");ours(r)
   val entered=kotlinx.coroutines.CompletableDeferred<Unit>();val release=kotlinx.coroutines.CompletableDeferred<Unit>();val returned=kotlinx.coroutines.CompletableDeferred<Unit>();val old=r
   SuggestionRuntimeProbe.afterRead={if(old.state.value.screen==Screen.SUGGESTIONS){entered.complete(Unit);try{release.await()}finally{returned.complete(Unit)}}}
   try{click("ours-suggestions");D14UiFixture.waitUntil("suggestion GET held"){entered.isCompleted};click("page-back");ready(r,Screen.OURS);val nonce=r.state.value.stamp!!.nonce;release.complete(Unit);D14UiFixture.waitUntil("old navigation callback released"){returned.isCompleted};D14UiFixture.instrumentation.waitForIdleSync();assertEquals(Screen.OURS,r.state.value.screen);assertEquals(nonce,r.state.value.stamp!!.nonce)}finally{release.complete(Unit);SuggestionRuntimeProbe.afterRead=null}
   // Hold a second real list response, switch via ordinary account controls, then
   // release it into the closed Peng repository while Ping's page remains current.
   ours(r);val accountEntered=kotlinx.coroutines.CompletableDeferred<Unit>();val accountRelease=kotlinx.coroutines.CompletableDeferred<Unit>();val accountReturned=kotlinx.coroutines.CompletableDeferred<Unit>();val captured=r
   SuggestionRuntimeProbe.afterRead={p->if(p.scope.accountKey=="peng"&&captured.state.value.screen==Screen.SUGGESTIONS){accountEntered.complete(Unit);try{accountRelease.await()}finally{accountReturned.complete(Unit)}}}
   try{click("ours-suggestions");D14UiFixture.waitUntil("old account list response held"){accountEntered.isCompleted};r=login(s,e,"ping");ready(r,Screen.STORIES);val pingNonce=r.state.value.stamp!!.nonce;val pingRows=r.state.value.rows.toString();accountRelease.complete(Unit);D14UiFixture.waitUntil("old account callback released"){accountReturned.isCompleted};D14UiFixture.instrumentation.waitForIdleSync();assertEquals("ping",e.state.value.accountKey);assertEquals(pingNonce,r.state.value.stamp!!.nonce);assertEquals(Screen.STORIES,r.state.value.screen);assertEquals(pingRows,r.state.value.rows.toString());assertFalse("old account page fence invalid",captured.current(captured.state.value.stamp!!));D14UiFixture.screenshot("suggestions-late-account-fenced")}finally{accountRelease.complete(Unit);SuggestionRuntimeProbe.afterRead=null}
  }
 }


 @Test fun pendingInputFlushesBeforeBack()=runBlocking {val e=LabEngine.get(C01Fixture.context);val entered=kotlinx.coroutines.CompletableDeferred<Unit>();val release=kotlinx.coroutines.CompletableDeferred<Unit>();val first=java.util.concurrent.atomic.AtomicBoolean(true);D14UiFixture.launch().use{s->var r=login(s,e,"peng");open(r);nav(r,"suggestion-new",Screen.SUGGESTION_EDITOR);val id=r.suggestions.state.value.id;val page=r.state.value.stamp!!;SuggestionRuntimeProbe.beforePersist={if(first.compareAndSet(true,false)){entered.complete(Unit);release.await()}};try{D14UiFixture.text("suggestion-title","快速输入前段");D14UiFixture.waitUntil("suggestion persist held"){entered.isCompleted};D14UiFixture.text("suggestion-title","快速输入完整末段");hideIme();click("page-back");D14UiFixture.waitUntil("suggestion departure waits for durable snapshot"){r.suggestions.state.value.leaving};assertEquals(page.nonce,r.state.value.stamp!!.nonce);release.complete(Unit);ready(r,Screen.SUGGESTIONS);nav(r,"suggestion-draft-$id",Screen.SUGGESTION_EDITOR);assertEquals("快速输入完整末段",r.suggestions.state.value.title);s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.SUGGESTION_EDITOR);assertEquals("快速输入完整末段",r.suggestions.state.value.title)}finally{release.complete(Unit);SuggestionRuntimeProbe.beforePersist=null}}}
}
