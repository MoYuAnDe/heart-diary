package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.NoteForm
import cn.heartdiary.m1.lab.ui.notePeerReadCopy
import cn.heartdiary.m1.lab.ui.noteStatusCopy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Presentation fixtures use the same paths as the Compose widgets; no private data or writes. */
class ReadingCopy1044Test {
 private fun receipt(id:String="current",role:String="ping",revision:Long?=3L)=JSONObject()
  .put("contentType","small_note").put("contentId",id).put("readerRole",role)
  .put("contentRevision",revision?:JSONObject.NULL)

 @Test fun onlyCurrentNoteRevisionAndReaderCanConfirmRead(){
  assertEquals("对方未读",notePeerReadCopy(listOf(receipt(id="other"),receipt(role="peng"),receipt(revision=2L)),"current","ping",3L))
  assertEquals("对方已读",notePeerReadCopy(listOf(receipt()),"current","ping",3L))
  assertEquals("暂时无法确认阅读状态",notePeerReadCopy(listOf(receipt(revision=null)),"current","ping",3L))
  assertEquals("暂时无法确认阅读状态",notePeerReadCopy(listOf(receipt(revision=4L)),"current","ping",3L))
 }

 @Test fun draftPersistenceAndSendingOutcomeRemainDistinct(){
  val draft=NoteForm(text="合成草稿",message="已暂存本机，尚未同步")
  assertEquals("正在保存草稿…",noteStatusCopy(draft.copy(pending=true)))
  assertEquals("草稿已保存在这台设备",noteStatusCopy(draft))
  val pending=draft.copy(phase="PENDING",frozen="original")
  assertEquals("发送结果尚未确认",noteStatusCopy(pending))
  assertEquals("保存修改结果尚未确认",noteStatusCopy(pending.copy(revision=3L)))
  assertEquals("删除结果尚未确认",noteStatusCopy(pending.copy(method="DELETE",revision=3L)))
  assertEquals("发送失败，请核对后重试。",noteStatusCopy(pending.copy(phase="REVIEW_REQUIRED",message="服务未接受原请求")))
  assertEquals("暂时无法确认发送是否成功，请先查看当前内容。",noteStatusCopy(pending.copy(phase="REVIEW_REQUIRED",message="暂时无法确认原操作未提交")))
  assertEquals("",noteStatusCopy(draft.copy(phase="SAVED",revision=3L)))
 }
}
