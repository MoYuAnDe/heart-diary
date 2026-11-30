package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.ui.*
import org.junit.Assert.*
import org.junit.Test
class PendingClarity1036Test {
 @Test fun unresolvedSaveAloneKeepsEntryAndDeduplicatesDiaryNotOperations(){
  val ids=pendingDiaryIds(listOf(OutboxView("request1","diary1",1,"PENDING",null),OutboxView("request2","diary1",2,"CONFLICT",null)),setOf("diary1","diary2"))
  assertEquals(setOf("diary1","diary2"),ids)
  val summary=CorePendingSummary(0,pendingDiaryIds(listOf(OutboxView("request","diary",1,"PENDING",null)),emptySet()).size)
  assertTrue(summary.visible);assertTrue(summary.title.contains("1 篇日记"));assertFalse(summary.title.contains("1 项"))
 }
 @Test fun unknownIsNotZeroAndDifferentUnitsNeverBecomeATotal(){
  assertFalse(CorePendingSummary(0,0).visible)
  assertTrue(CorePendingSummary(null,0).visible);assertTrue(CorePendingSummary(null,null,true).title.contains("加载失败"))
  val mixed=CorePendingSummary(2,3,operationKinds=setOf("恢复"));assertTrue(mixed.title.contains("2 项恢复"));assertTrue(mixed.title.contains("3 篇日记"));assertFalse(mixed.title.contains("5"))
  assertTrue(CorePendingSummary(2,null,true).title.contains("数量暂未确认"))
 }
 @Test fun staleReadExplanationIsStillDeduplicatedWithoutHidingWriteFeedback(){
  assertTrue(coreReadExplanationCovered("NETWORK_ERROR",false,"暂时无法读取，请重试"))
  assertTrue(coreReadExplanationCovered("READY",true,"更新失败，以下仍是上次读取的内容。请重试刷新。"))
  assertFalse(coreReadExplanationCovered("READY",false,"暂时无法读取，请重试"))
  assertFalse(coreReadExplanationCovered("FAILED",true,"保存结果待确认"))
 }
}
