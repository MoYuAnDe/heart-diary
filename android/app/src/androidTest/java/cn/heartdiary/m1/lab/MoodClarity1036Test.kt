package cn.heartdiary.m1.lab

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.ui.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Display policy and isolated local selection checks; no service or real account is used. */
class MoodClarity1036Test {
 @Test fun localSelectionCannotBePresentedAsConfirmedSaved() {
  val local=MoodForm("2026-11-04","peng","sweet",message="已暂存本机，尚未同步")
  assertEquals("已暂存，尚未保存",moodStatusCopy(local))
  assertEquals("正在暂存本机选择…",moodStatusCopy(local.copy(pending=true)))
  assertEquals("心情已保存",moodStatusCopy(local.copy(phase="SAVED",message="已同步到双方这一天的心情")))
  assertEquals("保存结果待确认，选择和原请求已保留",moodStatusCopy(local.copy(phase="PENDING",frozen="original")))
  assertEquals("删除结果待确认，原请求已保留",moodStatusCopy(local.copy(phase="PENDING",frozen="original",method="DELETE")))
  assertEquals("保存失败",moodStatusCopy(local.copy(phase="REVIEW_REQUIRED",frozen="original",message="服务未接受原操作；原请求保留，请核对日期与权限")))
 }

 @Test fun emptyHistoryRequiresConfirmedAbsenceForBothRoles() {
  val empty=MoodView("READY","2026-11-03","2026-11-04")
  assertTrue(moodHistoryEmpty(empty))
  for(phase in listOf("LOADING","FAILED","STALE"))assertFalse(moodHistoryEmpty(empty.copy(phase=phase)))
  for(role in listOf("peng","ping"))assertFalse(moodHistoryEmpty(empty.copy(rows=listOf(JSONObject().put("role",role)))))
 }

 @Test fun optionColumnsReflowForAvailableSpaceAndMeasuredLargeLabels() {
  assertEquals(3,moodOptionColumns(320,96,8))
  assertEquals(2,moodOptionColumns(240,96,8))
  assertEquals(1,moodOptionColumns(240,144,8))
  assertEquals(1,moodOptionColumns(80,144,8))
  assertEquals(3,moodOptionColumns(800,96,8))
 }

 @Test fun closingFlushesLatestUnsentChoiceWithoutCreatingAnOriginalRequest()=runBlocking {
  Fixture().use{fixture->
   val(repo,page)=fixture.home()
   repo.moods.home.value=MoodView("READY","2026-11-04","2026-11-04",options=listOf(JSONObject().put("moodKey","sweet").put("emoji","🥰").put("label","甜甜的")))
   repo.moods.state.value=MoodForm("2026-11-04","peng")
   repo.moods.homeSelector.value=true
   assertNotNull(repo.moods.editVisible(page,"sweet"))
   repo.moods.closeHomeSelector(page)
   assertFalse(repo.moods.homeSelector.value)
   assertEquals("sweet",repo.moods.state.value.moodKey)
   assertEquals("EDIT",repo.moods.state.value.phase)
   assertFalse(repo.moods.state.value.pending)
   assertNull(repo.moods.state.value.frozen)
   val stored=JSONObject(fixture.engine.readPageCache(page.scope,"moods-forms|${page.scope.datasetEpoch}|${page.scope.deviceId}")!!).getJSONObject("2026-11-04_peng")
   assertEquals("sweet",stored.getString("moodKey"));assertTrue(stored.isNull("frozen"))
   assertEquals("EDIT",stored.getString("phase"))
  }
 }

 private class Fixture:AutoCloseable {
  private val base=ApplicationProvider.getApplicationContext<Context>()
  private val name="mood1036-${UUID.randomUUID()}.db"
  private val context=object:ContextWrapper(base){override fun getApplicationContext():Context=this;override fun getDatabasePath(ignored:String)=base.getDatabasePath(name)}
  val engine=LabEngine::class.java.getDeclaredConstructor(Context::class.java).apply{isAccessible=true}.newInstance(context)
  suspend fun home():Pair<DiaryScreenModel,PageStamp> {
   engine.db.sessions().put(AccountRow("peng",engine.protection.create("peng"),"mood1036-device","","",1,"mood1036-epoch","mood1036-auth",true))
   engine.db.sessions().scope(ScopeRow(accountKey="peng",nonce="mood1036-scope"))
   engine.createDraft("mood1036 isolated anchor")
   val repo=DiaryScreenModel(engine);val page=PageStamp(engine.pageBoundary(engine.state.value.stamp!!))
   setFixturePageNonce(repo,page.nonce)
   repo.state.value=DiaryPage(stamp=page,screen=Screen.HOME,phase="READY")
   return repo to page
  }
  override fun close(){engine.db.close();base.deleteDatabase(name)}
 }
}
