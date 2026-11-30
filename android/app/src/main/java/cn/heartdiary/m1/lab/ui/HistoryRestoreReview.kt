package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.PageCommand
import cn.heartdiary.m1.lab.data.checkedEntryId
import cn.heartdiary.m1.lab.sync.ApiReply
import org.json.JSONObject

internal fun historyRestoreId(command:PageCommand):String? {
 if(command.method!="POST"||command.path!="/api/v1/entries/${command.id}/restore")return null
 val payload=JSONObject(command.envelope).getJSONObject("payload")
 return if(payload.has("historyId"))checkedEntryId(payload.getString("historyId"))else null
}

internal fun checkedChangeReceipt(command:PageCommand,reply:ApiReply):JSONObject {
 check(reply.status==200){"CHANGE_UNCONFIRMED_${reply.status}"}
 val expected=JSONObject(command.envelope).getLong("expectedRevision")
 val result=reply.body.getJSONObject("result")
 check(reply.body.getInt("status")==200&&result.getString("id")==command.id&&result.getLong("revision")==expected+1&&
  result.getBoolean("deleted")==(command.method=="DELETE"||command.path.endsWith("/purge"))&&
  (!command.path.endsWith("/purge")||result.optBoolean("purged"))&&
  (historyRestoreId(command)?.let{result.optString("restoredFrom")==it}?:true)){"CHANGE_RECEIPT_BINDING_FAILED"}
 return result
}

internal data class PendingHistoryReview(val command:PageCommand?=null,val receipt:ApiReply?=null)

/** Only a GET port is available here. Looking at a legacy pending command can never send it. */
internal suspend fun reviewPendingHistoryRestore(command:PageCommand,current:()->Boolean,read:suspend(String)->ApiReply):PendingHistoryReview {
 check(current()){"STALE_COMMAND_SCOPE"}
 val historyId=historyRestoreId(command)?:return PendingHistoryReview(command=command)
 if(!command.confirmation.isNullOrBlank())return PendingHistoryReview(command=command)
 suspend fun get(path:String):ApiReply {check(current()){"STALE_COMMAND_SCOPE"};val reply=read(path);check(current()){"STALE_COMMAND_SCOPE"};return reply}
 val envelope=JSONObject(command.envelope)
 val receipt=get("/api/v1/operations/${checkedEntryId(envelope.getString("operationId"))}")
 if(receipt.status==200){checkedChangeReceipt(command,receipt);return PendingHistoryReview(receipt=receipt)}
 check(receipt.status==404&&receipt.body.optString("code")=="NOT_FOUND"){"HISTORY_RESTORE_READ_UNCONFIRMED"}
 val id=checkedEntryId(command.id)
 val entry=get("/api/v2/entries/$id")
 check(entry.status==200&&entry.body.optString("id")==id){"HISTORY_RESTORE_READ_UNCONFIRMED"}
 check(entry.body.optLong("revision")==envelope.getLong("expectedRevision")){"HISTORY_RESTORE_VERSION_CHANGED"}
 val history=get("/api/v3/entries/$id/history/$historyId")
 check(history.status==200&&history.body.optString("historyId")==historyId){"HISTORY_RESTORE_READ_UNCONFIRMED"}
 val snapshot=history.body.getJSONObject("snapshot")
 check(snapshot.getJSONObject("entry").optString("id")==id&&snapshot.get("deleted")==false){"HISTORY_RESTORE_READ_UNCONFIRMED"}
 val summary=historyRestoreSummary(entry.body,history.body)
 return PendingHistoryReview(command=PageCommand(command.stamp,command.id,command.method,command.path,command.envelope,summary))
}
