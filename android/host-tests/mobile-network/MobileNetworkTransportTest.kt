package cn.heartdiary.m1.lab.sync

import android.os.CancellationSignal
import android.os.OperationCanceledException
import cn.heartdiary.m1.lab.media.MediaHttp
import cn.heartdiary.m1.lab.media.MediaHttpException
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.IOException
import java.net.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private const val TOKEN = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
private const val HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private val api = LabApi()
private val media = MediaHttp()
private data class Request(val method: String, val path: String, val body: String, val authorization: String?)

/** The only network peer is a random-port server, with no forwarding implementation. */
private class SyntheticServer : AutoCloseable {
 private val executor = Executors.newCachedThreadPool { work -> Thread(work, "synthetic-http").apply { isDaemon = true } }
 private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
 private val previousProxy = ProxySelector.getDefault()
 private val routes = ConcurrentHashMap<String, (HttpExchange) -> Unit>()
 val requests = ConcurrentHashMap<String, MutableList<Request>>()
 val unexpected = AtomicReference<Throwable?>()
 init {
  server.executor = executor
  server.createContext("/") { exchange ->
   try {
    val path = exchange.requestURI.path
    val body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
    val request = Request(exchange.requestMethod, path, body, exchange.requestHeaders.getFirst("Authorization"))
    requests.computeIfAbsent(path) { java.util.Collections.synchronizedList(mutableListOf()) }.add(request)
    check(exchange.requestURI.host == "127.0.0.1" && exchange.requestURI.port == 47831) { "Request bypassed isolated proxy" }
    val handler = routes[path] ?: error("Unexpected synthetic path: $path")
    handler(exchange)
   } catch (_: IOException) {
    // Deliberate client timeout/cancellation/size rejection closes this synthetic response.
   } catch (error: Throwable) {
    unexpected.compareAndSet(null, error)
   } finally { exchange.close() }
  }
  server.start()
  val localProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", server.address.port))
  ProxySelector.setDefault(object : ProxySelector() {
   override fun select(uri: URI): MutableList<Proxy> {
    check(uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port == 47831) { "External network forbidden: $uri" }
    return mutableListOf(localProxy)
   }
   override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) {
    // A failed proxy must never fall back to the fixed port or any real service.
    throw IllegalStateException("Synthetic proxy failed; direct fallback forbidden", failure)
   }
  })
  println("ISOLATION synthetic 127.0.0.1:${server.address.port}; fixed API origin is proxy-only; no forwarding")
 }
 fun route(path: String, action: (HttpExchange) -> Unit) { routes[path] = action; requests.remove(path) }
 fun count(path: String) = requests[path]?.size ?: 0
 fun one(path: String): Request { check(count(path) == 1) { "$path requested ${count(path)} times" }; return requests.getValue(path).single() }
 fun verify() { unexpected.get()?.let { throw AssertionError("Synthetic server failed", it) } }
 override fun close() { server.stop(0); executor.shutdownNow(); ProxySelector.setDefault(previousProxy) }
}

private fun HttpExchange.json(status: Int = 200, body: String = "{\"ok\":true}") {
 responseHeaders.set("Content-Type", "application/json")
 val bytes = body.toByteArray()
 sendResponseHeaders(status, bytes.size.toLong())
 responseBody.use { it.write(bytes) }
}
private fun HttpExchange.mediaHeaders(bytes: Long = 2, hash: String = HASH, mime: String = "image/png") {
 responseHeaders.set("Content-Type", mime)
 responseHeaders.set("ETag", "\"$hash\"")
 sendResponseHeaders(200, bytes)
}
private suspend fun capture(block: suspend () -> Unit): Throwable {
 try { block() } catch (error: Throwable) { return error }
 error("Expected rejection, but request succeeded")
}
private fun await(latch: CountDownLatch) { check(latch.await(5, TimeUnit.SECONDS)) { "Synthetic request did not arrive" } }
private suspend fun bytes(asset: String, cancellation: CancellationSignal? = null): ByteArray =
 media.get(asset, "thumb", TOKEN, cancellation) { mime, hash, size, input ->
  check(mime == "image/png" && hash == HASH && size == 2L)
  input.readBytes()
 }

