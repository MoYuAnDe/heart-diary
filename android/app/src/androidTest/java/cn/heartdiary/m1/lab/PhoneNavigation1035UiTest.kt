package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Real retained App routes. No shared mood/answer save, assignment, or existing-draft edit. */
class PhoneNavigation1035UiTest {
 private fun ready(r:DiaryScreenModel,screen:Screen){D14UiFixture.waitUntil("1035 real $screen ready",60){r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy&&r.state.value.stamp?.let(r::current)==true}}
 private var navigationIndex=0
 private fun nav(r:DiaryScreenModel,tag:String,screen:Screen){
  val old=r.state.value.stamp?.nonce;val started=android.os.SystemClock.elapsedRealtime()
  try{
   Polish30Ui.tap(tag)
   D14UiFixture.waitUntil("1035 actual route and content $screen",if(screen in listOf(Screen.DRAFTS,Screen.EDITOR))180 else 60){r.state.value.stamp?.nonce!=old&&r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy}
   ready(r,screen)
  }finally{
   C01Fixture.safe("1035-navigation-${navigationIndex++}.json",JSONObject().put("tag",tag).put("expected",screen).put("actual",r.state.value.screen).put("phase",r.state.value.phase).put("busy",r.state.value.busy).put("rows",r.state.value.rows.size).put("milliseconds",android.os.SystemClock.elapsedRealtime()-started))
  }
 }
 private fun shot(name:String,anchor:String,r:DiaryScreenModel){
  var previous:Rect?=null;var stable=0
  D14UiFixture.waitUntil("1035 stable rendered $name",35){val node=Polish30Ui.fresh(anchor);val bounds=Rect();node?.getBoundsInScreen(bounds);stable=if(r.state.value.phase=="READY"&&node?.isVisibleToUser==true&&!bounds.isEmpty&&bounds==previous)stable+1 else 0;previous=Rect(bounds);stable>=4}
  D14UiFixture.screenshot("1035-phone-$name")
 }

