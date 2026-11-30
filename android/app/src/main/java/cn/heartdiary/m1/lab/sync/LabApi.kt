package cn.heartdiary.m1.lab.sync
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.data.PrivateDraftSubmission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
class ApiReply(val status:Int,val body:JSONObject,val etag:String?=null,internal val rawBody:String?=null){override fun toString()="ApiReply($status)"}
class DevicePairingRequest internal constructor(val deviceModel:String?,val androidVersion:String?,val appVersion:String)
internal class PrivateDraftHttpException(val status:Int):java.io.IOException("PRIVATE_DRAFT_HTTP_$status")
/** Instrumentation-only controlled replies for installation proof state/race tests.
 * No business route, token, credential, endpoint or exported interface is exposed. */
internal object DeviceAuthRuntimeProbe {
 @Volatile var reply:(suspend (String,String,String?)->ApiReply?)?=null
}
internal fun allowedLabApiPath(method:String,path:String):Boolean = (method=="GET"&&path=="/api/v2/catalogs?media=1")||cn.heartdiary.m1.lab.data.allowedDiaryReadPath(method,path)||(method=="GET"&&path.matches(Regex("/api/v2/small-notes[?]date=[0-9]{4}-[0-9]{2}-[0-9]{2}(?:&cursor=[A-Za-z0-9_-]{1,640})?")))||(method=="POST"&&path in setOf("/api/v2/device-auth/challenge","/api/v2/device-auth/complete"))|| (method=="PATCH"&&path.matches(Regex("/api/v2/entries/[A-Za-z0-9_-]{1,80}/favorite")))||cn.heartdiary.m1.lab.data.accountSecurityApiPathAllowed(path)||path=="/api/v2/admin/catalogs"||cn.heartdiary.m1.lab.data.monthlyApiPathAllowed(path)||cn.heartdiary.m1.lab.data.albumApiPathAllowed(path)||cn.heartdiary.m1.lab.data.albumCommentApiPathAllowed(method,path)||path=="/api/v2/suggestions"||path.startsWith("/api/v2/suggestions/")&&runCatching{val encoded=path.removePrefix("/api/v2/suggestions/");val id=java.net.URLDecoder.decode(encoded,"UTF-8");cn.heartdiary.m1.lab.data.suggestionPath(id)==path}.getOrDefault(false)||path.matches(Regex("/api/v2/(?:read-receipts|notifications(?:[?]scope=(?:unread|all)(?:&cursor=[A-Za-z0-9_%.-]{1,1000})?|/read|/read-all|/[A-Za-z0-9_%.-]{1,480}/target)?)"))||path.matches(Regex("/api/v2/(?:entries/[A-Za-z0-9_-]{1,80}/comments|entry-comments/[A-Za-z0-9_%.-]{1,480}(?:/history)?)"))||path.matches(Regex("/api/v2/(?:question-answers|question-catalog|questions/assignments|questions/today|questions(?:[?](?:date=[0-9]{4}-[0-9]{2}-[0-9]{2}|view=(?:all|incomplete)(?:&cursor=[0-9]{4}-[0-9]{2}-[0-9]{2})?))?)"))||(path=="/api/v2/daily-moods"||path.matches(Regex("/api/v2/daily-moods[?]date=[0-9]{4}-[0-9]{2}-[0-9]{2}")))||(path=="/api/v2/small-notes"||path.matches(Regex("/api/v2/small-notes[?]cursor=[A-Za-z0-9_-]{1,640}"))||path.startsWith("/api/v2/small-notes/")&&runCatching{val encoded=path.removePrefix("/api/v2/small-notes/");val id=java.net.URLDecoder.decode(encoded,"UTF-8");cn.heartdiary.m1.lab.data.checkedNoteId(id);cn.heartdiary.m1.lab.data.notePath(id)==path}.getOrDefault(false))||path.matches(Regex("/api/v1/(login|logout|trash|entries(?:/[A-Za-z0-9_-]{1,80}(?:/(?:history|restore|purge))?)?|devices/[A-Za-z0-9_-]{1,80}/revoke|operations/[A-Za-z0-9_-]{1,80})"))||path.matches(Regex("/api/v2/(couple|home|wish-entries|wishes(?:/[A-Za-z0-9_-]{1,80})?|events(?:/[A-Za-z0-9_-]{1,80})?|start|profiles/(?:peng|ping)|catalogs|entries(?:/[A-Za-z0-9_-]{1,80})?)"))
private val privateDraftListPath=Regex("/api/v2/private-drafts(?:[?]after=[0-9]{1,16})?")
private val privateDraftWritePath=Regex("/api/v2/private-drafts/[a-z-]{1,30}/[A-Za-z0-9_-]{1,80}")
class LabApi {
 internal fun messageStreamConnection(once:Boolean=false):HttpURLConnection=
  connection(if(once)"/api/v2/message-events?once=1" else "/api/v2/message-events")
 private fun connection(path:String):HttpURLConnection {
  val base=BuildConfig.API_BASE
  check(apiOriginAllowed(base,BuildConfig.DEBUG)){"LAB_ENDPOINT_UNAVAILABLE"}
  return URL("$base$path").openConnection() as HttpURLConnection
 }

