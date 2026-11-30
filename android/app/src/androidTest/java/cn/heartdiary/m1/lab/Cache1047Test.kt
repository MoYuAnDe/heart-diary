package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Bitmap
import android.graphics.Color
import android.os.CancellationSignal
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.sync.ApiReply
import cn.heartdiary.m1.lab.sync.DeviceAuthRuntimeProbe
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import androidx.lifecycle.Lifecycle
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Runs against an emulator-loopback HTTP fixture, never the private service. */
class Cache1047Test {
 private val context get()=C01Fixture.context
 private val installation get()=InstallationIdentity(context).installationId
 private val fixtureText="1047 合成升级草稿"
 private suspend fun login(e:LabEngine,role:String="peng",device:String="device1046",epoch:String="epoch1046"){
  val body=JSONObject().put("role",role).put("state","bound").put("installationId",installation)
   .put("bindingGeneration",1).put("deviceId",device).put("sessionId","test-session").put("datasetEpoch",epoch)
   .put("authGeneration","test-auth").put("sessionGeneration",1).put("token","a".repeat(64))
  assertTrue(e.acceptDeviceSession(e.captureDeviceAuthNonce(),installation,body))
 }
 @Test fun seedOriginal1046()=runBlocking{
  assertEquals(1046L,context.packageManager.getPackageInfo(context.packageName,0).longVersionCode)
  val e=LabEngine.get(context,false);login(e);val id=e.createDraft(fixtureText)
  C01Fixture.safe("1047-coverage-draft.json",JSONObject().put("id",id).put("installation",installation))
 }
 @Test fun verifiesCoverage1047()=runBlocking{
  assertEquals(1047L,context.packageManager.getPackageInfo(context.packageName,0).longVersionCode)
  val before=JSONObject(C01Fixture.file("1047-coverage-draft.json").readText())
  val e=LabEngine.get(context,false);assertEquals(installation,before.getString("installation"))
  assertEquals(fixtureText,e.loadDraft(before.getString("id")).text)
 }
 private class Http : AutoCloseable {
  val body=ConcurrentHashMap<String,ByteArray>()
  val status=ConcurrentHashMap<String,Int>()
  val delayMs=ConcurrentHashMap<String,Long>()
  val one304=ConcurrentHashMap.newKeySet<String>()
  val receiptPosts=CopyOnWriteArrayList<JSONObject>()
  val receiptLookups=CopyOnWriteArrayList<String>()
  data class Read(val path:String,val status:Int,val sent:Int,val method:String)
  val log=CopyOnWriteArrayList<Read>()
  private val server=ServerSocket(47831,16,InetAddress.getByName("127.0.0.1"))
  private val loop=thread(isDaemon=true){while(!server.isClosed)try{server.accept().use{socket->
   socket.soTimeout=2000
   val input=socket.getInputStream().bufferedReader(Charsets.US_ASCII)
   val request=input.readLine()?.split(" ")?:return@use;val path=request[1]
   var validator="";var authorization="";var length=0
   while(true){val l=input.readLine().orEmpty();if(l.isEmpty())break
    if(l.startsWith("If-None-Match:",true))validator=l.substringAfter(':').trim()
    if(l.startsWith("Authorization:",true))authorization=l.substringAfter(':').trim()
    if(l.startsWith("Content-Length:",true))length=l.substringAfter(':').trim().toInt()
   }
   val opLookup=path.startsWith("/api/v1/operations/")
   if(opLookup)receiptLookups.add(path.substringAfterLast('/'))
   if(path=="/api/v2/read-receipts"&&request[0]=="POST"){
    val raw=CharArray(length);var offset=0
    while(offset<length){val n=input.read(raw,offset,length-offset);if(n<0)break;offset+=n}
    receiptPosts.add(JSONObject(String(raw,0,offset)))
   }
   val bytes=body[path]?:byteArrayOf(123,125)
   val tag="\""+java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}+"\""
   val code=if(!authorization.startsWith("Bearer "))401 else status[path]?:if(opLookup)404 else if(one304.remove(path)||validator==tag)304 else 200
   val send=if(code==304)byteArrayOf() else if(code==200)bytes else if(opLookup)"""{"code":"NOT_FOUND"}""".toByteArray()else byteArrayOf(123,125)
   val headers="HTTP/1.1 $code Test\r\nContent-Length: ${send.size}\r\nContent-Type: "+(if(path.startsWith("/api/v1/media/"))"image/png"else"application/json")+"\r\nETag: $tag\r\nConnection: close\r\n\r\n"
   log.add(Read(path,code,send.size,request[0]))
   delayMs[path]?.let{Thread.sleep(it)}
   socket.getOutputStream().apply{write(headers.toByteArray(Charsets.US_ASCII));write(send);flush()}
  }}catch(_:java.io.IOException){}}
  fun json(path:String,j:JSONObject){body[path]=j.toString().toByteArray()}
  override fun close(){server.close();loop.join(3000)}
 }
 private fun Http.homeFixture(day:String,entries:JSONArray=JSONArray()):List<String>{
  val routes=listOf("/api/v2/home","/api/v2/events","/api/v2/small-notes?date=$day","/api/v2/daily-moods","/api/v2/questions/today","/api/v2/notifications?scope=unread",CATALOG_MANIFEST)
  json(routes[0],JSONObject().put("today",day).put("entries",entries).put("couple",JSONObject().put("profiles",JSONArray())))
  json(routes[1],JSONObject().put("events",JSONArray().put(JSONObject().put("id","fixture-meeting").put("meeting",true).put("annual",false).put("date",day).put("title","Synthetic meeting"))))
  json(routes[2],JSONObject().put("today",day).put("date",day).put("notes",JSONArray()))
  json(routes[3],emptyMoods(day))
  json(routes[4],JSONObject().put("today",day).put("day",JSONObject().put("id","fixture-q").put("date",day).put("question","Synthetic question").put("answered",JSONArray(listOf(false,false)))))
  json(routes[5],JSONObject().put("unreadCount",0).put("notifications",JSONArray()))
  json(routes[6],emptyCatalog())
  return routes
 }
 private fun bounds(tag:String):String{
  D14UiFixture.instrumentation.waitForIdleSync()
  return Rect().also{checkNotNull(D14UiFixture.find(tag)){tag}.getBoundsInScreen(it)}.toShortString()
 }
 private fun keepFixtureIdentity(){
  DeviceAuthRuntimeProbe.reply={_,_,_->ApiReply(503,JSONObject())}
 }
 private fun emptyCatalog()=JSONObject().put("moods",JSONArray()).put("stickers",JSONArray())
  .put("catalogFormat",1).put("catalogRevision",0).put("stickerMedia",JSONObject())
 private fun emptyMoods(day:String):JSONObject {
  val slots=JSONArray(listOf("peng","ping").map{role->JSONObject().put("role",role).put("date",day)
   .put("id",JSONObject.NULL).put("revision",JSONObject.NULL).put("deletedAt",JSONObject.NULL)})
  val options=JSONArray().put(JSONObject().put("moodKey","happy").put("label","开心").put("emoji","😊"))
  return JSONObject().put("date",day).put("today",day).put("slots",slots).put("options",options).put("dailyMoods",JSONArray())
 }
 @Test fun homeRetriesSecondNotePageAndReadsEachRevealedBody()=runBlocking {
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val engine=LabEngine.get(context,false)
  val day=StoryReadingPolicy.today().toString()
  val suffix=UUID.randomUUID().toString()
  login(engine,device="notes-$suffix",epoch="notes-$suffix")
  fun note(id:String,role:String="ping",text:String=id,truncated:Boolean=false)=JSONObject().put("id",id)
   .put("role",role).put("date",day).put("content",text).put("contentTruncated",truncated).put("revision",1)
  fun page(rows:List<JSONObject>,cursor:String?)=JSONObject().put("today",day).put("date",day)
   .put("notes",JSONArray(rows)).put("nextCursor",cursor?:JSONObject.NULL)
  val first=note("first-note",text="第一页的纸条")
  val second=note("second-note",text="第二页长文预览",truncated=true)
  val full="第二页纸条完整正文"+"记住我们今天一起做的小事。".repeat(12)
  val list="/api/v2/small-notes?date=$day"
  val next="$list&cursor=c2Vjb25k"
  val detail=notePath(second.getString("id"))
  Http().use{fixture->
   fixture.homeFixture(day)
   fixture.json(list,page(listOf(first)+(1..19).map{note("self-$it","peng")},"c2Vjb25k"))
   fixture.json(next,page(listOf(second),null))
   fixture.status[next]=503
   fixture.json(detail,JSONObject(second.toString()).put("content",full).apply{remove("contentTruncated")})
   fixture.json("/api/v2/read-receipts",JSONObject().put("status",200).put("result",JSONObject().put("kind","visible_reads")))
   keepFixtureIdentity()
   try{D14UiFixture.launch().use{scenario->
    val repo=D14UiFixture.navigator(scenario)
    D14UiFixture.waitUntil("first page stays in Home after failed continuation"){repo.homeLoads.notes.value.phase=="FAILED"}
    assertEquals(listOf("first-note"),repo.homeLoads.notes.value.rows.map{it.getString("id")})
    assertTrue(fixture.receiptPosts.isEmpty())
    D14UiFixture.click("home-note-reveal")
    D14UiFixture.node("home-partner-note-first-note")
    fixture.status.remove(next)
    D14UiFixture.click("home-note-read-retry")
    D14UiFixture.waitUntil("second page and full body finish"){repo.homeLoads.notes.value.phase=="READY"}
    Home1037Ui.reveal("home-partner-note-second-note")
    assertTrue(D14UiFixture.visibleText("home-partner-note-second-note").contains(full))
    for(id in listOf("first-note","second-note")){
     Home1037Ui.reveal("home-partner-note-$id")
     D14UiFixture.waitUntil("visible note $id sent independently"){
      fixture.receiptPosts.any{it.getJSONObject("payload").getJSONArray("items").optJSONObject(0)?.optString("contentId")==id}
     }
    }
    assertEquals(1,fixture.log.count{it.path==list&&it.status==200})
    assertEquals(1,fixture.log.count{it.path==detail&&it.status==200})
    D14UiFixture.waitUntil("both read receipts acknowledged"){repo.notifications.pendingCount.value==0}
    assertEquals(2,fixture.receiptPosts.size)
    assertEquals(Screen.HOME,repo.state.value.screen)
    D14UiFixture.screenshot("home-partner-notes")
   }}finally{DeviceAuthRuntimeProbe.reply=null}
  }
 }
 @Test fun visibleStoryBodyAcknowledgesDiaryWithoutOpeningDetail()=runBlocking {
  assertTrue(BuildConfig.LEGACY_FIXTURE_LOGIN)
  val engine=LabEngine.get(context,false)
  val id="visible-diary"
  val ref=JSONObject().put("id","diary-alert").put("revision",2)
  val refs=JSONArray().put(ref)
  val day=StoryReadingPolicy.today().toString()
  val reading=StoryReading(timelineDay=day)
  val text="合成日记正文已经显示，无需打开详情"
  val entry=JSONObject().put("id",id).put("apiVersion",2).put("revision",1).put("orderRevision",0)
   .put("text",text).put("why","").put("date",day).put("time",JSONObject.NULL).put("photos",JSONArray())
   .put("owner_role","ping").put("authorRole","ping")
  val preview=JSONObject(entry.toString()).apply{remove("text");put("textPreview","合成摘要");put("textTruncated",true)}
  val suffix=UUID.randomUUID().toString()
  login(engine,device="visible-$suffix",epoch="visible-$suffix")
  Http().use{fixture->
   fixture.homeFixture(day)
   fixture.json("/api/v2/entries",JSONObject().put("entries",JSONArray().put(preview)))
   fixture.json("/api/v2/entries/$id",JSONObject(entry.toString()).put("activityNotifications",refs))
   fixture.json(storyEntryQuery(reading).path(),JSONObject().put("snapshot","visible")
    .put("nextCursor",JSONObject.NULL).put("entries",JSONArray().put(preview)))
   fixture.json("/api/v2/read-receipts",JSONObject().put("status",200).put("result",JSONObject()
    .put("kind","visible_reads").put("notificationReads",refs)))
   keepFixtureIdentity()
   try{D14UiFixture.launch().use{scenario->
    val repo=D14UiFixture.navigator(scenario)
    D14UiFixture.waitUntil("home ready"){repo.state.value.screen==Screen.HOME&&repo.state.value.phase=="READY"}
    withContext(Dispatchers.Main){repo.go(checkNotNull(repo.state.value.stamp),Screen.STORIES,reading=reading)}
    D14UiFixture.node("story-excerpt-$id")
    D14UiFixture.waitUntil("exact story body is visible"){
     val node=D14UiFixture.find("story-excerpt-$id")
     node?.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
     node?.isVisibleToUser==true&&node.text?.toString()==text
    }
    D14UiFixture.waitUntil("visible diary read was submitted"){
     fixture.receiptPosts.any{it.getJSONObject("payload").getJSONArray("notifications").optJSONObject(0)?.optString("id")=="diary-alert"}
    }
    val payload=fixture.receiptPosts.single().getJSONObject("payload")
    assertEquals(0,payload.getJSONArray("items").length())
    assertEquals(2L,payload.getJSONArray("notifications").getJSONObject(0).getLong("revision"))
    assertEquals(Screen.STORIES,repo.state.value.screen)
   }}finally{DeviceAuthRuntimeProbe.reply=null}
  }
 }
 @Test fun backgroundCatchupSurfacesExpiredSessionInsteadOfSucceeding()=runBlocking {
  assertTrue(BuildConfig.LEGACY_FIXTURE_LOGIN)
  val engine=LabEngine.get(context,false)
  val suffix=UUID.randomUUID().toString()
  login(engine,device="expired-$suffix",epoch="expired-$suffix")
  val stamp=checkNotNull(engine.state.value.stamp)
  Http().use{fixture->
   fixture.status["/api/v2/message-events?once=1"]=401
   val result=runCatching{
    cn.heartdiary.m1.lab.message.MessageNotifications.get(context).catchUp(stamp,"a".repeat(64)){true}
   }
   assertTrue("expired bearer must reach the worker",result.exceptionOrNull() is java.io.IOException)
  }
 }
 @Test fun storyReceiptDoesNotMoveReadingBetweenRetryAndAck()=runBlocking {
  assertTrue(BuildConfig.LEGACY_FIXTURE_LOGIN)
  val engine=LabEngine.get(context,false);val suffix=UUID.randomUUID().toString()
  login(engine,device="receipt-$suffix",epoch="receipt-$suffix")
  val day=StoryReadingPolicy.today().toString()
  val id="resume-geometry"
  val entry=JSONObject().put("id",id).put("revision",1).put("orderRevision",1).put("title","Synthetic long diary").put("text","Synthetic reading line.\n".repeat(36)).put("date",day).put("photos",JSONArray()).put("owner_role","peng")
  Http().use{fixture->
   fixture.homeFixture(day,JSONArray().put(entry))
   fixture.json("/api/v2/entries",JSONObject().put("entries",JSONArray().put(entry)))
   fixture.json("/api/v2/daily-moods?date=$day",emptyMoods(day))
   val row=JSONObject(entry.toString()).put("authorRole","peng").put("time",JSONObject.NULL).put("textPreview",entry.getString("text")).put("textTruncated",false)
   fixture.json(DiaryEntryQuery(date=java.time.LocalDate.parse(day)).path(),JSONObject().put("snapshot","geometry").put("nextCursor",JSONObject.NULL).put("entries",JSONArray().put(row)))
   keepFixtureIdentity()
   try{D14UiFixture.launch().use{s->
    val repo=D14UiFixture.navigator(s)
    D14UiFixture.waitUntil("ready homepage"){repo.state.value.screen==Screen.HOME&&repo.state.value.phase=="READY"}
    val home=checkNotNull(repo.state.value.stamp)
    withContext(Dispatchers.Main){repo.go(home,Screen.STORIES)}
    D14UiFixture.waitUntil("story controls, fixture diary and initial position settled"){repo.state.value.storyAnchor!=null&&D14UiFixture.find("story-day-chooser")!=null&&D14UiFixture.find("stories-list")!=null&&D14UiFixture.find("entry-row-$id")!=null}
    val scrolled=D14UiFixture.instrumentation.uiAutomation.executeShellCommand("input swipe 540 1530 540 1130 260")
    android.os.ParcelFileDescriptor.AutoCloseInputStream(scrolled).use{it.readBytes()}
    D14UiFixture.waitUntil("a nonzero reading offset is saved"){repo.state.value.scroll>0&&D14UiFixture.find("entry-row-$id")!=null}
    var priorOffset=-1;var stableSamples=0
    D14UiFixture.waitUntil("scroll settles before receipt changes"){
     val offset=repo.state.value.scroll
     stableSamples=if(offset==priorOffset)stableSamples+1 else 0
     priorOffset=offset
     stableSamples>=3
    }
    val p=checkNotNull(repo.state.value.stamp)
    val frames=JSONArray()
    fun frame(name:String){
     val page=repo.state.value
     frames.put(JSONObject().put("phase",name).put("dateBounds",bounds("story-day-chooser")).put("listBounds",bounds("stories-list")).put("recordBounds",bounds("entry-row-$id"))
      .put("day",page.reading.timelineDay).put("anchor",page.storyAnchor).put("offset",page.scroll).put("pending",repo.notifications.pendingCount.value))
     D14UiFixture.screenshot("ui-resume-story-$name")
    }
    frame("before")
    fixture.status["/api/v2/read-receipts"]=503
    val note=JSONObject().put("id","note:ping:geometry").put("role","ping").put("revision",1)
    // Only the delivery is injected; other tests exercise actual visibility.
    withContext(Dispatchers.Main+ReadVisibility{true}){repo.notifications.contentVisible(p,"small_note",note)}
    assertEquals(1,repo.notifications.pendingCount.value)
    frame("pending")
    withContext(Dispatchers.Main){repo.notifications.retry(p,automatic=true)}
    frame("retry-failed")
    fixture.json("/api/v2/read-receipts",JSONObject().put("status",200).put("result",JSONObject().put("kind","visible_reads")))
    fixture.status.remove("/api/v2/read-receipts")
    D14UiFixture.waitUntil("same original receipt is acknowledged automatically"){repo.notifications.pendingCount.value==0}
    frame("ack")
    C01Fixture.safe("ui-resume-story.json",JSONObject().put("frames",frames).put("postAttempts",fixture.receiptPosts.size).put("distinctFrozenOperations",fixture.receiptPosts.map{it.getString("operationId")}.distinct().size).put("receiptChecks",fixture.receiptLookups.size))
    assertEquals(1,fixture.receiptPosts.map{it.getString("operationId")}.distinct().size)
    assertTrue(fixture.receiptLookups.all{it==fixture.receiptPosts.first().getString("operationId")})
    val original=frames.getJSONObject(0)
    for(i in 1 until frames.length())for(key in listOf("dateBounds","listBounds","recordBounds","day","anchor","offset"))assertEquals(key,original.opt(key),frames.getJSONObject(i).opt(key))
   }}finally{DeviceAuthRuntimeProbe.reply=null}
  }
 }
 private fun picture(color:Int)=ByteArrayOutputStream().use{out->
  val bitmap=Bitmap.createBitmap(30,20,Bitmap.Config.ARGB_8888);bitmap.eraseColor(color)
  check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));bitmap.recycle();out.toByteArray()
 }
 @Test fun homeDraftAndCardsStayUsableThrough503AndRecoverTogether()=runBlocking {
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val engine=LabEngine.get(context,false);val suffix=UUID.randomUUID().toString()
  login(engine,device="resume-$suffix",epoch="resume-$suffix")
  val repo=DiaryScreenModel(engine);val day=StoryReadingPolicy.today().toString()
  val home="/api/v2/home";val events="/api/v2/events";val notes="/api/v2/small-notes?date=$day"
  try{Http().use{fixture->
   fixture.json(home,JSONObject().put("today",day).put("entries",JSONArray()))
   fixture.json(events,JSONObject().put("events",JSONArray()))
   fixture.json(notes,JSONObject().put("today",day).put("notes",JSONArray()))
   listOf(home,events,notes).forEach{fixture.status[it]=503}
   repo.start(checkNotNull(engine.state.value.stamp))
   val page=checkNotNull(repo.state.value.stamp)
   assertEquals("a failed remote read must not replace the local home editor","READY",repo.state.value.phase)
   val note=repo.notes.state.value
   val edit=checkNotNull(repo.notes.editVisible(page,text="Synthetic draft across resume"))
   repo.notes.persistEdit(page,edit)
   listOf(home,events,notes).forEach{fixture.status.remove(it)}
   repo.refreshHome(page)
   assertEquals("READY",repo.homeLoads.notes.value.phase)
   assertEquals("READY",repo.homeLoads.meeting.value.phase)
   assertNotNull(repo.state.value.panel)
   assertEquals(note.id,repo.notes.state.value.id)
   assertEquals(day,repo.notes.state.value.businessDate)
   assertEquals("Synthetic draft across resume",repo.notes.state.value.text)
   assertNull(repo.notes.state.value.frozen)
  }}finally{repo.close()}
 }
 @Test fun recentHomeEntriesSurviveOfflineAndRefreshAfterTodayChanges()=runBlocking {
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val engine=LabEngine.get(context,false);val suffix=UUID.randomUUID().toString()
  login(engine,device="recent-$suffix",epoch="recent-$suffix")
  val today=StoryReadingPolicy.today()
  val yesterday=today.minusDays(1)
  val historyPath=homeRecentHistoryQuery(today).path()
  fun entry(id:String,date:java.time.LocalDate,revision:Int=1)=JSONObject().put("id",id)
   .put("date",date.toString()).put("time","12:30").put("revision",revision).put("orderRevision",0)
   .put("authorRole",if(id=="today-ping")"ping" else "peng").put("textPreview","Synthetic diary")
   .put("textTruncated",false).put("photos",JSONArray())
  fun rows(repo:DiaryScreenModel):List<JSONObject>{
   val shown=repo.state.value.panel!!.getJSONArray("entries")
   return (0 until shown.length()).map(shown::getJSONObject)
  }
  Http().use{fixture->
   fixture.homeFixture(today.toString())
   val history=(1..3).map{entry("past-$it",yesterday.minusDays((it-1).toLong()))}
   fun home(mode:String,entries:List<JSONObject>,count:Int)=fixture.json(HOME_PATH,
    JSONObject().put("today",today.toString()).put("mode",mode).put("storyCount",count).put("entries",JSONArray(entries)))
   home("recent-days",history.take(1),4)
   fixture.json(historyPath,JSONObject().put("snapshot","archive-1").put("entries",JSONArray(history))
    .put("nextCursor","more.signature"))
   val first=DiaryScreenModel(engine)
   try{
    first.start(checkNotNull(engine.state.value.stamp),restoreDestination=false)
    assertEquals(history.map{it.getString("id")},rows(first).map{it.getString("id")})
    assertFalse(first.state.value.refreshFailed)
   }finally{first.close()}
   val offline=DiaryScreenModel(engine)
   try{
    offline.homeLoads.setOffline(true)
    val before=fixture.log.count{it.path==HOME_PATH||it.path==historyPath}
    offline.start(checkNotNull(engine.state.value.stamp),restoreDestination=false)
    val stamp=checkNotNull(offline.state.value.stamp)
    assertEquals(history.map{it.getString("id")},rows(offline).map{it.getString("id")})
    assertEquals(before,fixture.log.count{it.path==HOME_PATH||it.path==historyPath})
    assertTrue(offline.state.value.refreshFailed)

    val todays=listOf(entry("today-peng",today),entry("today-ping",today))
    home("today",todays,6)
    offline.homeLoads.setOffline(false)
    offline.refreshHome(stamp,cn.heartdiary.m1.lab.ui.HomeTrigger.NETWORK)
    assertEquals(todays.map{it.getString("id")},rows(offline).map{it.getString("id")})
    assertFalse(offline.state.value.refreshFailed)

    home("today",listOf(entry("today-peng",today,2)),5)
    offline.refreshHome(stamp)
    assertEquals(listOf("today-peng"),rows(offline).map{it.getString("id")})
    assertEquals(2,rows(offline).single().getInt("revision"))

    home("recent-days",history.take(1),4)
    offline.refreshHome(stamp)
    assertEquals(history.map{it.getString("id")},rows(offline).map{it.getString("id")})
    assertTrue(fixture.log.none{it.path=="/api/v2/entries"||it.path.startsWith("$historyPath&cursor")})

    fixture.status[historyPath]=503
    offline.refreshHome(stamp)
    assertEquals(history.map{it.getString("id")},rows(offline).map{it.getString("id")})
    for(status in listOf(404,409,412,403,410,426)){
     fixture.status.remove(historyPath)
     offline.refreshHome(stamp)
     assertEquals(history.map{it.getString("id")},rows(offline).map{it.getString("id")})
     fixture.status[historyPath]=status
     offline.refreshHome(stamp)
     assertTrue("$status must remove the retained history",offline.state.value.panel?.optJSONArray("entries")==null)
     assertTrue(offline.state.value.refreshFailed)
    }
   }finally{offline.close()}
   val reopened=DiaryScreenModel(engine)
   try{
    reopened.homeLoads.setOffline(true)
    reopened.start(checkNotNull(engine.state.value.stamp),restoreDestination=false)
    assertTrue("denied history must not return from the cached legacy home response",
     reopened.state.value.panel?.optJSONArray("entries")==null)
   }finally{reopened.close()}
  }
 }
 @Test fun oversizedHomeUsesEveryTodayPageWithoutRequestingHistory()=runBlocking {
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val engine=LabEngine.get(context,false);val suffix=UUID.randomUUID().toString()
  login(engine,device="recent-large-$suffix",epoch="recent-large-$suffix")
  val today=StoryReadingPolicy.today()
  val query=homeRecentTodayQuery(today)
  val cursor="second.signature"
  val rows=(1..27).map{index->JSONObject().put("id","today-$index")
   .put("date",today.toString()).put("time","12:30").put("revision",1).put("orderRevision",0)
   .put("authorRole",if(index%2==0)"peng"else"ping").put("textPreview","Synthetic diary")
   .put("textTruncated",false).put("photos",JSONArray())}
  fun page(entries:List<JSONObject>,next:String?)=JSONObject().put("snapshot","large-home")
   .put("entries",JSONArray(entries)).put("nextCursor",next?:JSONObject.NULL)
  Http().use{fixture->
   fixture.homeFixture(today.toString())
   fixture.json(HOME_PATH,JSONObject().put("today",today.toString()).put("oversize","x".repeat(1_220_000)))
   fixture.json("/api/v2/couple",JSONObject().put("today",today.toString()).put("profiles",JSONArray()))
   fixture.json(query.path(),page(rows.take(24),cursor))
   fixture.json(query.path(cursor),page(rows.drop(24),null))
   fun checkEntries(repo:DiaryScreenModel){
    val shown=repo.state.value.panel!!.getJSONArray("entries")
    assertEquals(rows.map{it.getString("id")},(0 until shown.length()).map{shown.getJSONObject(it).getString("id")})
   }
   val repo=DiaryScreenModel(engine)
   try{
    repo.start(checkNotNull(engine.state.value.stamp),restoreDestination=false)
    checkEntries(repo)
    assertFalse(repo.state.value.refreshFailed)
    assertEquals(listOf(query.path(),query.path(cursor)),fixture.log.map{it.path}.filter{it.startsWith("/api/v3/entries")})
   }finally{repo.close()}
   val offline=DiaryScreenModel(engine)
   try{
    offline.homeLoads.setOffline(true)
    val tracked=setOf(HOME_PATH,"/api/v2/couple",query.path(),query.path(cursor))
    val requests=fixture.log.count{it.path in tracked}
    offline.start(checkNotNull(engine.state.value.stamp),restoreDestination=false)
    checkEntries(offline)
    assertTrue(offline.state.value.refreshFailed)
    assertEquals(requests,fixture.log.count{it.path in tracked})
   }finally{offline.close()}
  }
 }
 @Test fun shanghaiDateKeepsPriorDraftAndLetsUserStartTodayWhileOffline()=runBlocking {
  val engine=LabEngine.get(context,false);val suffix=UUID.randomUUID().toString()
  login(engine,device="date-$suffix",epoch="date-$suffix")
  val today=StoryReadingPolicy.today()
  val yesterday=today.minusDays(1).toString()
  val text="Synthetic note on prior Shanghai day\nSecond line"
  Http().use{fixture->
   fixture.homeFixture(today.toString())
   val repo=DiaryScreenModel(engine)
   val prior=try{
    repo.start(checkNotNull(engine.state.value.stamp))
    val page=checkNotNull(repo.state.value.stamp)
    repo.notes.persistEdit(page,checkNotNull(repo.notes.editVisible(page,text=text)))
    val id=repo.notes.state.value.id
    val key="notes-forms|${page.scope.datasetEpoch}|${page.scope.deviceId}"
    val forms=JSONObject(checkNotNull(engine.readPageCache(page.scope,key)))
    forms.getJSONObject(id).put("businessDate",yesterday)
    assertTrue(engine.writePageCache(page.scope,key,forms.toString()))
    id to key
   }finally{repo.close()}
   fixture.status["/api/v2/small-notes?date=$today"]=503
   fixture.json("/api/v2/home",JSONObject().put("today",yesterday).put("entries",JSONArray()))
   val restored=DiaryScreenModel(engine)
   try{
    restored.start(checkNotNull(engine.state.value.stamp))
    val page=checkNotNull(restored.state.value.stamp)
    val form=restored.notes.state.value
    assertEquals(prior.first,form.id)
    assertEquals(yesterday,form.businessDate)
    assertEquals(text,form.text)
    assertEquals("DAY_CHANGED",form.phase)
    restored.notes.writeHomeToday(page)
    assertEquals(today.toString(),restored.notes.state.value.businessDate)
    assertNotEquals(form.id,restored.notes.state.value.id)
    assertNull(restored.notes.state.value.frozen)
    val old=JSONObject(checkNotNull(engine.readPageCache(page.scope,prior.second))).getJSONObject(form.id)
    assertEquals(yesterday,old.getString("businessDate"))
    assertEquals(text,old.getString("text"))
    assertFalse(fixture.log.any{it.path.startsWith("/api/v2/small-notes")&&it.method!="GET"})
   }finally{restored.close()}
  }
 }
 @Test fun tenActualForegroundReturnsReuseHomeAndRecoverFrom503AndTimeout()=runBlocking {
  assertTrue(BuildConfig.LEGACY_FIXTURE_LOGIN)
  val engine=LabEngine.get(context,false);val suffix=UUID.randomUUID().toString()
  login(engine,device="foreground-$suffix",epoch="foreground-$suffix")
  val day=StoryReadingPolicy.today().toString()
  val text="Synthetic unfinished foreground note"
  Http().use{fixture->
   val routes=fixture.homeFixture(day);val base=routes[0];val events=routes[1];val notes=routes[2]
   keepFixtureIdentity()
   try{D14UiFixture.launch().use{s->
    val repo=D14UiFixture.navigator(s)
    D14UiFixture.waitUntil("initial reads and local editor ready"){repo.state.value.panel!=null&&repo.homeLoads.meeting.value.phase=="READY"&&repo.notes.state.value.id.isNotBlank()&&repo.state.value.catalogPhase=="READY"}
    val p=checkNotNull(repo.state.value.stamp)
    val draftId=repo.notes.state.value.id
    withContext(Dispatchers.Main){val edit=checkNotNull(repo.notes.editVisible(p,text=text));repo.notes.persistEdit(p,edit)}
    val before=routes.associateWith{route->fixture.log.count{it.path==route}}
    repeat(10){
     s.moveToState(Lifecycle.State.CREATED)
     s.moveToState(Lifecycle.State.RESUMED)
     D14UiFixture.waitUntil("home visible after foreground ${it+1}"){D14UiFixture.find("home-screen")!=null&&repo.current(p)}
     assertEquals(draftId,repo.notes.state.value.id)
     assertEquals(text,repo.notes.state.value.text)
     assertNull(D14UiFixture.find("page-refresh-retry"))
    }
    for((route,initial)in before)assertEquals(route,initial,fixture.log.count{it.path==route})
    D14UiFixture.screenshot("ui-resume-home-healthy")
    fixture.status[events]=503
    withContext(Dispatchers.Main){repo.refreshHome(p)}
    assertFalse(repo.homeLoads.refresh.value.sharedFailure)
    assertEquals("fixture-meeting",repo.homeLoads.meeting.value.meeting?.id)
    assertEquals("READY",repo.homeLoads.notes.value.phase)
    listOf(base,notes).forEach{fixture.status[it]=503}
    withContext(Dispatchers.Main){repo.refreshHome(p)}
    D14UiFixture.waitUntil("persistent shared failure appears once",12){D14UiFixture.find("home-connection")!=null}
    assertNotNull(repo.state.value.panel)
    assertEquals("fixture-meeting",repo.homeLoads.meeting.value.meeting?.id)
    assertNull(D14UiFixture.find("home-meeting-retry"));assertNull(D14UiFixture.find("home-notes-retry"))
    assertEquals(text,repo.notes.state.value.text)
    D14UiFixture.screenshot("ui-resume-home-503")
    listOf(base,events,notes).forEach{fixture.status.remove(it)}
    D14UiFixture.waitUntil("home recovers by itself",16){repo.homeLoads.notes.value.phase=="READY"&&repo.homeLoads.meeting.value.phase=="READY"&&!repo.state.value.refreshFailed&&D14UiFixture.find("home-connection")==null}
    D14UiFixture.screenshot("ui-resume-home-recovered")
    fixture.delayMs[events]=1_300
    withContext(Dispatchers.Main){repo.refreshHome(p)}
    fixture.delayMs.clear()
    assertEquals("fixture-meeting",repo.homeLoads.meeting.value.meeting?.id)
    assertEquals(text,repo.notes.state.value.text)
    D14UiFixture.waitUntil("delayed event recovers",18){repo.homeLoads.meeting.value.phase=="READY"}
    assertEquals(day,repo.notes.state.value.businessDate)
    assertNull(repo.notes.state.value.frozen)
    C01Fixture.safe("ui-resume-home.json",JSONObject().put("foregroundReturns",10).put("beforeForeground",JSONObject(before)).put("draftIdPreserved",repo.notes.state.value.id==draftId).put("draftTextPreserved",repo.notes.state.value.text==text).put("sameBusinessDay",repo.notes.state.value.businessDate==day)
     .put("requests",JSONArray(fixture.log.map{JSONObject().put("path",it.path).put("status",it.status).put("bytes",it.sent)})))
   }}finally{DeviceAuthRuntimeProbe.reply=null}
  }
 }
 @Test fun absentCache304RetriesOnceAndSuperseded503CannotReplaceSuccess()=runBlocking {
  val engine=LabEngine.get(context,false);val suffix=UUID.randomUUID().toString()
  login(engine,device="conditional-$suffix",epoch="conditional-$suffix")
  val repo=DiaryScreenModel(engine);val day=StoryReadingPolicy.today().toString()
  try{Http().use{fixture->
   val routes=fixture.homeFixture(day);val base=routes[0];val events=routes[1]
   fixture.one304.add(base)
   repo.start(checkNotNull(engine.state.value.stamp))
   assertEquals(listOf(304,200),fixture.log.filter{it.path==base}.map{it.status})
   val p=checkNotNull(repo.state.value.stamp)
   val held=CompletableDeferred<Unit>()
   val release=CompletableDeferred<Unit>()
   ReferenceReadRuntimeProbe.afterReply={_,kind,status->if(kind=="core:$events"&&status==503){held.complete(Unit);release.await()}}
   fixture.status[events]=503
   coroutineScope{
    val interrupted=launch{repo.refreshHome(p)}
    held.await()
    withContext(Dispatchers.Main){repo.homeLoads.pause()}
    fixture.status.remove(events)
    val replacement=async{repo.refreshHome(p)}
    replacement.await()
    release.complete(Unit)
    interrupted.cancelAndJoin()
   }
   assertEquals("READY",repo.homeLoads.meeting.value.phase)
   assertFalse(repo.homeLoads.refresh.value.sharedFailure)
   assertEquals("fixture-meeting",repo.homeLoads.meeting.value.meeting?.id)
  }}finally{ReferenceReadRuntimeProbe.afterReply=null;repo.close()}
 }
 @Test fun firstHomeReadAndCachedRefreshNeverOverlapLoadingIndicators()=runBlocking {
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val engine=LabEngine.get(context,false)
  val suffix=UUID.randomUUID().toString()
  login(engine,device="progress-$suffix",epoch="progress-$suffix")
  val repo=DiaryScreenModel(engine)
  val day=StoryReadingPolicy.today().toString()
  Http().use { fixture->
   fixture.json("/api/v2/home",JSONObject().put("today",day).put("items",JSONArray()))
   fixture.json("/api/v2/entries",JSONObject().put("entries",JSONArray()))
   var reads=0
   ReferenceReadRuntimeProbe.afterReply={p,kind,_->
    if(kind=="core:/api/v2/home"&&repo.current(p)){
     val s=repo.state.value
     if(reads++==0){
      assertEquals("LOADING",s.phase)
      assertFalse("first load must not also claim to refresh rendered content",s.refreshing)
     }else{
      assertEquals("READY",s.phase)
      assertTrue("cached content should be visible while revalidation is held",s.refreshing)
      assertNotNull(s.panel)
     }
    }
   }
   try{
    repo.start(checkNotNull(engine.state.value.stamp))
    assertEquals("READY",repo.state.value.phase)
    assertFalse(repo.state.value.refreshing)
    for((screen,id) in listOf(Screen.STORIES to null,Screen.OURS to null,Screen.DETAIL to "fixture-detail",Screen.EVENTS to null)){
     val p=checkNotNull(repo.state.value.stamp)
     repo.go(p,screen,id)
     if(screen in listOf(Screen.STORIES,Screen.OURS))repo.go(checkNotNull(repo.state.value.stamp),Screen.HOME)
     else repo.back(checkNotNull(repo.state.value.stamp))
     assertEquals(Screen.HOME,repo.state.value.screen)
     assertEquals("READY",repo.state.value.phase)
     assertFalse(repo.state.value.refreshing)
     repo.resume(checkNotNull(repo.state.value.stamp))
    }
    assertEquals(5,reads)
    assertEquals(5,fixture.log.count{it.path=="/api/v2/home"})
   }finally{ReferenceReadRuntimeProbe.afterReply=null;repo.close()}
  }
 }
 @Test fun diskFirstConditionalHomeAndMediaAcrossRepositories()=runBlocking{
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val engine=LabEngine.get(context,false)
  val suffix=UUID.randomUUID().toString()
  login(engine,device="cache-$suffix",epoch="1047-cache-$suffix")
  val day=StoryReadingPolicy.today().toString()
  val id="fixture-$suffix";val asset="media-$suffix"
  val detail="/api/v2/entries/$id";val thumb="/api/v1/media/$asset/thumb";val original="/api/v1/media/$asset/original"
  val tracked=listOf("/api/v2/home","/api/v2/events","/api/v2/small-notes?date=$day","/api/v2/daily-moods","/api/v2/questions/today","/api/v2/notifications?scope=unread",CATALOG_MANIFEST)
  fun entry(n:Int)=JSONObject().put("id",id).put("revision",n).put("orderRevision",1).put("text","fixture body $n").put("date",day).put("photos",JSONArray())
   fun notes(text:String)=JSONObject().put("today",day).put("notes",JSONArray().put(JSONObject().put("date",day).put("id","note:ping:fixture").put("role","ping").put("content",text).put("contentTruncated",false).put("revision",1)))
  val fixture=Http()
  val repos=mutableListOf<DiaryScreenModel>()
  suspend fun newRepo():DiaryScreenModel=DiaryScreenModel(engine).also{r->repos.add(r);r.start(checkNotNull(engine.state.value.stamp));if(r.state.value.screen!=Screen.HOME)r.go(checkNotNull(r.state.value.stamp),Screen.HOME)}
  suspend fun image(r:DiaryScreenModel,variant:String,read:suspend(LocalOriginal)->Unit={}):LocalOriginal {
   val page=checkNotNull(r.state.value.stamp);val s=page.scope.copy(entityId=asset,draftRevision=1)
   val store=OriginalStore(context,engine.protection){r.current(page)}
   return r.persistentPictures.load(page,s,asset,variant,store,{r.current(page)},CancellationSignal(),showCached=read)
  }
  try{
   fixture.json(tracked[0],JSONObject().put("today",day).put("items",JSONArray()))
   fixture.json(tracked[1],JSONObject().put("events",JSONArray()))
   fixture.json(tracked[2],notes("synthetic note"))
   fixture.json(tracked[3],emptyMoods(day))
   fixture.json(tracked[4],JSONObject().put("today",day).put("day",JSONObject().put("id","test").put("date",day).put("question","fixture question").put("answered",JSONArray(listOf(false,false)))))
   fixture.json(tracked[5],JSONObject().put("unreadCount",3).put("notifications",JSONArray()))
   fixture.json(tracked[6],emptyCatalog())
   fixture.json(detail,entry(1));fixture.body[thumb]=picture(Color.RED);fixture.body[original]=picture(Color.RED)
   val first=newRepo()
   assertEquals("READY",first.state.value.phase)
   val catalog=withTimeout(10_000){first.state.first{it.catalogPhase=="READY"}.catalogs}
   assertNotNull(catalog)
   for(path in tracked)assertEquals(path,1,fixture.log.count{it.path==path})
   assertEquals("READY",first.homeLoads.meeting.value.phase)
   assertEquals("READY",first.questions.home.value.phase)
   assertEquals("READY",first.moods.home.value.phase)
   val p=checkNotNull(first.state.value.stamp)
   first.resume(p);first.resume(p)
   for(path in tracked)assertEquals("same screen does not reload $path",1,fixture.log.count{it.path==path})
   first.go(p,Screen.DETAIL,id);assertEquals("fixture body 1",first.state.value.entry!!.getString("text"))
   val firstThumb=image(first,"thumb");val firstOriginal=image(first,"original")
   assertEquals(1,fixture.log.count{it.path==thumb})
   assertEquals(1,fixture.log.count{it.path==original})
   assertEquals(firstThumb.localId,image(first,"thumb").localId);assertEquals(1,fixture.log.count{it.path==thumb})
   first.close()

   val second=newRepo()
   assertSame(catalog,withTimeout(10_000){second.state.first{it.catalogPhase=="READY"}.catalogs})
   assertEquals("warm catalog makes no request when the page model is recreated",1,fixture.log.count{it.path==CATALOG_MANIFEST})
   second.go(checkNotNull(second.state.value.stamp),Screen.DETAIL,id)
   assertEquals("fixture body 1",second.state.value.entry!!.getString("text"))
   var sawCache=false
   assertEquals(firstThumb.localId,image(second,"thumb"){sawCache=true}.localId);assertTrue(sawCache)
   assertEquals(firstOriginal.localId,image(second,"original").localId)
   for(path in listOf(detail,thumb,original))assertTrue(fixture.log.any{it.path==path&&it.status==304&&it.sent==0})
   second.close()

   fixture.json(detail,entry(2));fixture.body[thumb]=picture(Color.BLUE);fixture.body[original]=picture(Color.BLUE)
   fixture.status[tracked[1]]=503
   fixture.json(tracked[2],notes("new synthetic note"))
   val third=newRepo()
   assertEquals("FAILED",third.homeLoads.meeting.value.phase)
   assertEquals("READY",third.state.value.phase)
   assertEquals("new synthetic note",third.homeLoads.notes.value.rows.first().getString("content"))
   third.go(checkNotNull(third.state.value.stamp),Screen.DETAIL,id)
   assertEquals("fixture body 2",third.state.value.entry!!.getString("text"))
   val blueThumb=image(third,"thumb");val blueOriginal=image(third,"original")
   assertNotEquals(firstThumb.sha256,blueThumb.sha256);assertNotEquals(firstOriginal.sha256,blueOriginal.sha256)
   assertFalse(firstThumb.cipherFile.exists());assertFalse(firstOriginal.cipherFile.exists())
   assertTrue(fixture.log.any{it.path==detail&&it.status==200&&it.sent>0})
   third.close()

   fixture.status[detail]=503;fixture.status[thumb]=503;fixture.status[original]=503
   val offline=newRepo()
   offline.go(checkNotNull(offline.state.value.stamp),Screen.DETAIL,id)
   assertEquals("fixture body 2",offline.state.value.entry!!.getString("text"));assertTrue(offline.state.value.refreshFailed)
   assertEquals(blueThumb.sha256,image(offline,"thumb").sha256)
   assertEquals(blueOriginal.sha256,image(offline,"original").sha256)
   fixture.status[detail]=404
   offline.refreshPage(checkNotNull(offline.state.value.stamp))
   assertEquals("NOT_FOUND",offline.state.value.phase);assertNull(offline.state.value.entry)
   assertNull(offline.privateReads.snapshot(checkNotNull(offline.state.value.stamp),detail))
   offline.close()

   val priorDraft=engine.createDraft(fixtureText)
   login(engine,"ping",device="other-$suffix",epoch="1047-cache-$suffix")
   val other=newRepo()
   fixture.status[detail]=503
   other.go(checkNotNull(other.state.value.stamp),Screen.DETAIL,id)
   assertNull(other.state.value.entry)
   try{image(other,"thumb");fail("the other account must not reuse bytes")}catch(e:MediaHttpException){assertEquals(503,e.status)}
   assertNotNull(engine.db.drafts().get("peng",priorDraft))
   C01Fixture.safe("1047-cache-http.json",JSONObject().put("requests",JSONArray(fixture.log.map{JSONObject().put("path",it.path).put("status",it.status).put("sent",it.sent)})))
  }finally{for(r in repos)r.close();fixture.close()}
 }
}
