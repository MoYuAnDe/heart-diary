package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Source-first focused contract: mutations use rendered controls only. Host markers own faults. */
class DailyMoodsUiTest {
 @Test fun homePickerShowsLocalChoicesWhileFirstDatedReadIsHeld()=runBlocking {
  check(BuildConfig.LEGACY_FIXTURE_LOGIN&&BuildConfig.API_BASE=="http://127.0.0.1:47831")
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->
   D14UiFixture.waitUntil("synthetic identity preparation settled"){e.state.value.accountKey!=null||D14UiFixture.find("device-access-check")?.isEnabled==true}
   val received=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
   ReferenceReadRuntimeProbe.afterReply={_,path,_->if(path=="core:/api/v2/daily-moods"){received.complete(Unit);release.await()}}
   try {
    if(e.state.value.accountKey!="peng")assertTrue(e.login("peng",C01Fixture.password("peng"))||e.registerDevice("peng",C01Fixture.password("peng")))
    val r=D14UiFixture.navigator(s)
    if(r.state.value.screen!=Screen.HOME)D14UiFixture.click("nav-home")
    D14UiFixture.waitUntil("real daily mood response held"){received.isCompleted}
    D14UiFixture.click("home-my-mood")
    D14UiFixture.waitUntil("local choice visible while the dated response is held"){
     D14UiFixture.find("home-mood-option-sweet")?.isVisibleToUser==true
    }
    assertTrue(r.moods.homeSelector.value)
    assertFalse(D14UiFixture.find("home-mood-option-sweet")!!.isEnabled)
    assertFalse(D14UiFixture.find("home-mood-save")!!.isEnabled)
    assertTrue(r.moods.state.value.date.isBlank())
    assertNull(r.moods.state.value.revision)
    D14UiFixture.click("home-mood-close")
    D14UiFixture.waitUntil("local picker closed without a dated response"){!r.moods.homeSelector.value}
    release.complete(Unit)
    D14UiFixture.waitUntil("real dated response reached homepage"){r.moods.home.value.phase=="READY"}
    assertFalse("delayed read did not reopen the picker",r.moods.homeSelector.value)
   }finally{release.complete(Unit);ReferenceReadRuntimeProbe.afterReply=null}
  }
 }
 @Test fun ordinaryHistoricalReadingWithoutDraftIsReadOnly()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"ping");val r=D14UiFixture.navigator(s);open(r);val today=r.moods.view.value.today;val drafts=r.moods.localDrafts.value.map{it.toString()};D14UiFixture.click("mood-previous");D14UiFixture.waitUntil("ordinary historical date loaded"){r.moods.view.value.phase=="READY"&&r.moods.view.value.date<today};val date=r.moods.view.value.date;assertEquals("",r.moods.state.value.moodKey);Thread.sleep(700);D14UiFixture.screenshot("moods-08-history-without-local-choice");assertEquals("plain history is read-only without a crossing-day warning","READ_ONLY",r.moods.state.value.phase);assertNull(r.moods.state.value.frozen);assertEquals(drafts,r.moods.localDrafts.value.map{it.toString()});assertNull(D14UiFixture.find("mood-save"));assertNotNull(D14UiFixture.find("mood-history-readonly"));assertFalse(D14UiFixture.visibleText("moods-screen").contains("原日期选择保留"));s.recreate();val restored=D14UiFixture.navigator(s);ready(restored);assertEquals(date,restored.moods.view.value.date);assertEquals("READ_ONLY",restored.moods.state.value.phase);assertEquals(drafts,restored.moods.localDrafts.value.map{it.toString()})}
 }
 private fun ready(r:DiaryScreenModel){D14UiFixture.waitUntil("moods ready"){r.state.value.screen==Screen.MOODS&&r.state.value.phase=="READY"&&r.moods.view.value.phase=="READY"}}
 private fun open(r:DiaryScreenModel){D14UiFixture.click("nav-ours");D14UiFixture.waitUntil("ours"){r.state.value.screen==Screen.OURS&&r.state.value.phase=="READY"};D14UiFixture.click("ours-moods");ready(r)}
 private fun choose(r:DiaryScreenModel,key:String){D14UiFixture.click("mood-option-$key");D14UiFixture.waitUntil("choice durable"){r.moods.state.value.moodKey==key&&!r.moods.state.value.pending}}
 private fun save(r:DiaryScreenModel){D14UiFixture.click("mood-save");D14UiFixture.waitUntil("mood acknowledged"){r.moods.state.value.phase=="SAVED"}}
 @Test fun ordinaryTwoRoleSelectedDateJourney()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);val date=r.moods.view.value.date;choose(r,"sweet");save(r);D14UiFixture.screenshot("moods-01-peng-saved")
   FunctionalUi.login(s,e,"ping");r=D14UiFixture.navigator(s);open(r);assertEquals(date,r.moods.view.value.date);assertEquals("sweet",r.moods.view.value.rows.single{it.optString("role")=="peng"}.getString("moodKey"));assertNull(D14UiFixture.find("mood-role-peng"));assertNull(D14UiFixture.find("mood-delete"));D14UiFixture.screenshot("moods-02-ping-reads-peng");choose(r,"happy");save(r);D14UiFixture.screenshot("moods-03-ping-saved")
   for(role in listOf("peng","ping")){FunctionalUi.login(s,e,role);r=D14UiFixture.navigator(s);open(r);D14UiFixture.click("mood-previous");D14UiFixture.waitUntil("history selected previous date"){r.moods.view.value.phase=="READY"&&r.moods.view.value.date!=date};D14UiFixture.click("mood-date");D14UiFixture.click("mood-date-confirm");ready(r);D14UiFixture.click("mood-next");D14UiFixture.waitUntil("history returned actual saved date"){r.moods.view.value.phase=="READY"&&r.moods.view.value.date==date};assertEquals(date,r.moods.view.value.date);assertEquals(2,r.moods.view.value.rows.size);assertEquals("sweet",r.moods.view.value.rows.single{it.optString("role")=="peng"}.getString("moodKey"));assertEquals("happy",r.moods.view.value.rows.single{it.optString("role")=="ping"}.getString("moodKey"));D14UiFixture.screenshot("moods-02-$role-both")}
   choose(r,"calm");val id=r.moods.state.value.id;val rev=r.moods.state.value.revision;save(r);assertEquals(id,r.moods.state.value.id);assertEquals((rev?:0)+1,r.moods.state.value.revision)
  }
 }
 @Test fun draftPersistsAcrossLifecycleAndAccount()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);choose(r,"missing");val f=r.moods.state.value;s.recreate();r=D14UiFixture.navigator(s);ready(r);assertEquals(f.moodKey,r.moods.state.value.moodKey);assertNull(r.moods.state.value.frozen)
   FunctionalUi.login(s,e,"ping");r=D14UiFixture.navigator(s);open(r);assertEquals("ping",r.moods.state.value.role);FunctionalUi.login(s,e,"peng");r=D14UiFixture.navigator(s);open(r);assertEquals(f.date,r.moods.state.value.date);assertEquals(f.moodKey,r.moods.state.value.moodKey)
  }
 }
 @Test fun originalLossRetryAcrossServerMidnight()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);choose(r,"sleepy");val original=r.moods.state.value;C01Fixture.safe("moods-loss-request.json",JSONObject().put("role",original.role).put("date",original.date).put("revision",original.revision));C01Fixture.waitFor("moods-loss-ready");D14UiFixture.click("mood-save");D14UiFixture.waitUntil("unconfirmed original"){r.moods.state.value.phase=="PENDING"};val frozen=r.moods.state.value.frozen!!;C01Fixture.safe("moods-loss-received.json",JSONObject().put("date",original.date).put("operationId",JSONObject(frozen).getString("operationId")));C01Fixture.waitFor("moods-loss-midnight-online");s.recreate();r=D14UiFixture.navigator(s);ready(r);assertEquals(frozen,r.moods.state.value.frozen);save(r);assertEquals(original.date,r.moods.state.value.date);assertEquals((original.revision?:0)+1,r.moods.state.value.revision);C01Fixture.safe("moods-loss-result.json",JSONObject().put("originalBodyRetained",true).put("date",r.moods.state.value.date).put("revision",r.moods.state.value.revision))}
 }
 @Test fun unsentOldDateCannotSilentlyBecomeToday()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);choose(r,"low");val original=r.moods.state.value;C01Fixture.safe("moods-day-request.json",JSONObject().put("date",original.date));C01Fixture.waitFor("moods-day-advanced");D14UiFixture.click("mood-refresh");D14UiFixture.waitUntil("server rollover"){r.moods.state.value.phase=="DAY_CHANGED"};assertEquals(original.date,r.moods.state.value.date);assertEquals(original.moodKey,r.moods.state.value.moodKey);assertNull(r.moods.state.value.frozen);assertNull(D14UiFixture.find("mood-save"));D14UiFixture.screenshot("moods-03-old-date-retained")}
 }
 @Test fun forcedAuthRetainsFrozenOriginal()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);choose(r,"restless");val f=r.moods.state.value;C01Fixture.safe("moods-auth-request.json",JSONObject().put("date",f.date).put("deviceId",r.state.value.stamp!!.scope.deviceId));C01Fixture.waitFor("moods-auth-expired");D14UiFixture.click("mood-save");D14UiFixture.waitUntil("auth original retained"){r.moods.state.value.phase=="AUTH_REQUIRED"};val frozen=r.moods.state.value.frozen;assertNotNull(frozen);FunctionalUi.login(s,e,"peng");r=D14UiFixture.navigator(s);open(r);assertEquals(frozen,r.moods.state.value.frozen);save(r)}
 }
 @Test fun homeFailedRefreshKeepsDatedCacheAndRecovers()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");val r=D14UiFixture.navigator(s);D14UiFixture.click("nav-home");D14UiFixture.waitUntil("home actual moods ready"){r.moods.home.value.phase=="READY"};val before=r.moods.home.value;C01Fixture.safe("moods-home-request.json",JSONObject().put("date",before.date).put("rows",org.json.JSONArray(before.rows)));C01Fixture.waitFor("moods-home-offline")
   D14UiFixture.click("home-moods-refresh");var staleFrames=0
   D14UiFixture.waitUntil("rendered stale home label and actual cached date"){
    val rendered=r.moods.home.value.phase=="STALE"&&D14UiFixture.find("home-moods-stale")?.isVisibleToUser==true&&D14UiFixture.visibleText("home-moods").contains(before.date)
    staleFrames=if(rendered)staleFrames+1 else 0;staleFrames>=2
   };assertEquals(before.date,r.moods.home.value.date);assertEquals(before.rows.map{it.toString()},r.moods.home.value.rows.map{it.toString()});assertTrue(D14UiFixture.visibleText("home-moods").contains(before.date));assertNotNull(D14UiFixture.find("home-moods-stale"));D14UiFixture.screenshot("moods-04-home-stale");C01Fixture.safe("moods-home-received.json",JSONObject().put("retainedDate",before.date));C01Fixture.waitFor("moods-home-online");D14UiFixture.click("home-moods-refresh");var recoveredFrames=0
   D14UiFixture.waitUntil("rendered confirmed home recovery and retired stale label"){
    val rendered=r.moods.home.value.phase=="READY"&&D14UiFixture.find("home-moods-stale")==null&&D14UiFixture.visibleText("home-moods").contains(r.moods.home.value.date)
    recoveredFrames=if(rendered)recoveredFrames+1 else 0;recoveredFrames>=2
   };assertNull(D14UiFixture.find("home-moods-stale"));D14UiFixture.screenshot("moods-05-home-recovered")
  }
 }
 @Test fun adminPastMaintenanceDeleteAndExplicitRecreationKeepIdentity()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"admin");val r=D14UiFixture.navigator(s);open(r);D14UiFixture.click("mood-previous");D14UiFixture.waitUntil("admin past date"){r.moods.view.value.phase=="READY"&&r.moods.view.value.date<r.moods.view.value.today};D14UiFixture.click("mood-role-peng");D14UiFixture.waitUntil("admin role opened"){r.moods.state.value.role=="peng"&&!r.moods.state.value.leaving};choose(r,"okay");save(r);val id=r.moods.state.value.id;D14UiFixture.click("mood-edit-again");D14UiFixture.waitUntil("admin reread"){r.moods.state.value.phase=="EDIT"};val created=r.moods.state.value.remote!!.get("createdAt");choose(r,"ordinary");save(r);assertEquals(id,r.moods.state.value.id);D14UiFixture.click("mood-edit-again");D14UiFixture.waitUntil("past updated"){r.moods.state.value.phase=="EDIT"};assertEquals(created,r.moods.state.value.remote!!.get("createdAt"));D14UiFixture.click("mood-delete");D14UiFixture.click("mood-delete-confirm");D14UiFixture.waitUntil("past deleted"){r.moods.state.value.phase=="DELETED"};D14UiFixture.click("mood-edit-again");D14UiFixture.waitUntil("tombstone loaded"){r.moods.state.value.phase=="EDIT"};assertEquals(id,r.moods.state.value.id);choose(r,"calm");D14UiFixture.click("mood-save");D14UiFixture.click("mood-recreate-confirm");D14UiFixture.waitUntil("explicitly recreated"){r.moods.state.value.phase=="SAVED"};assertEquals(id,r.moods.state.value.id);D14UiFixture.screenshot("moods-06-admin-original-identity")
  }
 }
 @Test fun finalVisibleChoiceFlushesBeforeBack()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val page=r.state.value.stamp!!;MoodFormRuntimeProbe.beforePersist={if(it.nonce==page.nonce){entered.complete(Unit);release.await()}}
   try{D14UiFixture.click("mood-option-tired");D14UiFixture.waitUntil("mood persistence suspended"){entered.isCompleted};D14UiFixture.click("mood-option-missing");assertTrue(r.moods.state.value.pending);D14UiFixture.click("page-back");D14UiFixture.waitUntil("mood leaving fenced"){r.moods.state.value.leaving};assertEquals(page.nonce,r.state.value.stamp!!.nonce);release.complete(Unit);D14UiFixture.waitUntil("mood back flushed"){r.state.value.screen==Screen.OURS&&r.state.value.phase=="READY"};D14UiFixture.click("ours-moods");ready(r);assertEquals("missing",r.moods.state.value.moodKey);s.recreate();r=D14UiFixture.navigator(s);ready(r);assertEquals("missing",r.moods.state.value.moodKey);assertNull(r.moods.state.value.frozen)}finally{release.complete(Unit);MoodFormRuntimeProbe.beforePersist=null}
  }
 }

 @Test fun conflictReviewRetainsOriginalUntilCapturedVersionConfirmed()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);open(r);choose(r,"nervous");val local=r.moods.state.value
   FunctionalUi.login(s,e,"admin");r=D14UiFixture.navigator(s);open(r);D14UiFixture.click("mood-role-peng");D14UiFixture.waitUntil("admin peng"){r.moods.state.value.role=="peng"&&!r.moods.state.value.leaving};choose(r,"happy");save(r)
   FunctionalUi.login(s,e,"peng");r=D14UiFixture.navigator(s);open(r);assertEquals(local.moodKey,r.moods.state.value.moodKey);D14UiFixture.click("mood-save");D14UiFixture.waitUntil("CAS retained frozen original"){r.moods.state.value.phase=="CONFLICT"};assertNotNull(r.moods.state.value.frozen);D14UiFixture.click("mood-review");D14UiFixture.waitUntil("business fields visible"){D14UiFixture.find("mood-review-synced")!=null};val captured=r.moods.state.value.remote!!.getJSONObject("slot").getLong("revision");assertNotNull(D14UiFixture.find("mood-review-local"));D14UiFixture.screenshot("moods-07-conflict-business-fields");D14UiFixture.click("mood-review-confirm");D14UiFixture.waitUntil("explicitly rebased only"){r.moods.state.value.phase=="EDIT"};assertNull(r.moods.state.value.frozen);assertEquals(captured,r.moods.state.value.revision);assertEquals(local.moodKey,r.moods.state.value.moodKey);save(r)
  }
 }

}
