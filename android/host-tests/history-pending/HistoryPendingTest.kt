package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.runBlocking
import org.json.*

private fun fixture():ModelHost {
 val entry=JSONObject().put("id","entry-one").put("revision",4).put("orderRevision",1).put("date","2026-11-14").put("text","same body").put("photos",JSONArray())
 val target=JSONObject().put("historyId","history-three").put("fromRevision",3).put("toRevision",4).put("snapshot",JSONObject().put("entry",JSONObject(entry.toString()).put("date","2025-06-18")).put("deleted",false).put("links",JSONArray()))
 return ModelHost(HostEngine(),entry,target)
}
private suspend fun preparedRestoreSummarySurvivesPendingReconstruction(){
 val model=fixture();val command=model.prepareChange(model.page,historyId="history-three")
 val restored=model.pendingChanges(model.page).single()
 check(restored.confirmation?.contains("2025-06-18")==true){"pending reconstruction must retain the target snapshot confirmation"}
 check(restored.confirmation==command.confirmation&&restored.envelope==command.envelope)
 val stored=JSONObject(model.engine.cache.values.first())
 check(stored.optString("confirmation")==command.confirmation){"summary must share the immutable request record"}
}
private suspend fun missingSummaryCannotDeliverOriginalPost(){
 val model=fixture();val command=model.prepareChange(model.page,historyId="history-three")
 val legacy=PageCommand(command.stamp,command.id,command.method,command.path,command.envelope)
 var refused=false;try{model.executeChange(model.page,legacy)}catch(_:IllegalStateException){refused=true}
 check(refused&&model.diary.sends==0){"history restore without confirmation must be rejected before receipt-or-send delivery"}
}
private suspend fun legacy(model:ModelHost):PageCommand {
 val command=model.prepareChange(model.page,historyId="history-three")
 val key=model.engine.cache.keys.single()
 model.engine.cache[key]=JSONObject(model.engine.cache.getValue(key)).apply{remove("confirmation")}.toString()
 return model.pendingChanges(model.page).single().also{check(it.confirmation==null&&it.envelope==command.envelope)}
}
private fun completed(command:PageCommand,history:String="history-three")=ApiReply(200,JSONObject().put("status",200).put("result",JSONObject().put("id",command.id).put("revision",5).put("deleted",false).put("restoredFrom",history)))
private suspend fun legacyAbsentReceiptReadsExactSnapshotWithoutSending(){
 val model=fixture();val command=legacy(model);val before=model.engine.cache.toMap();val paths=mutableListOf<String>()
 model.read={path->paths.add(path);when{path.startsWith("/api/v1/operations/")->ApiReply(404,JSONObject().put("code","NOT_FOUND"));path=="/api/v2/entries/entry-one"->ApiReply(200,model.state.value.entry!!);path=="/api/v3/entries/entry-one/history/history-three"->ApiReply(200,model.diaryReads.target);else->error("unexpected read $path")}}
 val reviewed=checkNotNull(model.reviewPendingChange(model.page,command))
 check(paths.size==3&&model.diary.sends==0&&model.engine.cache==before){"legacy review must only GET and cannot modify the immutable original"}
 check(reviewed.envelope==command.envelope&&reviewed.confirmation?.contains("2025-06-18")==true)
 check(model.executeChange(model.page,reviewed)&&model.diary.sends==1){"only explicit confirmation may deliver the unchanged original"}
}
private suspend fun completedLegacyUsesOnlyExactReceipt(){
 val model=fixture();val command=legacy(model);val original=model.engine.cache.values.single();val paths=mutableListOf<String>()
 model.read={path->paths.add(path);check(path.startsWith("/api/v1/operations/"));completed(command)}
 check(model.reviewPendingChange(model.page,command)==null)
 check(paths.size==1&&model.diary.sends==0&&model.engine.cache.values.contains(original))
 check(model.engine.cache["ui-command-state|"+JSONObject(command.envelope).getString("operationId")]=="ACK")
}
private suspend fun failedLegacyReviewKeepsPendingAndDoesNotSend(){
 val model=fixture();val command=legacy(model);val before=model.engine.cache.toMap()
 model.read={ApiReply(503,JSONObject())}
 check(runCatching{model.reviewPendingChange(model.page,command)}.isFailure)
 check(model.diary.sends==0&&model.engine.cache==before&&model.state.value.notice.contains("重试"))
}
private suspend fun changedRevisionCannotRebaseLegacyRequest(){
 val model=fixture();val command=legacy(model);val before=model.engine.cache.toMap();val wire=command.envelope
 model.read={path->if(path.startsWith("/api/v1/operations/"))ApiReply(404,JSONObject().put("code","NOT_FOUND"))else ApiReply(200,JSONObject(model.state.value.entry.toString()).put("revision",8))}
 check(runCatching{model.reviewPendingChange(model.page,command)}.isFailure)
 check(command.envelope==wire&&model.engine.cache==before&&model.diary.sends==0&&model.state.value.notice.contains("当前版本已变化"))
}
private suspend fun mismatchedReceiptNeverAcknowledgesAnotherHistory(){
 val model=fixture();val command=legacy(model);val before=model.engine.cache.toMap()
 model.read={completed(command,"other-history")}
 check(runCatching{model.reviewPendingChange(model.page,command)}.isFailure)
 check(model.engine.cache==before&&model.diary.sends==0)
}
private suspend fun staleIdentityDiscardsReviewBeforeAcknowledge(){
 val model=fixture();val command=legacy(model);val before=model.engine.cache.toMap()
 model.read={model.active=false;completed(command)}
 check(runCatching{model.reviewPendingChange(model.page,command)}.isFailure)
 check(model.engine.cache==before&&model.diary.sends==0)
}
fun main()=runBlocking {
 var failed=0
 for((name,test)in listOf("pending confirmation survives reconstruction" to ::preparedRestoreSummarySurvivesPendingReconstruction,"missing summary cannot POST" to ::missingSummaryCannotDeliverOriginalPost,"legacy absent receipt only reads exact snapshot" to ::legacyAbsentReceiptReadsExactSnapshotWithoutSending,"completed legacy only checks exact receipt" to ::completedLegacyUsesOnlyExactReceipt,"failed legacy read retains pending" to ::failedLegacyReviewKeepsPendingAndDoesNotSend,"changed revision cannot rebase original" to ::changedRevisionCannotRebaseLegacyRequest,"other history receipt cannot acknowledge" to ::mismatchedReceiptNeverAcknowledgesAnotherHistory,"stale identity cannot acknowledge" to ::staleIdentityDiscardsReviewBeforeAcknowledge))try{test();println("PASS $name")}catch(t:Throwable){failed++;println("FAIL $name: ${t.message}")}
 check(failed==0){"$failed history pending regressions failed"}
}
