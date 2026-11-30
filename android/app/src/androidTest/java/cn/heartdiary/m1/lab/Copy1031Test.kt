package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.*
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import org.junit.Assert.*
import org.junit.Test

/** Isolated component and copy checks; not an end-to-end business flow. */
class Copy1031Test {
 @Test fun rejectedOperationsHaveTersePrimaryStatus() {
  assertEquals("保存失败", editorStatusCopy("REVIEW_REQUIRED", "服务未接受原请求；请核对后继续修改", true, false))
  assertEquals("删除失败", editorStatusCopy("REVIEW_REQUIRED", "提交未被接受；请核对", true, false, true))
 }
 @Test fun uncertaintyAndLocalDraftRemainDistinct() {
  assertEquals("保存结果待确认", editorStatusCopy("PENDING", "原请求保留", true, false))
  assertEquals("草稿已保存，仅本机可见", editorStatusCopy("EDIT", "已暂存本机，尚未同步", false, false))
 }
 @Test fun rejectionReasonRemainsAvailableOnDemand() {
  val reason="服务未接受原请求；请核对后继续修改"
  D14UiFixture.launch().use { scenario ->
   scenario.onActivity { activity -> activity.setContent { DiaryTheme { Column(Modifier.semantics{testTagsAsResourceId=true}) { EditorStatusNotice(editorStatusCopy("REVIEW_REQUIRED",reason,true,false),reason,true,Modifier.testTag("copy-status")) } } } }
   D14UiFixture.waitUntil("rejection is shown") { D14UiFixture.find("copy-status")!=null }
   assertEquals("保存失败",D14UiFixture.visibleText("copy-status").trim())
   D14UiFixture.click("status-reason-open")
   assertTrue(D14UiFixture.visibleText("status-reason").contains("请核对后继续修改"))
  }
 }
 @Test fun pendingCountsKeepDifferentUnitsAndUnknown() {
  val summary=CorePendingSummary(null, 2)
  assertTrue(summary.visible)
  assertTrue(summary.description.contains("操作数量待读取"))
  assertTrue(summary.description.contains("2 份内容待核对"))
  assertTrue(summary.description.contains("全部记录"))
 }
}
