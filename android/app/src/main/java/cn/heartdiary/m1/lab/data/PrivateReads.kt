package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.security.MessageDigest

internal fun cacheDigest(value:String):String =
 MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}

internal val missingPrivateRead=setOf(401,403,404,409,410,412,426)

/** Only explicit read views use this store. Edits, receipts and auth never use these snapshots. */
internal class PrivateReads(private val requests:PageRequests,private val cache:DisposableReadCache,private val current:(PageStamp)->Boolean){
 private fun owner(p:PageStamp)=cacheDigest("${BuildConfig.API_BASE}|${p.scope.datasetEpoch}|${p.scope.deviceId}")
 private fun family(p:PageStamp)= "read1047|album|${owner(p)}|"
 private fun key(p:PageStamp,path:String)=
  if(path=="/api/v2/album"||path.startsWith("/api/v2/album?"))family(p)+cacheDigest(path)
  else "read1047|"+cacheDigest("${owner(p)}|$path")
 suspend fun forget(p:PageStamp,vararg paths:String){for(path in paths)cache.removeDisposableCache(p.scope,key(p,path)){current(p)}}
 suspend fun forgetAlbumPages(p:PageStamp){cache.dropAlbumCacheFamily(p.scope,family(p)){current(p)}}
 private suspend fun envelope(p:PageStamp,path:String):JSONObject? =
  cache.readDisposableCache(p.scope,key(p,path))?.let{runCatching{JSONObject(it)}.getOrNull()}

 suspend fun snapshot(p:PageStamp,path:String):JSONObject?=envelope(p,path)?.optJSONObject("body")

 suspend fun get(p:PageStamp,path:String,active:()->Boolean={current(p)},onCache:suspend (JSONObject)->Unit={}):ApiReply{
  val home=homeReadContext()
  fun valid()=active()&&home?.current?.invoke()!=false
  fun guard(){home?.check();check(active()){"STALE_PAGE_SCOPE"}}
  guard()
  val cached=envelope(p,path)
  val old=cached?.optJSONObject("body")
  if(old!=null&&valid())onCache(JSONObject(old.toString()))
  guard()
  if(home?.cacheOnly==true)return ApiReply(503,JSONObject())
  val tag=cached?.optString("tag")?.takeIf{old!=null&&it.matches(Regex("[a-f0-9]{64}"))}
  suspend fun request(validator:String?):ApiReply{
   val reply=try{
    val session=requests.pageSession(p.scope)
    guard()
    requests.api.call("GET",path,session.token,ifNoneMatch=validator)
   }catch(e:CancellationException){throw e}catch(e:Exception){home?.failure=readFailureKind(e);throw e}
   home?.status=reply.status
   ReferenceReadRuntimeProbe.reply(p,"core:$path",reply.status)
   currentCoroutineContext().ensureActive()
   guard()
   return reply
  }
  var reply=request(tag)
  if(reply.status==304){
   if(old!=null&&tag!=null&&reply.etag==tag)return ApiReply(200,old,tag)
   // A 304 cannot describe empty data. Retry once without a validator.
   reply=request(null)
   check(reply.status!=304){"INVALID_NOT_MODIFIED"}
  }
  if(reply.status in missingPrivateRead){
   cache.removeDisposableCache(p.scope,key(p,path),::valid)
   if(reply.status==401)requests.applyUnauthorized(CapturedResponse(p.scope,401,reply.body),current=::valid)
  }
  if(reply.status==200&&(old?.toString()!=reply.body.toString()||tag!=reply.etag)){
   val saved=JSONObject().put("body",reply.body).put("tag",reply.etag)
   if(saved.toString().toByteArray(Charsets.UTF_8).size<=1_220_000)
    cache.writeDisposableCache(p.scope,key(p,path),saved.toString(),48,::valid)
  }
  if(reply.status!=401)guard()
  return reply
 }
}
