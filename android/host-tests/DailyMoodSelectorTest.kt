package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.sync.LabApi
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.*
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TOKEN = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val PATH = "/api/v2/daily-moods"

/** The production HTTP client can reach only this random-port, non-forwarding proxy. */
private class MoodServer:AutoCloseable {
 val received=CompletableDeferred<Unit>()
 val release=CountDownLatch(1)
 @Volatile var body=JSONObject()
 @Volatile var status=200
 @Volatile var lastWrite:String?=null
 private val previous=ProxySelector.getDefault()
 private val threads=Executors.newCachedThreadPool()
 private val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
 init {
  server.executor=threads
  server.createContext("/") { exchange->
   try {
    check(exchange.requestURI.host=="127.0.0.1"&&exchange.requestURI.port==47831&&exchange.requestURI.path==PATH)
    check(exchange.requestHeaders.getFirst("Authorization")=="Bearer $TOKEN")
    if(exchange.requestMethod!="GET")lastWrite=exchange.requestBody.use{it.readBytes().toString(Charsets.UTF_8)}
    received.complete(Unit)
    check(release.await(10,TimeUnit.SECONDS))
    val bytes=body.toString().toByteArray(Charsets.UTF_8)
    exchange.sendResponseHeaders(status,bytes.size.toLong())
    exchange.responseBody.use{it.write(bytes)}
   }finally{exchange.close()}
  }
  server.start()
  val proxy=Proxy(Proxy.Type.HTTP,InetSocketAddress("127.0.0.1",server.address.port))
  ProxySelector.setDefault(object:ProxySelector(){
   override fun select(uri:URI):MutableList<Proxy>{
    check(uri.scheme=="http"&&uri.host=="127.0.0.1"&&uri.port==47831){"Network destination forbidden: $uri"}
    return mutableListOf(proxy)
   }
   override fun connectFailed(uri:URI,address:SocketAddress,error:IOException):Unit=throw IllegalStateException("Synthetic proxy failed",error)
  })
 }
 override fun close(){release.countDown();server.stop(0);threads.shutdownNow();ProxySelector.setDefault(previous)}
}

private class MoodDisk:PageData,DisposableReadCache {
 override val api=LabApi()
 private val disk=ConcurrentHashMap<String,String>()
 private fun key(p:RequestStamp,key:String)="${p.accountKey}|${p.datasetEpoch}|${p.deviceId}|$key"
 override suspend fun pageSession(stamp:RequestStamp)=MediaSession(AccountRow(stamp.accountKey,"",stamp.deviceId,"","",stamp.sessionGeneration,stamp.datasetEpoch,"",true),TOKEN)
 override suspend fun applyUnauthorized(response:CapturedResponse,notice:String?,current:()->Boolean)=false
 override suspend fun readPageCache(stamp:RequestStamp,key:String)=disk[key(stamp,key)]
 override suspend fun writePageCache(stamp:RequestStamp,key:String,value:String,immutable:Boolean,current:()->Boolean,accept:(()->Boolean)?):Boolean {
  if(!current()||accept?.invoke()==false)return false
  disk[key(stamp,key)]=value;return true
 }
 override suspend fun pageDraftDeletion(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean)=error("unexpected draft deletion")
 override suspend fun deletePageDraft(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean)=error("unexpected draft deletion")
 override suspend fun preparePrivateFormSubmission(stamp:RequestStamp,key:String,slot:String):PrivateDraftSubmission?=null
 override suspend fun readDisposableCache(stamp:RequestStamp,key:String)=readPageCache(stamp,key)
 override suspend fun writeDisposableCache(stamp:RequestStamp,key:String,value:String,keep:Int,current:()->Boolean):List<String> {
  writePageCache(stamp,key,value,current=current);return emptyList()
 }
 override suspend fun removeDisposableCache(stamp:RequestStamp,key:String,current:()->Boolean)=if(current())disk.remove(key(stamp,key))else null
 override suspend fun dropAlbumCacheFamily(stamp:RequestStamp,prefix:String,current:()->Boolean)=error("unexpected album cache")
}

