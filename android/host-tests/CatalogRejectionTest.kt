package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.MediaHttpException
import cn.heartdiary.m1.lab.sync.FrozenSubmission
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.*
import org.json.JSONObject

private class CatalogAccount(val accountKey:String="peng",val deviceId:String="device",val datasetEpoch:String="epoch",val wrappedKey:String="key")
private class CatalogDb {
 var operation=OutboxRow("original-operation","peng","new-diary","device","epoch",null,1,"""{"wire":"{\"payload\":{\"expectedOrderRevision\":0}}"}""",contractVersion=2)
 var acknowledgements=0
 fun outbox()=this
 fun forRevision(account:String,draft:String,revision:Long)=operation.takeIf{it.accountKey==account&&it.draftId==draft&&it.submitRevision==revision}
 fun unresolved(account:String,draft:String)=operation.takeIf{it.accountKey==account&&it.draftId==draft}
 fun unresolvedLegacy(account:String,draft:String):OutboxRow?=null
 fun get(account:String,id:String)=operation.takeIf{it.accountKey==account&&it.operationId==id}
 fun pause(account:String,id:String,state:String){if(operation.accountKey==account&&operation.operationId==id&&operation.state=="PENDING")operation=operation.copy(state=state)}
 val local=CatalogDrafts()
 fun drafts()=local
 fun resolveCatalogRejection(account:String,id:String):Int{if(operation.accountKey!=account||operation.operationId!=id||operation.state!="CATALOG_REJECTED")return 0;operation=operation.copy(state="RESOLVED");return 1}
 fun ack(account:String,id:String,revision:Long){check(get(account,id)!=null);operation=operation.copy(state="ACK",ackRemoteRevision=revision);acknowledgements++}
}
private class CatalogDrafts {
 var row=DraftRow("peng","new-diary","keep local text and attachments",1,null,1,sourceDeviceId="device",sourceEpoch="epoch",photoSetManaged=true)
 fun get(account:String,id:String)=row.takeIf{it.accountKey==account&&it.draftId==id}
 fun persist(account:String,id:String,content:String,revision:Long):Int{check(row.accountKey==account&&row.draftId==id);row=row.copy(contentCipher=content,localRevision=revision);return 1}
 fun cached(account:String,key:String):String?=null
 fun content(a:CatalogAccount,row:DraftRow)=row.contentCipher
 fun seal(a:CatalogAccount,id:String,revision:Long,content:String)=content
 fun remoteRevision(account:String,id:String,revision:Long){check(get(account,id)!=null);row=row.copy(remoteRevision=revision)}
 fun acknowledge(account:String,id:String,revision:Long){check(get(account,id)!=null);row=row.copy(lastAckRevision=revision)}
 fun remoteOrder(account:String,id:String,revision:Long){check(get(account,id)!=null);row=row.copy(remoteOrderRevision=revision)}
}
private class CatalogProtection {fun decrypt(account:String,key:String,aad:String,encrypted:String)=encrypted}
private class CatalogSessions {fun token(a:CatalogAccount)="synthetic token"}
private class CatalogPrivateSync {fun record(stamp:RequestStamp,a:CatalogAccount,edit:PrivateDraftEdit):Nothing=error("Synthetic legacy account has no private sync")}
private class CatalogApi {
 var status=404;var body=JSONObject().put("code","NOT_FOUND");var beforeReply:(()->Unit)?=null
 suspend fun call(method:String,path:String,token:String):ApiReply{check(method=="GET"&&path=="/api/v1/operations/original-operation"){"Repair may only read the original receipt"};beforeReply?.invoke();return ApiReply(status,body)}
}
private class CatalogFence {
 var current=true
 fun capture(id:String,draftRevision:Long?=null,submitRevision:Long)=RequestStamp("peng","device",1,"scope","epoch",entityId=id,draftRevision=draftRevision,submitRevision=submitRevision)
 fun current(stamp:RequestStamp)=current
}
private class CatalogCoordinator(val owner:CatalogHost) {
 suspend fun <T> exclusive(action:suspend CatalogCoordinator.()->T)=action()
 suspend fun send(id:String,onProgress:(String,Long)->Unit,scope:RequestStamp):CapturedResponse {
  owner.sends++;return CapturedResponse(scope,owner.replyStatus,JSONObject().put("code",owner.replyCode),id)
 }
}
private class CatalogHost {
 val db=CatalogDb();val fence=CatalogFence();val submissions=CatalogCoordinator(this)
 var sends=0;var replyStatus=409;var replyCode="CATALOG_NOT_SELECTABLE"
 val api=CatalogApi();val protection=CatalogProtection();val sessions=CatalogSessions();val drafts get()=db.local
 val privateDraftSync=CatalogPrivateSync()
 var mediaGeneration="original-page"
 var selectedId="new-diary"
 private fun selectionKey(id:String)="selection|$id"
 var recorded=0;val acked get()=db.acknowledgements
 fun stamp()=fence.capture("new-diary",drafts.row.localRevision,1).copy(mediaGeneration=mediaGeneration)
 private fun account()=CatalogAccount()
 private suspend fun <T> locked(action:suspend ()->T)=action()
 private fun refresh(){}
 private fun privateAccount(a:CatalogAccount)=false
 private suspend fun applyUnauthorized(response:CapturedResponse)=true
 private fun isCurrentOperation(stamp:RequestStamp)=fence.current(stamp)&&(stamp.mediaGeneration==null||stamp.mediaGeneration==mediaGeneration)
 private suspend fun commitIfCurrent(stamp:RequestStamp,action:suspend ()->Unit):Boolean{
  if(!fence.current(stamp)||!isCurrentOperation(stamp))return false
  val original=db.operation;val local=drafts.row;val count=db.acknowledgements
  try{action();return true}catch(e:Exception){db.operation=original;drafts.row=local;db.acknowledgements=count;throw e}
 }
 private fun recordPrivateDiary(stamp:RequestStamp,a:CatalogAccount,id:String){recorded++}
 // PRODUCTION_DELIVERY
 // PRODUCTION_REPAIR
 // PRODUCTION_ACK
}
private fun receipt(id:String="new-diary",revision:Long=1,order:Long=1)=JSONObject().put("status",200).put("result",JSONObject().put("id",id).put("revision",revision).put("orderRevision",order).put("deleted",false))

