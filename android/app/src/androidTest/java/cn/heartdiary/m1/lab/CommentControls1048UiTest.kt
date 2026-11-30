package cn.heartdiary.m1.lab

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.KeyEvent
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
import cn.heartdiary.m1.lab.ui.ThumbnailRuntimeProbe
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Actual Android controls against an instrumentation-only loopback fixture. No shared records are written. */
class CommentControls1048UiTest {
 @Test fun ownActionsConfirmDeletionAndBothPickersUseThreeColumns()=runBlocking {
  assertEquals("http://127.0.0.1:47831",BuildConfig.API_BASE)
  val context=C01Fixture.context
  val engine=LabEngine.get(context,false)
  val installation=InstallationIdentity(context).installationId
  val seed=UUID.randomUUID().toString()
  val id="comment-controls-$seed"
  val own="my-$seed";val peer="peer-$seed"
  val displayed=ConcurrentHashMap.newKeySet<String>()
  val token="f".repeat(64)
  val date="2026-11-10"
  val entry=JSONObject().put("id",id).put("owner_role","peng").put("apiVersion",2).put("text","1048 留言界面合成日记")
   .put("date",date).put("revision",1).put("orderRevision",1).put("favorite",false).put("photos",JSONArray())
  fun row(comment:String,role:String,body:String)=JSONObject().put("id",comment).put("entryId",id).put("role",role)
   .put("content",body).put("createdAt","2026-11-10T04:00:00Z").put("revision",1).put("canEdit",role=="peng").put("canDelete",role=="peng")
   .put("deletedAt",JSONObject.NULL).put("stickerId",JSONObject.NULL).put("moodOptionId",JSONObject.NULL)
  val mine=row(own,"peng","这条是我之前写的留言。")
  val savedMine=AtomicReference(mine)
  val editRequests=CopyOnWriteArrayList<String>()
  val other=row(peer,"ping","这条是对方的留言。")
  val moodLabels=listOf("放松","很开心","平静安稳","今天特别想你")
  val catalog=JSONObject().put("moods",JSONArray(moodLabels.mapIndexed{i,label->JSONObject().put("id","m$i").put("label",label).put("enabled",true)}))
   .put("stickers",JSONArray((0..3).map{i->JSONObject().put("id","s$i").put("assetId","image-$i-$seed").put("label",listOf("小星星","拥抱","向日葵","蛋糕")[i]).put("enabled",true).put("state","ready")}))
  val dateString=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
  val textFixtures=mapOf(
   "/api/v2/home" to JSONObject().put("today",dateString).put("entries",JSONArray()),
   "/api/v2/events" to JSONObject().put("events",JSONArray()),
   "/api/v2/daily-moods" to JSONObject().put("date",dateString).put("today",dateString).put("slots",JSONArray()),
   "/api/v2/catalogs" to catalog,
   "/api/v2/entries/$id" to entry,
   "/api/v2/entries/$id/comments" to JSONObject().put("entryId",id).put("comments",JSONArray(listOf(mine,other))),
   "/api/v2/entry-comments/$own" to mine,
   "/api/v2/entry-comments/$peer" to other,
  )
  val pictures=(0..3).associate {i->
   val (w,h)=listOf(120 to 66,64 to 128,26 to 26,110 to 110)[i]
   val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
   bitmap.eraseColor(listOf(Color.MAGENTA,Color.BLUE,Color.RED,Color.GREEN)[i])
   val bytes=ByteArrayOutputStream().use{out->check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));out.toByteArray()}
   bitmap.recycle();"/api/v1/media/image-$i-$seed/thumb" to bytes
  }
  ServerSocket(47831,16,InetAddress.getByName("127.0.0.1")).use { server ->
   val serve=thread(isDaemon=true){while(!server.isClosed)try{server.accept().use{socket->
    socket.soTimeout=2000
    val input=socket.getInputStream().buffered()
    fun line()=ByteArrayOutputStream().use { out ->
     var c=input.read()
     while(c!=-1&&c!=10){if(c!=13)out.write(c);c=input.read()}
     out.toString("US-ASCII")
    }
    val request=line().split(' ')
    var length=0
    while(true){val header=line();if(header.isEmpty())break
     if(header.startsWith("Content-Length:",ignoreCase=true))length=header.substringAfter(':').trim().toInt()}
    val path=request.getOrNull(1).orEmpty();val picture=pictures[path]
    var status=if(request.firstOrNull()=="GET")200 else 503
    val data=when{
     request.firstOrNull()=="PUT"&&path=="/api/v2/entry-comments/$own"->{
      val body=input.readNBytes(length).toString(Charsets.UTF_8);editRequests.add(body)
      if(editRequests.size==1)JSONObject().put("code","TRANSACTION_ABORTED")
      else{
       val submitted=JSONObject(body).getJSONObject("payload")
       savedMine.set(JSONObject(mine.toString()).put("content",submitted.getString("content")).put("revision",2))
       status=200
       JSONObject().put("status",200).put("result",JSONObject().put("kind","entry_comment").put("id",own).put("entryId",id).put("revision",2))
      }
     }
     path=="/api/v2/entries/$id/comments"->JSONObject().put("entryId",id).put("comments",JSONArray(listOf(savedMine.get(),other)))
     path=="/api/v2/entry-comments/$own"->savedMine.get()
     else->textFixtures[path]
    }
    val bytes=picture?:data?.toString()?.toByteArray()?:"{}".toByteArray()
    val type=if(picture!=null)"image/png" else "application/json"
    val tag=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    socket.getOutputStream().apply{write("HTTP/1.1 $status Fixture\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nETag: \"$tag\"\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII));write(bytes);flush()}
   }}catch(_:java.io.IOException){}}
   try {
    ThumbnailRuntimeProbe.observer={_,asset,phase,_,_,_->if(phase=="published")displayed.add(asset)}
    val body=JSONObject().put("role","peng").put("state","bound").put("installationId",installation)
     .put("bindingGeneration",1).put("deviceId","device-$seed").put("sessionId","session-$seed")
     .put("datasetEpoch","comment-controls-$seed").put("authGeneration","auth-$seed").put("sessionGeneration",1).put("token",token)
    assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(),installation,body))
    val observed=AtomicReference<DiaryScreenModel?>()
    D14UiFixture.launch().use { scene ->
     scene.onActivity { a -> a.setContent { DiaryTheme { Surface(Modifier.fillMaxSize().safeDrawingPadding()) { AppNavigator(engine,{observed.set(it)}) } } } }
     D14UiFixture.waitUntil("fixture navigator") { observed.get()?.state?.value?.let{it.stamp!=null&&it.phase!="LOADING"}==true }
     val repo=checkNotNull(observed.get())
     repo.go(checkNotNull(repo.state.value.stamp),Screen.DETAIL,id)
     D14UiFixture.waitUntil("detail comments loaded"){repo.state.value.phase=="READY"&&repo.comments.detail.value.phase=="READY"}
     D14UiFixture.node("comment-row-$peer").performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
     assertNull("partner must not have an action menu",D14UiFixture.find("comment-actions-$peer"))
     D14UiFixture.click("comment-actions-$own")
     D14UiFixture.waitUntil("both owner menu actions visible"){D14UiFixture.find("comment-edit-$own")!=null&&D14UiFixture.find("comment-delete-$own")!=null}
     D14UiFixture.screenshot("1048-comment-actions")
     D14UiFixture.click("comment-edit-$own")
     val detailNonce=repo.state.value.stamp!!.nonce
     D14UiFixture.node("comment-edit-panel")
     assertEquals(Screen.DETAIL,repo.state.value.screen)
     assertEquals(mine.getString("content"),repo.comments.state.value.text)
     assertNull(D14UiFixture.find("comment-parent-status"))
     assertNull(D14UiFixture.find("comment-delete"))
     val change="这条留言在原位置修改，取消后仍是本机草稿。"
     D14UiFixture.text("comment-text",change)
     D14UiFixture.waitUntil("edited draft is durable"){repo.comments.state.value.text==change&&!repo.comments.state.value.pending}
     D14UiFixture.click("comment-done")
     D14UiFixture.waitUntil("cancelling closes the edit panel"){D14UiFixture.find("comment-edit-panel")==null}
     assertTrue(editRequests.isEmpty())
     assertEquals(mine.getString("content"),repo.comments.detail.value.rows.first{it.optString("id")==own}.getString("content"))
     D14UiFixture.click("comment-actions-$own");D14UiFixture.click("comment-edit-$own")
     D14UiFixture.node("comment-edit-panel")
     assertEquals(change,repo.comments.state.value.text)
     D14UiFixture.screenshot("1049-diary-edit")
     D14UiFixture.click("comment-save")
     D14UiFixture.waitUntil("unconfirmed save keeps the edit open"){repo.comments.state.value.phase=="PENDING"}
     assertNotNull(D14UiFixture.find("comment-edit-panel"))
     assertEquals(change,repo.comments.state.value.text)
     D14UiFixture.click("comment-save")
     D14UiFixture.waitUntil("the same diary shows the acknowledged edit"){
      D14UiFixture.find("comment-edit-panel")==null&&repo.comments.detail.value.rows.any{it.optString("id")==own&&it.optString("content")==change}
     }
     assertEquals(listOf(editRequests.first(),editRequests.first()),editRequests.toList())
     assertEquals(detailNonce,repo.state.value.stamp!!.nonce)
     D14UiFixture.click("comment-actions-$own");D14UiFixture.click("comment-delete-$own")
     D14UiFixture.node("comment-delete-confirm")
     D14UiFixture.screenshot("1048-comment-delete-confirmation")
     D14UiFixture.instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
     D14UiFixture.waitUntil("cancel dismisses confirmation without deleting"){D14UiFixture.find("comment-delete-confirm")==null}
     D14UiFixture.waitUntil("inline composer restored"){repo.state.value.screen==Screen.DETAIL&&repo.comments.detail.value.draftPhase=="READY"}
     assertTrue(repo.comments.detail.value.rows.any{it.optString("id")==own})
     fun bounds(tag:String)=Rect().also{D14UiFixture.node(tag).getBoundsInScreen(it)}
     fun grid(kind:String,ids:List<String>){
      D14UiFixture.node("comment-$kind-${ids.last()}")
      D14UiFixture.instrumentation.waitForIdleSync()
      Thread.sleep(350) // Measure the settled dialog, not its entering animation.
      val (a,b,c,d)=ids.map{bounds("comment-$kind-$it")}
      assertTrue("three cells on the first row: $a, $b, $c; next row: $d",kotlin.math.abs(a.top-b.top)<=1&&kotlin.math.abs(b.top-c.top)<=1&&d.top>a.bottom)
      assertTrue(a.right<=b.left&&b.right<=c.left&&a.left==d.left)
      assertTrue(kotlin.math.abs(a.width()-b.width())<=1&&kotlin.math.abs(b.width()-c.width())<=1)
      assertEquals(a.height(),b.height());assertEquals(b.height(),c.height());assertEquals(c.height(),d.height())
      assertTrue(a.height()>=48*context.resources.displayMetrics.density-1)
     }
     D14UiFixture.click("detail-comment-sticker")
     D14UiFixture.waitUntil("picker loaded the options on demand"){repo.state.value.catalogs!=null}
     D14UiFixture.waitUntil("all four actual sticker images are displayed"){(0..3).all{"image-$it-$seed" in displayed}}
     D14UiFixture.screenshot("1048-comment-sticker-grid")
     grid("sticker",listOf("s0","s1","s2","s3"))
     D14UiFixture.click("comment-sticker-s0")
     D14UiFixture.waitUntil("sticker selection stored"){repo.comments.state.value.stickerId=="s0"&&!repo.comments.state.value.pending}
     D14UiFixture.click("detail-comment-mood")
     grid("mood",listOf("m0","m1","m2","m3"))
     assertTrue(D14UiFixture.visibleText("comment-mood-m3").contains(moodLabels.last()))
     D14UiFixture.click("comment-mood-m3")
     D14UiFixture.waitUntil("mood selection stored"){repo.comments.state.value.moodOptionId=="m3"&&!repo.comments.state.value.pending}
     D14UiFixture.click("detail-comment-mood")
     D14UiFixture.node("comment-mood-m3")
     D14UiFixture.screenshot("1048-comment-mood-grid")
     val choice=D14UiFixture.node("comment-mood-m3")
     assertTrue("selected state exposed to accessibility",choice.isSelected||choice.isChecked)
    }
   }finally{ThumbnailRuntimeProbe.observer=null;server.close();serve.join(2000)}
  }
 }
}
