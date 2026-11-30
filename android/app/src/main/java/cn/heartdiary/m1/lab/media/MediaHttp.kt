package cn.heartdiary.m1.lab.media
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.sync.HttpTimeouts
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asExecutor
class MediaHttpException(val status:Int):IOException("MEDIA_HTTP_$status")
/** Fixed build-time API; no redirects, caller URL, unbounded JSON or binary-to-text path. */
class MediaHttp {
 private fun connection(method:String,path:String,token:String):HttpURLConnection {
  require((method=="POST"&&path in setOf("/api/v2/admin/sticker-uploads","/api/v2/sticker-uploads","/api/v2/stickers"))||path.matches(Regex("/api/v1/(uploads(?:/[A-Za-z0-9_-]{1,80}/(?:content|complete))?|media/[A-Za-z0-9_-]{1,80}/(?:original|preview|thumb))")))
  require(token.matches(Regex("[a-f0-9]{64}")))
  val base=cn.heartdiary.m1.lab.BuildConfig.API_BASE;check(cn.heartdiary.m1.lab.sync.apiOriginAllowed(base,cn.heartdiary.m1.lab.BuildConfig.DEBUG)){"LAB_ENDPOINT_UNAVAILABLE"};return (URL("$base$path").openConnection() as HttpURLConnection).apply{requestMethod=method;connectTimeout=HttpTimeouts.CONNECT_MILLIS;readTimeout=HttpTimeouts.READ_IDLE_MILLIS;instanceFollowRedirects=false;setRequestProperty("Authorization","Bearer $token");setRequestProperty("Cache-Control","no-store")}
 }
 private fun checked(c:HttpURLConnection){val status=c.responseCode;if(status!=200)throw MediaHttpException(status)}
 suspend fun json(path: String, token: String, body: JSONObject, current: () -> Boolean = { true }): JSONObject =
  withContext(Dispatchers.IO) {
   check(current()) { "STALE_MEDIA_REQUEST" }
   val connection = connection("POST", path, token)
   try {
    val bytes = body.toString().toByteArray()
    connection.doOutput = true
    connection.setFixedLengthStreamingMode(bytes.size)
    connection.setRequestProperty("Content-Type", "application/json")
    connection.outputStream.use {
     check(current()) { "STALE_MEDIA_REQUEST" }
     it.write(bytes)
    }
    checked(connection)
    val output = ByteArrayOutputStream()
    connection.inputStream.use { input ->
     val chunk = ByteArray(4096)
     while (true) {
      val count = input.read(chunk)
      if (count < 0) break
      check(output.size() + count <= 65536) { "MEDIA_JSON_LIMIT" }
      output.write(chunk, 0, count)
     }
    }
    JSONObject(output.toByteArray().toString(Charsets.UTF_8))
   } finally { connection.disconnect() }
  }

 suspend fun put(
  uploadId: String, token: String, stamp: RequestStamp, file: File,
  current: () -> Boolean = { true }, progress: (Long) -> Unit,
 ) = withContext(Dispatchers.IO) {
  check(current()) { "STALE_MEDIA_REQUEST" }
  val connection = connection("PUT", "/api/v1/uploads/$uploadId/content", token)
  try {
   val bytes = file.length()
   check(bytes in 1..16777216)
   connection.doOutput = true
   connection.setFixedLengthStreamingMode(bytes)
   connection.setRequestProperty("Content-Type", "application/octet-stream")
   connection.setRequestProperty("x-m1-device-id", stamp.deviceId)
   connection.setRequestProperty("x-m1-dataset-epoch", stamp.datasetEpoch)
   connection.outputStream.use { output ->
    file.inputStream().use { input ->
     val chunk = ByteArray(8192)
     var sent = 0L
     while (true) {
      val count = input.read(chunk)
      if (count < 0) break
      check(current()) { "STALE_MEDIA_REQUEST" }
      output.write(chunk, 0, count)
      output.flush()
      sent += count
      progress(sent)
     }
    }
   }
   checked(connection)
   connection.inputStream.use { input ->
    val chunk = ByteArray(4096)
    var received = 0
    while (true) {
     val count = input.read(chunk)
     if (count < 0) break
     received += count
     check(received <= 65536)
    }
   }
  } finally { connection.disconnect() }
 }
 suspend fun <T> get(asset:String,variant:String,token:String,cancellation:android.os.CancellationSignal?=null,sticker:Boolean=false,consume:(String,String,Long,InputStream)->T):T =
  conditional(asset,variant,token,cancellation,sticker,null){mime,hash,size,input->Box(consume(mime,hash,size,input))}!!.value
 private class Box<T>(val value:T)
 suspend fun <T> conditional(asset:String,variant:String,token:String,cancellation:android.os.CancellationSignal?,sticker:Boolean,ifNoneMatch:String?,consume:(String,String,Long,InputStream)->T):T?=withContext(Dispatchers.IO){
  cancellation?.throwIfCanceled();val c=connection("GET","/api/v1/media/$asset/$variant",token)
  if(ifNoneMatch!=null){require(ifNoneMatch.matches(Regex("[a-f0-9]{64}")));c.setRequestProperty("If-None-Match","\"$ifNoneMatch\"")}
  // Dispose may run on the UI thread. Interrupt the connection on the I/O pool,
  // but leave response.close() to the consuming thread's use block. Concurrent
  // close/read can corrupt Android's AsyncTimeout state and crash the process.
  cancellation?.setOnCancelListener{Dispatchers.IO.asExecutor().execute{try{c.disconnect()}catch(_:Exception){/* Best-effort cancellation; the owner still closes the response and reports its result. */}}}
  try{cancellation?.throwIfCanceled();if(c.responseCode==304){check(ifNoneMatch!=null&&c.getHeaderField("ETag")=="\"$ifNoneMatch\""){"INVALID_MEDIA_VALIDATOR"};return@withContext null};checked(c);val mime=c.contentType;require(mime in if(sticker)listOf("image/png","image/jpeg","image/webp")else listOf("image/png","image/jpeg"));val etag=c.getHeaderField("ETag");require(etag!=null&&etag.matches(Regex("\"[a-f0-9]{64}\"")));val bytes=c.getHeaderFieldLong("Content-Length",-1);check(bytes in 1..16777216){"MEDIA_LENGTH_LIMIT"};c.inputStream.use{input->cancellation?.throwIfCanceled();consume(mime,etag.substring(1,65),bytes,input)}}finally{cancellation?.setOnCancelListener(null);c.disconnect()}
 }
}
