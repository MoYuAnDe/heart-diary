package cn.heartdiary.m1.lab

import android.accessibilityservice.AccessibilityService
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Guarded synthetic loopback fixture only; root owns emulator/service setup and execution. */
class UxEditing1064Test {
 private fun ready(r:DiaryScreenModel,screen:Screen)=D14UiFixture.waitUntil("1064 editing page $screen",30){r.state.value.screen==screen&&r.state.value.phase=="READY"&&r.state.value.stamp?.let(r::current)==true}
 private suspend fun login(s:ActivityScenario<MainActivity>):DiaryScreenModel {
  check(BuildConfig.LEGACY_FIXTURE_LOGIN&&BuildConfig.API_BASE.trimEnd('/')=="http://127.0.0.1:47831"){"Isolated synthetic fixture required"}
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.waitUntil("fixture access or existing navigator"){D14UiFixture.find("device-access-screen")!=null||e.state.value.accountKey!=null}
  assertTrue(e.login("peng",C01Fixture.password("peng"))||e.registerDevice("peng",C01Fixture.password("peng")))
  var repo:DiaryScreenModel?=null
  D14UiFixture.waitUntil("new fixture identity navigator",30){s.onActivity{repo=it.navigator};repo?.state?.value?.stamp?.let{it.scope.scopeNonce==e.state.value.stamp?.scopeNonce&&repo!!.current(it)}==true}
  val r=checkNotNull(repo);D14UiFixture.navigator(s)
  D14UiFixture.waitUntil("fixture navigation settled"){r.state.value.phase!="LOADING"}
  r.go(r.state.value.stamp!!,Screen.HOME,push=false);ready(r,Screen.HOME);return r
 }

