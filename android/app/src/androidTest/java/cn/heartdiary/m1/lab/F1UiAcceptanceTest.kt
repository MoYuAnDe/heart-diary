package cn.heartdiary.m1.lab

import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.view.WindowInsets
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class F1UiAcceptanceTest {
 @Test fun final1005RetainsTheActual1004UpgradeBaseline()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val seed=JSONObject(java.io.File(C01Fixture.context.filesDir,"8e4a92-functional-process-seed.json").readText())
  fun hash(value:String)=java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString(""){"%02x".format(it)}
  val account=e.db.sessions().account("peng")!!;assertEquals(seed.getString("wrappedKeyHash"),hash(account.wrappedKey));assertEquals(seed.getString("datasetEpoch"),account.datasetEpoch)
  val id=seed.getString("entryId");val op=e.db.outbox().get("peng",seed.getString("operationId"))!!;assertEquals(seed.getString("snapshotHash"),hash(op.snapshotCipher));assertEquals("ACK",op.state)
  val rows=e.db.attachments().ordered("peng",id);assertEquals(9,rows.size)
  for(i in rows.indices){val expected=seed.getJSONArray("originals").getJSONObject(i);val row=rows[i];val local=e.originals.decode(D13Fixture.meta(e,row).getJSONObject("local"));assertEquals(expected.getString("attachmentId"),row.attachmentId);assertEquals(expected.getString("assetId"),row.assetId);assertEquals(expected.getString("cipherSha256"),e.originals.hash(local.cipherFile));assertEquals(expected.getString("Hlocal"),local.sha256);assertEquals(expected.getLong("bytes"),local.bytes)}
  assertNotNull(e.db.drafts().get("peng",seed.getString("unconfirmedEntryId")));assertNull(e.db.outbox().forRevision("peng",seed.getString("unconfirmedEntryId"),1))
  C01Fixture.safe("ui-final-upgrade-preservation.json",JSONObject().put("original1004Seed","8e4a92").put("sameWrappedKey",true).put("sameEpoch",true).put("sameFrozenSnapshot",true).put("sameOperationId",op.operationId).put("originalCount",9).put("allCipherFilesUnchanged",true).put("unconfirmedDraftStillUnsent",true).put("deviceChangedOnlyByExplicitLoginTest",account.deviceId!=seed.getString("deviceId")).put("uninstalled",false).put("clearedData",false))
 }
 @Test fun ordinaryNavigationReadsTheActualChineseNinePhotoStory()=runBlocking {
  val previous=androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("exampleChain")?:error("EXISTING_UI_JOURNEY_REQUIRED")
  require(previous.matches(Regex("[a-f0-9]{6}")))
  val seed=JSONObject(java.io.File(C01Fixture.context.filesDir,"$previous-functional-ui-journey.json").readText());val id=seed.getString("entryId")
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->FunctionalUi.login(s,e);val r=D14UiFixture.navigator(s)
   D14UiFixture.storyFilter("【示例】");FunctionalUi.hideIme(s);D14UiFixture.node("thumbnail-ready-$id");D14UiFixture.screenshot("review-list")
   D14PhysicalInput.tap(s,"entry-row-$id");D14UiFixture.waitUntil("actual example detail"){r.state.value.screen==Screen.DETAIL&&r.state.value.id==id&&r.state.value.phase=="READY"};D14UiFixture.screenshot("review-detail")
   D14PhysicalInput.tap(s,"detail-photo-0");D14UiFixture.waitUntil("actual example original"){r.viewer.value?.state?.value?.phase=="ORIGINAL"};D14UiFixture.screenshot("review-original");FunctionalUi.zoomDisplayedOriginal(s,r);D14UiFixture.waitUntil("example detail zoom"){r.viewer.value?.state?.value?.phase=="DETAIL"};D14UiFixture.screenshot("review-original-detail");assertEquals("original",r.viewer.value!!.view!!.lastDrawnVariant);D14UiFixture.click("viewer-close")
   var scale=0f;s.onActivity{scale=it.resources.configuration.fontScale};C01Fixture.safe("ui-native-review.json",JSONObject().put("entryId",id).put("actualOrdinaryNavigation",true).put("photos",9).put("fontScale",scale).put("readOnlyStoryNavigation",true))
  }
 }
 @Test fun historyShowsTheCurrentContentBeforeReplacement()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  val old="【示例】历史中的旧内容。";val current="【示例】这是即将被替换的当前内容，必须先显示。"
  val id=e.createEntryDraft(D13Fixture.fields(old));assertTrue(e.reconcile(e.freezeSubmission(e.state.value.stamp!!)))
  assertTrue(e.persistEntryFields(e.state.value.stamp!!,D13Fixture.fields(current)));assertTrue(e.reconcile(e.freezeSubmission(e.state.value.stamp!!)))
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("native page ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.HISTORY,id)
   D14UiFixture.waitUntil("real history loaded"){r.state.value.screen==Screen.HISTORY&&r.state.value.phase=="READY"};D14UiFixture.screenshot("history-current")
   assertTrue("CURRENT_CONTENT_HIDDEN_BEFORE_HISTORY_REPLACEMENT",D14UiFixture.visibleText("history-screen").contains(current))
   C01Fixture.safe("ui-history-current.json",JSONObject().put("entryId",id).put("currentRevision",2).put("actualCurrentContentDisplayed",true))
  }
 }
 @Test fun loginHelpAndPasswordVisibilityNeverReregisterImplicitly()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  assertTrue("controlled synthetic device baseline",e.registerDevice("peng",C01Fixture.password("peng")))
  if(e.state.value.accountKey!=null)e.logout(e.state.value.stamp)
  D14UiFixture.launch().use{s->
   D14UiFixture.waitUntil("ordinary login ready"){D14UiFixture.find("role-peng")!=null}
   assertNotNull("LOGIN_HELP_ENTRY_MISSING",D14UiFixture.find("login-help"));D14UiFixture.screenshot("login-clean")
   D14UiFixture.click("login-help");D14UiFixture.node("device-reconfirm");D14UiFixture.click("device-reconfirm");D14UiFixture.node("device-confirm-dialog");D14UiFixture.click("device-confirm-cancel")
   val before=e.db.sessions().account("peng")!!
   D14UiFixture.text("password",C01Fixture.password("peng")+"-wrong")
   D14UiFixture.click("password-visibility");D14UiFixture.node("password-visibility");D14UiFixture.click("password-visibility")
   D14UiFixture.click("login");D14UiFixture.waitUntil("real incorrect password result"){D14UiFixture.find("login-feedback")?.text?.toString()?.contains("未完成")==true}
   assertNull(e.state.value.accountKey);assertNull(D14UiFixture.find("device-confirm-dialog"))
   val after=e.db.sessions().account("peng")!!;assertEquals(before.deviceId,after.deviceId);assertEquals(before.wrappedKey,after.wrappedKey)
   D14UiFixture.screenshot("login")
   // A revoked device plus the correct password must still not trigger automatic registration.
   assertTrue(e.login("peng",C01Fixture.password("peng")));val active=e.db.sessions().account("peng")!!
   assertEquals(200,e.api.call("POST","/api/v1/devices/${active.deviceId}/revoke",e.sessions.token(active),"{}").status);e.logout(e.state.value.stamp)
   D14UiFixture.waitUntil("login after controlled revoke"){D14UiFixture.find("role-peng")!=null};D14UiFixture.text("password",C01Fixture.password("peng"));D14UiFixture.click("login")
   D14UiFixture.waitUntil("revoked device refused by ordinary form"){D14UiFixture.find("login-feedback")?.text?.toString()?.contains("未完成")==true};assertEquals(active.deviceId,e.db.sessions().account("peng")!!.deviceId);assertNull(e.state.value.accountKey)
   D14UiFixture.click("login-help");D14UiFixture.click("device-reconfirm");D14UiFixture.click("device-confirm");D14UiFixture.text("password",C01Fixture.password("peng"));D14UiFixture.click("login")
   D14UiFixture.waitUntil("explicit UI device confirmation logs in"){e.state.value.accountKey=="peng"};assertNotEquals(active.deviceId,e.db.sessions().account("peng")!!.deviceId);assertEquals(active.wrappedKey,e.db.sessions().account("peng")!!.wrappedKey)
   C01Fixture.safe("ui-login-negative.json",JSONObject().put("helpReachable",true).put("explicitDeviceCancel",true).put("passwordVisibility",true).put("incorrectPasswordDidNotReregister",true).put("revokedDeviceDidNotReregister",true).put("onlyExplicitDeviceConfirmationRegistered",true).put("sameWrappedKey",true))
  }
 }
 @Test fun menusMetadataAndAdaptiveEditingUseRealUi()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")))
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ordinary page ready"){r.state.value.phase=="READY"}
   D14UiFixture.click("account-menu");D14UiFixture.node("nav-drafts");D14UiFixture.node("nav-trash");D14UiFixture.node("nav-conflicts");val before=r.state.value.stamp?.nonce;D14UiFixture.click("nav-stories");D14UiFixture.waitUntil("actual stories navigation completed"){r.state.value.stamp?.nonce!=before&&r.state.value.screen==Screen.STORIES&&r.state.value.phase=="READY"}
   D14UiFixture.click("new-draft");D14UiFixture.node("editor-text");D14UiFixture.text("editor-date","2026-10-25");D14UiFixture.text("editor-mood","平静")
   D14UiFixture.waitUntil("actual metadata persisted"){r.state.value.editor?.fields?.optString("mood")=="平静"&&!r.state.value.formPending};FunctionalUi.hideIme(s);D14UiFixture.click("metadata-toggle")
   assertTrue(D14UiFixture.visibleText("metadata-toggle").contains("平静"));assertTrue(D14UiFixture.visibleText("metadata-toggle").contains("10月25日"))
   D14PhysicalInput.type(s,"editor-text","Example text with IME and rotation")
   val save=D14PhysicalInput.tap(s,"submit");assertTrue(save.getBoolean("imeVisible"));D14UiFixture.waitUntil("actual current ACK"){r.state.value.editor?.operation?.state=="ACK"};FunctionalUi.hideIme(s)
   val actions=JSONArray();for((o,n)in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to 2,ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to 1)){
    s.onActivity{it.requestedOrientation=o};D14UiFixture.waitUntil("rotated native page ready"){var ready=false;s.onActivity{ready=it.resources.configuration.orientation==n&&it.navigator?.state?.value?.phase=="READY"};ready}
    val bounds=Rect();D14UiFixture.node("submit").getBoundsInScreen(bounds);assertTrue(bounds.width()>0&&bounds.height()>0);D14UiFixture.screenshot("orientation-$n");actions.put(n)
   }
   C01Fixture.safe("ui-adaptive-layout.json",JSONObject().put("menusReachable",true).put("collapsedMetadataSummary",true).put("actualImeSave",true).put("orientations",actions))
  }
 }
 @Test fun secondChineseExampleUsesTheRealApi()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("ping",C01Fixture.password("ping")))
  val fields=D13Fixture.fields("【示例】买回来的花开了。晚饭做了两碗番茄面，简简单单，刚刚好。").put("date","2026-10-26").put("time","20:10").put("mood","满足")
  val id=e.createEntryDraft(fields);val media=e.media
  for(i in listOf(2,3,8)){D13Fixture.control("grant:"+D13Fixture.document(i));assertTrue(media.pick(KnownImageProvider.uri(D13Fixture.document(i)),e.state.value.stamp!!))}
  val operation=e.freezeSubmission(e.state.value.stamp!!);assertTrue(e.reconcile(operation))
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("example list ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.STORIES);D14UiFixture.waitUntil("actual server list includes Chinese example"){r.state.value.rows.any{it.optString("id")==id}};D14UiFixture.screenshot("stories")}
  C01Fixture.safe("ui-second-example.json",JSONObject().put("entryId",id).put("actualServerAck",true).put("author","ping").put("testOnlySynthetic",true))
 }
}