fun main(args: Array<String>) = runBlocking {
 val boundedOnly = args.contentEquals(arrayOf("--bounded-only"))
 require(args.isEmpty() || boundedOnly) { "Unsupported host options: ${args.joinToString()}" }
 val failures = mutableListOf<String>()
 var passed = 0
 SyntheticServer().use { server ->
  suspend fun case(name: String, action: suspend () -> Unit) {
   val started = System.nanoTime()
   try {
    action(); server.verify(); passed++
    println("PASS $name (${(System.nanoTime() - started) / 1_000_000} ms)")
   } catch (error: Throwable) {
    val detail = "$name: ${error.javaClass.simpleName}: ${error.message}"
    failures.add(detail)
    println("FAIL $detail (${(System.nanoTime() - started) / 1_000_000} ms)")
   }
  }

  if (!boundedOnly) {
  // These success cases fail if production reintroduces 1s JSON, 5s media,
  // or 15s private-file idle-read limits. Real response parsing/streaming runs.
  case("JSON first response after 1500ms") {
   val path = "/api/v2/home"
   server.route(path) { Thread.sleep(1500); it.json(body = "{\"marker\":\"delayed-home\"}") }
   val response = api.call("GET", path, TOKEN)
   check(response.status == 200 && response.body.getString("marker") == "delayed-home")
   check(server.one(path).authorization == "Bearer $TOKEN")
  }
  case("JSON body resumes after 1500ms idle") {
   val path = "/api/v2/small-notes"
   server.route(path) {
    val body = "{\"marker\":\"delayed-notes\"}".toByteArray()
    it.responseHeaders.set("Content-Type", "application/json")
    it.sendResponseHeaders(200, body.size.toLong())
    it.responseBody.use { out -> out.write(body, 0, 1); out.flush(); Thread.sleep(1500); out.write(body, 1, body.size - 1) }
   }
   check(api.call("GET", path, TOKEN).body.getString("marker") == "delayed-notes")
   server.one(path)
  }
  case("media first response after 5500ms") {
   val path = "/api/v1/media/delayed-headers/thumb"
   server.route(path) { Thread.sleep(5500); it.mediaHeaders(); it.responseBody.use { out -> out.write(byteArrayOf(11, 22)) } }
   check(bytes("delayed-headers").contentEquals(byteArrayOf(11, 22)))
   server.one(path)
  }
  case("media body resumes after 5500ms idle") {
   val path = "/api/v1/media/delayed-body/thumb"
   server.route(path) {
    it.mediaHeaders()
    it.responseBody.use { out -> out.write(11); out.flush(); Thread.sleep(5500); out.write(22) }
   }
   check(bytes("delayed-body").contentEquals(byteArrayOf(11, 22)))
   server.one(path)
  }
  case("private file response after 15500ms") {
   val path = "/api/v2/private-draft-files/$HASH"
   server.route(path) { Thread.sleep(15500); it.sendResponseHeaders(200, 2); it.responseBody.use { out -> out.write(byteArrayOf(33, 44)) } }
   check(api.readPrivateDraftFile(HASH, TOKEN, { true }) { it.readBytes() }.contentEquals(byteArrayOf(33, 44)))
   server.one(path)
  }
  case("HTTP 503 preserves status and never retries") {
   val path = "/api/v2/home"
   server.route(path) { it.json(503, "{\"code\":\"UNAVAILABLE\"}") }
   val response = api.call("GET", path, TOKEN)
   check(response.status == 503 && response.body.getString("code") == "UNAVAILABLE")
   server.one(path)
  }
  case("unknown POST result is not replayed") {
   val path = "/api/v2/small-notes"
   server.route(path) { it.close() }
   val error = capture { api.call("POST", path, TOKEN, "{\"operationId\":\"synthetic-only\"}") }
   check(error is IOException) { "Expected network failure, got $error" }
   val request = server.one(path)
   check(request.method == "POST" && request.body == "{\"operationId\":\"synthetic-only\"}")
  }
  case("unknown media POST result is not replayed") {
   val path = "/api/v1/uploads"
   server.route(path) { it.close() }
   check(capture { media.json(path, TOKEN, JSONObject().put("operationId", "synthetic-upload")) } is IOException)
   check(server.one(path).method == "POST")
  }
  case("JSON and media redirects never follow Location") {
   val target = "/must-not-follow"
   server.route(target) { error("Redirect was followed") }
   server.route("/api/v2/home") { it.responseHeaders.set("Location", "http://127.0.0.1:47831$target"); it.json(302, "{}") }
   check(api.call("GET", "/api/v2/home", TOKEN).status == 302)
   server.one("/api/v2/home")
   server.route("/api/v1/media/redirect/thumb") { it.responseHeaders.set("Location", "http://127.0.0.1:47831$target"); it.json(302, "{}") }
   val failure = capture { bytes("redirect") }
   check(failure is MediaHttpException && failure.status == 302)
   server.one("/api/v1/media/redirect/thumb")
   check(server.count(target) == 0)
  }
  case("media HTTP 401 remains an explicit failure") {
   val path = "/api/v1/media/unauthorized/thumb"
   server.route(path) { it.json(401, "{}") }
   val error = capture { bytes("unauthorized") }
   check(error is MediaHttpException && error.status == 401)
   server.one(path)
  }
  case("media oversize response is rejected before consumer") {
   val path = "/api/v1/media/oversize/thumb"
   server.route(path) { it.mediaHeaders(bytes = 16_777_217) }
   var consumed = false
   val error = capture { media.get("oversize", "thumb", TOKEN) { _, _, _, _ -> consumed = true } }
   check(error.message == "MEDIA_LENGTH_LIMIT" && !consumed)
  }
  case("media invalid ETag is rejected before consumer") {
   val path = "/api/v1/media/bad-hash/thumb"
   server.route(path) { it.mediaHeaders(hash = "invalid"); it.responseBody.use { out -> out.write(byteArrayOf(11, 22)) } }
   var consumed = false
   check(capture { media.get("bad-hash", "thumb", TOKEN) { _, _, _, _ -> consumed = true } } is IllegalArgumentException)
   check(!consumed)
  }
  case("JSON size cap remains bounded") {
   val path = "/api/v2/home"
   server.route(path) { it.json(body = "{\"large\":\"" + "x".repeat(1_220_001) + "\"}") }
   check(capture { api.call("GET", path, TOKEN) }.message == "RESPONSE_LIMIT")
  }
  case("media JSON size cap remains bounded") {
   val path = "/api/v1/uploads"
   server.route(path) { it.json(body = "{\"large\":\"" + "x".repeat(65_537) + "\"}") }
   check(capture { media.json(path, TOKEN, JSONObject()) }.message == "MEDIA_JSON_LIMIT")
  }
  case("private file size cap remains bounded") {
   val path = "/api/v2/private-draft-files/$HASH"
   server.route(path) { it.sendResponseHeaders(200, 33_554_433) }
   var consumed = false
   check(capture { api.readPrivateDraftFile(HASH, TOKEN, { true }) { consumed = true } }.message == "PRIVATE_DRAFT_FILE_LIMIT")
   check(!consumed)
  }
  case("stale JSON request never leaves transport") {
   val path = "/api/v2/home"
   server.route(path) { error("Stale request reached server") }
   check(capture { api.call("GET", path, TOKEN, current = { false }) }.message == "STALE_FEATURE_REQUEST")
   check(server.count(path) == 0)
  }
  case("pre-cancelled media request never reaches server") {
   val path = "/api/v1/media/cancelled/thumb"
   server.route(path) { error("Cancelled request reached server") }
   val signal = CancellationSignal().apply { cancel() }
   check(capture { bytes("cancelled", signal) } is OperationCanceledException)
   check(server.count(path) == 0)
  }
  case("cancelling media before delayed headers prevents consumption") {
   val path = "/api/v1/media/cancel-in-flight/thumb"
   val arrived = CountDownLatch(1)
   val release = CountDownLatch(1)
   server.route(path) { arrived.countDown(); check(release.await(5, TimeUnit.SECONDS)); it.mediaHeaders(); it.responseBody.use { out -> out.write(byteArrayOf(11, 22)) } }
   val signal = CancellationSignal()
   val consumed = AtomicInteger()
   val result = async(Dispatchers.IO) { capture { media.get("cancel-in-flight", "thumb", TOKEN, signal) { _, _, _, _ -> consumed.incrementAndGet() } } }
   await(arrived)
   signal.cancel()
   release.countDown()
   val failure = withTimeout(5000) { result.await() }
   check(failure is OperationCanceledException || failure is IOException) { "Unexpected cancellation: $failure" }
   check(consumed.get() == 0)
   server.one(path)
  }
  case("cancelled JSON coroutine cannot publish delayed response") {
   val path = "/api/v2/home"
   val arrived = CountDownLatch(1)
   val release = CountDownLatch(1)
   server.route(path) { arrived.countDown(); check(release.await(5, TimeUnit.SECONDS)); it.json() }
   val published = AtomicInteger()
   val job = launch(Dispatchers.IO) { api.call("GET", path, TOKEN); published.incrementAndGet() }
   await(arrived)
   job.cancel()
   release.countDown()
   withTimeout(5000) { job.join() }
   check(job.isCancelled && published.get() == 0)
   server.one(path)
  }
  } else {
   case("stalled POST times out around 30s without replay") {
    val path = "/api/v2/small-notes"
    val release = CountDownLatch(1)
    server.route(path) { release.await(36, TimeUnit.SECONDS); it.close() }
    val started = System.nanoTime()
    val failure = try { capture { api.call("POST", path, TOKEN, "{\"operationId\":\"synthetic-stall\"}") } } finally { release.countDown() }
    val elapsed = (System.nanoTime() - started) / 1_000_000
    check(failure is SocketTimeoutException && elapsed in 28_000..34_000) { "Expected bounded idle timeout, got $failure after $elapsed ms" }
    val request = server.one(path)
    check(request.method == "POST" && request.body == "{\"operationId\":\"synthetic-stall\"}")
   }
   case("media transfer can exceed 30s while bytes keep progressing") {
    val path = "/api/v1/media/steady-transfer/thumb"
    server.route(path) {
     it.mediaHeaders(bytes = 3)
     it.responseBody.use { out ->
      out.write(11); out.flush(); Thread.sleep(15_500)
      out.write(22); out.flush(); Thread.sleep(15_500)
      out.write(33)
     }
    }
    val result = media.get("steady-transfer", "thumb", TOKEN) { mime, hash, size, input ->
     check(mime == "image/png" && hash == HASH && size == 3L)
     input.readBytes()
    }
    check(result.contentEquals(byteArrayOf(11, 22, 33)))
    server.one(path)
   }
  }
 }
 println("RESULT $passed passed; ${failures.size} failed")
 check(failures.isEmpty()) { failures.joinToString("\n") }
}
