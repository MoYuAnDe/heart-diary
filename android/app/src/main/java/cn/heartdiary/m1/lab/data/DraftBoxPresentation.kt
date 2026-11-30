package cn.heartdiary.m1.lab.data

import org.json.JSONObject

/** Presentation of existing records only; these values never change a stored form or request. */
enum class DraftBoxItemKind { EDITABLE, SAVE_RESULT, REVIEW, UNREADABLE, SAVED_COPY }

fun draftBoxItemKind(row:JSONObject):DraftBoxItemKind=when {
 row.optString("phase")=="UNREADABLE"->DraftBoxItemKind.UNREADABLE
 row.optString("phase") in listOf("SAVED","ACK")&&!row.optBoolean("hasOriginalRequest")->DraftBoxItemKind.SAVED_COPY
 row.optBoolean("hasOriginalRequest")||row.optString("phase") in listOf("PENDING","SENDING","LOCAL_REVIEW","REJECTED")->DraftBoxItemKind.SAVE_RESULT
 row.optString("phase")=="EDIT"&&!row.optBoolean("protected")->DraftBoxItemKind.EDITABLE
 else->DraftBoxItemKind.REVIEW
}

fun draftBoxStatus(row:JSONObject):String=when(draftBoxItemKind(row)) {
 DraftBoxItemKind.EDITABLE->"草稿"
 DraftBoxItemKind.SAVED_COPY->"已保存"
 DraftBoxItemKind.UNREADABLE->"读取失败"
 else->when(row.optString("phase")) {
  "PENDING","SENDING","LOCAL_REVIEW"->"待确认保存"
  "REJECTED"->"保存失败"
  "CONFLICT"->"需核对内容"
  "AUTH_REQUIRED"->"需重新登录"
  "FORBIDDEN"->"暂无权限"
  "IDENTITY_CHANGED"->"账号已变化"
  "DAY_CHANGED"->"其他日期的草稿"
  else->if(draftBoxItemKind(row)==DraftBoxItemKind.SAVE_RESULT)"待确认保存"else"需核对"
 }
}

fun draftBoxPrimaryAction(row:JSONObject):String=when(draftBoxItemKind(row)) {
 DraftBoxItemKind.EDITABLE->"继续编辑"
 DraftBoxItemKind.SAVE_RESULT->"查看结果"
 DraftBoxItemKind.SAVED_COPY->"查看内容"
 else->"查看草稿"
}

/** Local selectors read every result, without pagination. A source failure represents an
 * unknown number of records; it must not add a fictitious single draft to the count. */
data class DraftBoxSummary(val knownCount:Int,val editableCount:Int,val saveResultCount:Int,val reviewCount:Int,val unreadableCount:Int,val incompleteSources:Int,val operationReadFailures:Int) {
 val countComplete get()=incompleteSources==0
 val hasReadFailures get()=unreadableCount+incompleteSources+operationReadFailures>0
 val countLabel get()=if(countComplete)"共 $knownCount 份草稿"else"已加载 $knownCount 份草稿"
 val stateLabel get()=listOf(editableCount to "草稿",saveResultCount to "待确认",reviewCount to "需核对",unreadableCount to "读取失败").filter{it.first>0}.joinToString(" · "){"${it.second} ${it.first}"}
 val readFailureMessage get()=buildList {
  if(unreadableCount>0)add("$unreadableCount 份无法加载")
  if(incompleteSources>0)add("部分草稿暂时无法加载")
  if(operationReadFailures>0)add("暂时无法查看保存结果")
 }.joinToString("，").let{if(it.isBlank())""else"$it。"}
}

fun draftBoxSummary(rows:List<JSONObject>):DraftBoxSummary {
 val known=rows.filter{it.optString("readFailure") !in listOf("SOURCE","OPERATIONS")}
 return DraftBoxSummary(known.size,known.count{draftBoxItemKind(it)==DraftBoxItemKind.EDITABLE},known.count{draftBoxItemKind(it)==DraftBoxItemKind.SAVE_RESULT},known.count{draftBoxItemKind(it)==DraftBoxItemKind.REVIEW},known.count{draftBoxItemKind(it)==DraftBoxItemKind.UNREADABLE},rows.count{it.optString("readFailure")=="SOURCE"},rows.count{it.optString("readFailure")=="OPERATIONS"})
}
