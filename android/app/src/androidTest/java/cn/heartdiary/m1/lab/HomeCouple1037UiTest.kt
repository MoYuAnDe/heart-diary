package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import kotlin.math.abs

/** Run only with the existing isolated UI fixture. These tests do not save or alter profiles. */
class HomeCouple1037UiTest {
 private fun bounds(tag:String)=Rect().also{D14UiFixture.node(tag).getBoundsInScreen(it)}
 private fun clickable(tag:String):Boolean {
  var n:AccessibilityNodeInfo?=D14UiFixture.node(tag)
  repeat(4){if(n?.isClickable==true)return true;n=n?.parent}
  return false
 }

 @Test fun homeShowsBothPeopleAndOnlySelfOpensExistingSelector():Unit=runBlocking {
  Home1037Ui.prepare();D14UiFixture.launch().use{s->val r=Home1037Ui.peng(s)
   D14UiFixture.waitUntil("1037 actual home moods ready",60){r.moods.home.value.phase=="READY"&&Home1037Ui.fresh("home-mood-person-ping")!=null}
   D14UiFixture.waitUntil("1037 inline original loaded before home evidence",60){r.state.value.stamp?.let(r.notes::ownsHome)==true}
   Home1037Ui.reveal("home-moods")
   assertTrue(D14UiFixture.visibleText("home-moods").contains("今天的我们"))
   val people=r.state.value.panel!!.getJSONObject("couple").getJSONArray("profiles")
   for(i in 0 until people.length()){
    val person=people.getJSONObject(i);val name=person.optString("name")
    if(name.isNotBlank()&&name!="null")assertTrue(D14UiFixture.visibleText("home-mood-person-${person.getString("role")}").contains(name))
   }
   val before=r.moods.state.value
   val beforeSaved=r.moods.home.value.rows.map{it.toString()}
   val page=r.state.value.stamp!!;val cache="moods-forms|${page.scope.datasetEpoch}|${page.scope.deviceId}"
   val beforeLocal=r.engine.readPageCache(page.scope,cache)
   assertFalse("peer region must expose no mutation action",clickable("home-mood-person-ping"))
   assertEquals(before,r.moods.state.value)
   Home1037Ui.shot("home-dual-moods","home-moods")
   Home1037Ui.tap("home-my-mood")
   D14UiFixture.waitUntil("existing own selector opens",60){r.moods.homeSelector.value&&Home1037Ui.fresh("home-mood-close")!=null}
   assertEquals("peng",r.moods.state.value.role)
   Home1037Ui.shot("mood-selector-readonly-visit","home-mood-panel")
   Home1037Ui.tap("home-mood-close")
   D14UiFixture.waitUntil("selector closes"){!r.moods.homeSelector.value}
   assertEquals("visiting never shares or replaces a saved mood",beforeSaved,r.moods.home.value.rows.map{it.toString()})
   assertEquals("visiting preserves every existing local choice",beforeLocal,r.engine.readPageCache(r.state.value.stamp!!.scope,cache))
   Home1037Ui.reveal("home-write")
   assertTrue(D14UiFixture.visibleText("home-write").contains("记录今天的心动"))
   Home1037Ui.shot("home-inline-composer-entry","home-write")
   C01Fixture.safe("1037-dual-moods-readonly.json",JSONObject().put("savedRowsUnchanged",true).put("localChoicesUnchanged",true).put("peerMutationAction",false).put("selectorRole",r.moods.state.value.role).put("fontScale",C01Fixture.context.resources.configuration.fontScale))
  }
 }

 @Test fun ownAvatarEditsOnlySelfAndHeartCentersBetweenAvatarBounds():Unit=runBlocking {
  Home1037Ui.prepare();D14UiFixture.launch().use{s->val r=Home1037Ui.peng(s)
   Home1037Ui.nav(r,"nav-ours",Screen.OURS)
   Home1037Ui.reveal("ours-couple")
   assertNull(Home1037Ui.fresh("edit-profile-ping"))
   assertFalse(D14UiFixture.visibleText("ours-couple").contains("编辑我的资料"))
   assertFalse(clickable("ours-avatar-ping"))
   val own=bounds("ours-avatar-peng");val peer=bounds("ours-avatar-ping");val heart=bounds("ours-heart")
   assertTrue("avatars share a visual center",abs(own.centerY()-peer.centerY())<=2)
   assertTrue("heart centers on actual avatars",abs(heart.centerY()-own.centerY())<=2)
   Home1037Ui.shot("ours-avatar-center","ours-couple")
   C01Fixture.safe("1037-ours-avatar-centers.json",JSONObject().put("self",own.toShortString()).put("peer",peer.toShortString()).put("heart",heart.toShortString()).put("centersWithinPixels",2).put("peerEditable",false).put("profilesSaved",false))
   Home1037Ui.nav(r,"edit-profile-peng",Screen.PROFILE)
   assertEquals("peng",r.couple.state.value.target)
   Home1037Ui.shot("own-avatar-profile-entry","couple-editor")
   Home1037Ui.nav(r,"page-back",Screen.OURS)
  }
 }

 @Test fun administratorCanStillOpenBothProfileEditors():Unit=runBlocking {
  Home1037Ui.prepare();D14UiFixture.launch().use{s->
   val r=Home1037Ui.login(s,"admin")
   if(r.state.value.screen!=Screen.OURS)Home1037Ui.nav(r,"nav-ours",Screen.OURS)
   for(role in listOf("peng","ping")){
    Home1037Ui.nav(r,"edit-profile-$role",Screen.PROFILE)
    assertEquals(role,r.couple.state.value.target)
    Home1037Ui.nav(r,"page-back",Screen.OURS)
   }
   assertNotNull(Home1037Ui.fresh("edit-start"))
   Home1037Ui.shot("ours-admin-profile-access","ours-couple")
   C01Fixture.safe("1037-admin-profile-access.json",JSONObject().put("bothProfileEditorsReachable",true).put("sharedWrites",0).put("startPermissionRetained",true))
  }
 }
}
