package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private fun entry(owner:String="peng",revision:Long=4,order:Long=2)=JSONObject().put("apiVersion",2).put("id","entry-a").put("revision",revision).put("orderRevision",order).put("owner_role",owner)
 .put("text","synthetic complete entry").put("why","synthetic reason").put("photos",JSONArray()).put("favorite",false).put("date","2026-11-18")
private class CardFixture {
 val p=PageStamp();var active=p;var row=entry();var page=HostPage(rows=listOf(row))
 val pageAccess=PageAccess({it==active},{page},{page=it})
 val data=HostData();val reads=DiaryReadRepository()
 var remote=entry();var status=200;var beforeReply:(()->Unit)?=null
 val entries=ReadingEntryAccess(pageAccess,{_,id->row.takeIf{it.optString("id")==id}},{_,_->beforeReply?.invoke();ApiReply(status,remote)},{j,id->check(j.getString("id")==id&&j.getLong("revision")>0)})
 var refreshes=0
 val favorites=EntryFavoritesRepository(data,pageAccess,reads,{emptyList()},{},{refreshes++})
}
suspend fun readingCardTests() {
 var passed=0
 suspend fun test(name:String,body:suspend()->Unit){body();passed++;println("PASS $name")}
 test("reading action fetches complete matching v2 body"){
  val f=CardFixture();val preview=JSONObject(f.row.toString()).also{it.remove("text");it.remove("why");it.put("textPreview","short")}
  check(f.entries.read(f.p,preview).getString("text")=="synthetic complete entry")
 }
 test("changed revision order author or missing full body blocks action"){
  for(change in listOf<(JSONObject)->Unit>({it.put("revision",5)},{it.put("orderRevision",3)},{it.put("owner_role","ping")},{it.remove("text")},{it.remove("why")},{it.put("apiVersion",3)})){
   val f=CardFixture();change(f.remote);check(runCatching{f.entries.read(f.p,f.row)}.isFailure)
  }
 }
 test("author action rejects partner before requesting"){
  val f=CardFixture();f.row=entry("ping");var requests=0;f.beforeReply={requests++};check(runCatching{f.entries.read(f.p,f.row,true)}.isFailure&&requests==0)
 }
 test("read reply after account nonce or list revision switch is discarded"){
  for(change in listOf<(CardFixture)->Unit>({it.active=it.p.copy(nonce="later")},{it.active=it.p.copy(scope=it.p.scope.copy(accountKey="ping"))},{it.row=entry(revision=5)})){
   val f=CardFixture();f.beforeReply={change(f)};check(runCatching{f.entries.read(f.p,f.row)}.isFailure)
  }
 }
 test("forbidden full read never enables a card action"){
  val f=CardFixture();f.status=403;check(runCatching{f.entries.read(f.p,f.row)}.isFailure)
 }
 test("favorite keeps favorite-only envelope and verifies full-body ACK"){
  val f=CardFixture();var body:String?=null
  f.data.api.handler={r->if(r.method=="GET")ApiReply(404,JSONObject())else{
   body=r.body;ApiReply(200,JSONObject().put("status",200).put("result",JSONObject().put("id","entry-a").put("revision",5).put("orderRevision",3).put("deleted",false)))
  }}
  val full=f.entries.read(f.p,f.row);f.favorites.toggleReading(f.p,full){f.entries.current(f.p,f.row)}
  val payload=JSONObject(checkNotNull(body)).getJSONObject("payload")
  check(payload.keys().asSequence().toSet()==setOf("entryId","favorite","expectedOrderRevision")&&payload.getBoolean("favorite"))
  check(f.data.favoriteAcks==listOf("entry-a")&&f.reads.invalidated==listOf("entry-a")&&f.refreshes==1)
  check(f.page.notice.isBlank())
 }
 test("favorite permission rejection preserves sibling reading page"){
  val f=CardFixture();f.data.api.handler={if(it.method=="GET")ApiReply(404,JSONObject())else ApiReply(403,JSONObject())}
  f.favorites.toggleReading(f.p,entry()){true}
  check(f.page.phase=="READY"&&f.page.rows.size==1&&f.data.favoriteAcks.isEmpty()&&f.page.notice.contains("无法收藏"))
 }
 test("stale card while operation lookup is in flight does not send PATCH"){
  val f=CardFixture();f.data.api.handler={f.row=entry(revision=5);ApiReply(404,JSONObject())}
  val shown=entry();f.favorites.toggleReading(f.p,shown){f.entries.current(f.p,shown)}
  check(f.data.api.calls.none{it.method=="PATCH"}&&f.data.favoriteAcks.isEmpty())
 }
 test("wrong favorite receipt does not ACK or overwrite list"){
  val f=CardFixture();f.data.api.handler={if(it.method=="GET")ApiReply(404,JSONObject())else ApiReply(200,JSONObject().put("status",200).put("result",JSONObject().put("id","entry-b").put("revision",5).put("orderRevision",3).put("deleted",false)))}
  f.favorites.toggleReading(f.p,entry()){true};check(f.data.favoriteAcks.isEmpty()&&f.refreshes==0&&f.page.rows.size==1&&f.page.notice.contains("尚未确认"))
 }
 test("display reuses the full-version cache while explicit actions always revalidate"){
  val f=CardFixture();var requests=0;f.beforeReply={requests++}
  f.entries.display(f.p,f.row);f.entries.display(f.p,f.row);check(requests==1)
  f.entries.read(f.p,f.row);check(requests==2)
  f.entries.clear();f.entries.display(f.p,f.row);check(requests==3)
 }
 test("explicit private-read denial withdraws the cached card until a new successful read"){
  val f=CardFixture();f.entries.display(f.p,f.row);f.status=403
  check(runCatching{f.entries.read(f.p,f.row)}.isFailure&&f.entries.unavailable(f.p,f.row))
  check(!f.entries.validatePhotos(f.p,f.row,entryBinding(f.row)))
  f.status=200;f.entries.read(f.p,f.row);check(!f.entries.unavailable(f.p,f.row))
 }
 test("viewer validates the complete ordered set and exact selected attachment"){
  val full=entry();val photos=JSONArray();repeat(9){photos.put(JSONObject().put("attachmentId","attach-$it").put("assetId","asset-$it").put("sortOrder",it))};full.put("photos",photos)
  val set=readingPhotoSet(full,"attach-7");check(set.photos.size==9&&set.selectedIndex==7&&set.photos[7].assetId=="asset-7")
  check(runCatching{readingPhotoSet(full,"another-entry-attachment")}.isFailure)
  photos.getJSONObject(8).put("assetId","asset-0");check(runCatching{readingPhotoSet(full,"attach-7")}.isFailure)
  photos.getJSONObject(8).put("assetId","asset-8").put("sortOrder",3);check(runCatching{readingPhotoSet(full,"attach-7")}.isFailure)
 }
 test("viewer never treats a preview as the complete photo collection"){
  val preview=entry().put("photos",JSONArray().put(JSONObject().put("attachmentId","a").put("assetId","b").put("sortOrder",0))).also{it.remove("text");it.put("textPreview","short")}
  check(runCatching{readingPhotoSet(preview,"a")}.isFailure)
 }
 test("viewer binding is invalidated by changed order or permission"){
  val f=CardFixture();val binding=entryBinding(f.row);f.remote.put("orderRevision",3)
  check(!f.entries.validatePhotos(f.p,f.row,binding));f.remote=entry();f.status=404;check(!f.entries.validatePhotos(f.p,f.row,binding))
 }
 test("photo grids retain every image with one two or three columns"){
  check(readingPhotoRows(1).map{it.toList()}==listOf(listOf(0)))
  check(readingPhotoRows(2).map{it.toList()}==listOf(listOf(0,1)))
  check(readingPhotoRows(9).map{it.toList()}==listOf(listOf(0,1,2),listOf(3,4,5),listOf(6,7,8)))
  check(readingPhotoRows(4).map{it.toList()}==listOf(listOf(0,1,2),listOf(3)))
 }
 test("frozen favorite retry rejection on a reading page preserves its sibling cards"){
  val f=CardFixture();val envelope=JSONObject().put("operationId","pending-op").put("deviceId",f.p.scope.deviceId).put("datasetEpoch",f.p.scope.datasetEpoch).put("expectedRevision",4)
   .put("payload",JSONObject().put("entryId","entry-a").put("favorite",true).put("expectedOrderRevision",2)).toString()
  val command=PageCommand(f.p,"entry-a","PATCH","/api/v2/entries/entry-a/favorite",envelope)
  f.data.api.handler={if(it.method=="GET")ApiReply(404,JSONObject())else ApiReply(403,JSONObject())}
  f.favorites.execute(f.p,command);check(f.page.phase=="READY"&&f.page.rows.size==1&&f.page.notice.contains("无法收藏"))
 }
 println("Reading cards: $passed cases passed using production ReadingEntryAccess and EntryFavoritesRepository")
}
