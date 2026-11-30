package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.data.LocalDraftDeletion
import cn.heartdiary.m1.lab.data.PrivateDraftForms
import cn.heartdiary.m1.lab.data.PrivateDraftSubmission
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject

object BuildConfig {const val DEBUG=false;const val API_BASE="http://127.0.0.1:47831"}
data class RequestStamp(val accountKey:String="peng",val deviceId:String="synthetic-device",val datasetEpoch:String="synthetic-epoch",val sessionGeneration:Long=1,val scopeNonce:String="synthetic-scope")
class CapturedResponse(val scope:RequestStamp,val status:Int,val body:JSONObject)
class OutboxView
typealias HostEngine = LabEngine
class LabEngine {
 var cache:String?=null
 var writes=0
 var beforeRead:(suspend()->Unit)?=null
 var beforeWrite:(suspend()->Unit)?=null
 var beforeFence:(suspend(Int)->Unit)?=null
 val api=HostApi()
 // PRODUCTION_PAGE_DATA
 private val disposable=mutableMapOf<String,String>()
 private val db=HostDb(this)
 private val fence=HostFence(this)
 private val protection=HostProtection()
 private val sessions=HostSessionStore()
 private suspend fun <T> locked(action:suspend()->T):T=action()
 private fun pageKey(key:String){}
 private suspend fun account():AccountRow {beforeWrite?.invoke();return AccountRow()}
 private fun isCurrentOperation(stamp:RequestStamp)=true
 suspend fun readPageCache(scope:RequestStamp,key:String):String? {beforeRead?.invoke();return cache}
 // PRODUCTION_WRITE_PAGE_CACHE: runner inserts the real LabEngine method here.
 suspend fun pageSession(scope:RequestStamp)=MediaSession("synthetic-token")
 suspend fun applyUnauthorized(r:CapturedResponse,notice:String?=null,current:()->Boolean={true})=false
 suspend fun readDisposableCache(scope:RequestStamp,key:String):String?=disposable[key]
 suspend fun writeDisposableCache(scope:RequestStamp,key:String,value:String,keep:Int,current:()->Boolean):List<String> {
  return if(current())listOfNotNull(disposable.put(key,value))else emptyList()
 }
 suspend fun removeDisposableCache(scope:RequestStamp,key:String,current:()->Boolean):String?=if(current())disposable.remove(key)else null
 suspend fun dropAlbumCacheFamily(scope:RequestStamp,prefix:String,current:()->Boolean){
  if(current())disposable.keys.removeIf{it.startsWith(prefix)}
 }
 private suspend fun recordPrivateForms(stamp:RequestStamp,a:AccountRow,key:String,old:String?,value:String){
  error("The synthetic host account has no private-draft installation")
 }
 // Unrelated production adapter methods fail if this fixture accidentally reaches them.
 suspend fun pageDraftDeletion(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean):LocalDraftDeletion=unsupported()
 suspend fun deletePageDraft(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean):Boolean=unsupported()
 suspend fun preparePrivateFormSubmission(stamp:RequestStamp,key:String,slot:String):PrivateDraftSubmission?=unsupported()
 suspend fun pageContinueDrafts(stamp:RequestStamp):List<JSONObject> =unsupported()
 suspend fun pageDrafts(stamp:RequestStamp):List<JSONObject> =unsupported()
 suspend fun pageOperations(stamp:RequestStamp):List<OutboxView> =unsupported()
 fun favoriteBodyHash(fields:JSONObject,photos:JSONArray):String=unsupported()
 suspend fun acknowledgeFavorite(stamp:RequestStamp,id:String,expected:Long,expectedOrder:Long,bodyHash:String?,favorite:Boolean,revision:Long,order:Long):Unit=unsupported()
 suspend fun currentDeviceInstallation(capturedNonce:String):String?=unsupported()
 suspend fun noteSecurityRequest(stamp:RequestStamp,targetRole:String,password:Boolean):Unit=unsupported()
 suspend fun resolveSecurityRequest(stamp:RequestStamp):Unit=unsupported()
 private fun unsupported():Nothing=error("Operation outside the read-visibility fixture")
}
data class AccountRow(val accountKey:String="peng",val wrappedKey:String="synthetic",val datasetEpoch:String="synthetic-epoch",val deviceId:String="synthetic-device")
private class HostSessionStore {fun installation(account:AccountRow):String?=null}
data class CacheRow(val accountKey:String,val key:String,val revision:Int,val contentCipher:String)
class HostDb(private val engine:HostEngine){
 suspend fun <T> withTransaction(action:suspend()->T):T=action()
 fun drafts()=HostDrafts(engine)
}
class HostDrafts(private val engine:HostEngine){
 suspend fun cached(account:String,key:String):CacheRow? {
  return engine.cache?.let{CacheRow(account,key,1,it)}
 }
 suspend fun cache(row:CacheRow){engine.cache=row.contentCipher;engine.writes++}
 suspend fun removeCache(account:String,key:String){engine.cache=null}
}
class HostFence(private val engine:HostEngine) {
 private var calls=0
 suspend fun current(stamp:RequestStamp):Boolean {engine.beforeFence?.invoke(++calls);return true}
}
class HostProtection {
 fun encrypt(account:String,key:String,aad:String,value:String)=value
 fun decrypt(account:String,key:String,aad:String,value:String)=value
}
class HostApi {
 val posts=mutableListOf<Pair<String,String>>()
 var response:CompletableDeferred<Unit>?=null
 var failPost=false
 var getReply:(suspend(String)->ApiReply?)?=null
 var postReply:ApiReply?=null
 suspend fun call(method:String,path:String,token:String,body:String?=null,ifNoneMatch:String?=null):ApiReply {
  if(method=="POST"){
   posts.add(path to checkNotNull(body));response?.await()
   if(failPost)return ApiReply(503,JSONObject())
   postReply?.let{return it}
   return ApiReply(200,JSONObject().put("status",200).put("result",JSONObject().put("kind",if(path=="/api/v2/read-receipts")"visible_reads"else"notification_reads").put("notificationReads",JSONArray())))
  }
  if(method=="GET")getReply?.invoke(path)?.let{return it}
  if(path.startsWith("/api/v1/operations/"))return ApiReply(404,JSONObject().put("code","NOT_FOUND"))
  return ApiReply(200,JSONObject().put("unreadCount",0).put("notifications",JSONArray()))
 }
}
