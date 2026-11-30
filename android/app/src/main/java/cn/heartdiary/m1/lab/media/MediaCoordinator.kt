package cn.heartdiary.m1.lab.media
import android.net.Uri
import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
data class PhotoDraft(val local:LocalOriginal,val uploadId:String?,val verified:Boolean,val serverLinked:Boolean=false)
class MediaCandidate(val stamp:RequestStamp,val local:LocalOriginal,val variant:String,internal var temporary:Boolean=true)
class MediaCoordinator internal constructor(private val media:MediaOperations,private val http:MediaHttp){
 private suspend fun <T> guarded(stamp:RequestStamp,action:suspend ()->T):T=try{action()}catch(e:MediaHttpException){if(e.status==401&&stamp.mediaGeneration!=null)media.applyUnauthorized(CapturedResponse(stamp,401,JSONObject()));throw e}
 suspend fun pick(uri:Uri,stamp:RequestStamp,expectedHash:String?=null,selectionId:String?=null,onProgress:(Long)->Unit={}):Boolean=withContext(Dispatchers.IO){val session=media.mediaSession(stamp);val local=media.originals.copyPickedOriginal(uri,session.account,stamp,expectedHash,onProgress);media.acceptPhoto(stamp,local,selectionId)}
 suspend fun photo(stamp:RequestStamp):PhotoDraft?=media.photo(stamp)
 suspend fun upload(stamp:RequestStamp,onProgress:(Long)->Unit={}):PhotoDraft {
  media.firstAttachment(stamp)?.let{return uploadAttachment(stamp,it,onProgress=onProgress)}
  return guarded(stamp){
  val session=media.mediaSession(stamp);val photo=checkNotNull(media.photo(stamp));val local=photo.local
  val identity=JSONObject().put("deviceId",stamp.deviceId).put("datasetEpoch",stamp.datasetEpoch)
  val begin=http.json("/api/v1/uploads",session.token,JSONObject(identity.toString()).put("assetId",local.assetId).put("sha256",local.sha256).put("bytes",local.bytes).put("mime",local.mime))
  val uploadId=begin.getString("uploadId");require(uploadId.matches(Regex("[A-Za-z0-9_-]{1,80}")));check(begin.getString("assetId")==local.assetId);check(photo.uploadId==null||photo.uploadId==uploadId){"UPLOAD_ID_CHANGED"};check(media.updatePhoto(stamp,local.assetId,uploadId,false)){"STALE_UPLOAD_INTENT"}
  val state=begin.getString("state");check(state in listOf("uploading","receiving","failed","received","published","verified")){"UNKNOWN_UPLOAD_STATE"}
  if(state !in listOf("received","published","verified"))withContext(Dispatchers.IO){media.originals.openVerified(session.account,local,stamp).use{http.put(uploadId,session.token,stamp,it.file){count->check(media.isCurrentMedia(stamp)){"STALE_UPLOAD_SCOPE"};onProgress(count)}}}
  val complete=http.json("/api/v1/uploads/$uploadId/complete",session.token,identity);check(complete.getString("assetId")==local.assetId&&complete.getString("state")=="verified");check(media.updatePhoto(stamp,local.assetId,uploadId,true)){"STALE_UPLOAD_COMPLETE"};checkNotNull(media.photo(stamp))
  }
 }
 suspend fun uploadAttachment(stamp:RequestStamp,attachmentId:String,expected:LocalOriginal?=null,onProgress:(Long)->Unit={}):PhotoDraft=guarded(stamp){
  val session=media.attachmentSession(stamp,attachmentId,expected);val photo=session.photo;val local=photo.local
  if(photo.serverLinked){OriginalLane.use{withContext(Dispatchers.IO){http.get(local.assetId,"original",session.token){mime,etag,bytes,input->check(mime==local.mime&&etag==local.sha256&&bytes==local.bytes){"REMOTE_ORIGINAL_IDENTITY"};val h=java.security.MessageDigest.getInstance("SHA-256");val b=ByteArray(8192);var count=0L;while(true){check(media.isCurrentOperation(stamp)){"STALE_UPLOAD_SCOPE"};val n=input.read(b);if(n<0)break;h.update(b,0,n);count+=n;onProgress(count)};check(count==bytes&&h.digest().joinToString(""){"%02x".format(it)}==etag){"REMOTE_ORIGINAL_IDENTITY"}}}};return@guarded photo}
  if(photo.verified){check(!photo.uploadId.isNullOrBlank());return@guarded photo}
  val identity=JSONObject().put("deviceId",stamp.deviceId).put("datasetEpoch",stamp.datasetEpoch)
  val begin=http.json("/api/v1/uploads",session.token,JSONObject(identity.toString()).put("assetId",local.assetId).put("sha256",local.sha256).put("bytes",local.bytes).put("mime",local.mime))
  val upload=begin.getString("uploadId");require(upload.matches(Regex("[A-Za-z0-9_-]{1,80}")));check(begin.getString("assetId")==local.assetId);check(photo.uploadId==null||photo.uploadId==upload){"UPLOAD_ID_CHANGED"};check(media.updateAttachmentUpload(stamp,attachmentId,local.assetId,upload,false)){"STALE_UPLOAD_INTENT"}
  val state=begin.getString("state");check(state in listOf("uploading","receiving","failed","received","published","verified")){"UNKNOWN_UPLOAD_STATE"}
  if(state !in listOf("received","published","verified"))withContext(Dispatchers.IO){media.operationOriginalStore(stamp).openVerified(session.account,local,stamp).use{http.put(upload,session.token,stamp,it.file){n->check(media.isCurrentOperation(stamp)){"STALE_UPLOAD_SCOPE"};onProgress(n)}}}
  val complete=http.json("/api/v1/uploads/$upload/complete",session.token,identity);check(complete.getString("assetId")==local.assetId&&complete.getString("state")=="verified");check(media.updateAttachmentUpload(stamp,attachmentId,local.assetId,upload,true)){"STALE_UPLOAD_COMPLETE"};media.attachmentSession(stamp,attachmentId,local).photo
 }
 suspend fun fetch(stamp:RequestStamp,photo:PhotoDraft,variant:String,expectedHash:String?=null,forceNetwork:Boolean=false,cancellation:android.os.CancellationSignal?=null,onProgress:(Long)->Unit={}):MediaCandidate=guarded(stamp){
  require(variant in listOf("original","preview","thumb"));val source=photo.local;val session=media.mediaSession(stamp,source.assetId);check(source.accountKey==stamp.accountKey)
  if(!forceNetwork&&cancellation?.isCanceled!=true)media.cachedMedia(stamp,source.assetId,variant,expectedHash)?.let{return@guarded MediaCandidate(stamp,it,variant,false)}
  var created:LocalOriginal?=null
  try{val local=http.get(source.assetId,variant,session.token,cancellation){mime,etag,bytes,input->
   if(variant=="original")check(mime==source.mime&&bytes==source.bytes){"ORIGINAL_RESPONSE_IDENTITY"}else check(mime=="image/png")
   val expected=expectedHash?:if(variant=="original")source.sha256 else etag
   val value=media.originals.copyOriginal(input,mime,session.account,stamp,expected,"fixed-loopback-api",bucket="cache",onProgress=onProgress).copy(assetId=source.assetId)
   created=value;if(value.bytes!=bytes||value.sha256!=etag)error("DOWNLOAD_RESPONSE_IDENTITY");value
  };MediaCandidate(stamp,local,variant)}catch(error:Throwable){created?.let{media.originals.discardCache(it)};throw error}
 }
 fun discard(candidate:MediaCandidate){if(candidate.temporary){media.originals.discardCache(candidate.local);candidate.temporary=false}}
 suspend fun publish(candidate:MediaCandidate):Boolean {try{val accepted=media.publishMedia(candidate.stamp,candidate.local,candidate.variant);if(accepted)candidate.temporary=false else discard(candidate);return accepted}catch(error:Exception){discard(candidate);throw error}}
 suspend fun open(candidate:MediaCandidate):OriginalRead=withContext(Dispatchers.IO){val session=media.mediaSession(candidate.stamp);check(media.mediaPublished(candidate.stamp,candidate.local,candidate.variant)){"MEDIA_NOT_PUBLISHED"};media.originals.openVerified(session.account,candidate.local,candidate.stamp)}
}