fun main()=runBlocking {
 var passed=0
 suspend fun test(name:String,body:suspend ()->Unit){body();passed++;println("PASS $name")}
 test("a deactivated catalog on a new diary permits receipt review without pretending a remote version exists"){
  val f=CatalogHost();val frozen=f.db.operation.snapshotCipher
  check(f.deliverSubmitted("original-operation")==SubmissionDelivery.PAUSED)
  check(f.db.operation.state=="CATALOG_REJECTED"){"Explicit CATALOG_NOT_SELECTABLE must have a repair state, got ${f.db.operation.state}"}
  check(f.db.operation.snapshotCipher==frozen)
  f.deliverSubmitted("original-operation");check(f.sends==1){"Rejected catalog requests must never automatically replay"}
 }
 test("real entry revision and deletion conflicts still require explicit remote review"){
  for(code in listOf("REVISION_CONFLICT","ENTRY_DELETED")){val f=CatalogHost();f.replyCode=code;f.deliverSubmitted("original-operation");check(f.db.operation.state=="CONFLICT")}
 }
 test("identity and unknown 409 errors never enter catalog repair or remote version adoption"){
  for(code in listOf("DATASET_EPOCH_CHANGED","AUTHOR_REVIEW_REQUIRED","")){val f=CatalogHost();f.replyCode=code;f.deliverSubmitted("original-operation");check(f.db.operation.state=="REVIEW_REQUIRED")}
 }
 test("unknown server outcomes retain the frozen request for the existing retry path"){
  val f=CatalogHost();val original=f.db.operation;f.replyStatus=503;check(f.deliverSubmitted("original-operation")==SubmissionDelivery.RETRY)
  check(f.db.operation==original)
 }
 test("only an explicit catalog rejection plus an absent original receipt permits a new editable revision"){
  val f=CatalogHost();f.deliverSubmitted("original-operation");val original=f.db.operation
  check(f.reviewCatalogRejection(f.stamp(),original.operationId)=="EDIT")
  check(f.db.operation==original.copy(state="RESOLVED")){"Repair must retain the immutable original operation"}
  check(f.drafts.row.localRevision==2L&&f.drafts.row.contentCipher=="keep local text and attachments"&&f.recorded==1)
  check(f.sends==1&&f.acked==0){"Receipt review must never send a replacement request"}
 }
 test("ambiguous receipt failures keep catalog repair frozen"){
  for((status,code)in listOf(503 to "",404 to "",404 to "ROUTE_NOT_FOUND",409 to "DATASET_EPOCH_CHANGED")){
   val f=CatalogHost();f.deliverSubmitted("original-operation");f.api.status=status;f.api.body=JSONObject().put("code",code)
   check(f.reviewCatalogRejection(f.stamp(),"original-operation")=="UNCONFIRMED")
   check(f.db.operation.state=="CATALOG_REJECTED"&&f.drafts.row.localRevision==1L&&f.sends==1)
  }
 }
 test("receipt lookup cannot repair unknown outcomes, real conflicts, a different operation or changed identity"){
  for(state in listOf("PENDING","CONFLICT","REVIEW_REQUIRED","REJECTED")){
   val f=CatalogHost();f.db.operation=f.db.operation.copy(state=state)
   check(f.reviewCatalogRejection(f.stamp(),"original-operation")=="UNCONFIRMED");check(f.drafts.row.localRevision==1L)
  }
  val f=CatalogHost();f.deliverSubmitted("original-operation")
  check(runCatching{f.reviewCatalogRejection(f.stamp(),"different-operation")}.isFailure)
  f.api.beforeReply={f.fence.current=false}
  check(f.reviewCatalogRejection(f.stamp(),"original-operation")=="UNCONFIRMED")
  check(f.db.operation.state=="CATALOG_REJECTED"&&f.drafts.row.localRevision==1L)
 }
 test("checking a pending save never sends or unlocks a draft when the receipt is missing"){
  val f=CatalogHost();val original=f.db.operation;val draft=f.drafts.row
  check(f.checkDiarySave(f.stamp(),original.operationId)=="UNCONFIRMED")
  check(f.sends==0&&f.acked==0&&f.db.operation==original&&f.drafts.row==draft)
 }
 test("checking a pending save can acknowledge a matching receipt without resending"){
  val f=CatalogHost();f.api.status=200;f.api.body=receipt()
  check(f.checkDiarySave(f.stamp(),f.db.operation.operationId)=="ACK")
  check(f.sends==0&&f.acked==1&&f.db.operation.state=="ACK"&&f.drafts.row.localRevision==1L)
 }
 test("an existing original receipt is acknowledged through the normal receipt validator"){
  val f=CatalogHost();f.deliverSubmitted("original-operation");f.api.status=200;f.api.body=receipt()
  check(f.reviewCatalogRejection(f.stamp(),"original-operation")=="ACK")
  check(f.acked==1&&f.sends==1&&f.drafts.row.localRevision==1L)
  check(f.db.operation.state=="ACK"&&f.drafts.row.remoteRevision==1L&&f.drafts.row.remoteOrderRevision==1L)
 }
 test("a receipt arriving after navigation cannot repair the previous page"){
  val f=CatalogHost();f.deliverSubmitted("original-operation");val captured=f.stamp()
  f.api.beforeReply={f.mediaGeneration="another-page"}
  check(f.reviewCatalogRejection(captured,"original-operation")=="UNCONFIRMED"){"Receipt repair must preserve the original page generation"}
  check(f.db.operation.state=="CATALOG_REJECTED"&&f.drafts.row.localRevision==1L)
 }
 test("malformed or mismatched successful receipts cannot unlock or acknowledge a rejected diary"){
  for(body in listOf(JSONObject(),receipt(id="different-diary"),receipt(revision=2),receipt(order=9),receipt().put("status",409))){
   val f=CatalogHost();f.deliverSubmitted("original-operation");f.api.status=200;f.api.body=body
   check(runCatching{f.reviewCatalogRejection(f.stamp(),"original-operation")}.isFailure)
   check(f.db.operation.state=="CATALOG_REJECTED"&&f.acked==0&&f.drafts.row.localRevision==1L&&f.drafts.row.remoteRevision==null)
  }
 }
 println("$passed catalog classification checks passed")
}
