package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Ignore
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/** Only ordinary controls navigate or enter text; the probe holds actual server replies. */
@Ignore("Account security screens have moved out of the Android app.")
class AccountSecurityFence1024UiTest {
 private class Hold {
  private val taken=AtomicBoolean(false)
  val entered=CompletableDeferred<PageStamp>()
  val release=CompletableDeferred<Unit>()
  val finished=CompletableDeferred<Unit>()
  @Volatile var status=0
  suspend fun response(p:PageStamp,code:Int){
   if(!taken.compareAndSet(false,true))return
   status=code;entered.complete(p)
   try{release.await()}finally{finished.complete(Unit)}
  }
  suspend fun reached()=withTimeout(20000){entered.await()}
  fun open(){release.complete(Unit)}
  suspend fun settled(){open();withTimeout(10000){finished.await()};D14UiFixture.instrumentation.waitForIdleSync()}
 }
 private fun emptyMaskedFields(){
  for(tag in listOf("security-current-password","security-new-password","security-confirm-password")){
   D14UiFixture.node(tag)
   D14UiFixture.waitUntil("reopened password field empty and masked",15){D14UiFixture.find(tag)?.let{it.isPassword&&it.text.isNullOrEmpty()}==true}
   assertTrue("password field contains no restored input",D14UiFixture.find(tag)?.text.isNullOrEmpty())
  }
 }

 @Test fun realDeviceRepliesAreFencedAfterPageLeaveAndAccountSwitch():Unit=runBlocking {
  val success=Hold();val unauthorized=Hold()
  try{D14UiFixture.launch().use{s->
   val e=LabEngine.get(C01Fixture.context)
   val old=Security1024Ui.login(s,"peng")
   Security1024Ui.hub(s,old)
   AccountSecurityRuntimeProbe.afterReply={p,action,status->if(action=="devices"&&status==200&&old.current(p))success.response(p,status)}
   Security1024Ui.nav(s,old,"security-devices",Screen.ACCOUNT_DEVICES)
   val first=success.reached()
   assertTrue("held an actual successful device response",success.status==200)
   assertTrue("real reply has not populated the visible loading page",old.security.state.value.phase=="LOADING"&&old.security.state.value.devices.isEmpty())
   Security1024Ui.nav(s,old,"page-back",Screen.ACCOUNT_SECURITY)
   val destination=old.state.value.stamp!!.nonce
   success.settled()
   assertFalse("left page stamp is retired",old.current(first))
   assertTrue("late rows cannot populate another page",old.state.value.stamp!!.nonce==destination&&old.state.value.screen==Screen.ACCOUNT_SECURITY&&old.security.state.value.devices.isEmpty()&&old.security.state.value.currentDeviceId==null)
   D14UiFixture.screenshot("security-fence-01-page-leave")

   // Real HTTP login replaces this bound device's session at the server only.
   // The app still holds its old token, so its next ordinary GET genuinely returns 401.
   e.invalidateRemoteSessionForTest(C01Fixture.password("peng"))
   AccountSecurityRuntimeProbe.afterReply={p,action,status->if(action=="devices"&&status==401&&old.current(p))unauthorized.response(p,status)}
   Security1024Ui.nav(s,old,"security-devices",Screen.ACCOUNT_DEVICES)
   val obsolete=unauthorized.reached()
   assertTrue("held actual unauthorized response",unauthorized.status==401)
   assertTrue("old account remains local until its reply is released",e.state.value.accountKey=="peng")
   val fresh=Security1024Ui.login(s,"ping")
   val newPage=fresh.state.value.stamp!!.nonce
   val newSession=checkNotNull(e.state.value.stamp)
   unauthorized.settled()
   assertFalse("old account reply stamp retired",old.current(obsolete))
   val after=checkNotNull(e.state.value.stamp)
   assertTrue("late old 401 does not log out the new account",e.state.value.accountKey=="ping"&&after.accountKey==newSession.accountKey&&after.scopeNonce==newSession.scopeNonce&&after.deviceId==newSession.deviceId&&after.sessionGeneration==newSession.sessionGeneration)
   assertTrue("new page and security state unchanged",fresh.state.value.stamp!!.nonce==newPage&&fresh.state.value.screen==Screen.STORIES&&fresh.security.state.value.devices.isEmpty()&&fresh.security.state.value.phase=="IDLE")
   assertTrue("retired repository never accepts device rows",old.security.state.value.devices.isEmpty())
   D14UiFixture.waitUntil("new account actual story list is rendered",15){D14UiFixture.find("stories-list")?.isVisibleToUser==true}
   assertNotNull(D14UiFixture.find("stories-list"))
   D14UiFixture.screenshot("security-fence-02-account-switch")
   C01Fixture.safe("security-fence-result.json",JSONObject().put("passed",true).put("realReadStatus",success.status).put("realUnauthorizedStatus",unauthorized.status).put("pageLeaveFenced",true).put("newAccountRetainedAfterLate401",true).put("serverSessionChangeViaHttpLoginOnly",true))
  }}finally{success.open();unauthorized.open();AccountSecurityRuntimeProbe.afterReply=null}
 }

 @Test fun unsubmittedPasswordInputsClearOnLeaveAndActivityRecreation():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   var r=Security1024Ui.login(s,"peng")
   Security1024Ui.hub(s,r)
   Security1024Ui.nav(s,r,"security-change-password",Screen.PASSWORD_CHANGE)
   // Random dummy values are never submitted and never written to any test artifact.
   Security1024Ui.password(s,r,Security1024Ui.secret(),Security1024Ui.secret())
   Security1024Ui.nav(s,r,"page-back",Screen.ACCOUNT_SECURITY)
   Security1024Ui.nav(s,r,"security-change-password",Screen.PASSWORD_CHANGE)
   emptyMaskedFields()
   Security1024Ui.password(s,r,Security1024Ui.secret(),Security1024Ui.secret())
   FunctionalUi.hideIme(s)
   val retired=r
   s.recreate()
   r=D14UiFixture.navigator(s)
   Status1023Ui.ready(r,Screen.PASSWORD_CHANGE)
   assertNotSame("activity recreates repository",retired,r)
   emptyMaskedFields()
   assertTrue("never submitted a password command",r.security.state.value.phase=="READY"&&!r.security.state.value.busy&&r.security.state.value.errors.isEmpty())
   D14UiFixture.screenshot("security-fence-03-empty-recreated-form")
   C01Fixture.safe("security-input-lifetime-result.json",JSONObject().put("passed",true).put("dummyInputsNeverSubmitted",true).put("clearedAfterPageLeave",true).put("clearedAfterActivityRecreation",true).put("reopenedFieldsMasked",true))
  }
 }
}
