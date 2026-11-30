package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.RemoteDraftPhoto
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.media.MediaFiles
import cn.heartdiary.m1.lab.media.OriginalLane
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import cn.heartdiary.m1.lab.sync.ApiReply
import org.json.JSONArray
import org.json.JSONObject

/** Scoped diary reads and validation used by the active presentation. */
internal class DiaryRepository(
 private val data:PageRequests,readCache:DisposableReadCache,private val mediaFiles:MediaFiles,
 private val current:(PageStamp)->Boolean,private val hasLocalDraft:suspend (String,String)->Boolean,
 private val importRemoteDraft:suspend (RequestStamp,JSONObject,List<RemoteDraftPhoto>,()->Boolean)->String,
) {
 val privateReads=PrivateReads(data,readCache,current)
 internal suspend fun request(p:PageStamp,path:String):ApiReply {check(current(p)){"STALE_PAGE_SCOPE"};val a=data.pageSession(p.scope);val r=data.api.call("GET",path,a.token);ReferenceReadRuntimeProbe.reply(p,"core:$path",r.status);if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body));return r}
 internal fun validateEntry(j:JSONObject,id:String){check(j.getString("id")==id&&j.getLong("revision")>0){"ENTRY_IDENTITY_MISMATCH"};val ps=j.optJSONArray("photos")?:JSONArray();check(ps.length()<=9);val seen=mutableSetOf<String>();for(i in 0 until ps.length()){val p=ps.getJSONObject(i);checkedEntryId(p.getString("attachmentId"));checkedEntryId(p.getString("assetId"));check(p.getInt("sortOrder")==i&&seen.add(p.getString("attachmentId"))&&p.getString("assetId")!=p.getString("attachmentId")){"ENTRY_PHOTO_IDENTITY_MISMATCH"}}}
 suspend fun deliverChange(p:PageStamp,c:PageCommand,operationId:String):ApiReply {
  val session=data.pageSession(p.scope)
  val reply=deliverConfirmedPageChange({current(p)&&current(c.stamp)},
   {data.api.call("GET","/api/v1/operations/$operationId",session.token)},
   {data.api.call(c.method,c.path,session.token,c.envelope)})
  if(reply.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,reply.body),current={current(p)})
  return reply
 }

 suspend fun prepareRemoteDraft(p:PageStamp,entry:JSONObject,onCopy:()->Unit,validate:suspend(String)->Boolean){
  val id=entry.getString("id")
  val session=data.pageSession(p.scope)
  check(session.account.accountKey=="admin"||entry.optString("owner_role",entry.optString("authorRole"))==p.scope.accountKey){"EDIT_FORBIDDEN"}
  if(hasLocalDraft(p.scope.accountKey,id))return
  onCopy()
  val binding=entryBinding(entry)
  val copyStamp=p.scope.copy(entityId=id,draftRevision=entry.getLong("revision"))
  val store=mediaFiles.originals{current(p)}
  val copies=mutableListOf<RemoteDraftPhoto>()
  var published=false
  try {
   val photos=entry.optJSONArray("photos")?:JSONArray()
   for(index in 0 until photos.length()){
    val photo=photos.getJSONObject(index)
    val asset=photo.getString("assetId")
    val local=OriginalLane.use {
     mediaFiles.http.get(asset,"original",session.token){mime,hash,bytes,input->
      store.copyOriginal(input,mime,session.account,copyStamp,hash,"authorized-remote-edit").also{check(it.bytes==bytes)}
     }
    }
    copies.add(RemoteDraftPhoto(photo.getString("attachmentId"),local.copy(assetId=asset)))
   }
   check(validate(binding)){"REMOTE_ENTRY_CHANGED"}
   // The cleanup receipt must cross the dispatcher boundary with the Room commit.
   withContext(NonCancellable){importRemoteDraft(p.scope,entry,copies){current(p)};published=true}
   currentCoroutineContext().ensureActive()
  } finally {
   if(!published)for(copy in copies)store.discardUnpublished(copy.local)
  }
 }

}

internal fun checkedEntryId(id:String)=id.also{require(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")))}
internal fun entryBinding(j:JSONObject)=JSONObject().put("id",j.getString("id")).put("revision",j.getLong("revision")).put("photos",j.optJSONArray("photos")?:JSONArray()).toString()