private class Picker(asset:String,val disk:MoodDisk=MoodDisk()) {
 var today=StoryReadingPolicy.today().toString()
 var p=stamp("peng")
 var page=DiaryPage(stamp=p,screen=Screen.HOME,phase="READY")
 private fun current(it:PageStamp)=it==p
 private val access=PageAccess(::current,{page},{page=it},{_,_->})
 val moods=DailyMoodsRepository(disk,access,PrivateReads(disk,disk,::current),{_,_->},bundledOptions={asset},today={today})
 fun swap(role:String){p=stamp(role);page=page.copy(stamp=p)}
 private fun stamp(role:String)=PageStamp(RequestStamp(role,"fixture-device",1,"scope-$role","fixture-epoch"))
}

private fun option(key:String="new-mood")=JSONObject().put("moodKey",key).put("emoji","🙂").put("label","校验选项")
private fun snapshot(date:String=StoryReadingPolicy.today().toString(),key:String="new-mood",revision:Long?=null):JSONObject {
 val id="test-mood"
 val rows=JSONArray()
 if(revision!=null)rows.put(JSONObject().put("id",id).put("date",date).put("role","peng").put("moodKey",key)
  .put("emoji","🙂").put("revision",revision).put("deletedAt",JSONObject.NULL).put("canEdit",true).put("canDelete",false))
 val slots=JSONArray()
 for(role in listOf("peng","ping"))slots.put(JSONObject().put("date",date).put("role",role)
  .put("id",if(role=="peng"&&revision!=null)id else JSONObject.NULL)
  .put("revision",if(role=="peng"&&revision!=null)revision else JSONObject.NULL).put("deletedAt",JSONObject.NULL))
 return JSONObject().put("date",date).put("today",date).put("dailyMoods",rows).put("slots",slots)
  .put("options",JSONArray().put(option(key)).put(option("other-mood")))
}