 suspend fun call(method:String,path:String,token:String?=null,body:String?=null,ifNoneMatch:String?=null,draftSubmission:PrivateDraftSubmission?=null,pairing:DevicePairingRequest?=null,current:(()->Boolean)?=null):ApiReply=withContext(Dispatchers.IO){
  val privateDraftPath=method=="GET"&&privateDraftListPath.matches(path)||method=="PUT"&&privateDraftWritePath.matches(path)
  val locationPath=method=="GET"&&path=="/api/v2/location"||method=="POST"&&path in setOf("/api/v2/location/consent","/api/v2/location/admin-view-consent","/api/v2/location/view","/api/v2/location/point")
  val notificationItem=method=="GET"&&path.matches(Regex("/api/v2/notifications/[A-Za-z0-9_%.*-]{1,1800}"))
  val messageReadState=method=="POST"&&path=="/api/v2/message-events/read-state"
  require(allowedLabApiPath(method,path)||method=="GET"&&path=="/api/v2/device-auth/session"||(privateDraftPath||locationPath||notificationItem||messageReadState||cn.heartdiary.m1.lab.data.footprintsApiPathAllowed(method,path))&&token!=null)
  require(pairing==null||method=="POST"&&path=="/api/v2/device-auth/complete"&&token==null&&body!=null)
  check(current?.invoke()!=false){"STALE_FEATURE_REQUEST"}
  if(cn.heartdiary.m1.lab.BuildConfig.DEBUG&&path in listOf("/api/v2/device-auth/challenge","/api/v2/device-auth/complete"))DeviceAuthRuntimeProbe.reply?.invoke(method,path,body)?.let{return@withContext it}
  val c=connection(path)
  try {
   c.requestMethod=method;c.connectTimeout=HttpTimeouts.CONNECT_MILLIS;c.readTimeout=HttpTimeouts.READ_IDLE_MILLIS;c.instanceFollowRedirects=false;c.setRequestProperty("Accept","application/json");c.setRequestProperty("Cache-Control","no-store")
   if(token!=null){require(token.matches(Regex("[a-f0-9]{64}")));c.setRequestProperty("Authorization","Bearer $token")}
   if(pairing!=null){
    c.setRequestProperty("X-Device-Pairing","refresh")
    pairing.deviceModel?.let{c.setRequestProperty("X-Device-Model",it)}
    pairing.androidVersion?.let{c.setRequestProperty("X-Android-Version",it)}
    c.setRequestProperty("X-App-Version",pairing.appVersion)
   }
   if(draftSubmission!=null){
    require(!privateDraftPath&&method in setOf("POST","PUT","PATCH","DELETE")&&token!=null)
    c.setRequestProperty("X-Private-Draft-Id",draftSubmission.draftId)
    c.setRequestProperty("X-Private-Draft-Mutation",draftSubmission.mutationId)
   }
   if(ifNoneMatch!=null){require(method=="GET"&&token!=null&&ifNoneMatch.matches(Regex("[a-f0-9]{64}")));c.setRequestProperty("If-None-Match","\"$ifNoneMatch\"")}
   check(current?.invoke()!=false){"STALE_FEATURE_REQUEST"}
   if(body!=null){val bytes=body.toByteArray(Charsets.UTF_8);c.doOutput=true;c.setFixedLengthStreamingMode(bytes.size);c.setRequestProperty("Content-Type","application/json");c.outputStream.use{check(current?.invoke()!=false){"STALE_FEATURE_REQUEST"};it.write(bytes)}}
   val status=c.responseCode;val tag=c.getHeaderField("ETag")?.takeIf{it.matches(Regex("\"[a-f0-9]{64}\""))}?.substring(1,65);if(status==304)return@withContext ApiReply(status,JSONObject(),tag);val stream=if(status>=400)c.errorStream else c.inputStream
   val responseLimit=if(privateDraftPath)1_250_000 else 1_220_000
   val bytes=stream?.use{input->val output=java.io.ByteArrayOutputStream();val chunk=ByteArray(8192);while(true){val size=input.read(chunk);if(size<0)break;check(output.size()+size<=responseLimit){"RESPONSE_LIMIT"};output.write(chunk,0,size)};output.toByteArray()}?:ByteArray(0)
   val catalog=method=="GET"&&path in setOf("/api/v2/catalogs","/api/v2/catalogs?media=1")
   val text=bytes.toString(Charsets.UTF_8)
   val bodyJson=try{JSONObject(text)}catch(e:org.json.JSONException){
    // A transient proxy error can be HTML. It is not a binding decision.
    if(privateDraftPath&&status>=400||path.startsWith("/api/v2/device-auth/")&&status>=500||status in setOf(429,502,503,504)||path=="/api/v2/catalogs?media=1"&&status in setOf(400,404,405,414,415,422,501))JSONObject() else throw e
   }
   ApiReply(status,bodyJson,tag,text.takeIf{catalog&&status==200})
  }finally{c.disconnect()}
 }

