package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Return-cache behavior on fabricated 1033 pages only; no engine, DB, network or user photos. */
class AlbumReturn1033Test {
 private val scope=RequestStamp("peng","1033-device",1,"1033-scope","1033-epoch")
 private fun photo(id:String,date:String="1903-02-08",caption:String="1033 合成说明",revision:Long=1)=JSONObject().put("id",id).put("photoDate",date).put("datePrecision","day").put("caption",caption).put("revision",revision).put("canEdit",false).put("assetId","1033-asset-$id").put("sortOrder",0).put("createdAt","1903-02-08T00:00:00Z")
 private fun loaded()=DiaryPage(screen=Screen.ALBUM,phase="READY",rows=(1..72).map{photo("1033-$it")},filter="month:1903-02",panel=JSONObject().put("nextCursor","1033_next_cursor").put("dayCounts",JSONObject().put("1903-02-08",90)),scroll=733)
 private fun target(filter:String="month:1903-02",phase:String="LOADING")=DiaryPage(screen=Screen.ALBUM,filter=filter,scroll=733,phase=phase)

 @Test fun returningRestoresEveryLoadedPageCursorAndRecordedScroll() {
  val cache=AlbumListReturnCache();cache.remember(scope,loaded())
  val returned=checkNotNull(cache.restore(scope.copy(requestId="1033-return",mediaGeneration="1033-new-page"),target()))
  assertEquals(72,returned.rows.size);assertEquals(733,returned.scroll)
  assertEquals("1033_next_cursor",returned.panel!!.getString("nextCursor"))
  assertEquals("READY",returned.phase);assertFalse(returned.busy)
 }
 @Test fun explicitRefreshAndChangedFiltersStartFromTheBeginning() {
  val cache=AlbumListReturnCache();cache.remember(scope,loaded())
  assertNull("READY load is an explicit refresh",cache.restore(scope,target(phase="READY")))
  assertNull(cache.restore(scope,target("year:1903")))
  assertNull(cache.restore(scope,target("")))
 }
 @Test fun accountDeviceSessionScopeAndDatasetChangesCannotReusePhotos() {
  val cache=AlbumListReturnCache();cache.remember(scope,loaded())
  for(changed in listOf(scope.copy(accountKey="ping"),scope.copy(deviceId="1033-other-device"),scope.copy(sessionGeneration=2),scope.copy(scopeNonce="1033-other-scope"),scope.copy(datasetEpoch="1033-other-epoch")))assertNull(cache.restore(changed,target()))
 }
 @Test fun acknowledgedCaptionImmediatelyUpdatesItsMarkerWithoutDroppingOtherPages() {
  val cache=AlbumListReturnCache();cache.remember(scope,loaded())
  val payload=JSONObject().put("photoDate","1903-02-08").put("datePrecision","day").put("caption","")
  cache.acknowledge(scope,AlbumForm("1033-45","1033-45",caption="unsaved value must not replace frozen payload",frozen=JSONObject().put("payload",payload).toString(),method="PATCH"),2)
  val returned=checkNotNull(cache.restore(scope,target()))
  assertEquals(72,returned.rows.size);assertEquals(733,returned.scroll)
  val changed=returned.rows.single{it.getString("id")=="1033-45"}
  assertEquals("",changed.getString("caption"));assertEquals(2L,changed.getLong("revision"))
  assertFalse("an update never invents edit permission",changed.getBoolean("canEdit"))
  assertEquals("1033-asset-1033-45",changed.getString("assetId"))
  assertEquals("1033_next_cursor",returned.panel!!.getString("nextCursor"))
 }
 @Test fun freshDetailsUpdateOnlyTheMatchingPhotoAndOlderRepliesCannotRegressIt() {
  val cache=AlbumListReturnCache();cache.remember(scope,loaded())
  cache.merge(scope,"1033-20",photo("1033-20",caption="1033 新说明",revision=3))
  cache.merge(scope,"1033-20",photo("1033-20",caption="1033 旧说明",revision=2))
  val returned=checkNotNull(cache.restore(scope,target()))
  assertEquals(72,returned.rows.size)
  assertEquals("1033 新说明",returned.rows.single{it.getString("id")=="1033-20"}.getString("caption"))
 }
 @Test fun deletedPhotosDisappearAndNewUploadsRequireAFreshList() {
  val cache=AlbumListReturnCache();cache.remember(scope,loaded())
  cache.merge(scope,"1033-20",null)
  val returned=checkNotNull(cache.restore(scope,target()))
  assertEquals(71,returned.rows.size)
  assertEquals(89,returned.panel!!.getJSONObject("dayCounts").getInt("1903-02-08"))
  cache.acknowledge(scope,AlbumForm("1033-new","1033-new",method="PUT"),1)
  assertNull(cache.restore(scope,target()))
 }
 @Test fun changingThePaginationAnchorDateOrPrecisionRequiresAuthoritativeRepagination() {
  val cache=AlbumListReturnCache();val page=loaded();val anchor=page.rows.last().getString("id")
  cache.remember(scope,page)
  cache.merge(scope,anchor,photo(anchor,date="1903-02-09",revision=2))
  assertNull("same filter date changes cannot retain the previous cursor or guessed dayCounts",cache.restore(scope,target()))
  cache.remember(scope,page)
  cache.merge(scope,anchor,photo(anchor,revision=2).put("datePrecision","month"))
  assertNull("precision changes also reset pagination",cache.restore(scope,target()))
 }
 @Test fun overlappingMorePagesKeepEveryIdOnceAndUseTheNewestCaption() {
  val cache=AlbumListReturnCache();val first=(1..36).map{photo("1033-$it")}
  val more=listOf(photo("1033-36",caption="1033 新分页说明",revision=2))+(37..72).map{photo("1033-$it")}
  val merged=checkNotNull(cache.appendRows(first,more))
  assertEquals((1..72).map{"1033-$it"},merged.map{it.getString("id")})
  assertEquals("1033 新分页说明",merged.single{it.getString("id")=="1033-36"}.getString("caption"))
  assertNull("changed anchor date detected in a later page must restart pagination",cache.appendRows(first,listOf(photo("1033-36",date="1903-02-01",revision=2))))
 }
 @Test fun restoredObjectsCannotMutateTheRememberedPhotosOrCursor() {
  val cache=AlbumListReturnCache();val page=loaded();cache.remember(scope,page)
  page.rows.first().put("caption","1033 external mutation")
  val first=checkNotNull(cache.restore(scope,target()));first.rows.first().put("caption","1033 visible mutation");first.panel!!.put("nextCursor",JSONObject.NULL)
  val second=checkNotNull(cache.restore(scope,target()))
  assertEquals("1033 合成说明",second.rows.first().getString("caption"))
  assertEquals("1033_next_cursor",second.panel!!.getString("nextCursor"))
 }
}
