package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Ignore
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/** Secrets stay in private fixture storage; every security/business mutation uses ordinary controls. */
internal object Security1024Ui {
 fun secret()="New!"+Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(18).also{SecureRandom().nextBytes(it)})
 fun privatePassword(role:String,value:String){val file=File(C01Fixture.context.filesDir,"test-credentials.json");val json=JSONObject(file.readText());json.put(role,value);file.writeText(json.toString())}
 fun click(s:ActivityScenario<MainActivity>,tag:String){
  if(D14UiFixture.find("stories-filters-close")==null&&D14UiFixture.find("entry-refresh")==null&&D14UiFixture.find("nav-pending")==null)FunctionalUi.hideIme(s)
  if(tag=="stories-month"&&D14UiFixture.find(tag)==null){D14PhysicalInput.tap(s,"stories-filters");D14UiFixture.waitUntil("month inside filter panel",15){D14UiFixture.find(tag)!=null}}
  if(tag=="stories-list-mode"&&D14UiFixture.find(tag)==null){D14UiFixture.click("stories-filters");D14UiFixture.click("filter-list-mode");return}
  if(tag=="nav-stories"&&D14UiFixture.find(tag)==null){
   D14PhysicalInput.tap(s,"account-menu");D14UiFixture.waitUntil("menu offers story or Our destination",15){D14UiFixture.find("nav-stories")!=null||D14UiFixture.find("nav-ours")!=null}
   if(D14UiFixture.find("nav-stories")==null){D14UiFixture.click("nav-ours");D14UiFixture.waitUntil("Our bottom destinations",30){D14UiFixture.find(tag)!=null}}
  }
  if(tag in listOf("nav-stories","nav-drafts","nav-trash","nav-conflicts")&&D14UiFixture.find(tag)==null){D14PhysicalInput.tap(s,"account-menu");D14UiFixture.waitUntil("ordinary account menu item visibly opened",15){D14UiFixture.find(tag)?.isVisibleToUser==true}}
  if(tag in setOf("account-menu","detail-actions","stories-filters","stories-filters-close","stories-month","stories-favorites","story-search","story-search-clear","story-search-cancel","stories-clear-filters","stories-unknown")||tag.startsWith("month-")||tag.startsWith("filter-")){D14PhysicalInput.tap(s,tag);D14UiFixture.instrumentation.waitForIdleSync();return}
  if(tag.startsWith("entry-row-")&&D14UiFixture.find("drafts-list")!=null){FunctionalUi.hideIme(s);D14UiFixture.click(tag)}else Status1023Ui.click(s,tag)}
 fun input(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,value:String){
  val nonce=r.state.value.stamp?.nonce
  D14PhysicalInput.tap(s,tag)
  D14UiFixture.waitUntil("focused masked password field and real IME",20){var ime=false;s.onActivity{ime=it.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true};val n=D14UiFixture.find(tag);r.state.value.stamp?.nonce==nonce&&ime&&n?.isFocused==true&&n.isEditable&&n.isPassword}
  val args=android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}
  D14UiFixture.waitUntil("masked field accepts ordinary text input",15){val n=D14UiFixture.find(tag);n?.isFocused==true&&n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)}
  D14UiFixture.waitUntil("password remains masked with requested length",15){val n=D14UiFixture.find(tag);r.state.value.stamp?.nonce==nonce&&n?.isPassword==true&&n.text?.length==value.length}
 }
 fun nav(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,screen:Screen){val nonce=r.state.value.stamp?.nonce;click(s,tag);D14UiFixture.waitUntil("security ordinary navigation $tag",35){r.state.value.stamp?.nonce!=nonce&&r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy}}
 suspend fun login(s:ActivityScenario<MainActivity>,role:String):DiaryScreenModel {
  val e=LabEngine.get(C01Fixture.context)
  FunctionalUi.hideIme(s)
  D14UiFixture.waitUntil("actual login page or current account menu",35){D14UiFixture.find("password")!=null||D14UiFixture.find("account-menu")!=null||D14UiFixture.find("story-search-cancel")!=null}
  D14UiFixture.find("story-search-cancel")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
  if(D14UiFixture.find("password")==null){
   D14PhysicalInput.tap(s,"account-menu")
   try{D14UiFixture.waitUntil("actual core sheet or legacy editor logout menu",20){D14UiFixture.find("nav-pending")?.isVisibleToUser==true||D14UiFixture.find("logout")?.isVisibleToUser==true}}
   catch(failure:AssertionError){D14UiFixture.screenshot("1028-login-menu-preparation-failure");throw failure}
   if(D14UiFixture.find("nav-pending")!=null){D14PhysicalInput.tap(s,"nav-ours");D14UiFixture.waitUntil("Our account area loads before logout",30){D14UiFixture.find("logout")?.isVisibleToUser==true}}
   D14PhysicalInput.tap(s,"logout");loggedOut(e)
  }
  loginAttempt(s,e,role,C01Fixture.password(role),true)
  D14UiFixture.waitUntil("live repository belongs to authenticated account",35){val r=D14UiFixture.navigator(s);r.state.value.stamp?.let{it.scope.accountKey==role&&r.current(it)&&r.state.value.phase!="LOADING"}==true}
  val r=D14UiFixture.navigator(s);var parents=0
  while(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){
   check(parents++<8){"AUTHENTICATED_PARENT_ROUTE_MISSING"};val previous=r.state.value.stamp?.nonce;Polish30Ui.tap("page-back")
   D14UiFixture.waitUntil("authenticated restored page returns to bottom navigation",90){r.state.value.stamp?.nonce!=previous&&r.state.value.phase=="READY"&&!r.state.value.busy}
  }
  if(r.state.value.screen!=Screen.STORIES)nav(s,r,"nav-stories",Screen.STORIES);return r
 }
 fun hub(s:ActivityScenario<MainActivity>,r:DiaryScreenModel){nav(s,r,"nav-ours",Screen.OURS);nav(s,r,"ours-account-security",Screen.ACCOUNT_SECURITY)}
 fun password(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,old:String,fresh:String,confirm:String=fresh,admin:Boolean=false){
  input(s,r,if(admin)"security-admin-password"else"security-current-password",old);input(s,r,"security-new-password",fresh);input(s,r,"security-confirm-password",confirm)
 }
 fun signal(name:String,data:JSONObject=JSONObject()){C01Fixture.safe("security-$name-ready.json",data);C01Fixture.waitFor("security-$name-active")}
 fun pickJpeg(s:ActivityScenario<MainActivity>){
  val id="catalog-jpeg";D13Fixture.control("grant:$id");click(s,"choose-image");val u=D14UiFixture.instrumentation.uiAutomation
  D14UiFixture.waitUntil("real Android picker",30){u.rootInActiveWindow?.packageName?.toString()=="com.android.documentsui"}
  fun find(n:AccessibilityNodeInfo?,p:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo?{if(n==null)return null;if(p(n))return n;for(i in 0 until n.childCount)find(n.getChild(i),p)?.let{return it};return null}
  fun named(n:AccessibilityNodeInfo)=n.text?.toString()=="known-grid.$id"||n.contentDescription?.toString()?.startsWith("known-grid.$id,")==true
  if(find(u.rootInActiveWindow,::named)==null){find(u.rootInActiveWindow){it.contentDescription?.toString()?.let{v->v.contains("Show roots",true)||v.contains("显示根",true)}==true}?.performAction(AccessibilityNodeInfo.ACTION_CLICK);var root:AccessibilityNodeInfo?=null;D14UiFixture.waitUntil("existing synthetic picker source",25){root=find(u.rootInActiveWindow){it.text?.toString()=="M1 synthetic"};root!=null};assertTrue(root!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))}
  fun scroll(n:AccessibilityNodeInfo?):Boolean{if(n==null)return false;if(n.isScrollable&&n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))return true;for(i in 0 until n.childCount)if(scroll(n.getChild(i)))return true;return false}
  var row:AccessibilityNodeInfo?=null;D14UiFixture.waitUntil("actual synthetic JPEG",25){row=find(u.rootInActiveWindow,::named);if(row!=null)true else{scroll(u.rootInActiveWindow);false}};assertTrue(row!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
 }
 fun loggedOut(e:LabEngine)=D14UiFixture.waitUntil("security invalidates current session",30){e.state.value.accountKey==null&&D14UiFixture.find("password")!=null}
 fun loginAttempt(s:ActivityScenario<MainActivity>,e:LabEngine,role:String,secret:String,success:Boolean){
  if(role=="admin"&&D14UiFixture.find("role-admin")==null)FunctionalUi.textButton("管理账号登录");click(s,"role-$role");D14UiFixture.text("password",secret);click(s,"login")
  try{D14UiFixture.waitUntil("ordinary login result",30){if(success)e.state.value.accountKey==role&&(D14UiFixture.find("nav-stories")!=null||D14UiFixture.find("page-back")!=null) else D14UiFixture.find("login-feedback")?.text?.isNotBlank()==true&&e.state.value.accountKey==null}}catch(ex:AssertionError){C01Fixture.safe("login-attempt-failure.json",JSONObject().put("role",role).put("account",e.state.value.accountKey).put("message",e.state.value.message).put("feedback",D14UiFixture.find("login-feedback")?.text?.toString()));D14UiFixture.screenshot("login-attempt-failure");throw ex}
 }
}

