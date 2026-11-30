package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.MediaHttp
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Synthetic data preparation through real HTTP APIs; deliberately NOT ordinary UI upload evidence. */
class Layout1026FixturesUiTest {
 @Test fun prepareCoherentLongTextForFinalPreview():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val p=r.state.value.stamp!!;val a=r.engine.pageSession(p.scope);val id="layout26-nine";val read=r.engine.api.call("GET","/api/v2/entries/$id",a.token);assertEquals(200,read.status);val before=read.body;assertEquals("peng",before.getString("owner_role"));assertEquals(9,before.getJSONArray("photos").length())
   val text=listOf("晚风把一天吹慢了。", "早晨先给窗边的绿植浇了水。新长出的叶子还卷着边，阳光落下来时，连杯子旁边的一小块桌面也变得温暖。想起你说过，平常的日子也值得认真留下。", "早餐没有准备得很复杂：烤好的吐司、一碗麦片，还有两杯慢慢冒热气的饮料。我们聊起周末想去的地方，又很自然地把话题绕回了今天。", "出门以后沿着河边走。树叶落得不急，风把水面吹出细细的纹路。走过那段熟悉的小路时，我想，下次还可以带着相机再来一次。", "路边的花店摆了几束淡粉色的花。没有为特别的节日挑选，只是觉得今天看见它们，就会想起家里那个空着的花瓶。", "午后翻了几页书，茶渐渐凉下来。看到有趣的一句，就先记在书签背面，准备等你回来时讲给你听。那一刻觉得，能分享这些小事已经很好。", "傍晚下了一小阵雨，窗上留下轻轻的水痕。我们把灯打开，厨房里是刚煮好的汤的味道。没有赶时间，连收拾餐桌也变成了聊天的一部分。", "后来在阳台站了一会儿，远处的天空从浅蓝慢慢变成暖灰。城市还有声音，家里却很安静。桌上的花、窗边的叶子和一起吃过的饭，好像都在同一个画面里。", "今天没有发生很大的事，但这些片段连在一起，就成了想记住的一天。下次再走那条路，想和你一起把步子放慢一点。").joinToString("\n\n")
   val payload=EntryRepository(r.engine.db,r.engine.protection).fields(before).put("entryId",id).put("text",text).put("photos",before.getJSONArray("photos")).put("expectedOrderRevision",before.getLong("orderRevision"));val command=JSONObject().put("apiVersion",2).put("operationId",UUID.randomUUID()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",before.getLong("revision")).put("payload",payload);assertEquals(200,r.engine.api.call("PUT","/api/v2/entries/$id",a.token,command.toString()).status);val after=r.engine.api.call("GET","/api/v2/entries/$id",a.token);assertEquals(200,after.status);assertEquals(text,after.body.getString("text"));assertEquals(before.getJSONArray("photos").toString(),after.body.getJSONArray("photos").toString());C01Fixture.safe("layout-coherent-text-preparation.json",JSONObject().put("passed",true).put("method","synthetic fixture update through real CAS HTTP, not ordinary UI edit proof").put("id",id).put("paragraphs",9).put("photosUnchanged",true))
  }
 }
 @Test fun prepareNaturalExamplesThroughRealHttp():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   var r=Security1024Ui.login(s,"peng");val e=r.engine;val page=r.state.value.stamp!!;val auth=e.pageSession(page.scope);val http=MediaHttp();val media=JSONArray()
   for(i in 0..8){
    val document="layout26-$i";D13Fixture.control("grant:$document")
    val bytes=C01Fixture.context.contentResolver.openInputStream(KnownImageProvider.uri(document))!!.use{it.readBytes()};val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    val file=C01Fixture.file("layout-natural-upload-$i.png");file.writeBytes(bytes);val asset="layout26-natural-$i"
    val identity=JSONObject().put("deviceId",page.scope.deviceId).put("datasetEpoch",page.scope.datasetEpoch)
    val begin=http.json("/api/v1/uploads",auth.token,JSONObject(identity.toString()).put("assetId",asset).put("sha256",hash).put("bytes",bytes.size).put("mime","image/png"))
    if(begin.getString("state") !in listOf("verified","received","published"))http.put(begin.getString("uploadId"),auth.token,page.scope,file){}
    http.json("/api/v1/uploads/${begin.getString("uploadId")}/complete",auth.token,identity)
    media.put(JSONObject().put("assetId",asset).put("sha256",hash).put("bytes",bytes.size))
   }
   suspend fun get(path:String):JSONObject{val response=e.api.call("GET",path,auth.token);assertEquals(path,200,response.status);return response.body}
   val today=get("/api/v2/couple").getString("today");val month=today.take(7)
   suspend fun diary(id:String,text:String,indices:List<Int>,time:String,sticker:String?=null):JSONObject{
    val path="/api/v2/entries/$id";val prior=e.api.call("GET",path,auth.token)
    if(prior.status==404){val photos=JSONArray(indices.mapIndexed{order,index->JSONObject().put("attachmentId","$id-p$index").put("assetId","layout26-natural-$index").put("sortOrder",order)})
     val payload=JSONObject().put("entryId",id).put("date",today).put("time",time).put("text",text).put("why","").put("mood",JSONObject.NULL).put("moodOptionId",JSONObject.NULL).put("stickerId",sticker?:JSONObject.NULL).put("favorite",false).put("memorial",false).put("photos",photos).put("expectedOrderRevision",0)
     val envelope=JSONObject().put("apiVersion",2).put("operationId",UUID.randomUUID()).put("deviceId",page.scope.deviceId).put("datasetEpoch",page.scope.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",payload)
     assertEquals("synthetic preparation uses real diary command",200,e.api.call("PUT",path,auth.token,envelope.toString()).status)
    }else assertEquals(200,prior.status)
    return get(path)
   }
   val one=diary("layout26-one","今天的早餐多烤了两片吐司，杯子里的热气慢慢散开。这样不着急的早晨，也想和你多过几次。",listOf(2),"12:00")
   val three=diary("layout26-three","沿着河边走了一会儿，树影把小路分成一格一格。我们没有赶着去哪里，只是慢慢聊天，顺手记住这阵秋天的风。",listOf(1,3,8),"12:10")
   val long="晚风把一天吹慢了。\n"+("回家路上，天色一点点暖起来。想起早晨的窗边、桌上的花和一起吃过的饭，原来值得记住的事总藏在平常里。\n\n".repeat(9))+"下次再走这条路，想和你一起把步子放慢一点。"
   val nine=diary("layout26-nine",long,(0..8).toList(),"12:20")
   val catalog=get("/api/v2/catalogs");val options=catalog.getJSONArray("stickers");val sticker=(0 until options.length()).map{options.getJSONObject(it)}.firstOrNull{CatalogRules.enabled(it)&&it.optString("assetId").let{v->v.isNotBlank()&&v!="null"}}
   val pure=sticker?.let{diary("layout26-sticker","",emptyList(),"11:50",it.getString("id"))}
   for(i in 0..8){val expected=media.getJSONObject(i);http.get(expected.getString("assetId"),"original",auth.token){_,etag,count,input->val actual=java.security.MessageDigest.getInstance("SHA-256").digest(input.readBytes()).joinToString(""){"%02x".format(it)};assertEquals(expected.getString("sha256"),actual);assertEquals(actual,etag);assertEquals(expected.getLong("bytes"),count);actual}}
   suspend fun name(role:String,value:String){val current=e.pageSession(r.state.value.stamp!!.scope);val c=e.api.call("GET","/api/v2/couple",current.token);assertEquals(200,c.status);val profiles=c.body.getJSONArray("profiles");val profile=(0 until profiles.length()).map{profiles.getJSONObject(it)}.single{it.getString("role")==role}
    val command=JSONObject().put("operationId",UUID.randomUUID()).put("deviceId",current.account.deviceId).put("datasetEpoch",current.account.datasetEpoch).put("expectedRevision",profile.opt("revision")?:JSONObject.NULL).put("payload",JSONObject().put("name",value).put("avatarAssetId",profile.opt("avatarAssetId")?:JSONObject.NULL))
    assertEquals(200,e.api.call("PUT","/api/v2/profiles/$role",current.token,command.toString()).status)
   }
   name("peng","小夏");r=Security1024Ui.login(s,"ping");name("ping","小禾")
   val result=JSONObject().put("complete",true).put("method","existing HTTP upload, diary and profile endpoints; not UI upload proof").put("month",month).put("date",today).put("one",one.getString("id")).put("three",three.getString("id")).put("nine",nine.getString("id")).put("pureSticker",pure?.getString("id")?:JSONObject.NULL).put("media",media).put("query","晚风把一天吹慢了")
   C01Fixture.safe("layout-natural-preparation.json",result);java.io.File(C01Fixture.context.filesDir,"layout-1026-demo.json").writeText(result.toString())
  }
 }
}