 @Test fun protectedNavigationMoodPanelHistoryAndDraftBox():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);val e=r.engine;ready(r,Screen.HOME)
   val initialDiaryRows=e.db.drafts().ids("peng").associateWith{e.db.drafts().get("peng",it)!!}
   D14UiFixture.waitUntil("1035 today's mood read",35){r.moods.home.value.phase=="READY"}
   assertNotNull(Polish30Ui.fresh("top-notifications"));assertNull(Polish30Ui.fresh("account-menu"));assertNull(Polish30Ui.fresh("core-refresh"))
   shot("home","home-screen",r)

   val originalMood=r.moods.home.value.rows.singleOrNull{it.optString("role")=="peng"}?.toString()
   val beforePage=r.state.value.stamp!!;val moodCache="moods-forms|${beforePage.scope.datasetEpoch}|${beforePage.scope.deviceId}"
   val beforeForms=e.readPageCache(beforePage.scope,moodCache)?.let(::JSONObject)?:JSONObject()
   Polish30Ui.tap("home-my-mood")
   D14UiFixture.waitUntil("1035 real mood panel",30){r.moods.homeSelector.value&&Polish30Ui.fresh("home-mood-panel")!=null}
   val slot="${r.moods.home.value.today}_peng";val mayChoose=!beforeForms.has(slot)&&r.moods.canEdit(r.state.value.stamp!!,r.moods.state.value)
   var chose=false
   try{
    if(mayChoose){
     val option=r.moods.home.value.options.firstOrNull{it.optString("moodKey")!=r.moods.state.value.moodKey}?:r.moods.home.value.options.first()
     val choice=option.getString("moodKey");Polish30Ui.tap("home-mood-option-$choice");chose=true
     D14UiFixture.waitUntil("1035 choice is local only",25){r.moods.state.value.moodKey==choice&&!r.moods.state.value.pending&&r.moods.state.value.frozen==null}
    }
    shot("mood-panel-local-only","home-mood-panel",r)
   }finally{
    if(r.moods.homeSelector.value){Polish30Ui.tap("home-mood-close");D14UiFixture.waitUntil("1035 panel actually dismissed"){!r.moods.homeSelector.value&&Polish30Ui.fresh("home-mood-panel")==null}}
    if(chose){val current=r.state.value.stamp!!;assertNull(r.moods.state.value.frozen);assertTrue("remove only this test's new unsent mood slot",r.moods.deleteLocalDraft(current,slot))}
   }
   val afterForms=e.readPageCache(r.state.value.stamp!!.scope,moodCache)?.let(::JSONObject)?:JSONObject()
   assertEquals(beforeForms.keys().asSequence().toSet(),afterForms.keys().asSequence().toSet())
   for(key in beforeForms.keys())assertEquals("existing mood draft preserved",beforeForms.getJSONObject(key).toString(),afterForms.getJSONObject(key).toString())
   val session=e.pageSession(r.state.value.stamp!!.scope);val saved=e.api.call("GET","/api/v2/daily-moods",session.token)
   assertEquals(200,saved.status)
   val moods=saved.body.getJSONArray("dailyMoods");val own=(0 until moods.length()).map{moods.getJSONObject(it)}.singleOrNull{it.optString("role")=="peng"}
   assertEquals("closing the local panel never shares a mood",originalMood,own?.toString())

   // Create one unique local diary through the real ordinary button; retain it for review.
   nav(r,"home-write",Screen.EDITOR);val id=r.state.value.id!!;assertFalse(id in initialDiaryRows)
   val marker="1035 手机导航本机暂存 ${UUID.randomUUID()}"
   D14UiFixture.text("editor-text",marker);FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("1035 newly created diary is durable",30){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("text")==marker}
   nav(r,"page-back",Screen.HOME);nav(r,"nav-ours",Screen.OURS)
   assertNull(Polish30Ui.fresh("top-notifications"));assertNull(Polish30Ui.fresh("account-menu"))
   for(tag in listOf("ours-mood-maintenance","ours-account-admin","ours-catalogs"))assertNull("ordinary peng has no admin destination",Polish30Ui.fresh(tag))
   assertNotNull(Polish30Ui.fresh("ours-couple"));assertNotNull(Polish30Ui.fresh("ours-together"))
   var ours=""
   D14UiFixture.waitUntil("all three Our groups reached by actual scrolling",20){
    ours+=" "+D14UiFixture.visibleText("ours-screen")
    val complete=listOf("日常","回看与整理","账号").all(ours::contains)
    if(!complete)D14UiFixture.node("ours-screen").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    complete
   }
   D14UiFixture.node("ours-couple").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   val people=r.state.value.panel!!.getJSONArray("profiles")
   for(index in 0 until people.length()){val name=people.getJSONObject(index).optString("name");if(name.isNotBlank()&&name!="null")assertTrue("both actual profile names rendered",D14UiFixture.visibleText("ours-couple").contains(name))}
   D14UiFixture.node("ours-couple").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   shot("ours-couple-and-days","ours-couple",r)
   nav(r,"ours-drafts",Screen.DRAFTS)
   assertTrue(r.state.value.rows.any{it.optString("module")=="diary"&&it.optString("id")==id})
   shot("draft-box","drafts-list",r)
   nav(r,"draft-box-open-diary-$id",Screen.EDITOR);assertEquals(marker,r.state.value.editor!!.fields.getString("text"))
   nav(r,"page-back",Screen.DRAFTS);nav(r,"page-back",Screen.OURS)

   nav(r,"ours-moods",Screen.MOODS)
   D14UiFixture.waitUntil("1035 read-only mood history loaded",30){r.moods.view.value.phase=="READY"&&r.state.value.filter=="history"}
   assertNotNull(Polish30Ui.fresh("mood-history-readonly"));assertNull(Polish30Ui.fresh("mood-save"));assertNull(Polish30Ui.fresh("mood-delete"));assertNull(Polish30Ui.fresh("mood-role-peng"))
   val moodDate=r.moods.view.value.date;Polish30Ui.tap("mood-previous")
   D14UiFixture.waitUntil("1035 historical date changed only for reading",30){r.moods.view.value.phase=="READY"&&r.moods.view.value.date<moodDate}
   assertNull(Polish30Ui.fresh("mood-save"));assertFalse(r.moods.canEdit(r.state.value.stamp!!,r.moods.state.value))
   shot("mood-history-readonly","moods-screen",r);nav(r,"page-back",Screen.OURS)

   nav(r,"ours-questions",Screen.QUESTIONS)
   D14UiFixture.waitUntil("1035 question read resolved",30){r.questions.view.value.phase=="READY"}
   assertNull(Polish30Ui.fresh("question-refresh"))
   val questionCache="questions-forms|${r.state.value.stamp!!.scope.datasetEpoch}|${r.state.value.stamp!!.scope.deviceId}"
   val originalAnswers=e.readPageCache(r.state.value.stamp!!.scope,questionCache)
   nav(r,"question-history",Screen.QUESTIONS)
   D14UiFixture.waitUntil("1035 existing question history",30){r.questions.view.value.phase=="READY"&&r.questions.view.value.history}
   assertTrue("retained service must have an already assigned historical question; test never creates one",r.questions.view.value.items.isNotEmpty())
   val date=r.questions.view.value.items.first().getString("date")
   shot("question-history","questions-screen",r)
   nav(r,"question-day-$date",Screen.QUESTION_DAY)
   D14UiFixture.waitUntil("1035 original assigned day rendered",30){r.questions.view.value.phase=="READY"&&r.questions.view.value.day?.optString("date")==date}
   assertNull(Polish30Ui.fresh("question-today"));assertNull(Polish30Ui.fresh("question-history"));assertNull(Polish30Ui.fresh("question-refresh"));assertNull(Polish30Ui.fresh("question-assign"))
   shot("question-day-read-only-visit","question-snapshot",r)
   nav(r,"page-back",Screen.QUESTIONS)
   assertTrue(r.questions.view.value.history);assertEquals("all",r.state.value.filter)
   assertEquals("reading never changes any saved local answer or assignment request",originalAnswers,e.readPageCache(r.state.value.stamp!!.scope,questionCache))
   shot("question-history-return","questions-screen",r)
   for((existing,row)in initialDiaryRows)assertEquals("pre-existing local diary remains intact",row,e.db.drafts().get("peng",existing))
   val roles=JSONObject().put("peng","ordinary destinations checked")
   for(role in listOf("ping","admin")){
    val other=Polish30Ui.login(s,role)
    D14UiFixture.waitUntil("1035 $role restored real route",60){other.state.value.phase=="READY"&&other.state.value.stamp?.let(other::current)==true}
    var back=0
    while(other.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){
     check(back++<8){"1035 role navigation has no reachable parent"};val nonce=other.state.value.stamp!!.nonce;Polish30Ui.tap("page-back")
     D14UiFixture.waitUntil("1035 $role real parent",45){other.state.value.stamp?.nonce!=nonce&&other.state.value.phase=="READY"}
    }
    if(other.state.value.screen!=Screen.OURS)nav(other,"nav-ours",Screen.OURS)
    ready(other,Screen.OURS);assertNull(Polish30Ui.fresh("top-notifications"));assertNull(Polish30Ui.fresh("account-menu"))
    for(tag in listOf("ours-mood-maintenance","ours-account-admin","ours-catalogs")){
     if(role=="admin")assertNotNull("admin management destination is present",D14UiFixture.node(tag))else assertNull("ordinary ping has no admin destination",Polish30Ui.fresh(tag))
    }
    D14UiFixture.node("ours-couple").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    shot("ours-$role","ours-couple",other)
    if(role=="admin"){D14UiFixture.node("ours-account-admin").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);shot("ours-admin-management","ours-account-admin",other)}
    roles.put(role,if(role=="admin")"management destinations present"else"ordinary destinations checked")
   }
   C01Fixture.safe("1035-phone-navigation-result.json",JSONObject().put("newLocalDiaryId",id).put("newLocalDiaryMarker",marker).put("moodOptionChosen",chose).put("selectionSkippedForExistingLocalOrPermission",!mayChoose).put("sharedMoodUnchanged",true).put("originalLocalMoodsUnchanged",true).put("globalMoreAbsent",true).put("notificationHomeOnly",true).put("draftBoxActualOpenAndBack",true).put("moodHistoryReadOnly",true).put("questionHistoryDate",date).put("questionHistoryReturnFilter","all").put("preExistingDiariesPreserved",initialDiaryRows.size).put("roleChecks",roles))
  }
 }
}
