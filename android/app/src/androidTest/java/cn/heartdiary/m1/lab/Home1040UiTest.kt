package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.view.KeyEvent
import cn.heartdiary.m1.lab.data.NoteFormRuntimeProbe
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Run on the bound synthetic installation used for the 1039→1040 upgrade. */
class Home1040UiTest {
 private fun click(tag:String)=Home1037Ui.tap(tag)
 private fun unlocked(s:androidx.test.core.app.ActivityScenario<MainActivity>):cn.heartdiary.m1.lab.ui.DiaryScreenModel {
  D14UiFixture.waitUntil("actual lock field or private navigator",60){
   var ready=false;s.onActivity{ready=it.navigator?.state?.value?.stamp!=null}
   ready||Home1037Ui.fresh("app-lock-pin")?.isEnabled==true
  }
  if(Home1037Ui.fresh("app-lock-pin")?.isEnabled==true)D14UiFixture.text("app-lock-pin","162738")
  return D14UiFixture.navigator(s)
 }
 private fun readyHome(r:cn.heartdiary.m1.lab.ui.DiaryScreenModel){
  D14UiFixture.waitUntil("actual home data ready",45){r.state.value.screen==Screen.HOME&&r.state.value.phase=="READY"}
 }
 @Test fun localReadFailureShowsRetryAndNoteShowsOneReceipt()=runBlocking {
  NoteFormRuntimeProbe.beforeHomeRead={throw IllegalStateException("SYNTHETIC_LOCAL_READ_FAILURE")}
  try{D14UiFixture.launch().use { s->
   val r=unlocked(s)
   if(r.state.value.screen!=Screen.HOME)Home1037Ui.nav(r,"nav-home",Screen.HOME)
   readyHome(r)
   D14UiFixture.node("home-note-load-retry")
   assertEquals("FAILED",r.notes.homeLoad.value.phase)
   assertNull(D14UiFixture.find("home-note-loading"))
   D14UiFixture.screenshot("1040-home-note-read-failure")
   NoteFormRuntimeProbe.beforeHomeRead=null
   click("home-note-load-retry")
   D14UiFixture.waitUntil("local draft ready after retry",40){r.notes.homeLoad.value.phase=="READY"}
   Home1037Ui.reveal("home-note-expand");click("home-note-expand")
   D14UiFixture.text("home-note-text","1040 定向验证的小纸条，仅用于隔离环境。")
   Home1037Ui.hideIme(s)
   D14UiFixture.waitUntil("current original is durable"){!r.notes.state.value.pending&&r.notes.state.value.text.contains("1040")}
   click("home-note-save")
   D14UiFixture.waitUntil("real server receipt",40){r.notes.state.value.phase=="SAVED"&&r.notes.state.value.revision==1L}
   assertEquals("对方未读",D14UiFixture.visibleText("note-peer-read-state"))
   assertNull(D14UiFixture.find("home-note-status"))
   D14UiFixture.screenshot("1040-home-note-unread")
  }}finally{NoteFormRuntimeProbe.beforeHomeRead=null}
 }

 @Test fun questionTabsKeepThePageAndSystemBackReturnsToActualOrigin()=runBlocking {
  D14UiFixture.launch().use { s->
   val r=unlocked(s)
   fun back(){D14UiFixture.instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)}
   for((origin,originButton,open) in listOf(Triple(Screen.HOME,"nav-home","home-questions-open"),Triple(Screen.OURS,"nav-ours","ours-questions"))){
    if(r.state.value.screen!=origin)Home1037Ui.nav(r,originButton,origin)
    Home1037Ui.nav(r,open,Screen.QUESTIONS)
    D14UiFixture.node("question-snapshot")
    val p=r.state.value.stamp!!
    click("question-history")
    D14UiFixture.node("question-history-range")
    assertEquals(p.nonce,r.state.value.stamp!!.nonce)
    click("question-today")
    D14UiFixture.node("question-snapshot")
    assertEquals(p.nonce,r.state.value.stamp!!.nonce)
    back()
    D14UiFixture.waitUntil("one Android Back returns to $origin",40){r.state.value.screen==origin&&r.state.value.phase=="READY"}
   }
  }
 }
}
