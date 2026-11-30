package cn.heartdiary.m1.lab.ui

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Display only: the repositories continue to own persistence, receipts and original requests. */
internal fun editorStatusCopy(phase:String,message:String,hasOriginal:Boolean,pending:Boolean,deleting:Boolean=false,actionLabel:String?=null):String {
 val action=actionLabel?:if(deleting)"删除"else"保存"
 return when {
  phase=="SAVED"&&!hasOriginal&&!deleting->"已保存"
  phase=="SENDING"->"${action}中…"
  phase=="PENDING"&&hasOriginal->"${action}结果待确认"
  phase=="EDIT"&&!hasOriginal&&pending&&message=="正在暂存本机…"->"正在保存草稿…"
  phase=="EDIT"&&!hasOriginal&&!pending&&message in listOf("已暂存本机，尚未同步","已暂存本机，尚未提交")->"草稿已保存"
  phase=="REVIEW_REQUIRED"&&(message.startsWith("服务未接受")||message.startsWith("提交未被接受"))->"${action}失败"
  else->message
 }
}

/** Keep the original explanation available without making it the primary status. */
@Composable internal fun EditorStatusNotice(text:String,reason:String,warning:Boolean,modifier:Modifier=Modifier) {
 var expanded by remember(reason) { mutableStateOf(false) }
 Column {
  Notice(text,warning,modifier)
  if (text in listOf("保存失败","发送失败","删除失败","操作失败") && (reason.startsWith("服务未接受") || reason.startsWith("提交未被接受"))) {
   TextButton(onClick={expanded=!expanded},modifier=Modifier.heightIn(min=48.dp).testTag("status-reason-open")){Text(if(expanded)"收起原因" else "查看原因")}
   if(expanded) Text(reason,modifier=Modifier.testTag("status-reason"),style=MaterialTheme.typography.bodySmall)
  }
 }
}

/** Adapt known repository status messages without changing the underlying diagnostic. */
internal fun pageNoticeCopy(message: String): String = when {
 message.startsWith("共享留言暂不可读（") || message == "共享留言读取未确认；本机原稿仍保留" -> "暂时无法加载留言。"
 message == "原日记或共享留言已不可读；本机原稿仍可打开" -> "暂时无法查看原日记或留言，草稿仍可打开。"
 message.startsWith("读取共享事件失败（") || message == "无法读取共享事件；下方本机暂存仍可查看" -> "暂时无法加载纪念日和见面安排，下方草稿仍可查看。"
 message == "暂时无法读取共同愿望，本机暂存仍可查看" -> "暂时无法加载愿望，草稿仍可查看。"
 message == "已删除这份本机暂存；共享内容保留" -> "已删除这份草稿。"
 message == "纪念册读取未确认，已查看照片与本机原稿保留，请重试" || message == "暂时无法读取纪念册，本机原稿仍可继续整理" -> "暂时无法加载纪念册，草稿仍可继续整理。"
 else -> message
}
