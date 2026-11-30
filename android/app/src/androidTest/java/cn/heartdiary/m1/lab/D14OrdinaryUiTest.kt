package cn.heartdiary.m1.lab

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class D14OrdinaryUiTest {
 @Test fun actualLoginTypingAndPhysicalSaveBackCloseWithImeAndRotation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->
   if(e.state.value.accountKey!=null){val initial=D14UiFixture.navigator(s);D14UiFixture.waitUntil("initial page before ordinary logout"){initial.state.value.phase!="LOADING"&&initial.state.value.stamp?.let{initial.current(it)}==true}}
   if(e.state.value.accountKey!=null){D14PhysicalInput.tap(s,"logout");D14UiFixture.waitUntil("logout"){e.state.value.accountKey==null}}
   D14PhysicalInput.tap(s,"role-peng")
   // No engine login/register precondition: real masked form and key input submit credentials.
   D14PhysicalInput.type(s,"password",C01Fixture.password("peng"));D14PhysicalInput.tap(s,"login")
   try{D14UiFixture.waitUntil("ordinary login failed"){e.state.value.accountKey=="peng"}}catch(error:AssertionError){D14UiFixture.screenshot("ordinary-login-failure");throw error}
   val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("restored page ready"){r.state.value.phase=="READY"}
   D14UiFixture.click("nav-stories");D14UiFixture.waitUntil("stories"){r.state.value.screen==cn.heartdiary.m1.lab.data.Screen.STORIES&&r.state.value.phase=="READY"}
   D14PhysicalInput.tap(s,"new-draft");D14UiFixture.node("entry-editor")
   D14PhysicalInput.type(s,"editor-text","synthetic physical save and rotation")
   D14UiFixture.waitUntil("input not persisted"){r.state.value.editor?.fields?.optString("text")=="synthetic physical save and rotation"&&!r.state.value.formPending}
   D14PhysicalInput.tap(s,"submit");D14UiFixture.waitUntil("real ACK"){r.state.value.editor?.operation?.state=="ACK"}
   FunctionalUi.hideIme(s)
   val rotations=JSONArray()
   for((orientation,expected)in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Configuration.ORIENTATION_LANDSCAPE,ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT)){
    var before:MainActivity?=null;var wasDifferent=false;s.onActivity{before=it;wasDifferent=it.resources.configuration.orientation!=expected;it.requestedOrientation=orientation}
    D14UiFixture.waitUntil("requested orientation, reconstruction and READY page not observed"){try{var ready=false;s.onActivity{ready=it.resources.configuration.orientation==expected&&(!wasDifferent||it!==before)&&it.navigator?.state?.value?.phase=="READY"};ready}catch(_:IllegalStateException){false}}
    val rotated=D14UiFixture.navigator(s);D14UiFixture.node("entry-editor");val marker=" orientation-$expected";val oldOperation=rotated.state.value.editor?.operation?.operationId
    D14PhysicalInput.type(s,"editor-text",marker);D14UiFixture.waitUntil("rotated input not persisted"){rotated.state.value.editor?.fields?.optString("text")?.contains(marker)==true&&!rotated.state.value.formPending}
    val touch=D14PhysicalInput.tap(s,"submit");assertEquals(expected,touch.getInt("orientation"));assertTrue("rotated save did not occur with actual IME",touch.getBoolean("imeVisible"));D14UiFixture.waitUntil("rotated new operation not ACKed"){rotated.state.value.editor?.operation?.let{it.state=="ACK"&&it.operationId!=oldOperation}==true}
    rotations.put(JSONObject().put("expected",expected).put("actual",touch.getInt("orientation")).put("imeVisibleAtSave",touch.getBoolean("imeVisible")).put("recreationRequired",wasDifferent));FunctionalUi.hideIme(s)
   }
   D14UiFixture.screenshot("physical-safe-editor");D14PhysicalInput.back()
   val current=D14UiFixture.navigator(s);D14UiFixture.waitUntil("physical back left editor"){current.state.value.screen!=cn.heartdiary.m1.lab.data.Screen.EDITOR}
   val id=D14UiFixture.nineRemote(e)
   // Fixture creation changes mediaGeneration: discard the old Activity/page authority.
   s.close();D14UiFixture.launch().use{fresh->val next=D14UiFixture.navigator(fresh);D14UiFixture.waitUntil("fresh page after fixture"){next.state.value.phase=="READY"};next.go(next.state.value.stamp!!,cn.heartdiary.m1.lab.data.Screen.DETAIL,id)
    D14PhysicalInput.tap(fresh,"detail-photo-0");D14UiFixture.waitUntil("original viewer"){next.viewer.value?.state?.value?.phase=="ORIGINAL"}
    D14PhysicalInput.tap(fresh,"viewer-close");D14UiFixture.waitUntil("close"){next.viewer.value==null};D14PhysicalInput.requireImeAndHiddenEvidence()
    C01Fixture.safe("d14-ordinary-login-physical.json",JSONObject().put("formTypedAndSubmitted",true).put("engineLoginPreset",false).put("physicalTouches",true).put("rotationObservations",rotations).put("freshPageAfterFixture",true).put("realAck",true))}
  }
 }
}
