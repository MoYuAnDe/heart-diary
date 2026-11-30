package cn.heartdiary.m1.lab

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.ui.AppNavigator
import cn.heartdiary.m1.lab.ui.DiaryTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Real Android UI + authenticated HTTP on an emulator-only socket; no personal photos or remote data. */
class AlbumComments1049UiTest {
 private val title="旧照片的首条留言"
 private val id="album1048-fixture-photo"
 private val other="album1049-other-photo"
 private val oldest="00000000-0000-4000-8000-000000000001"
 private val earlier="00000000-0000-4000-8000-000000000002"
 private val first="这张照片记下了我们的那一天"
 private val edited="这张照片记下了那天午后的阳光"
 private val reply="那天的风也很温柔"

 private class Fixture(val photoId:String,val otherId:String,val caption:String,oldest:String,earlier:String):AutoCloseable{
  data class Write(val role:String,val method:String,val path:String,val raw:String)
  val writes=CopyOnWriteArrayList<Write>()
  val rows=linkedMapOf<String,JSONObject>()
  private val acks=mutableMapOf<String,JSONObject>()
  init{
   for((id,time,text)in listOf(Triple(oldest,"2025-07-09T10:00:00Z","第一次来到这里。"),Triple(earlier,"2025-07-09T11:00:00Z","今天的风景很好看。")))
    rows[id]=JSONObject().put("id",id).put("photoId",photoId).put("role","ping").put("content",text)
     .put("createdAt",time).put("updatedAt",time).put("revision",1).put("deletedAt",JSONObject.NULL)
  }
  @Volatile var commentsEnabled=false
  @Volatile var loseOneReply=false
  @Volatile var failCommentReads=false
  private val service=ServerSocket(47831,16,InetAddress.getByName("127.0.0.1"))
  private val image=Bitmap.createBitmap(420,280,Bitmap.Config.ARGB_8888).let{bitmap->
   val c=Canvas(bitmap);val p=Paint(Paint.ANTI_ALIAS_FLAG)
   c.drawColor(Color.rgb(240,223,205))
   p.color=Color.rgb(215,135,126);c.drawCircle(290f,100f,49f,p)
   p.color=Color.rgb(171,191,162);c.drawOval(-76f,158f,281f,388f,p)
   p.color=Color.rgb(119,159,144);c.drawOval(123f,174f,505f,402f,p)
   ByteArrayOutputStream().use{out->check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));bitmap.recycle();out.toByteArray()}
  }
  private val imageTag=MessageDigest.getInstance("SHA-256").digest(image).joinToString(""){"%02x".format(it)}
  private fun denied(code:String)=JSONObject().put("code",code)
  private fun media(id:String=photoId)=JSONObject().put("id",id).put("assetId","photo1048-fixture-asset").put("uploaderRole","peng")
   .put("caption",if(id==photoId)caption else "").put("photoDate","2025-07-10").put("datePrecision","day").put("revision",1)
   .put("hasOriginal",true).put("originalFilename","fixture.png").put("canEdit",false)
  private val listener=thread(isDaemon=true){while(!service.isClosed)try{
   service.accept().use{socket->
    socket.soTimeout=2500
    val reader=socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
    val request=reader.readLine()?.split(' ')?:return@use
    val method=request[0];val path=request[1];var length=0;var role=""
    while(true){val header=reader.readLine().orEmpty();if(header.isEmpty())break
     if(header.startsWith("Content-Length:",true))length=header.substringAfter(':').trim().toInt()
     if(header.startsWith("Authorization:",true))role=when(header.substringAfter(':').trim()){
      "Bearer ${"a".repeat(64)}"->"peng";"Bearer ${"b".repeat(64)}"->"ping";else->""
     }
    }
    val raw=CharArray(length);var pos=0
    while(pos<length){val n=reader.read(raw,pos,length-pos);if(n<0)return@use;pos+=n}
    val text=String(raw).toByteArray(Charsets.ISO_8859_1).toString(Charsets.UTF_8)
    val base="/api/v2/album/$photoId/comments"
    if(role.isNotEmpty()&&path.matches(Regex("/api/v1/media/(?:photo1048-fixture-asset|avatar1048-peng|avatar1048-ping)/(?:thumb|original|preview)"))){
     socket.getOutputStream().apply{
      write("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${image.size}\r\nETag: \"$imageTag\"\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
      write(image);flush()
     }
     return@use
    }
    val (status,body)=when{
     role.isEmpty()->401 to denied("UNAUTHENTICATED")
     path=="/api/v2/album/$photoId"->200 to media()
     path=="/api/v2/album/$otherId"->200 to media(otherId)
     path in listOf("/api/v2/album","/api/v2/album?date=2025-07-10")->200 to JSONObject().put("photos",JSONArray(listOf(media(),media(otherId))))
     path=="/api/v2/home"->200 to JSONObject().put("today","2025-07-10").put("entries",JSONArray()).put("items",JSONArray())
     path=="/api/v2/couple"->200 to JSONObject().put("profiles",JSONArray(listOf(
      JSONObject().put("role","peng").put("name","成员一（测试）").put("avatarAssetId","avatar1048-peng"),
      JSONObject().put("role","ping").put("name","成员二（测试）").put("avatarAssetId","avatar1048-ping"))))
     path==base&&commentsEnabled&&method=="GET"&&failCommentReads->503 to denied("FIXTURE_TEMPORARY_FAILURE")
     path==base&&commentsEnabled&&method=="GET"->200 to JSONObject().put("photoId",photoId)
      .put("comments",JSONArray(rows.values.map{row->JSONObject(row.toString()).put("canEdit",true).put("canDelete",true)}))
     path=="/api/v2/album/$otherId/comments"&&commentsEnabled&&method=="GET"->200 to JSONObject().put("photoId",otherId).put("comments",JSONArray())
      // Intentionally optimistic server flags: the client must also check the authenticated author.
     (path==base||path.startsWith("$base/"))&&commentsEnabled&&method in listOf("POST","PATCH","DELETE")->{
      writes.add(Write(role,method,path,text))
      val wire=JSONObject(text);val operation=wire.getString("operationId");val payload=wire.getJSONObject("payload")
      val comment=if(method=="POST")payload.getString("commentId")else path.substringAfterLast('/')
      if(!wire.getString("deviceId").startsWith("album1048-$role")||wire.getString("datasetEpoch")!="album1048-fixture")403 to denied("DEVICE_MISMATCH")
      else if(acks.containsKey(operation))200 to checkNotNull(acks[operation])
      else if(method!="POST"&&rows[comment]?.optString("role")!=role)403 to denied("FORBIDDEN")
      else if(method!="POST"&&wire.getLong("expectedRevision")!=rows[comment]?.getLong("revision"))409 to denied("REVISION_CONFLICT")
      else {
       val revision=(rows[comment]?.getLong("revision")?:0)+1
       if(method=="DELETE"){check(payload.getString("confirm")=="这个操作无法撤销。");rows.remove(comment)}
       else rows[comment]=JSONObject().put("id",comment).put("photoId",photoId).put("role",role)
        .put("content",payload.getString("content")).put("createdAt","2025-07-10T12:00:00Z")
        .put("updatedAt","2025-07-10T12:00:00Z").put("revision",revision).put("deletedAt",JSONObject.NULL)
       val receipt=JSONObject().put("status",200).put("result",JSONObject().put("kind","album_comment")
        .put("id",comment).put("photoId",photoId).put("revision",revision)).put("replayed",false)
       acks[operation]=receipt
       if(loseOneReply){loseOneReply=false;return@use}
       200 to receipt
      }
     }
     else->404 to denied("NOT_FOUND")
    }
    val bytes=body.toString().toByteArray(Charsets.UTF_8)
    socket.getOutputStream().apply{
     write("HTTP/1.1 $status Test\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
     write(bytes);flush()
    }
   }
  }catch(_:java.io.IOException){}}
  override fun close(){service.close();listener.join(3000)}
 }

 @Test fun albumDetailKeepsLegacyCaptionDraftRetryViewerAndPermissions()=runBlocking {
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val context=C01Fixture.context
  val engine=LabEngine.get(context,false)
  val install=InstallationIdentity(context).installationId
  val suffix=UUID.randomUUID()
  var generation=0L
  suspend fun account(role:String){
   val session=JSONObject().put("role",role).put("state","bound").put("installationId",install)
    .put("bindingGeneration",1).put("deviceId","album1048-$role-$suffix").put("sessionId","album1048-$role")
    .put("datasetEpoch","album1048-fixture").put("authGeneration","auth1048").put("sessionGeneration",++generation)
    .put("token",(if(role=="peng")"a"else "b").repeat(64))
   assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(),install,session))
  }
  Fixture(id,other,title,oldest,earlier).use{server->
   account("peng")
   val observed=AtomicReference<DiaryScreenModel?>()
   D14UiFixture.launch().use{scene->
    scene.onActivity{activity->activity.setContent{DiaryTheme{Surface(Modifier.fillMaxSize().safeDrawingPadding()){
     AppNavigator(engine,{observed.set(it)})
    }}}}
    fun active(role:String):DiaryScreenModel{
     D14UiFixture.waitUntil("navigator for $role"){observed.get()?.state?.value?.let{it.stamp?.scope?.accountKey==role&&it.phase!="LOADING"}==true}
     return checkNotNull(observed.get())
    }
    suspend fun open(role:String,photo:String=id):DiaryScreenModel{
     val r=active(role)
     r.go(checkNotNull(r.state.value.stamp),Screen.ALBUM,push=false)
     D14UiFixture.waitUntil("both actual album rows arrived"){r.state.value.let{it.screen==Screen.ALBUM&&!it.busy&&it.rows.map{row->row.getString("id")}==listOf(id,other)}}
     D14UiFixture.click("album-photo-$photo")
     D14UiFixture.waitUntil("photo detail opened"){r.state.value.let{it.screen==Screen.ALBUM_DETAIL&&it.entry?.optString("id")==photo}}
     return r
    }
    fun status(photo:String,phase:String){
     val tag="album-comments-$phase-$photo"
     assertNotNull(D14UiFixture.node(tag))
    }
    fun reveal(tag:String){
     fun viewport()=Rect().also{D14UiFixture.find("album-detail")?.getBoundsInScreen(it)}
     if(viewport().isEmpty)return
     fun target()=D14UiFixture.find(tag)
     fun visible():Boolean{
      val item=target()?:return false
      val bounds=Rect().also(item::getBoundsInScreen)
      val area=viewport()
      return item.isVisibleToUser&&!bounds.isEmpty&&bounds.top>=area.top&&bounds.bottom<=area.bottom
     }
     if(visible())return
     // A partially composed descendant of a LazyColumn item can refuse SHOW_ON_SCREEN.
     // Use the actual page gesture to move the row into view before clicking it.
     target()?.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
     var attempts=0
     D14UiFixture.waitUntil("album target visibly revealed: $tag",seconds=14){
      if(visible())true else{
       val viewport=viewport()
       if(viewport.isEmpty)return@waitUntil false
       val bounds=Rect().also{target()?.getBoundsInScreen(it)}
       val forward=if(!bounds.isEmpty)bounds.centerY()>=viewport.centerY() else (attempts/4)%2==0
       val top=viewport.top+viewport.height()/4;val bottom=viewport.top+viewport.height()*3/4
       val start=if(forward)bottom else top;val end=if(forward)top else bottom
       val adb="input swipe ${viewport.centerX()} $start ${viewport.centerX()} $end 340"
       android.os.ParcelFileDescriptor.AutoCloseInputStream(D14UiFixture.instrumentation.uiAutomation.executeShellCommand(adb)).use{it.readBytes()}
       D14UiFixture.instrumentation.waitForIdleSync()
       attempts++;false
      }
     }
    }
    fun visible(tag:String,text:String){
     reveal(tag)
     assertEquals(text,D14UiFixture.visibleText(tag))
    }
    fun currentText(node:android.view.accessibility.AccessibilityNodeInfo?):String{
     if(node==null)return ""
     return (listOf(node.text?.toString().orEmpty())+(0 until node.childCount).map{currentText(node.getChild(it))}).joinToString(" ")
    }
    fun click(tag:String){if(tag.startsWith("album-"))reveal(tag);D14UiFixture.click(tag)}
    fun menuAction(commentId:String,action:String){
     click("album-comment-actions-$commentId")
     val item="album-comment-$action-$commentId"
     D14UiFixture.waitUntil("actual $action action is visible in the open comment menu"){
      D14UiFixture.find("album-comment-actions-dialog")!=null&&D14UiFixture.find(item)?.let{it.isVisibleToUser&&it.isEnabled}==true
     }
     // The menu is its own window. Scrolling the album while it opens would dismiss it.
     D14UiFixture.click(item)
    }
    fun hideIme()=FunctionalUi.hideIme(scene)
    fun input(photo:String,content:String){
     reveal("album-comment-text-$photo")
     D14UiFixture.text("album-comment-text-$photo",content)
     val repo=checkNotNull(observed.get())
     val draft=repo.album.comments.forPhoto(checkNotNull(repo.state.value.stamp),photo).view
     D14UiFixture.waitUntil("visible comment draft is saved before sending"){
      draft.value.let{!it.persisting&&it.draft.text==content}
     }
     hideIme()
    }
    fun appear(tag:String,text:String){
     reveal(tag)
     D14UiFixture.node(tag)
     D14UiFixture.waitUntil("visible content of $tag"){D14UiFixture.find(tag)?.text?.toString()==text}
    }
    val home=active("peng")
    if(home.state.value.screen!=Screen.HOME)click("nav-home")
    D14UiFixture.waitUntil("real Home with three tabs"){home.state.value.let{it.screen==Screen.HOME&&it.phase=="READY"}&&D14UiFixture.find("nav-home")?.isSelected==true}
    for(tag in listOf("nav-home","nav-stories","nav-ours"))assertNotNull(D14UiFixture.node(tag))
    D14UiFixture.screenshot("1049-icon-nav")

    val firstPage=open("peng")
    status(id,"unavailable")
    assertNull(D14UiFixture.find("album-caption-$id"))
    assertNull(D14UiFixture.find("album-comment-text-$id"))
    server.commentsEnabled=true
    click("album-comments-refresh-$id")
    appear("album-detail-caption",title)
    appear("album-comment-content-$earlier","今天的风景很好看。")
    click("album-comment-open-$id")
    input(id,first)
    click("album-view-photo")
    D14UiFixture.waitUntil("genuine original viewer opened from the photo detail"){
     firstPage.album.viewer.value?.state?.value?.phase=="ORIGINAL"
    }
    click("album-viewer-close")
    assertEquals(Screen.ALBUM_DETAIL,firstPage.state.value.screen)
    assertTrue(D14UiFixture.visibleText("album-comment-text-$id").contains(first))
    click("album-comment-cancel-$id")
    open("peng",other)
    click("album-comment-open-$other")
    val otherDraft="第二张照片独立的留言草稿"
    input(other,otherDraft)
    click("album-comment-cancel-$other")
    assertEquals("cancelled input makes no write",0,server.writes.size)
    open("peng")
    click("album-comment-open-$id")
    assertTrue(D14UiFixture.visibleText("album-comment-text-$id").contains(first))

    server.loseOneReply=true
    click("album-comment-send-$id")
    assertNotNull(D14UiFixture.node("album-comment-retry-$id"))
    open("peng")
    click("album-comment-retry-$id")
    D14UiFixture.waitUntil("the same frozen command is retried"){server.writes.size==2}
    assertEquals("/api/v2/album/$id/comments",server.writes[0].path)
    assertEquals(server.writes[0].path,server.writes[1].path)
    assertEquals(server.writes[0].raw,server.writes[1].raw)
    val mine=JSONObject(server.writes[0].raw).getJSONObject("payload").getString("commentId")
    visible("album-comment-content-$mine",first)
    open("peng",other)
    click("album-comment-open-$other")
    assertTrue("another photo resumes only its draft",D14UiFixture.visibleText("album-comment-text-$other").contains(otherDraft))
    click("album-comment-cancel-$other")

    open("peng")
    visible("album-detail-caption",title)
    visible("album-comment-content-$oldest","第一次来到这里。")
    visible("album-comment-content-$mine",first)
    D14UiFixture.screenshot("1049-album-inline")

    menuAction(mine,"edit")
    assertNotNull(D14UiFixture.node("album-comment-editor-$id-dialog"))
    assertTrue(D14UiFixture.visibleText("album-comment-text-$id").contains(first))
    D14UiFixture.screenshot("1049-album-edit")
    D14UiFixture.text("album-comment-text-$id",edited)
    D14UiFixture.waitUntil("edited text is rendered in the actual panel"){
     currentText(D14UiFixture.find("album-comment-text-$id")).contains(edited)
    }
    click("album-comment-save-$id")
    D14UiFixture.waitUntil("acknowledged edit closes the panel"){
     D14UiFixture.find("album-comment-editor-$id-dialog")==null&&server.writes.size==3
    }
    appear("album-comment-content-$mine",edited)
    assertEquals("PATCH",server.writes[2].method)
    assertEquals(Screen.ALBUM_DETAIL,firstPage.state.value.screen)
    D14UiFixture.screenshot("1049-album-saved")

    account("ping")
    open("ping")
    visible("album-comment-content-$mine",edited)
    assertNull("partner cannot manage the author's row",D14UiFixture.find("album-comment-actions-$mine"))
    click("album-comment-open-$id")
    input(id,reply)
    click("album-comment-send-$id")
    D14UiFixture.waitUntil("partner reply sent"){server.writes.size==4}
    val theirs=JSONObject(server.writes[3].raw).getJSONObject("payload").getString("commentId")
    visible("album-comment-content-$theirs",reply)
    account("peng")
    val ownPage=open("peng")
    visible("album-comment-content-$theirs",reply)
    assertNull(D14UiFixture.find("album-comment-actions-$theirs"))
    menuAction(mine,"delete")
    assertNotNull(D14UiFixture.node("album-comment-delete-$id-dialog"))
    assertEquals("confirmation required",4,server.writes.size)
    server.failCommentReads=true
    D14UiFixture.click("album-comment-delete-confirm-$id")
    D14UiFixture.waitUntil("confirmed deletion reached the endpoint"){server.writes.size==5}
    assertEquals("DELETE",server.writes[4].method)
    status(id,"failed")
    assertNull("failed reread cannot resurrect a confirmed deletion",D14UiFixture.find("album-comment-content-$mine"))
    open("peng")
    status(id,"failed")
    assertNull(D14UiFixture.find("album-comment-content-$mine"))
    server.failCommentReads=false
    account("ping")
    open("ping")
    visible("album-comment-content-$theirs",reply)
    assertNull(D14UiFixture.find("album-comment-content-$mine"))
    appear("album-detail-caption",title)
    assertEquals("fixture caption is still stored unchanged",title,ownPage.state.value.entry?.optString("caption"))
    assertNull(D14UiFixture.find("album-caption-$id"))
   }
  }
 }
}