 internal suspend fun hasPrivateDraftFile(hash:String,token:String,current:()->Boolean):Boolean=withContext(Dispatchers.IO){
  privateDraftFile("HEAD",hash,token,current){c->
   when(val status=c.responseCode){200->true;404->false;else->throw PrivateDraftHttpException(status)}
  }
 }

 internal suspend fun putPrivateDraftFile(hash:String,token:String,file:File,current:()->Boolean)=withContext(Dispatchers.IO){
  privateDraftFile("PUT",hash,token,current){c->
   val bytes=file.length();require(bytes in 1L..33_554_432L)
   c.doOutput=true;c.setFixedLengthStreamingMode(bytes);c.setRequestProperty("Content-Type","application/octet-stream")
   c.outputStream.use{output->file.inputStream().use{input->
    val chunk=ByteArray(64*1024)
    while(true){check(current());val count=input.read(chunk);if(count<0)break;output.write(chunk,0,count)}
   }}
   val status=c.responseCode
   if(status !in 200..299)throw PrivateDraftHttpException(status)
  }
 }

 internal suspend fun <T> readPrivateDraftFile(hash:String,token:String,current:()->Boolean,read:(InputStream)->T):T=withContext(Dispatchers.IO){
  privateDraftFile("GET",hash,token,current){c->
   val status=c.responseCode
   if(status!=200)throw PrivateDraftHttpException(status)
   check(c.contentLengthLong in -1L..33_554_432L){"PRIVATE_DRAFT_FILE_LIMIT"}
   c.inputStream.use(read)
  }
 }

 private fun <T> privateDraftFile(method:String,hash:String,token:String,current:()->Boolean,action:(HttpURLConnection)->T):T {
  require(hash.matches(Regex("[a-f0-9]{64}"))&&token.matches(Regex("[a-f0-9]{64}")))
  check(current())
  val c=connection("/api/v2/private-draft-files/$hash")
  try {
   c.requestMethod=method;c.connectTimeout=HttpTimeouts.CONNECT_MILLIS;c.readTimeout=HttpTimeouts.READ_IDLE_MILLIS;c.instanceFollowRedirects=false
   c.setRequestProperty("Authorization","Bearer $token");c.setRequestProperty("Cache-Control","no-store")
   return action(c)
  }finally{c.disconnect()}
 }
}
