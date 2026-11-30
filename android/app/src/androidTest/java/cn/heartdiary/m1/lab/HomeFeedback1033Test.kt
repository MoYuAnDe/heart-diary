package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HomeFeedback1033Test {
 private fun note(id:String,date:String,role:String="peng",deleted:Boolean=false)=JSONObject().put("id",id).put("date",date).put("role",role).put("content","1033 合成摘要").put("updatedAt","2099-01-01T00:00:00Z").put("deletedAt",if(deleted)"2026-11-04T00:00:00Z"else JSONObject.NULL)
 @Test fun todayUsesBusinessDateAndExcludesDeletedOrInvalidAuthors(){
  val rows=listOf(note("future","2026-11-05"),note("deleted","2026-11-04",deleted=true),note("latest","2026-11-04","ping"),note("earlier","2026-11-04"),note("yesterday","2026-11-03"),note("unknown","2026-11-04","unknown"))
  val selected=HomeNotePreviewPolicy.savedToday("2026-11-04",rows)
  assertEquals(listOf("latest","earlier"),selected.map{it.getString("id")})
  assertTrue(HomeNotePreviewPolicy.savedToday("2026-11-06",rows).isEmpty())
  assertEquals("2099-01-01T00:00:00Z",rows[2].getString("updatedAt"))
 }
 @Test fun unreadOwnerFenceAndFailuresNeverTurnUnknownIntoZero(){
  val known=UnreadNotificationState("peng|device|epoch|session",8,"READY")
  assertEquals(8,known.visibleCount("peng|device|epoch|session"))
  assertNull(known.visibleCount("ping|device|epoch|session"))
  val fresh=known.loading("ping|device|epoch|session")
  assertNull(fresh.count);assertNull(fresh.copy(phase="FAILED").count)
  assertEquals(8,known.loading(known.owner).copy(phase="FAILED").count)
 }
 @Test fun removedMonthlyTargetsAreRecognizedWithoutTouchingOtherNotifications(){
  assertTrue(removedMonthlyNotification(JSONObject().put("entityType","monthly_memory")))
  assertTrue(removedMonthlyNotification(JSONObject().put("type","monthly_memory_created")))
  assertFalse(removedMonthlyNotification(JSONObject().put("entityType","entry").put("type","entry_created")))
 }
 @Test fun staleUnreadRefreshReturnsWithoutStartingANetworkRead()=kotlinx.coroutines.runBlocking {
  val base=androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
  val name="feedback1033-unread-${java.util.UUID.randomUUID()}.db"
  val context=object:android.content.ContextWrapper(base){override fun getApplicationContext():android.content.Context=this;override fun getDatabasePath(ignored:String)=base.getDatabasePath(name)}
  val e=LabEngine::class.java.getDeclaredConstructor(android.content.Context::class.java).apply{isAccessible=true}.newInstance(context)
  try{val r=DiaryScreenModel(e);r.close();r.notifications.refreshUnreadCount(PageStamp(RequestStamp("peng","feedback1033",1,"old","old")));assertEquals("IDLE",r.notifications.unread.value.phase)}finally{e.db.close();base.deleteDatabase(name)}
 }

}
