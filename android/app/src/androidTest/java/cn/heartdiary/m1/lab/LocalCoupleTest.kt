package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.content.pm.ActivityInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Ordinary forms and navigation against the isolated real server. */
class LocalCoupleTest {
 private fun ready(r:DiaryScreenModel,screen:Screen){D14UiFixture.waitUntil("local page $screen"){r.state.value.screen==screen&&r.state.value.phase=="READY"}}
 private fun tab(r:DiaryScreenModel,screen:Screen){D14UiFixture.click("nav-${screen.name.lowercase()}");ready(r,screen)}
 private fun saved(r:DiaryScreenModel){D14UiFixture.waitUntil("actual profile acknowledgement",30){r.couple.state.value.phase=="SAVED"}}
 private fun settle(r:DiaryScreenModel){
  if(r.couple.state.value.phase=="CONFLICT"&&r.couple.state.value.remote!=null){D14UiFixture.click("profile-review");FunctionalUi.textButton("已核对");D14UiFixture.waitUntil("reviewed pending setup"){r.couple.state.value.phase=="EDIT"};D14UiFixture.click("profile-save");saved(r)}
  else if(r.couple.state.value.frozen!=null){D14UiFixture.click("profile-save");saved(r)}
 }
 @Test fun ordinaryProfilesHomeAndStart()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->
   FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);tab(r,Screen.HOME);assertNotNull(D14UiFixture.node("home-screen"));D14UiFixture.screenshot("local-01-home")
   tab(r,Screen.OURS);assertNull(D14UiFixture.find("edit-profile-ping"));assertNull(D14UiFixture.find("edit-start"));D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE)
   settle(r);D14UiFixture.text("profile-name","示例小鹏");D14UiFixture.waitUntil("encrypted form typed"){r.couple.state.value.name=="示例小鹏"};Thread.sleep(300);FunctionalUi.hideIme(s);FunctionalUi.select(0,"profile-avatar");D14UiFixture.waitUntil("private avatar copied"){r.couple.state.value.local!=null};D14UiFixture.screenshot("local-02-profile")
   val original=r.couple.state.value.local!!;D14UiFixture.click("profile-save");saved(r);assertEquals(original.sha256,r.couple.state.value.local!!.sha256);D14UiFixture.click("profile-done");ready(r,Screen.OURS);D14UiFixture.screenshot("local-03-ours")
   FunctionalUi.login(s,e,"ping");r=D14UiFixture.navigator(s);tab(r,Screen.OURS);assertNull(D14UiFixture.find("edit-profile-peng"));D14UiFixture.click("edit-profile-ping");ready(r,Screen.PROFILE);D14UiFixture.text("profile-name","示例小平");Thread.sleep(300);FunctionalUi.hideIme(s);FunctionalUi.select(1,"profile-avatar");D14UiFixture.waitUntil("second private avatar copied"){r.couple.state.value.local!=null};D14UiFixture.click("profile-save");saved(r)
   FunctionalUi.login(s,e,"admin",reconfirm=true);r=D14UiFixture.navigator(s);tab(r,Screen.OURS);D14UiFixture.click("edit-start");ready(r,Screen.START_DATE);D14UiFixture.text("relationship-date","2026-10-01");Thread.sleep(300);FunctionalUi.hideIme(s);D14UiFixture.click("profile-save");saved(r);D14UiFixture.screenshot("local-04-start");D14UiFixture.click("profile-done");ready(r,Screen.OURS)
   FunctionalUi.login(s,e,"peng");r=D14UiFixture.navigator(s);tab(r,Screen.HOME);val a=e.pageSession(r.state.value.stamp!!.scope);val remote=e.api.call("GET","/api/v2/home",a.token);assertEquals(200,remote.status);assertEquals(remote.body.getInt("storyCount"),r.state.value.panel!!.getInt("storyCount"));D14UiFixture.screenshot("local-05-home-live");val id=remote.body.getJSONArray("entries").getJSONObject(0).getString("id");D14UiFixture.click("home-entry-$id");ready(r,Screen.DETAIL);assertEquals(id,r.state.value.id);D14UiFixture.screenshot("local-06-story-detail")
   C01Fixture.safe("local-profiles-home.json",JSONObject().put("ordinaryLogin",true).put("ordinaryAvatarPicker",true).put("selfOnlyUi",true).put("adminStart",true).put("homeActualStoryCount",remote.body.getInt("storyCount")).put("homeDetailNavigation",true).put("avatarHash",original.sha256).put("avatarBytes",original.bytes))
  }
 }
 @Test fun actualConflictAndSameOperationRetry()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");val r=D14UiFixture.navigator(s);tab(r,Screen.OURS);D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE)
   settle(r);D14UiFixture.text("profile-name","示例小鹏·本机");Thread.sleep(300);FunctionalUi.hideIme(s);val p=r.state.value.stamp!!;val a=e.pageSession(p.scope);val before=r.couple.state.value
   val rival=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",before.revision?:JSONObject.NULL).put("payload",JSONObject().put("name","示例小鹏·另一端").put("avatarAssetId",before.avatar?:JSONObject.NULL));assertEquals(200,e.api.call("PUT","/api/v2/profiles/peng",a.token,rival.toString()).status)
   D14UiFixture.click("profile-save");D14UiFixture.waitUntil("real CAS shown"){r.couple.state.value.phase=="CONFLICT"};D14UiFixture.screenshot("local-07-conflict");D14UiFixture.click("profile-review");Thread.sleep(1200);D14UiFixture.screenshot("local-08-conflict-review");assertTrue("conflict must show the local avatar being applied",hasText("本机头像"));FunctionalUi.textButton("已核对");D14UiFixture.waitUntil("user reviewed current revision"){r.couple.state.value.phase=="EDIT"};Thread.sleep(300);FunctionalUi.hideIme(s);D14UiFixture.click("profile-save");saved(r)
   val result=e.api.call("GET","/api/v2/couple",a.token);assertEquals("示例小鹏·本机",CoupleRepository.selected(result.body,"peng").getString("name"))
   // Server replay of the original confirmed command is covered separately by real HTTP.
   C01Fixture.safe("local-profile-conflict.json",JSONObject().put("realConflict",true).put("displayedRemoteBeforeConfirm",true).put("explicitNewConfirmation",true).put("localNameRetained",true))
  }
 }
 @Test fun keyboardRotationAndPrivateDraftSurviveRestartPreparation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");var r=D14UiFixture.navigator(s);tab(r,Screen.OURS);D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE);D14UiFixture.text("profile-name","示例小鹏");D14UiFixture.waitUntil("input persisted"){r.couple.state.value.name=="示例小鹏"};D14UiFixture.screenshot("local-09-keyboard")
   s.onActivity{it.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE};Thread.sleep(1200);r=D14UiFixture.navigator(s);ready(r,Screen.PROFILE);assertEquals("示例小鹏",r.couple.state.value.name);D14UiFixture.screenshot("local-10-landscape");s.onActivity{it.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_PORTRAIT};Thread.sleep(1200);r=D14UiFixture.navigator(s);ready(r,Screen.PROFILE);assertEquals("示例小鹏",r.couple.state.value.name);C01Fixture.safe("local-restart-form-prepared.json",JSONObject().put("name","示例小鹏").put("epoch",r.state.value.stamp!!.scope.datasetEpoch))
  }
 }
 @Test fun restartKeepsFormAndRejectsPreviousAccountPage()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);ready(r,Screen.PROFILE);assertEquals("示例小鹏",r.couple.state.value.name);assertNull(r.couple.state.value.frozen);val old=r.state.value.stamp!!
   FunctionalUi.login(s,e,"ping");assertFalse(r.current(old));var denied=false;try{r.couple.edit(old,name="不得写入")}catch(_:Exception){denied=true};assertTrue(denied);val next=D14UiFixture.navigator(s);tab(next,Screen.OURS);D14UiFixture.click("edit-profile-ping");ready(next,Screen.PROFILE);assertEquals("示例小平",next.couple.state.value.name);C01Fixture.safe("local-form-restart-isolation.json",JSONObject().put("actualProcessRestart",true).put("unsubmittedFormRetained",true).put("oldPageRefused",true).put("otherAccountUnchanged",true))
  }
 }
 private fun hasText(text:String):Boolean {fun find(n:android.view.accessibility.AccessibilityNodeInfo?):Boolean{if(n==null)return false;if(n.text?.toString()==text)return true;return (0 until n.childCount).any{find(n.getChild(it))}};return find(D14UiFixture.instrumentation.uiAutomation.rootInActiveWindow)}
 @Test fun publishedAvatarSurvivesPageChangeAfterDatabaseCommit()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");val r=D14UiFixture.navigator(s);tab(r,Screen.OURS);D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE);settle(r);val p=r.state.value.stamp!!
   D13Fixture.control("grant:"+D13Fixture.document(0));var hit=false
   CoupleFormRuntimeProbe.afterCommit={stamp->CoupleFormRuntimeProbe.afterCommit=null;hit=true;r.go(stamp,Screen.OURS)}
   try{try{r.couple.choose(p,KnownImageProvider.uri(D13Fixture.document(0)))}catch(_:IllegalStateException){};assertTrue(hit);ready(r,Screen.OURS);D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE);val local=checkNotNull(r.couple.state.value.local);assertTrue("committed form must still own its encrypted original",local.cipherFile.isFile);assertEquals(local.cipherSha256,e.originals.hash(local.cipherFile));C01Fixture.safe("local-avatar-publication.json",JSONObject().put("afterCommitPageChanged",true).put("privateOriginalStillExists",true).put("sha256",local.sha256))}finally{CoupleFormRuntimeProbe.afterCommit=null}
  }
 }
 @Test fun avatarUpload401RequiresLoginAndPreservesOriginal()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");val r=D14UiFixture.navigator(s);tab(r,Screen.OURS);D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE);settle(r);val previous=r.couple.state.value.local?.localId;FunctionalUi.select(0,"profile-avatar");D14UiFixture.waitUntil("selected avatar"){r.couple.state.value.local?.localId?.let{it!=previous}==true};val local=r.couple.state.value.local!!;e.invalidateRemoteSessionForTest(C01Fixture.password("peng"));D14UiFixture.click("profile-save");D14UiFixture.waitUntil("upload request completed",20){e.state.value.accountKey==null||r.couple.state.value.phase=="PENDING"};assertNull("media 401 must lock the account rather than claim a network retry",e.state.value.accountKey);assertTrue(local.cipherFile.isFile);C01Fixture.safe("local-avatar-auth-loss.json",JSONObject().put("actualMedia401",true).put("requiresLogin",true).put("privateOriginalRetained",true))
  }
 }

 @Test fun offlineProfileRetriesSameConfirmedOperation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");val r=D14UiFixture.navigator(s);tab(r,Screen.OURS);D14UiFixture.click("edit-profile-peng");ready(r,Screen.PROFILE);settle(r);D14UiFixture.text("profile-name","示例小鹏·离线");Thread.sleep(300);FunctionalUi.hideIme(s);val prior=r.couple.state.value.local?.localId;FunctionalUi.select(8,"profile-avatar");D14UiFixture.waitUntil("private JPEG selected"){r.couple.state.value.local?.localId?.let{it!=prior}==true};val original=r.couple.state.value.local!!
   C01Fixture.safe("profile-offline-request.json",JSONObject().put("ready",true));C01Fixture.waitFor("profile-offline-ready");D14UiFixture.click("profile-save");D14UiFixture.waitUntil("offline operation preserved",20){r.couple.state.value.phase=="PENDING"&&r.couple.state.value.message.contains("未确认")};val frozen=checkNotNull(r.couple.state.value.frozen);assertTrue(original.cipherFile.isFile);D14UiFixture.screenshot("local-11-offline");C01Fixture.safe("profile-online-request.json",JSONObject().put("ready",true));C01Fixture.waitFor("profile-online-ready");D14UiFixture.click("profile-save");saved(r)
   val a=e.pageSession(r.state.value.stamp!!.scope);val id=JSONObject(frozen).getString("operationId");val receipt=e.api.call("GET","/api/v1/operations/$id",a.token);assertEquals(200,receipt.status);assertEquals(original.sha256,r.couple.state.value.local!!.sha256);C01Fixture.safe("local-profile-offline.json",JSONObject().put("actualTransportRemoved",true).put("explicitRetrySameOperationId",id).put("localOriginalPreserved",true).put("serverReceiptExists",true).put("sha256",original.sha256).put("bytes",original.bytes))
  }
 }

 @Test fun homeCreatesAndReadsAnActualExampleDiary()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->FunctionalUi.login(s,e,"peng");val r=D14UiFixture.navigator(s);tab(r,Screen.HOME);val date=r.state.value.panel!!.getString("today");D14UiFixture.click("home-write");ready(r,Screen.EDITOR);val id=r.state.value.id!!;D14UiFixture.text("editor-text","【示例】今天一起在窗边喝咖啡。阳光落在杯沿，平常的一天，也值得认真记下来。");D14UiFixture.text("editor-date",date);D14UiFixture.text("editor-time","23:59");Thread.sleep(300);FunctionalUi.hideIme(s);FunctionalUi.select(0);D14UiFixture.waitUntil("example original private"){r.state.value.editor?.photos?.size==1&&!r.state.value.formPending};D14UiFixture.click("submit");D14UiFixture.waitUntil("example acknowledged",35){r.state.value.editor?.operation?.state=="ACK"};D14UiFixture.click("nav-stories");ready(r,Screen.STORIES);tab(r,Screen.HOME);assertTrue((0 until r.state.value.panel!!.getJSONArray("entries").length()).any{r.state.value.panel!!.getJSONArray("entries").getJSONObject(it).getString("id")==id});D14UiFixture.screenshot("local-12-home-example");D14UiFixture.click("home-entry-$id");ready(r,Screen.DETAIL);assertTrue(r.state.value.entry!!.getString("text").startsWith("【示例】"));D14UiFixture.screenshot("local-13-example-detail");C01Fixture.safe("local-home-diary.json",JSONObject().put("ordinaryNewDiary",true).put("entryId",id).put("serverAck",true).put("homeToDetail",true))
  }
 }

}
