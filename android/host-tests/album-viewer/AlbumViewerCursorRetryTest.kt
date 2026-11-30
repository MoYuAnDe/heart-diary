package cn.heartdiary.m1.lab.media

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.*

/** The retry button's non-advancing path, after a later cursor page fails once. */
object AlbumViewerCursorRetryTest {
 @JvmStatic fun main(args:Array<String>)=runBlocking {
  fun photo(id:String)=JSONObject().put("id",id).put("revision",1).put("assetId","asset-$id").put("datePrecision","day").put("photoDate","2026-11-14").put("hasOriginal",true)
  fun page(vararg ids:String,cursor:String?=null)=Reply(200,JSONObject().put("photos",JSONArray(ids.map(::photo))).put("nextCursor",cursor))
  suspend fun await(condition:()->Boolean){withTimeout(2500){while(!condition())delay(5)}}
  var cursorAttempts=0
  val release=CompletableDeferred<Unit>()
  val requests=PageRequests(Api{path->
   if(!path.contains("cursor=later"))page("before","current",cursor="later")
   else if(++cursorAttempts==1)Reply(503)
   else{release.await();page("after","last")}
  })
  val pictures=PersistentPictures()
  val session=AlbumViewerSession(requests,MediaFiles(),PageAccess(),pictures,PrivateReads{path->Reply(200,photo(path.substringAfterLast('/')))},PageStamp(),photo("current"))
  val view=OriginalViewer(session::isCurrent)
  try{
   session.attach(view);withTimeout(2500){session.state.first{it.phase=="ORIGINAL"&&!it.moreBusy&&it.photos.size==2}}
   val original=checkNotNull(view.base);val stamp=session.stamp();val index=session.state.value.index;val hash=session.state.value.originalHash
   check(index==1)
   session.move(1);await{cursorAttempts==1&&!session.state.value.moreBusy}
   check(session.state.value.dayFailed&&session.state.value.cursor=="later"&&session.state.value.photos.size==2)
   session.more(advance=false);await{cursorAttempts==2&&session.state.value.moreBusy}
   fun currentUnchanged()=session.state.value.index==index&&session.state.value.photos[index].getString("id")=="current"&&session.stamp()==stamp&&view.base===original&&!original.bitmap.isRecycled&&pictures.loads==1&&session.state.value.originalHash==hash
   check(currentUnchanged()){"retry in flight must preserve the current ID, index, bitmap and stamp"}
   release.complete(Unit);await{!session.state.value.moreBusy&&session.state.value.photos.size==4}
   check(!session.state.value.dayFailed&&session.state.value.cursor==null&&currentUnchanged()){"successful cursor retry must append without advancing or reloading the current photo"}
   session.move(1);withTimeout(2500){session.state.first{it.phase=="ORIGINAL"&&it.index==2}}
   check(session.state.value.photos[2].getString("id")=="after"&&session.stamp()!=stamp&&original.bitmap.isRecycled&&pictures.loads==2){"only the next explicit next action may select and load the following photo"}
   println("PASS failed cursor retry preserves current photo until explicit next")
  }finally{release.complete(Unit);session.close()}

  val cityFirst = listOf(photo("city-first"), photo("city-edge"))
  val cityNext = photo("city-next").put("photoDate","2026-11-13")
  var cityReads = 0
  val cityPictures = PersistentPictures()
  val city = AlbumViewerSession(
   PageRequests(Api{error("City viewer must not read the global album")}),MediaFiles(),PageAccess(),cityPictures,
   PrivateReads{path->Reply(200,(cityFirst+cityNext).single{it.getString("id")==path.substringAfterLast('/')})},
   PageStamp(),cityFirst.last(),cityPage=AlbumCityPage(cityFirst,"36"),
   nextCityPage={offset->
    check(offset=="36");cityReads++
    if(cityReads==1)error("Page temporarily unavailable")
    AlbumCityPage(cityFirst+cityNext,null)
   },
  )
  try{
   city.attach(OriginalViewer(city::isCurrent))
   await{city.state.value.phase=="ORIGINAL"}
   check(city.state.value.index==1&&cityReads==0&&cityPictures.loads==1)
   city.move(1);await{city.state.value.dayFailed}
   check(city.state.value.index==1&&cityPictures.loads==1)
   city.move(1);await{city.state.value.index==2&&city.state.value.phase=="ORIGINAL"}
   city.move(-1);await{city.state.value.index==1&&city.state.value.phase=="ORIGINAL"}
   check(cityReads==2&&city.state.value.cursor==null)
   println("PASS city edge retry loads the same city and traverses dates in both directions")
  }finally{city.close()}
 }
}