 @Test fun invalidMoodKeepsLastDiaryInputOnTopAndSystemBackUntilCorrected()=runBlocking {
  D14UiFixture.launch().use{s->val r=login(s)
   D14UiFixture.click("home-write");ready(r,Screen.EDITOR);val id=r.state.value.id!!
   D14UiFixture.text("editor-text","合成草稿：最初内容")
   D14UiFixture.waitUntil("initial diary durable"){!r.state.value.formPending}
   D14UiFixture.text("editor-mood","心".repeat(101))
   D14UiFixture.text("editor-text","合成草稿：不能丢失的末尾输入")
   FunctionalUi.hideIme(s);D14UiFixture.click("page-back")
   D14UiFixture.waitUntil("navigation failure is visible"){r.state.value.screen!=Screen.EDITOR||D14UiFixture.find("entry-local-save-feedback")?.let{D14UiFixture.visibleText("entry-local-save-feedback").contains("请修正")}==true}
   assertEquals(Screen.EDITOR,r.state.value.screen)
   assertTrue(D14UiFixture.visibleText("editor-text").contains("不能丢失的末尾输入"))
   assertTrue(D14UiFixture.node("editor-mood").isContentInvalid)
   assertTrue(D14UiFixture.instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
   D14UiFixture.instrumentation.waitForIdleSync()
   assertEquals(Screen.EDITOR,r.state.value.screen)
   assertTrue(runCatching{r.flushBeforeDeviceCheck()}.isFailure)
   assertEquals(Screen.EDITOR,r.state.value.screen)
   D14UiFixture.text("editor-mood","心情已经修正");FunctionalUi.hideIme(s)
   D14UiFixture.click("page-back");ready(r,Screen.HOME)
   r.go(r.state.value.stamp!!,Screen.EDITOR,id);ready(r,Screen.EDITOR)
   assertEquals("合成草稿：不能丢失的末尾输入",r.state.value.editor!!.fields.getString("text"))
   assertEquals("心情已经修正",r.state.value.editor!!.fields.getString("mood"))
   D14UiFixture.screenshot("1064-diary-input-retained")
  }
 }

 @Test fun slowProfileCommitKeepsFinalVisibleInputAndBackWaits()=runBlocking {
  assertTrue("Existing runtime probe requires the isolated debug fixture",BuildConfig.DEBUG)
  val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  try{D14UiFixture.launch().use{s->val r=login(s)
   r.go(r.state.value.stamp!!,Screen.OURS);ready(r,Screen.OURS)
   D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE)
   val p=r.state.value.stamp!!
   CoupleFormRuntimeProbe.afterCommit={if(it.nonce==p.nonce){CoupleFormRuntimeProbe.afterCommit=null;entered.complete(Unit);release.await()}}
   D14UiFixture.text("profile-name","合成初稿");withTimeout(10_000){entered.await()}
   D14UiFixture.text("profile-name","合成最后输入")
   D14UiFixture.waitUntil("Input is rendered while its prior write remains paused"){
    D14UiFixture.find("profile-name")?.text?.contains("合成最后输入")==true
   }
   assertFalse("The earlier disk write must still be paused",release.isCompleted)
   FunctionalUi.hideIme(s);D14UiFixture.click("page-back");D14UiFixture.instrumentation.waitForIdleSync()
   assertEquals(Screen.PROFILE,r.state.value.screen);assertEquals(p.nonce,r.state.value.stamp!!.nonce)
   assertTrue(r.couple.state.value.pending)
   release.complete(Unit);ready(r,Screen.OURS)
   D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE)
   assertEquals("合成最后输入",r.couple.state.value.name);assertFalse(r.couple.state.value.pending)
   D14UiFixture.screenshot("1064-profile-final-input")
  }}finally{CoupleFormRuntimeProbe.afterCommit=null;release.complete(Unit)}
 }

 @Test fun unavailableCatalogOnNewDiaryCanBeReviewedRemovedAndSavedWithANewOperation()=runBlocking {
  D14UiFixture.launch().use{s->val r=login(s);val e=r.engine
   D14UiFixture.click("home-write");ready(r,Screen.EDITOR);val id=r.state.value.id!!
   D14UiFixture.text("editor-text","合成素材拒绝修复");FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("new diary and original catalog ready"){!r.state.value.formPending&&r.state.value.catalogs!=null}
   // A nonexistent catalog reference produces the same explicit refusal as a disabled one.
   // Simulate a stale client catalog, then select through the rendered UI so its local
   // form and the repository agree. The fixture server has no such selectable item.
   val unavailable="ux1064-unavailable-${UUID.randomUUID()}"
   D14UiFixture.instrumentation.runOnMainSync{
    val page=r.state.value;assertTrue(r.current(page.stamp!!))
    val stale=JSONObject(page.catalogs!!.toString()).put("moods",org.json.JSONArray().put(JSONObject().put("id",unavailable).put("label","合成失效").put("enabled",true)))
    r.state.value=page.copy(catalogs=stale)
   }
   D14UiFixture.click("editor-mood-open")
   D14UiFixture.click("editor-mood-option-$unavailable")
   D14UiFixture.waitUntil("unavailable catalog selection durably captured"){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("moodOptionId")==unavailable}
   D14UiFixture.click("submit")
   D14UiFixture.waitUntil("catalog refusal stops submission",30){r.state.value.editor?.operation?.state in listOf("CATALOG_REJECTED","CONFLICT")}
   assertEquals("CATALOG_REJECTED",r.state.value.editor!!.operation!!.state)
   val old=r.state.value.editor!!.operation!!.operationId;val original=e.db.outbox().get("peng",old)!!
   assertNull("New diary has no remote revision to compare",r.state.value.editor!!.row.remoteRevision)
   assertFalse(D14UiFixture.node("submit").isEnabled)
   assertTrue(D14UiFixture.visibleText("catalog-rejection").contains("草稿还在"))
   assertTrue(D14UiFixture.visibleText("review-catalog-rejection").contains("检查上次是否保存"))
   D14UiFixture.click("review-catalog-rejection")
   D14UiFixture.waitUntil("receipt-only review opens repair",30){!r.state.value.busy&&r.state.value.editor?.operation==null}
   assertEquals(original.copy(state="RESOLVED"),e.db.outbox().get("peng",old))
   assertTrue(r.state.value.notice.contains("上次没有保存"))
   D14UiFixture.click("editor-mood-open")
   D14UiFixture.click("editor-mood-option-none")
   D14UiFixture.waitUntil("replacement catalog fields durable"){!r.state.value.formPending}
   D14UiFixture.click("submit");ready(r,Screen.HOME)
   val newest=e.db.drafts().get("peng",id)!!
   val saved=e.db.outbox().forRevision("peng",id,newest.localRevision)!!
   assertEquals("ACK",saved.state);assertNotEquals(old,saved.operationId)
   assertEquals(original.copy(state="RESOLVED"),e.db.outbox().get("peng",old))
   C01Fixture.safe("1064-catalog-repair.json",JSONObject().put("passed",true).put("entryId",id).put("originalOperation",old).put("replacementOperation",saved.operationId))
  }
 }
}
