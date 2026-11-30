package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.mergeConfirmedNotificationReads
import cn.heartdiary.m1.lab.ui.TodayNoteRead
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** State transitions only: no server, account, database or user content. */
class ForegroundRead1035Test {
 @Test fun aTransientNoteRefreshFailureKeepsThePreviouslyReadExcerpt(){
  val old=TodayNoteRead("READY",listOf(JSONObject().put("id","old-note").put("content","previously read")))
  val failed=TodayNoteRead.failure(503,old,old.date)
  assertEquals("FAILED",failed.phase);assertEquals("old-note",failed.rows.single().getString("id"))
  val fresh=TodayNoteRead("READY",listOf(JSONObject().put("id","new-note")))
  assertEquals("new-note",fresh.rows.single().getString("id"));assertEquals("old-note",old.rows.single().getString("id"))
 }
 @Test fun deniedAndChangedDayNoteReadsCannotKeepAnEarlierExcerpt(){
  val old=TodayNoteRead("READY",listOf(JSONObject().put("id","old-note")),date="2026-11-24")
  for(status in listOf(401,403,404,409,412))assertTrue("status $status must clear the old excerpt",TodayNoteRead.failure(status,old,old.date).rows.isEmpty())
  val tomorrow=TodayNoteRead.failure(503,old,"2026-11-25")
  assertEquals("2026-11-25",tomorrow.date)
  assertTrue(tomorrow.rows.isEmpty())
 }
 @Test fun aListResponseCannotUndoAConfirmedReadButNewRevisionsStayUnread(){
  fun notification(revision:Int,readAt:Any?)=JSONObject().put("id","notice").put("revision",revision).put("readAt",readAt?:JSONObject.NULL).put("preview","fresh preview")
  val confirmed=notification(3,"2026-11-04T08:00:00Z")
  val stale=notification(3,null);val merged=mergeConfirmedNotificationReads(listOf(stale),listOf(confirmed)).single()
  assertEquals("2026-11-04T08:00:00Z",merged.getString("readAt"));assertTrue("merging must not mutate a received response",stale.isNull("readAt"))
  assertTrue(mergeConfirmedNotificationReads(listOf(notification(4,null)),listOf(confirmed)).single().isNull("readAt"))
  assertEquals("fresh preview",merged.getString("preview"))
 }
}
