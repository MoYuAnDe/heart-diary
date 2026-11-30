package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import android.graphics.Rect
import androidx.test.core.app.ActivityScenario
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Synthetic isolated fixture only. These assertions exercise the rendered pages. */
class UxLists1064Test {
 private fun ready(r:DiaryScreenModel,screen:Screen)=D14UiFixture.waitUntil("UX page $screen"){r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy}
 private fun tap(id:String)=D14UiFixture.click(id)
 private suspend fun login(activity:ActivityScenario<MainActivity>,engine:LabEngine){
  check(BuildConfig.LEGACY_FIXTURE_LOGIN&&BuildConfig.API_BASE=="http://127.0.0.1:47831")
  D14UiFixture.waitUntil("synthetic identity preparation settled"){engine.state.value.accountKey!=null||D14UiFixture.find("device-access-check")?.isEnabled==true}
  if(engine.state.value.accountKey!="peng")assertTrue(engine.login("peng",C01Fixture.password("peng"))||engine.registerDevice("peng",C01Fixture.password("peng")))
  val repo=D14UiFixture.navigator(activity)
  D14UiFixture.waitUntil("synthetic current page"){repo.state.value.phase!="LOADING"&&repo.state.value.stamp?.let(repo::current)==true}
 }
 private fun bounds(id:String):Rect? {val n=D14UiFixture.find(id)?:return null;val b=Rect();n.getBoundsInScreen(b);return b.takeIf{n.isVisibleToUser&&!it.isEmpty}}
 private suspend fun reveal(tag:String){
  layoutFrames()
  fun scrollable(node:AccessibilityNodeInfo):AccessibilityNodeInfo? {
   if(node.isScrollable)return node
   for(i in 0 until node.childCount)node.getChild(i)?.let{scrollable(it)?.let{return it}}
   return null
  }
  fun scroll(action:Int):Boolean {
   D14UiFixture.instrumentation.uiAutomation.clearCache()
   var page:AccessibilityNodeInfo?=null
   D14UiFixture.waitUntil("feature list viewport rendered"){
    D14UiFixture.instrumentation.uiAutomation.clearCache()
    page=listOf("wishes-screen","events-screen","suggestions-screen").firstNotNullOfOrNull{D14UiFixture.find(it)}
    page!=null
   }
   val moved=checkNotNull(scrollable(checkNotNull(page))){"feature list scroll semantics missing"}.performAction(action)
   D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(150)
   D14UiFixture.instrumentation.uiAutomation.clearCache()
   return moved
  }
  // Traverse the real viewport. Repeated SHOW_ON_SCREEN on cached off-screen
  // Compose nodes can overscroll and does not represent a user's list gesture.
  for(i in 0 until 30)if(!scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))break
  for(i in 0 until 30){if(bounds(tag)!=null)break;check(scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)){"target row unreachable: $tag"}}
  assertNotNull("row physically visible: $tag",bounds(tag))
  D14UiFixture.instrumentation.waitForIdleSync()
  var previous:Rect?=null
  D14UiFixture.waitUntil("row scroll/layout settled: $tag"){
   val current=bounds(tag);val settled=current!=null&&current==previous;previous=current;settled
  }
 }
 private fun fixture(action:String,path:String?=null):JSONObject {
  check(BuildConfig.LEGACY_FIXTURE_LOGIN&&BuildConfig.API_BASE=="http://127.0.0.1:47831")
  val suffix=path?.let{"?path="+java.net.URLEncoder.encode(it,"UTF-8")}.orEmpty()
  val connection=URL(BuildConfig.API_BASE+"/__fixture/"+action+suffix).openConnection() as HttpURLConnection
  try{connection.requestMethod=if(action=="status")"GET"else"POST";connection.connectTimeout=1000;connection.readTimeout=2000
   assertEquals(200,connection.responseCode);return JSONObject(connection.inputStream.bufferedReader().use{it.readText()})
  }finally{connection.disconnect()}
 }
 private suspend fun layoutFrames(){
  val done=CompletableDeferred<Unit>()
  D14UiFixture.instrumentation.runOnMainSync{
   val choreographer=android.view.Choreographer.getInstance();var count=0
   val callback=object:android.view.Choreographer.FrameCallback{override fun doFrame(time:Long){if(++count==3)done.complete(Unit)else choreographer.postFrameCallback(this)}}
   choreographer.postFrameCallback(callback)
  };done.await()
 }

 @Test fun invalidMeetingRangeExplainsHowToSave()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use { activity->
   login(activity,engine)
   val repo=D14UiFixture.navigator(activity)
   repo.go(repo.state.value.stamp!!,Screen.EVENTS);ready(repo,Screen.EVENTS)
   tap("event-new");ready(repo,Screen.EVENT_EDITOR)
   // Seed the full draft through the production edit path; check visible validation and controls.
   val p=repo.state.value.stamp!!
   val sequence=repo.events.editVisible(p,title="合成见面范围",date="2028-11-20",meeting=true,endDate="2028-11-18")!!
   repo.events.persistEdit(p,sequence)
   D14UiFixture.waitUntil("range explanation rendered"){D14UiFixture.find("event-end-date-error")?.text?.contains("结束日期不能早于见面日期")==true}
   assertFalse(D14UiFixture.node("event-save").isEnabled)
   val fixed=repo.events.editVisible(p,endDate="2028-11-21")!!;repo.events.persistEdit(p,fixed)
   D14UiFixture.waitUntil("corrected range can save"){D14UiFixture.find("event-end-date-error")==null&&D14UiFixture.find("event-save")?.isEnabled==true}
   D14UiFixture.screenshot("1064-meeting-range-corrected")
  }
 }

 @Test fun threeFeatureListsRetainPositionAfterOpeningRows()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use { activity->
   login(activity,engine)
   val repo=D14UiFixture.navigator(activity)
   for((screen,editor,prefix) in listOf(Triple(Screen.WISHES,Screen.WISH_EDITOR,"wish"),Triple(Screen.EVENTS,Screen.EVENT_EDITOR,"event"),Triple(Screen.SUGGESTIONS,Screen.SUGGESTION_EDITOR,"suggestion"))){
    repo.go(repo.state.value.stamp!!,screen);ready(repo,screen)
    val sample=repo.state.value.rows.filter{it.getString("id").contains("ux1064-")}
    assertTrue("requires isolated seeded list",sample.size>=24)
    val target=sample[18].getString("id")
    reveal("$prefix-row-$target")
    D14UiFixture.waitUntil("scrolled list position captured"){repo.state.value.scroll>0}
    val before=checkNotNull(bounds("$prefix-row-$target"))
    // The row is already visible and settled. Do not issue another asynchronous
    // show-on-screen scroll after recording the viewport we intend to compare.
    assertTrue(D14UiFixture.node("$prefix-row-$target").performAction(AccessibilityNodeInfo.ACTION_CLICK));ready(repo,editor)
    repo.back(repo.state.value.stamp!!);ready(repo,screen)
    try{D14UiFixture.waitUntil("$screen actual row returned to its screen position"){bounds("$prefix-row-$target")?.let{kotlin.math.abs(it.top-before.top)<20&&kotlin.math.abs(it.bottom-before.bottom)<20}==true}}
    catch(e:AssertionError){println("UX1064_RETURN_DIAGNOSTIC screen=$screen target=$target before=$before after=${bounds("$prefix-row-$target")} scroll=${repo.state.value.scroll} anchor=${repo.state.value.featureListReturn}");throw e}
   }
  }
 }

 @Test fun completedWishReturnsToTheSameRowAfterRegrouping()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use { activity->
   login(activity,engine);val repo=D14UiFixture.navigator(activity)
   repo.go(repo.state.value.stamp!!,Screen.WISHES);ready(repo,Screen.WISHES)
   val target=repo.state.value.rows.filter{it.getString("id").contains("ux1064-")&&it.isNull("done")}[16].getString("id")
   reveal("wish-row-$target")
   D14UiFixture.waitUntil("wish scroll captured"){repo.state.value.scroll>0}
   tap("wish-row-$target");ready(repo,Screen.WISH_EDITOR)
   val p=repo.state.value.stamp!!;val seq=repo.wishes.editVisible(p,done=true)!!
   repo.wishes.persistEdit(p,seq);repo.wishes.submit(p)
   D14UiFixture.waitUntil("wish completion saved"){repo.wishes.state.value.phase=="SAVED"}
   repo.back(repo.state.value.stamp!!);ready(repo,Screen.WISHES)
   D14UiFixture.waitUntil("completed row remains visible after moving groups"){bounds("wish-row-$target")!=null}
   D14UiFixture.screenshot("1064-wish-return-after-group-change")
  }
 }

 @Test fun delayedSuggestionsWaitForTheLoadedRowsBeforeRestoring()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use { activity->
   login(activity,engine);val repo=D14UiFixture.navigator(activity)
   repo.go(repo.state.value.stamp!!,Screen.SUGGESTIONS);ready(repo,Screen.SUGGESTIONS)
   val target=repo.state.value.rows[18].getString("id");val tag="suggestion-row-$target"
   reveal(tag);val before=checkNotNull(bounds(tag));tap(tag);ready(repo,Screen.SUGGESTION_EDITOR)
   fixture("hold","/api/v2/suggestions")
   val back=launch(Dispatchers.Main){repo.back(repo.state.value.stamp!!)}
   try{D14UiFixture.waitUntil("synthetic suggestions GET held"){fixture("status").optBoolean("blocked")};layoutFrames()}
   finally{fixture("release")}
   back.join();ready(repo,Screen.SUGGESTIONS)
   D14UiFixture.waitUntil("loaded suggestion restored physically"){bounds(tag)?.let{kotlin.math.abs(it.top-before.top)<20}==true}
  }
 }

 @Test fun delayedWishRefreshRestoresTheNewGroupInsteadOfItsCachedPosition()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use { activity->
   login(activity,engine);val repo=D14UiFixture.navigator(activity)
   repo.go(repo.state.value.stamp!!,Screen.WISHES);ready(repo,Screen.WISHES)
   val target=repo.state.value.rows.filter{it.getString("id").contains("ux1064-")&&it.isNull("done")}[14].getString("id");val tag="wish-row-$target"
   reveal(tag);tap(tag);ready(repo,Screen.WISH_EDITOR)
   val p=repo.state.value.stamp!!;val seq=repo.wishes.editVisible(p,done=true)!!;repo.wishes.persistEdit(p,seq);repo.wishes.submit(p)
   assertEquals("SAVED",repo.wishes.state.value.phase)
   fixture("hold","/api/v2/wishes")
   val back=launch(Dispatchers.Main){repo.back(repo.state.value.stamp!!)}
   try{D14UiFixture.waitUntil("synthetic wishes GET held after cached list"){fixture("status").optBoolean("blocked")};layoutFrames()}
   finally{fixture("release")}
   back.join();ready(repo,Screen.WISHES)
   assertFalse(repo.state.value.rows.first{it.getString("id")==target}.isNull("done"))
   D14UiFixture.waitUntil("completed wish visible in freshly loaded group"){bounds(tag)!=null}
  }
 }
}
