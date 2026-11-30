package cn.heartdiary.m1.lab.sync

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.OutboxRow
import cn.heartdiary.m1.lab.data.PrivateDraftSubmission
import cn.heartdiary.m1.lab.media.LocalOriginal
import cn.heartdiary.m1.lab.media.OriginalStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal class FrozenSubmission(val stamp:RequestStamp,val token:String,val envelope:String,val row:OutboxRow) {
 override fun toString()="Submission(protected)"
}

/** Serializes delivery and sends the already-frozen wire after checking its receipt and originals. */
internal class SubmissionCoordinator(
 private val api:LabApi,
 private val originals:OriginalStore,
 private val captureSubmission:suspend (String,RequestStamp?)->FrozenSubmission,
 private val verifySubmission:suspend (FrozenSubmission,JSONArray)->Unit,
 private val markLegacyReceiptMissing:suspend (FrozenSubmission)->Unit,
 private val uploadAttachment:suspend (RequestStamp,String,LocalOriginal,(Long)->Unit)->Unit,
) {
 private val submissions=Mutex()

 suspend fun <T> exclusive(action:suspend SubmissionCoordinator.()->T):T =
  submissions.withLock { action() }

 suspend fun send(id:String,onUploadProgress:(String,Long)->Unit,expectedScope:RequestStamp?=null):CapturedResponse {
  val request=captureSubmission(id,expectedScope)
  val receipt=api.call("GET","/api/v1/operations/$id",request.token)
  if(receipt.status!=404)return CapturedResponse(request.stamp,receipt.status,receipt.body,id)
  if(request.row.contractVersion==1){markLegacyReceiptMissing(request);return CapturedResponse(request.stamp,409,JSONObject().put("code","LEGACY_RECEIPT_REVIEW_REQUIRED"),id)}
  check(request.row.state=="PENDING"){"ACK_RECEIPT_MISSING"};val frozen=JSONObject(request.envelope);val refs=frozen.getJSONArray("originals")
  for(i in 0 until refs.length()){val ref=refs.getJSONObject(i);val local=originals.decode(ref.getJSONObject("local"));uploadAttachment(request.stamp,ref.getString("attachmentId"),local){n->onUploadProgress(local.assetId,n)}}
  verifySubmission(request,refs)
  val association=frozen.optString("privateDraftMutation").takeIf{it.isNotBlank()}?.let{PrivateDraftSubmission(frozen.getString("privateDraftId"),it)}
  val reply=api.call("PUT","/api/v2/entries/${request.row.draftId}",request.token,frozen.getString("wire"),draftSubmission=association)
  return CapturedResponse(request.stamp,reply.status,reply.body,id)
 }
}
