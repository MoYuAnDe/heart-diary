package cn.heartdiary.m1.lab

import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real page -> Room snapshot -> persistent Android worker. Host removes only our ADB reverse. */
class FunctionalSubmissionTest {
 @Test fun explicitOfflineSubmitCreatesDurableBackgroundWork()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use { scenario ->
   if(e.state.value.accountKey!=null){val initial=D14UiFixture.navigator(scenario);D14UiFixture.waitUntil("initial page settled"){initial.state.value.phase=="READY"&&initial.state.value.stamp?.let{initial.current(it)}==true}}
   if(e.state.value.accountKey!=null){D14UiFixture.click("logout");D14UiFixture.waitUntil("logout"){e.state.value.accountKey==null}}
   D14UiFixture.click("role-peng");D14UiFixture.click("register-device")
   D14UiFixture.text("password",C01Fixture.password("peng"));D14UiFixture.click("login")
   D14UiFixture.waitUntil("ordinary form login"){e.state.value.accountKey=="peng"}
   val repo=D14UiFixture.navigator(scenario)
   D14UiFixture.waitUntil("stories ready"){repo.state.value.phase=="READY"}
   D14UiFixture.click("new-draft");D14UiFixture.waitUntil("new editor"){repo.state.value.editor!=null&&repo.state.value.phase=="READY"};D14UiFixture.text("editor-text","synthetic confirmed offline operation")
   D14UiFixture.waitUntil("draft persisted"){repo.state.value.editor?.fields?.optString("text")=="synthetic confirmed offline operation"&&!repo.state.value.formPending}
   val id=repo.state.value.id!!
   assertNull("typing must not submit",e.db.outbox().pending("peng",id))
   FunctionalUi.hideIme(scenario)
   C01Fixture.safe("offline-request.json",JSONObject().put("entryId",id));C01Fixture.waitFor("offline-ready")
   var offline=false;try{e.fetchEntry(id)}catch(_:java.io.IOException){offline=true};assertTrue("test must actually lose HTTP",offline)
   D14PhysicalInput.tap(scenario,"submit")
   Thread.sleep(1200);C01Fixture.safe("offline-submit-state.json",JSONObject().put("notice",repo.state.value.notice).put("phase",repo.state.value.phase).put("busy",repo.state.value.busy).put("sourceCurrent",repo.state.value.editor?.sourceCurrent).put("localRevision",repo.state.value.editor?.row?.localRevision).put("operationState",repo.state.value.editor?.operation?.state));D14UiFixture.screenshot("offline-submit")
   D14UiFixture.waitUntil("confirmed snapshot",20){runBlocking{e.db.outbox().pending("peng",id)!=null}&&!repo.state.value.busy}
   val op=e.db.outbox().pending("peng",id)!!
   val work=WorkManager.getInstance(C01Fixture.context).getWorkInfosForUniqueWork("operation-"+op.operationId).get()
   assertTrue("CONFIRMED_OFFLINE_SUBMISSION_MUST_HAVE_PERSISTENT_BACKGROUND_WORK",work.isNotEmpty())
   C01Fixture.safe("offline-confirmed.json",JSONObject().put("entryId",id).put("operationId",op.operationId).put("snapshotCipherHash",C01Fixture.hash(op.snapshotCipher)).put("workCount",work.size))
  }
 }
}
