package cn.heartdiary.m1.lab.media

import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private fun photo(id:String,revision:Long=1,asset:String="asset-$id")=JSONObject().put("id",id).put("revision",revision).put("assetId",asset).put("datePrecision","day").put("photoDate","2026-11-14").put("hasOriginal",true)
private fun page(vararg photos:JSONObject,cursor:String?=null)=Reply(200,JSONObject().put("photos",JSONArray(photos.toList())).put("nextCursor",cursor))
private suspend fun await(condition:()->Boolean){withTimeout(2500){while(!condition())delay(5)}}
private class Fixture(read:suspend(String)->Reply) {
 val access=PageAccess();val pictures=PersistentPictures();val requests=PageRequests(Api(read));val privateReads=PrivateReads{path->Reply(200,photo(path.substringAfterLast('/')))}
 val session=AlbumViewerSession(requests,MediaFiles(),access,pictures,privateReads,PageStamp(),photo("current"))
 val view=OriginalViewer(session::isCurrent)
 suspend fun start(){session.attach(view);withTimeout(2500){session.state.first{it.phase=="ORIGINAL"}};await{!session.state.value.moreBusy}}
}
private suspend fun initialListFailureCanRetryWithoutReloadingCurrentOriginal(){
 var calls=0
 val f=Fixture{calls++;if(calls==1)Reply(503)else page(photo("before"),photo("current"),photo("after"))}
 try{f.start();val base=checkNotNull(f.view.base);val stamp=f.session.stamp();check(f.session.state.value.message.isNotBlank())
  f.session.more();await{!f.session.state.value.moreBusy}
  check(f.session.state.value.photos.size==3){"initial failed same-day read must be retryable without closing"}
  check(f.session.state.value.index==1){"retry must preserve the selected photo"}
  check(f.view.base===base&&!base.bitmap.isRecycled&&f.pictures.loads==1&&f.session.stamp()==stamp){"list retry must preserve the loaded original and media stamp"}
  f.session.move(1);withTimeout(2500){f.session.state.first{it.phase=="ORIGINAL"&&it.index==2}}
 }finally{f.session.close()}
}
private suspend fun zoomRetainsFullImageAndResetRestoresOriginalPhase(){
 val f=Fixture{page(photo("current"))}
 try{f.start();val base=checkNotNull(f.view.base);f.view.onZoom!!.invoke(Rect(1000,900,1800,1500));withTimeout(2500){f.session.state.first{it.phase=="DETAIL"}}
  check(f.view.base===base&&!base.bitmap.isRecycled){"detail pixels must overlay the verified full frame, not replace it"}
  check(f.view.detail?.region?.left==1000)
  check(f.view.onZoomReset!=null){"album must handle return to the full-photo viewport"}
  f.view.resetZoom();check(f.session.state.value.phase=="ORIGINAL");check(f.view.base===base&&f.view.detail==null)
 }finally{f.session.close()}
}
private suspend fun replacementAssetWithSameRevisionLocksOldOriginal(){
 val gate=CompletableDeferred<Unit>();val f=Fixture{gate.await();page(photo("current",asset="replacement"))}
 try{f.session.attach(f.view);withTimeout(2500){f.session.state.first{it.phase=="ORIGINAL"}};gate.complete(Unit);await{!f.session.state.value.moreBusy}
  check(f.session.state.value.phase=="LOCKED"&&f.view.base==null){"same-day results must validate the asset as well as revision"}
 }finally{f.session.close()}
}
private suspend fun stalePageRejectsLateListAndImage(){
 val gate=CompletableDeferred<Unit>();val f=Fixture{gate.await();page(photo("current"),photo("after"))}
 try{f.session.attach(f.view);withTimeout(2500){f.session.state.first{it.phase=="ORIGINAL"}};val old=f.session.stamp();f.access.active=false;gate.complete(Unit);delay(30)
  check(f.session.state.value.photos.size==1&&!f.session.isCurrent(old));f.session.close();check(f.view.base==null)
 }finally{f.session.close()}
}
private suspend fun pagedDayFindsCurrentBeyondFirstPageAndKeepsCursor(){
 var calls=0
 val f=Fixture{path->calls++;when{path.contains("cursor=second")->page(photo("current"),photo("after"),cursor="third");path.contains("cursor=third")->page(photo("last"));else->page(*(0 until 36).map{photo("earlier-$it")}.toTypedArray(),cursor="second")}}
 try{f.start();check(calls==2&&f.session.state.value.photos.size==38&&f.session.state.value.index==36);check(f.session.state.value.cursor=="third");f.session.move(1);f.session.move(1);await{!f.session.state.value.moreBusy};check(f.session.state.value.photos.last().getString("id")=="last"&&f.session.state.value.index==38)}finally{f.session.close()}
}
private suspend fun failedDetailDecodeKeepsTheVerifiedFullFrame(){
 val f=Fixture{page(photo("current"))}
 try{f.start();val base=checkNotNull(f.view.base);BitmapRegionDecoder.failNext=true;f.view.onZoom!!.invoke(Rect(1000,900,1800,1500));await{!BitmapRegionDecoder.failNext};delay(20)
  check(f.view.base===base&&!base.bitmap.isRecycled&&f.session.state.value.phase=="ORIGINAL"){"tile failure must not replace or disable the verified full photo"}
 }finally{BitmapRegionDecoder.failNext=false;f.session.close()}
}
private suspend fun closeDuringDecodeRecyclesUnpublishedBitmap(){
 val f=Fixture{page(photo("current"))};val decoded=CountDownLatch(1);val release=CountDownLatch(1);var bitmap:Bitmap?=null
 try{f.start();BitmapRegionDecoder.onDecode={bitmap=it;decoded.countDown();check(release.await(2,TimeUnit.SECONDS))};f.view.onZoom!!.invoke(Rect(1000,900,1800,1500))
  check(withContext(Dispatchers.IO){decoded.await(2,TimeUnit.SECONDS)});f.session.close();release.countDown();await{bitmap?.isRecycled==true}
  check(f.view.base==null&&f.view.detail==null){"closed session must never publish a completed tile"}
 }finally{release.countDown();BitmapRegionDecoder.onDecode=null;f.session.close()}
}
fun main()=runBlocking {
 val tests=listOf("retry initial day failure" to ::initialListFailureCanRetryWithoutReloadingCurrentOriginal,"zoom retains full frame and resets" to ::zoomRetainsFullImageAndResetRestoresOriginalPhase,"asset identity revalidated" to ::replacementAssetWithSameRevisionLocksOldOriginal,"late results cannot cross page" to ::stalePageRejectsLateListAndImage,"same-day pagination beyond 36" to ::pagedDayFindsCurrentBeyondFirstPageAndKeepsCursor,"failed detail keeps full frame" to ::failedDetailDecodeKeepsTheVerifiedFullFrame,"cancelled decode recycles pixels" to ::closeDuringDecodeRecyclesUnpublishedBitmap)
 var failed=0;for((name,test)in tests){try{test();println("PASS $name")}catch(t:Throwable){failed++;println("FAIL $name: ${t.message}")}}
 check(failed==0){"$failed album viewer regressions failed"}
}
