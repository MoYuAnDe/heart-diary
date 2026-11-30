package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.CommentFormRuntimeProbe
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

/** Run on the isolated managed-binding fixture after its ordinary device is open. */
class Detail1040UiTest {
 private fun inActiveWindow(id:String):Boolean {
  val automation=D14UiFixture.instrumentation.uiAutomation
  automation.clearCache()
  fun contains(node:android.view.accessibility.AccessibilityNodeInfo):Boolean {
   if(node.isVisibleToUser&&node.viewIdResourceName?.substringAfterLast('/')==id)return true
   for(i in 0 until node.childCount)if(node.getChild(i)?.let(::contains)==true)return true
   return false
  }
  return automation.rootInActiveWindow?.let(::contains)==true
 }
 @Test fun diaryShowsCommentsAndSendsOnceWithoutOpeningASecondPage()=runBlocking {
  val fixture=JSONObject(File(C01Fixture.context.filesDir,"timeline-1038-fixture.json").readText())
  D14UiFixture.launch().use { scene ->
   D14UiFixture.waitUntil("existing synthetic role or application lock",40){listOf("app-lock-pin","nav-home","page-back").any{D14UiFixture.find(it)!=null}}
   if(D14UiFixture.find("app-lock-pin")!=null){
    D14UiFixture.text("app-lock-pin","162738") // disposable emulator fixture only
    if(D14UiFixture.find("app-lock-unlock")?.isEnabled==true)D14UiFixture.click("app-lock-unlock")
    D14UiFixture.waitUntil("synthetic device is unlocked",40){D14UiFixture.find("app-lock-pin")==null}
   }
   val repo=D14UiFixture.navigator(scene)
   D14UiFixture.waitUntil("saved route restored before interacting",40){repo.state.value.phase=="READY"}
   val role=repo.state.value.stamp!!.scope.accountKey
   assertTrue(role in listOf("peng","ping"))
   val own=fixture.getString(role+"Entry")
   val partner=fixture.getString((if(role=="peng")"ping"else"peng")+"Entry")
   if(repo.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)) {
    D14UiFixture.click("page-back")
    D14UiFixture.waitUntil("leaves the previous inner page"){repo.state.value.screen in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)}
   }
   if(repo.state.value.screen!=Screen.STORIES)Home1037Ui.nav(repo,"nav-stories",Screen.STORIES)
   if(repo.state.value.reading.timelineDay!=fixture.getString("date"))Home1037Ui.tap("story-today")
   Home1037Ui.nav(repo,"entry-row-$own",Screen.DETAIL)
   val detail=repo.state.value.stamp!!
   Home1037Ui.reveal("detail-edit")
   val startingFavorite=repo.state.value.entry!!.getBoolean("favorite")
   Home1037Ui.tap("detail-favorite")
   D14UiFixture.waitUntil("favorite updates from actual server response",40){!repo.state.value.busy&&repo.state.value.entry?.optBoolean("favorite")==!startingFavorite}
   Home1037Ui.tap("detail-favorite")
   D14UiFixture.waitUntil("favorite can be restored through the same action",40){!repo.state.value.busy&&repo.state.value.entry?.optBoolean("favorite")==startingFavorite}
   Home1037Ui.reveal("detail-actions")
   assertTrue(D14UiFixture.visibleText("detail-actions").contains("操作"))
   assertFalse(D14UiFixture.visibleText("detail-actions").contains("本篇"))
   Home1037Ui.tap("detail-actions")
   D14UiFixture.waitUntil("actual action sheet is visible"){inActiveWindow("entry-history")}
   D14UiFixture.instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
   D14UiFixture.waitUntil("action sheet closed without leaving the diary"){!inActiveWindow("entry-history")&&repo.state.value.stamp==detail&&inActiveWindow("detail-actions")}
   // The input exists on the initial detail page; no tap on the old comments route.
   Home1037Ui.reveal("detail-comments-section")
   Home1037Ui.reveal("detail-comment-text")
   assertEquals(detail,repo.state.value.stamp)
   val body="1040 合成留言 "+UUID.randomUUID().toString().take(8)
   D14UiFixture.text("detail-comment-text",body)
   Home1037Ui.hideIme(scene)
   val replied=CompletableDeferred<Unit>()
   val release=CompletableDeferred<Unit>()
   CommentFormRuntimeProbe.beforeReply={ p->if(p==detail&&replied.complete(Unit)){release.await();throw IOException("test-only lost comment response after HTTP")}}
   try {
    Home1037Ui.reveal("detail-comment-save")
    D14UiFixture.waitUntil("authoritative comment input is durable"){D14UiFixture.find("detail-comment-save")?.isEnabled==true}
    Home1037Ui.tap("detail-comment-save")
    withTimeout(30_000){replied.await()}
    assertFalse("in-flight comment must not allow a second tap",D14UiFixture.find("detail-comment-save")?.isEnabled==true)
    val saved=repo.comments.state.value.id
    val frozen=repo.comments.state.value.frozen
    assertNotNull(frozen)
    release.complete(Unit)
    D14UiFixture.waitUntil("the lost reply keeps the original request and input"){repo.comments.state.value.phase=="PENDING"}
    assertEquals(body,repo.comments.state.value.text)
    assertEquals(frozen,repo.comments.state.value.frozen)
    Home1037Ui.reveal("detail-comment-save")
    D14UiFixture.waitUntil("can retry the original comment"){D14UiFixture.find("detail-comment-save")?.isEnabled==true}
    Home1037Ui.tap("detail-comment-save")
    Home1037Ui.reveal("comment-row-$saved")
    assertTrue(D14UiFixture.visibleText("comment-row-$saved").contains(body))
    assertEquals(detail,repo.state.value.stamp)
    val session=repo.engine.pageSession(detail.scope)
    val response=repo.engine.api.call("GET","/api/v2/entries/$own/comments",session.token)
    assertEquals(200,response.status)
    val rows=response.body.getJSONArray("comments")
    assertEquals(1,(0 until rows.length()).count{rows.getJSONObject(it).optString("content")==body})
    D14UiFixture.screenshot("1040-detail-inline-comment")
   } finally { release.complete(Unit);CommentFormRuntimeProbe.beforeReply=null }
   Home1037Ui.nav(repo,"page-back",Screen.STORIES)
   Home1037Ui.nav(repo,"entry-row-$partner",Screen.DETAIL)
   Home1037Ui.reveal("detail-favorite")
   assertNull("partner diary has no edit action",D14UiFixture.find("detail-edit"))
   Home1037Ui.tap("detail-actions")
   D14UiFixture.waitUntil("actual partner action sheet is visible"){inActiveWindow("entry-history")}
   assertFalse(inActiveWindow("entry-edit"))
  }
 }
}
