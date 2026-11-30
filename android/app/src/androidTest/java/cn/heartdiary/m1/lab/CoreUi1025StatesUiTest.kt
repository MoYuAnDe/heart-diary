package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real navigation, real delayed HTTP responses and actual TCP disconnects. */
class CoreUi1025StatesUiTest {
 @Test fun actualLoadingFailureAndRetry():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val r=Security1024Ui.login(s,"peng");val last=Core1025Ui.last();val id=last.getString("entryId")
   for(step in listOf("home","stories","detail")){
    if(step=="detail"){Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Core1025Ui.all(s,r);Core1025Ui.filter(s,r,last.getString("keyword"))}
    val tag=when(step){"home"->"nav-home";"stories"->"nav-stories";else->"entry-row-$id"}
    val screen=when(step){"home"->Screen.HOME;"stories"->Screen.STORIES;else->Screen.DETAIL}
    Core1025Ui.signal("off-$step")
    Security1024Ui.click(s,tag)
    D14UiFixture.waitUntil("real offline read reports failure: $step",25){r.state.value.screen==screen&&r.state.value.phase=="NETWORK_ERROR"&&D14UiFixture.find("page-error")!=null}
    D14UiFixture.screenshot("core-$step-real-offline-error-1025")
    Core1025Ui.signal("on-$step",JSONObject().put("step",step).put("path",when(step){"home"->"/api/v2/home";"stories"->"/api/v2/entries";else->"/api/v2/entries/$id"}))
    FunctionalUi.textButton("重试读取")
    D14UiFixture.waitUntil("real delayed retry is visibly loading: $step",10){r.state.value.screen==screen&&D14UiFixture.find("page-loading")!=null}
    D14UiFixture.screenshot("core-$step-real-loading-1025")
    D14UiFixture.waitUntil("real retry succeeds on its correct page: $step",30){r.state.value.screen==screen&&r.state.value.phase=="READY"&&D14UiFixture.find("page-error")==null}
    if(step=="detail")assertEquals(id,r.state.value.entry!!.getString("id"))
    D14UiFixture.screenshot("core-$step-retry-success-1025")
    Core1025Ui.signal("done-$step")
   }
   C01Fixture.safe("core-read-states-result.json",JSONObject().put("passed",true).put("actualTcpDisconnect",true).put("real200ResponseDelayMs",650).put("threePagesRetried",true).put("businessWrites",false))
   Security1024Ui.nav(s,r,"page-back",Screen.STORIES)
   Security1024Ui.nav(s,r,"nav-home",Screen.HOME)
  }
 }
 @Test fun openHomeForManualReview():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Security1024Ui.nav(s,r,"nav-home",Screen.HOME);delay(800);D14UiFixture.screenshot("core-manual-home-ready-1025");C01Fixture.safe("core-manual-ready.json",JSONObject().put("passed",true).put("screen","HOME").put("automaticTestEndsHere",true))}
 }
}
