package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class) class D14NavigationProcessTest {
 @Test fun persistRouteBeforeKill()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertEquals("peng",e.state.value.accountKey)
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("navigation initial read"){r.state.value.phase!="LOADING"};val p=r.state.value.stamp!!;val id=r.newDraft(p);D14UiFixture.node("editor-text");D14UiFixture.text("editor-text","synthetic D14 persistent navigation original input");D14UiFixture.waitUntil("Room text before kill"){runBlocking{e.loadDraft(id).text=="synthetic D14 persistent navigation original input"}};val captured=e.state.value.stamp!!;val ticket=e.beginPhotoSelection(captured);r.refreshEditor(r.state.value.stamp!!);r.position(r.state.value.stamp!!,"",57);val row=e.db.drafts().get("peng",id)!!;C01Fixture.file("d14-nav-seed-private.json").writeText(JSONObject().put("id",id).put("contentCipher",row.contentCipher).put("revision",row.localRevision).put("selectionId",ticket).toString());C01Fixture.safe("d14-nav-process-before.json",JSONObject().put("draftId",id).put("localRevision",row.localRevision).put("screen","EDITOR").put("pendingSelection",true).put("originalInputPersisted",true))}
 }
 @Test fun sameRouteAndDraftAfterRestart()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val seed=JSONObject(C01Fixture.file("d14-nav-seed-private.json").readText());val id=seed.getString("id");D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("original editor route after process restart"){r.state.value.screen==Screen.EDITOR&&r.state.value.phase=="READY"};assertEquals(id,r.state.value.id);val row=e.db.drafts().get("peng",id)!!;assertEquals(seed.getString("contentCipher"),row.contentCipher);assertEquals(seed.getLong("revision"),row.localRevision);assertEquals("synthetic D14 persistent navigation original input",r.state.value.editor!!.fields.getString("text"));assertEquals(seed.getString("selectionId"),e.pendingPhotoSelection(e.state.value.stamp!!)!!.getString("selectionId"));assertTrue(r.state.value.editor!!.pendingSelection);C01Fixture.safe("d14-nav-process-after.json",JSONObject().put("draftId",id).put("sameCipher",true).put("sameRevision",true).put("sameIncompleteSelection",true).put("screen","EDITOR").put("clearData",false).put("uninstall",false).put("recreatedDraft",false))}
 }
}
