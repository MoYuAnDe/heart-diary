package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import cn.heartdiary.m1.lab.ui.ThumbnailRuntimeProbe

class D14TwoEntryTest {
 private val marker get()="synthetic "+androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("chainId")
 private suspend fun thumbnailWireProof(a:String,b:String,filter:String){
  val events=java.util.Collections.synchronizedList(mutableListOf<JSONObject>());val fail=AtomicBoolean(true);val hold=AtomicBoolean(false);val entered=CompletableDeferred<Unit>();val done=CompletableDeferred<Unit>();val release=CountDownLatch(1);val heldPage=AtomicReference<String?>(null);val changedAt=AtomicLong();val finishedAt=AtomicLong()
  try{D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("thumbnail setup"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.DETAIL,b);D14UiFixture.waitUntil("thumbnail setup detail"){r.state.value.phase=="READY"}
   val account=r.engine.db.sessions().account("peng")!!;val targetAsset=r.engine.api.call("GET","/api/v2/entries/$a",r.engine.sessions.token(account)).body.getJSONArray("photos").getJSONObject(0).getString("assetId")
   ThumbnailRuntimeProbe.observer={i,asset,phase,mime,etag,bytes->if(i?.entryId==a&&asset==targetAsset){events.add(JSONObject().put("entry",a).put("page",i.page).put("asset",asset).put("phase",phase).put("mime",mime).put("etag",etag).put("bytes",bytes));if(phase=="headers"){if(fail.getAndSet(false))throw java.io.IOException("SYNTHETIC_THUMB_RESPONSE_READ_FAILURE");if(hold.getAndSet(false)){heldPage.set(i.page);entered.complete(Unit);check(release.await(20,TimeUnit.SECONDS)){"BOUNDED_THUMB_HEADER_BARRIER"}}};if(phase=="finished"&&i.page==heldPage.get()){finishedAt.set(System.nanoTime());done.complete(Unit)}}}
   r.go(r.state.value.stamp!!,Screen.STORIES,filter=filter);D14UiFixture.node("thumbnail-retry-$a");D14UiFixture.screenshot("thumbnail-failed");D14PhysicalInput.tap(s,"thumbnail-retry-$a");D14UiFixture.node("thumbnail-ready-$a");D14UiFixture.screenshot("thumbnail-retry")
   hold.set(true);r.go(r.state.value.stamp!!,Screen.DETAIL,b);D14UiFixture.waitUntil("thumbnail ready to hold"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.STORIES,filter=filter);withTimeout(20000){entered.await()};r.go(r.state.value.stamp!!,Screen.DETAIL,b);D14UiFixture.waitUntil("thumbnail changed route"){r.state.value.phase=="READY"&&r.state.value.id==b};changedAt.set(System.nanoTime());release.countDown();withTimeout(20000){done.await()};assertTrue(finishedAt.get()>=changedAt.get());assertEquals(b,r.state.value.id);assertTrue(events.none{it.optString("page")==heldPage.get()&&it.getString("phase")=="published"});assertTrue(events.count{it.getString("phase")=="headers"}>=3);D14UiFixture.screenshot("thumbnail-late-B")
   C01Fixture.safe("d14-thumbnail-http.json",JSONObject().put("actualThumbResponses",events.count{it.getString("phase")=="headers"}).put("responseFailureThenPhysicalRetry",true).put("lateHttpBodyAfterRouteChangeRejected",true).put("events",JSONArray(events.toList())));ThumbnailRuntimeProbe.observer=null;r.go(r.state.value.stamp!!,Screen.STORIES,filter=filter);D14UiFixture.waitUntil("thumbnail proof returned to stories"){r.state.value.phase=="READY"}
  }}finally{release.countDown();ThumbnailRuntimeProbe.observer=null}
 }
 private suspend fun remotePhotos(e:LabEngine,source:JSONObject,indices:List<Int>,label:String):String {
  val a=e.db.sessions().account("peng")!!;val id=UUID.randomUUID().toString();val photos=JSONArray()
  for((position,i)in indices.withIndex())photos.put(JSONObject().put("attachmentId",UUID.randomUUID()).put("assetId",source.getJSONArray("photos").getJSONObject(i).getString("assetId")).put("sortOrder",position))
  val payload=D13Fixture.fields(label).put("entryId",id).put("photos",photos).put("expectedOrderRevision",0)
  val wire=JSONObject().put("apiVersion",2).put("operationId",UUID.randomUUID()).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",payload)
  assertEquals(200,e.api.call("PUT","/api/v2/entries/$id",e.sessions.token(a),wire.toString()).status);assertNull(e.db.drafts().get("peng",id));return id
 }
 @Test fun twoDistinctRemoteEntriesUseListAndExcludeLateDecodedPictures()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val sourceId=D14UiFixture.nineRemote(e);val account=e.db.sessions().account("peng")!!;val source=e.api.call("GET","/api/v2/entries/$sourceId",e.sessions.token(account)).body
  val a=remotePhotos(e,source,listOf(8,0),"$marker viewer A JPEG PNG");val b=remotePhotos(e,source,listOf(1,2),"$marker viewer B distinct originals")
  thumbnailWireProof(a,b,"$marker viewer")
  assertNotEquals(D13Fixture.manifest.getJSONObject(8).getString("H0"),D13Fixture.manifest.getJSONObject(1).getString("H0"))
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ready before ordinary stories navigation"){r.state.value.phase=="READY"};val previous=r.state.value.stamp?.nonce;D14PhysicalInput.tap(s,"nav-stories");D14UiFixture.waitUntil("actual stories"){r.state.value.stamp?.nonce!=previous&&r.state.value.screen==Screen.STORIES&&r.state.value.phase=="READY"};D14UiFixture.storyFilter("$marker viewer");D14UiFixture.waitUntil("ordinary filter applied"){r.state.value.filter=="$marker viewer"};FunctionalUi.hideIme(s);D14UiFixture.node("thumbnail-ready-$a");D14UiFixture.screenshot("list-thumbnails");D14PhysicalInput.tap(s,"entry-row-$a");D14UiFixture.node("entry-detail");assertEquals(a,r.state.value.id);D14PhysicalInput.tap(s,"detail-photo-0");D14UiFixture.waitUntil("A original"){r.viewer.value?.state?.value?.phase=="ORIGINAL"};val old=r.viewer.value!!
   assertEquals(D13Fixture.manifest.getJSONObject(8).getString("H0"),old.state.value.originalHash)
   D14UiFixture.instrumentation.runOnMainSync{old.move(-1)};assertEquals(0,old.state.value.index);D14UiFixture.instrumentation.runOnMainSync{old.move(100)};D14UiFixture.waitUntil("A final original"){old.state.value.phase=="ORIGINAL"};assertEquals(1,old.state.value.index);D14UiFixture.instrumentation.runOnMainSync{old.move(1)};assertEquals(1,old.state.value.index)
   val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val stamp=old.stamp()
   D14UiFixture.instrumentation.runOnMainSync{old.load{phase->if(phase=="original-decoded"){entered.complete(Unit);withContext(NonCancellable){release.await()}}}}
   try{withTimeout(20000){entered.await()};val closingWindow=D14UiFixture.node("viewer-close").windowId;D14PhysicalInput.tap(s,"viewer-close");D14UiFixture.waitUntil("actual native viewer window removed before back"){r.viewer.value==null&&D14UiFixture.instrumentation.uiAutomation.windows.none{it.id==closingWindow}};D14PhysicalInput.back();D14UiFixture.node("stories-list");D14PhysicalInput.tap(s,"entry-row-$b");D14UiFixture.node("entry-detail");assertEquals(b,r.state.value.id);D14PhysicalInput.tap(s,"detail-photo-0");release.complete(Unit);D14UiFixture.waitUntil("B original"){r.viewer.value?.state?.value?.phase=="ORIGINAL"};val now=r.viewer.value!!;assertEquals(b,now.entryId);assertEquals(D13Fixture.manifest.getJSONObject(1).getString("H0"),now.state.value.originalHash);assertFalse(old.isCurrent(stamp));assertNull(old.view!!.lastDrawnVariant);assertTrue(old.photos.map{it.assetId}.toSet().intersect(now.photos.map{it.assetId}.toSet()).isEmpty());assertNull(e.db.drafts().get("peng",a));assertNull(e.db.drafts().get("peng",b));D14UiFixture.screenshot("two-entry-B");C01Fixture.safe("d14-two-entry-viewer.json",JSONObject().put("A",a).put("B",b).put("distinctH0",true).put("listNavigation",true).put("noLocalDraftRequired",true).put("heldDecodeAfterSwitchRejected",true))}finally{release.complete(Unit)}
  }
 }
 @Test fun actualPartialDownloadFromACannotPublishInB()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val sourceId=D13Fixture.copyNine(e,"synthetic fresh assets for actual partial transfer");assertTrue(e.reconcile(e.freezeSubmission(e.state.value.stamp!!)));val account=e.db.sessions().account("peng")!!;val source=e.api.call("GET","/api/v2/entries/$sourceId",e.sessions.token(account)).body;val a=remotePhotos(e,source,listOf(0,8),"$marker download A");val b=remotePhotos(e,source,listOf(1,2),"$marker download B")
  D14UiFixture.launch().use{s->
   val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("list"){r.state.value.phase=="READY"};val previous=r.state.value.stamp?.nonce;D14UiFixture.click("nav-stories");D14UiFixture.waitUntil("new stories navigation ready"){r.state.value.stamp?.nonce!=previous&&r.state.value.screen==Screen.STORIES&&r.state.value.phase=="READY"};D14UiFixture.storyFilter("$marker download");D14UiFixture.waitUntil("ordinary download filter applied"){r.state.value.filter=="$marker download"};FunctionalUi.hideIme(s);D14PhysicalInput.tap(s,"entry-row-$a");D14UiFixture.node("entry-detail");D14PhysicalInput.tap(s,"detail-photo-0");D14UiFixture.waitUntil("A PNG original"){r.viewer.value?.state?.value?.phase=="ORIGINAL"}
   val old=r.viewer.value!!;val expected=D13Fixture.manifest.getJSONObject(8).getLong("bytes");val partial=CompletableDeferred<Long>();val finished=CompletableDeferred<Unit>();val release=CountDownLatch(1);val held=AtomicBoolean();val endedAt=AtomicLong()
   D14UiFixture.instrumentation.runOnMainSync{old.select(1);old.load(onOriginalProgress={n,total->if(n in 1 until total&&held.compareAndSet(false,true)){partial.complete(n);check(release.await(20,TimeUnit.SECONDS)){"BOUNDED_PARTIAL_TRANSFER_BARRIER_TIMEOUT"}}},onFinished={endedAt.set(System.nanoTime());finished.complete(Unit)})}
   try{
    val received=withTimeout(20000){partial.await()};val stamp=old.stamp();assertTrue(received in 1 until expected);assertFalse(finished.isCompleted)
    val closingWindow=D14UiFixture.node("viewer-close").windowId;D14PhysicalInput.tap(s,"viewer-close");D14UiFixture.waitUntil("actual native viewer window removed before back"){r.viewer.value==null&&D14UiFixture.instrumentation.uiAutomation.windows.none{it.id==closingWindow}};D14PhysicalInput.back();D14UiFixture.node("stories-list");D14PhysicalInput.tap(s,"entry-row-$b");D14UiFixture.node("entry-detail");assertEquals(b,r.state.value.id)
    val boundary=System.nanoTime();assertFalse("A transfer already ended before B navigation",finished.isCompleted);D14PhysicalInput.tap(s,"detail-photo-0");assertEquals(b,r.viewer.value!!.entryId)
    release.countDown();withTimeout(20000){finished.await()};assertTrue("A completion/cancellation must occur after B navigation",endedAt.get()>boundary)
    D14UiFixture.waitUntil("B PNG original"){r.viewer.value?.state?.value?.phase=="ORIGINAL"};assertEquals(D13Fixture.manifest.getJSONObject(1).getString("H0"),r.viewer.value!!.state.value.originalHash);assertFalse(old.isCurrent(stamp));assertNull(old.view!!.lastDrawnVariant)
    val assetA=old.photos[1].assetId;assertNull(e.readPageCache(r.state.value.stamp!!.scope,"entrymedia|${stamp.datasetEpoch}|$assetA|original"))
    C01Fixture.safe("d14-two-entry-download.json",JSONObject().put("actualPartialBytes",received).put("expectedOriginalBytes",expected).put("heldPartialUntilB",true).put("BNavigationNanos",boundary).put("ACompletionNanos",endedAt.get()).put("noACacheOrDrawPublication",true))
   }finally{release.countDown()}
  }
 }
}
