package cn.heartdiary.m1.lab.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class LocalDraftDeletion(val status:String,val message:String="",val canCheckSave:Boolean=false)

internal fun originalOperation(p:PageStamp,frozen:String,revision:Long?):String {
 val wire=JSONObject(frozen)
 check(wire.getString("deviceId")==p.scope.deviceId&&wire.getString("datasetEpoch")==p.scope.datasetEpoch&&(if(revision==null)wire.isNull("expectedRevision")else wire.getLong("expectedRevision")==revision)){"ORIGINAL_OPERATION_SCOPE_CHANGED"}
 return wire.getString("operationId").also{require(it.matches(Regex("[A-Za-z0-9_-]{1,160}")))}
}
internal fun originalReceiptDecision(status:Int,body:JSONObject,kind:String,id:String?,revision:Long):String {
 if(status==404&&body.optString("code")=="NOT_FOUND")return "ABSENT"
 val result=body.optJSONObject("result")
 if(status==200&&body.optInt("status")==200&&result!=null&&result.optString("kind")==kind&&result.optString("id").isNotBlank()&&(id==null||result.optString("id")==id)&&result.optLong("revision",-1)==revision)return "ACK"
 return "UNCONFIRMED"
}

internal fun localFormDeletion(row:JSONObject?):LocalDraftDeletion=when {
 row==null||row.optString("phase") in listOf("SAVED","DELETED","CLOSED","ARCHIVED")->LocalDraftDeletion("ABSENT","这份本机暂存已处理")
 !row.isNull("frozen")||row.optString("phase") in listOf("SENDING","PENDING")->LocalDraftDeletion("REVIEW_REQUIRED","这次保存结果尚未核对。请打开暂存，核对或重试原操作后再处理；原稿与原请求保留。")
 else->LocalDraftDeletion("DELETABLE","仅删除这份本机暂存；已共享的内容保留")
}

/** The module mutex covers the caller. Commit and page invalidation cannot be split by cancellation.
 * Original files are deliberately retained: a file can also belong to another draft or snapshot. */
internal suspend fun removeLocalForm(data:PageDraftStorage,pageAccess:PageAccess,p:PageStamp,key:String,id:String,shape:String="MAP",after:()->Unit):Boolean=withContext(NonCancellable) {
 if(!data.deletePageDraft(p.scope,key,id,shape){pageAccess.current(p)})return@withContext false
 if(pageAccess.current(p)){
  after()
  pageAccess.localDraftRemoved(p,id)
 }
 true
}