@Ignore("Account security screens have moved out of the Android app.")
class AccountSecurity1024UiTest {
 @Test fun responseLossRemainsUncertainUntilNewPasswordLogin():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val e=LabEngine.get(C01Fixture.context);var r=Security1024Ui.login(s,"peng");val old=C01Fixture.password("peng");val fresh=Security1024Ui.secret();val before=e.db.sessions().account("peng")!!
   Security1024Ui.hub(s,r);Security1024Ui.nav(s,r,"security-change-password",Screen.PASSWORD_CHANGE);Security1024Ui.password(s,r,old,fresh)
   Security1024Ui.signal("loss",JSONObject().put("path","/api/v2/account-security/password"));Security1024Ui.click(s,"security-password-submit")
   D14UiFixture.waitUntil("lost response remains explicitly uncertain on page or after 401",25){r.security.state.value.phase=="UNCERTAIN"&&r.security.state.value.message.contains("未确认")||e.state.value.accountKey==null&&e.state.value.message.contains("未确认")}
   val uncertainty=if(e.state.value.accountKey==null)e.state.value.message else r.security.state.value.message
   assertTrue("uncertain does not claim rejection",uncertainty.contains("未确认"));D14UiFixture.screenshot("security-15-result-uncertain")
   Security1024Ui.privatePassword("peng",fresh);if(e.state.value.accountKey!=null)Security1024Ui.click(s,"security-login-check");Security1024Ui.loggedOut(e);assertTrue("login preserves the unconfirmed outcome",e.state.value.message.contains("未确认"));D14UiFixture.screenshot("security-16-login-to-check-uncertainty");Security1024Ui.loginAttempt(s,e,"peng",fresh,true);r=D14UiFixture.navigator(s);Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES)
   val after=e.db.sessions().account("peng")!!;assertTrue("no key binding or epoch reset after uncertain result",before.wrappedKey==after.wrappedKey&&before.deviceId==after.deviceId&&before.datasetEpoch==after.datasetEpoch);assertTrue(r.state.value.rows.isNotEmpty());D14UiFixture.screenshot("security-17-new-password-confirms-commit")
   C01Fixture.safe("security-loss-result.json",JSONObject().put("passed",true).put("realResponseLoss",true).put("uncertainUntilExplicitLogin",true).put("newPasswordWorks",true).put("identityAndKeysPreserved",true))
  }
 }

 @Test fun networkFailureDoesNotChangePasswordOrAutoResubmit():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val e=LabEngine.get(C01Fixture.context);var r=Security1024Ui.login(s,"peng");val old=C01Fixture.password("peng");val fresh=Security1024Ui.secret()
   Security1024Ui.hub(s,r);Security1024Ui.nav(s,r,"security-change-password",Screen.PASSWORD_CHANGE);Security1024Ui.password(s,r,old,fresh);D14UiFixture.screenshot("security-18-large-font-keyboard")
   Security1024Ui.signal("offline");D14PhysicalInput.tap(s,"security-password-submit");D14UiFixture.waitUntil("real disconnected submission remains uncertain",25){r.security.state.value.phase=="UNCERTAIN"};D14UiFixture.screenshot("security-19-real-network-failure")
   Security1024Ui.signal("online");delay(1200);assertTrue("network restoration never submits a security mutation",r.security.state.value.phase=="UNCERTAIN");Security1024Ui.click(s,"security-login-check");Security1024Ui.loggedOut(e);Security1024Ui.loginAttempt(s,e,"peng",old,true);r=D14UiFixture.navigator(s);Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);D14UiFixture.screenshot("security-20-old-password-still-valid-after-disconnect")
   C01Fixture.safe("security-offline-result.json",JSONObject().put("passed",true).put("actualTcpDisconnect",true).put("noAutoSubmitAfterReconnect",true).put("unchangedPasswordAccepted",true))
  }
 }
 @Test fun ownPasswordInvalidatesOldLoginAndKeepsTextPhotoDraft():Unit=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  val replies=JSONArray();var observed:DiaryScreenModel?=null;var stage="launch"
  val previousProbe=AccountSecurityRuntimeProbe.afterReply
  AccountSecurityRuntimeProbe.afterReply={page,action,status->
   synchronized(replies){replies.put(JSONObject().put("action",action).put("status",status).put("bodyCodeAvailable",false).put("account",page.scope.accountKey).put("pageCurrent",observed?.current(page)==true))}
  }
  try{D14UiFixture.launch().use{s->try{
   var r=Security1024Ui.login(s,"peng");observed=r;stage="new-draft";val account=e.db.sessions().account("peng")!!;val old=C01Fixture.password("peng");val fresh=Security1024Ui.secret()
   Security1024Ui.nav(s,r,"new-draft",Screen.EDITOR);val draft=r.state.value.id!!;val text="1024 尚未发送的文字和原照片 "+java.util.UUID.randomUUID().toString().take(8)
   Status1023Ui.text(s,r,"editor-text",text);Security1024Ui.pickJpeg(s);D14UiFixture.waitUntil("photo original encrypted in draft",30){r.state.value.editor?.photos?.size==1&&!r.state.value.editor!!.pendingSelection};val original=r.state.value.editor!!.photos.single().local;assertNotNull(original)
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Security1024Ui.hub(s,r);Security1024Ui.nav(s,r,"security-change-password",Screen.PASSWORD_CHANGE)
   stage="mismatch";Security1024Ui.password(s,r,old,fresh,fresh+"mismatch");Security1024Ui.click(s,"security-password-submit");D14UiFixture.waitUntil("mismatch shown near confirm",20){r.security.state.value.errors.containsKey("confirmPassword")};D14UiFixture.screenshot("security-01-confirm-mismatch")
   stage="wrong-current-password";Security1024Ui.password(s,r,Security1024Ui.secret(),fresh);Security1024Ui.click(s,"security-password-submit");D14UiFixture.waitUntil("incorrect current password shown",25){r.security.state.value.errors.containsKey("currentPassword")};assertTrue("bad current password retains login",e.state.value.accountKey=="peng");D14UiFixture.screenshot("security-02-current-password-error")
   stage="correct-password";Security1024Ui.password(s,r,old,fresh);Security1024Ui.click(s,"security-password-submit");Security1024Ui.loggedOut(e);D14UiFixture.screenshot("security-03-change-success-login-required")
   stage="old-password-refused-new-password-login";Security1024Ui.loginAttempt(s,e,"peng",old,false);D14UiFixture.screenshot("security-04-old-password-refused");Security1024Ui.privatePassword("peng",fresh);Security1024Ui.loginAttempt(s,e,"peng",fresh,true);r=D14UiFixture.navigator(s);observed=r
   val after=e.db.sessions().account("peng")!!;assertTrue("same key and binding after password change",after.wrappedKey==account.wrappedKey&&after.deviceId==account.deviceId&&after.datasetEpoch==account.datasetEpoch)
   stage="other-account-isolation";r=Security1024Ui.login(s,"ping");observed=r;Security1024Ui.nav(s,r,"nav-drafts",Screen.DRAFTS);assertFalse("other account cannot see draft",r.state.value.rows.any{it.optString("id")==draft})
   stage="draft-restored";r=Security1024Ui.login(s,"peng");observed=r;Security1024Ui.nav(s,r,"nav-drafts",Screen.DRAFTS);Security1024Ui.nav(s,r,"entry-row-$draft",Screen.EDITOR);assertTrue("draft text retained",r.state.value.editor!!.fields.optString("text")==text);assertTrue("original retained byte identity",r.state.value.editor!!.photos.single().local==original);assertNull("unsubmitted draft not auto sent",r.state.value.editor!!.operation);D14UiFixture.screenshot("security-05-restored-draft-photo")
   stage="ordinary-save-and-original";Security1024Ui.click(s,"submit");D14UiFixture.waitUntil("normal diary save after reauthentication",50){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};Security1024Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);Security1024Ui.click(s,"detail-photo-0");D14UiFixture.waitUntil("actual original after password change",40){r.viewer.value?.state?.value?.phase=="ORIGINAL"};D14UiFixture.screenshot("security-06-original-after-password-change");Security1024Ui.click(s,"viewer-close")
   C01Fixture.safe("security-own-result.json",JSONObject().put("passed",true).put("draftId",draft).put("oldPasswordRefused",true).put("newPasswordAccepted",true).put("keyDeviceEpochPreserved",true).put("unsentPhotoDraftRetainedAcrossAccounts",true).put("ordinarySaveAndOriginalRead",true).put("realHttpReplies",synchronized(replies){JSONArray(replies.toString())}))
  }catch(t:Throwable){
   val r=observed;val page=r?.state?.value;val security=r?.security?.state?.value
   val events=synchronized(replies){JSONArray(replies.toString())}
   C01Fixture.safe("security-own-failure.json",JSONObject().put("stage",stage).put("failureType",t.javaClass.simpleName).put("securityPhase",security?.phase).put("securityMessage",security?.message).put("errorKeys",JSONArray(security?.errors?.keys?.sorted()?:emptyList<String>())).put("scopeAccount",page?.stamp?.scope?.accountKey).put("engineAccount",e.state.value.accountKey).put("screen",page?.screen?.name).put("pageNonce",page?.stamp?.nonce).put("pageCurrent",page?.stamp?.let{r?.current(it)}).put("engineMessage",e.state.value.message).put("realHttpReplies",events))
   runCatching{D14UiFixture.screenshot("security-own-failure")}
   throw t
  }}}finally{AccountSecurityRuntimeProbe.afterReply=previousProbe}
 }

 @Test fun adminResetRequiresProofAndTargetLogsInWithNewPassword():Unit=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val fresh=Security1024Ui.secret();val old=C01Fixture.password("ping")
  D14UiFixture.launch().use{s->
   var r=Security1024Ui.login(s,"admin");val before=e.db.sessions().account("admin")!!;Security1024Ui.nav(s,r,"nav-ours",Screen.OURS);Security1024Ui.nav(s,r,"ours-account-admin",Screen.ACCOUNT_ADMIN);Security1024Ui.click(s,"security-target-ping");Security1024Ui.click(s,"security-reset-password")
   Security1024Ui.password(s,r,Security1024Ui.secret(),fresh,admin=true);Security1024Ui.click(s,"security-reset-submit");Security1024Ui.click(s,"security-confirm");D14UiFixture.waitUntil("admin proof rejected",25){r.security.state.value.errors.containsKey("adminPassword")};assertTrue(e.state.value.accountKey=="admin");D14UiFixture.screenshot("security-07-admin-proof-error")
   Security1024Ui.password(s,r,C01Fixture.password("admin"),fresh,admin=true);Security1024Ui.click(s,"security-reset-submit");D14UiFixture.screenshot("security-08-explicit-reset-target");Security1024Ui.click(s,"security-confirm");D14UiFixture.waitUntil("target reset acknowledged",25){r.security.state.value.phase=="SUCCESS"};assertTrue("admin retains current session",e.db.sessions().account("admin")!!.sessionGeneration==before.sessionGeneration&&e.state.value.accountKey=="admin");Security1024Ui.privatePassword("ping",fresh);D14UiFixture.screenshot("security-09-reset-success")
   Security1024Ui.click(s,"logout");Security1024Ui.loggedOut(e);Security1024Ui.loginAttempt(s,e,"ping",old,false);Security1024Ui.loginAttempt(s,e,"ping",fresh,true);r=D14UiFixture.navigator(s);Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);assertTrue("existing shared records still readable",r.state.value.rows.isNotEmpty());Security1024Ui.nav(s,r,"nav-ours",Screen.OURS);assertNull("couple cannot see admin entry",D14UiFixture.find("ours-account-admin"));D14UiFixture.screenshot("security-10-target-new-login")
   C01Fixture.safe("security-reset-result.json",JSONObject().put("passed",true).put("target","ping").put("adminSessionUnaffected",true).put("targetOldPasswordRefused",true).put("targetNewPasswordAccepted",true))
  }
 }

 @Test fun namedDeviceAndOtherSessionsAreRevokedWithoutPermanentBan():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val e=LabEngine.get(C01Fixture.context);var r=Security1024Ui.login(s,"peng");Security1024Ui.signal("devices")
   val fixture=JSONObject(C01Fixture.file("security-device-fixture.json").readText());val first=fixture.getString("firstDeviceId");val second=fixture.getString("secondDeviceId");val current=e.db.sessions().account("peng")!!.deviceId
   Security1024Ui.hub(s,r);Security1024Ui.nav(s,r,"security-devices",Screen.ACCOUNT_DEVICES);D14UiFixture.waitUntil("actual device bindings loaded",30){r.security.state.value.phase=="READY"};assertTrue(r.security.state.value.devices.any{it.deviceId==first}&&r.security.state.value.devices.any{it.deviceId==second});assertTrue(r.security.state.value.devices.single{it.current}.deviceId==current);D14UiFixture.screenshot("security-11-real-device-list")
   Security1024Ui.click(s,"security-revoke-$first");D14UiFixture.screenshot("security-12-revoke-target-confirm");Security1024Ui.click(s,"security-confirm");D14UiFixture.waitUntil("target signed out",30){r.security.state.value.phase=="READY"&&r.security.state.value.devices.single{it.deviceId==first}.activeSessionCount==0};Security1024Ui.signal("first-revoked",fixture)
   Security1024Ui.click(s,"security-revoke-others");Security1024Ui.click(s,"security-confirm");D14UiFixture.waitUntil("only current account device retained",30){r.security.state.value.phase=="READY"&&r.security.state.value.devices.filter{it.activeSessionCount>0}.all{it.deviceId==current}};Security1024Ui.signal("others-revoked",fixture);D14UiFixture.screenshot("security-13-others-signed-out")
   Security1024Ui.click(s,"security-revoke-$current");Security1024Ui.click(s,"security-confirm");Security1024Ui.loggedOut(e);r=Security1024Ui.login(s,"peng");assertTrue("same binding can login normally",e.db.sessions().account("peng")!!.deviceId==current);Security1024Ui.signal("relogin",fixture);D14UiFixture.screenshot("security-14-current-device-relogin")
   C01Fixture.safe("security-devices-result.json",JSONObject().put("passed",true).put("currentDeviceId",current).put("firstDeviceId",first).put("secondDeviceId",second).put("otherClientsAreHttpOnly",true))
  }
 }
 @Test fun administratorReadsThreeAccountsAndStableLongDeviceConfirmation():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val r=Security1024Ui.login(s,"admin")
   Security1024Ui.nav(s,r,"nav-ours",Screen.OURS);Security1024Ui.nav(s,r,"ours-account-admin",Screen.ACCOUNT_ADMIN);Security1024Ui.click(s,"security-target-peng");Security1024Ui.nav(s,r,"security-devices",Screen.ACCOUNT_DEVICES)
   D14UiFixture.waitUntil("actual selected-account devices",25){r.security.state.value.phase=="READY"}
   assertTrue(r.security.state.value.targetRole=="peng"&&r.security.state.value.currentDeviceId==null&&r.security.state.value.devices.none{it.current})
   val long=r.security.state.value.devices.maxBy{it.name?.length?:0};assertTrue("existing synthetic long device name",(long.name?.length?:0)>50)
   Security1024Ui.click(s,"security-keep-${long.deviceId}");D14UiFixture.waitUntil("actual confirmation shown",15){D14UiFixture.find("security-confirm-dialog")!=null};delay(800)
   D14UiFixture.screenshot("security-21-stable-long-device-confirmation");D14PhysicalInput.tap(s,"security-cancel")
   Security1024Ui.nav(s,r,"page-back",Screen.ACCOUNT_ADMIN);Security1024Ui.click(s,"security-target-ping");Security1024Ui.nav(s,r,"security-devices",Screen.ACCOUNT_DEVICES);D14UiFixture.waitUntil("ping devices loaded",25){r.security.state.value.phase=="READY"};assertTrue(r.security.state.value.targetRole=="ping"&&r.security.state.value.devices.none{it.current});delay(500);D14UiFixture.screenshot("security-22-admin-ping-devices")
   Security1024Ui.nav(s,r,"page-back",Screen.ACCOUNT_ADMIN);Security1024Ui.nav(s,r,"page-back",Screen.OURS);Security1024Ui.nav(s,r,"ours-account-security",Screen.ACCOUNT_SECURITY);Security1024Ui.nav(s,r,"security-devices",Screen.ACCOUNT_DEVICES);D14UiFixture.waitUntil("admin own devices loaded",25){r.security.state.value.phase=="READY"};assertTrue(r.security.state.value.targetRole=="admin"&&r.security.state.value.devices.count{it.current}==1);delay(500);D14UiFixture.screenshot("security-23-admin-own-devices")
   C01Fixture.safe("security-admin-devices-result.json",JSONObject().put("passed",true).put("threeAccountViews",true).put("longNameConfirmationAfterAnimation",true).put("cancelWasActualPhysicalTouch",true).put("noDeviceMutationInThisCase",true))
  }
 }

}