fun main(args:Array<String>)=runBlocking {
 val asset=File(args.single()).readText(Charsets.UTF_8)
 MoodServer().use{server->
  val picker=Picker(asset);val repo=picker.moods;val p=picker.p
  server.body=snapshot(revision=7)
  val delayedReply=launch{delay(5_000);server.release.countDown()}
  val opening=launch{repo.openHomeSelector(p)}
  try {
   withTimeout(2_000){server.received.await()}
   check(repo.homeSelector.value){"The picker waited for HTTP before opening"}
   check(repo.selectorOptions.value.size==15&&repo.selectorOptions.value.first().getString("moodKey")=="sweet")
   check(repo.state.value.date.isBlank()&&repo.state.value.revision==null)
   check(!repo.canEdit(p,repo.state.value))
   check(repo.editVisible(p,"sweet")==null)
   check(runCatching{repo.submit(p)}.isFailure&&server.lastWrite==null)
  }finally{opening.join();delayedReply.cancel()}
  check(repo.home.value.phase=="READY"&&repo.canEdit(p,repo.state.value))
  check(repo.state.value.moodKey=="new-mood"&&repo.state.value.revision==7L)
  check(repo.selectorOptions.value.map{it.getString("moodKey")}==listOf("new-mood","other-mood"))
  println("PASS cold selector opens while production HTTP is blocked; no unconfirmed write")
 }
 val picker=Picker(asset);val repo=picker.moods;val p=picker.p
 MoodServer().use{server->
  server.body=snapshot(revision=7);server.release.countDown()
  repo.refreshHome(p)
 }
 MoodServer().use{server->
  server.body=snapshot(revision=8)
  val refreshing=launch{repo.refreshHome(p)}
  try {
   withTimeout(2_000){server.received.await()}
   withTimeout(2_000){repo.openHomeSelector(p)}
   check(repo.canEdit(p,repo.state.value)){"Confirmed same-day record could not be edited during refresh"}
   repo.persistEdit(p,checkNotNull(repo.editVisible(p,"other-mood")))
   repo.closeHomeSelector(p);check(!repo.homeSelector.value)
  }finally{server.release.countDown();refreshing.join()}
  check(!repo.homeSelector.value){"Delayed response reopened the closed selector"}
  check(repo.state.value.moodKey=="other-mood"&&repo.state.value.revision==7L)
 }
 MoodServer().use{server->
  server.body=snapshot(revision=8);server.release.countDown()
  repo.openHomeSelector(p)
  check(repo.state.value.moodKey=="other-mood"&&repo.state.value.revision==7L)
  server.status=503;server.body=JSONObject().put("code","UNAVAILABLE")
  repo.submit(p)
  val initial=checkNotNull(server.lastWrite)
  val envelope=JSONObject(initial)
  check(envelope.getLong("expectedRevision")==7L)
  check(envelope.getJSONObject("payload").getString("moodKey")=="other-mood")
  check(repo.state.value.phase=="PENDING"&&repo.state.value.frozen==initial)
  picker.today=LocalDate.parse(picker.today).plusDays(1).toString()
  repo.closeHomeSelector(p)
  server.status=200;server.body=snapshot(picker.today)
  repo.openHomeSelector(p)
  check(repo.state.value.frozen==initial&&repo.state.value.date!=picker.today)
  check(repo.editVisible(p,"new-mood")==null)
  server.status=503;server.body=JSONObject().put("code","UNAVAILABLE")
  repo.submit(p)
  check(server.lastWrite==initial){"Frozen retry changed its original date, revision, or idempotency key"}
  println("PASS ready during refresh, close/reopen, captured revision, and exact cross-day retry")
 }
 val restart=Picker(asset,picker.disk).also{it.today=picker.today}
 MoodServer().use{server->
  server.body=snapshot(restart.today)
  val opening=launch{restart.moods.openHomeSelector(restart.p)}
  try {
   withTimeout(2_000){server.received.await()}
   check(restart.moods.selectorOptions.value.first().getString("moodKey")=="new-mood")
   check(restart.moods.home.value.phase!="READY"&&restart.moods.state.value.date.isBlank())
   check(restart.moods.localDrafts.value.any{!it.isNull("frozen")})
   restart.swap("ping");restart.moods.clear()
  }finally{server.release.countDown();opening.join()}
 }
 MoodServer().use{server->
  server.body=snapshot(restart.today)
  val opening=launch{restart.moods.openHomeSelector(restart.p)}
  try {
   withTimeout(2_000){server.received.await()}
   check(restart.moods.selectorOptions.value.first().getString("moodKey")=="sweet")
   check(restart.moods.localDrafts.value.isEmpty()&&restart.moods.state.value.moodKey.isBlank())
  }finally{server.release.countDown();opening.join()}
 }
 println("PASS persisted options after a restart and no form or option bleed across accounts")
 MoodServer().use{server->
  val cold=Picker(asset)
  server.body=snapshot().also{it.getJSONArray("slots").getJSONObject(0).remove("revision")}
  server.release.countDown()
  cold.moods.openHomeSelector(cold.p)
  check(cold.moods.home.value.phase=="FAILED"&&!cold.moods.canEdit(cold.p,cold.moods.state.value))
  check(cold.moods.selectorOptions.value.size==15)
  println("PASS omitted revision cannot become confirmed absent slot")
 }
 MoodServer().use{server->
  val crossing=Picker(asset);val v=crossing.moods
  server.body=snapshot();server.release.countDown()
  v.openHomeSelector(crossing.p)
  v.persistEdit(crossing.p,checkNotNull(v.editVisible(crossing.p,"other-mood")))
  val original=v.state.value
  crossing.today=LocalDate.parse(crossing.today).plusDays(1).toString()
  check(!v.canEdit(crossing.p,original))
  check(runCatching{v.submit(crossing.p)}.isFailure&&server.lastWrite==null)
  server.body=snapshot(crossing.today)
  v.refreshHome(crossing.p)
  check(v.state.value.phase=="DAY_CHANGED"&&v.state.value.date==original.date&&v.state.value.moodKey==original.moodKey)
  v.openTodayHomeSelector(crossing.p)
  check(v.state.value.date==crossing.today&&v.state.value.moodKey.isBlank())
  check(v.localDrafts.value.any{it.getString("date")==original.date&&it.getString("moodKey")==original.moodKey})
  println("PASS unsent original cannot become a new day until explicitly switching")
 }
 MoodServer().use{server->
  val changed=Picker(asset);val v=changed.moods
  server.body=snapshot();server.release.countDown()
  v.openHomeSelector(changed.p)
  v.persistEdit(changed.p,checkNotNull(v.editVisible(changed.p,"new-mood")))
  server.body=snapshot(key="replacement-mood")
  v.refreshHome(changed.p)
  check(v.state.value.moodKey=="new-mood")
  check(v.selectorOptions.value.map{it.getString("moodKey")}==listOf("replacement-mood","other-mood"))
  check(runCatching{v.submit(changed.p)}.isFailure&&server.lastWrite==null)
  println("PASS a removed option keeps the original local key and sends no guessed replacement")
 }
}
