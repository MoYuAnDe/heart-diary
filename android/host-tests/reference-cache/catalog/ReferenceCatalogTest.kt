package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

private const val RICH="/api/v2/catalogs?media=1"
private const val PLAIN="/api/v2/catalogs"
private val oldTag="a".repeat(64)
private val newTag="b".repeat(64)
private val oldHash="c".repeat(64)
private val newHash="d".repeat(64)
private fun plain()=JSONObject("""{"moods":[{"id":"mood","label":"Happy"}],"stickers":[{"id":"old-sticker","asset_id":"asset","enabled":0,"state":"ready"}]}""")
private fun rich(hash:String=oldHash,tag:String=oldTag)=ApiReply(200,plain().put("catalogFormat",1).put("catalogRevision",0)
 .put("stickerMedia",JSONObject("""{"asset":{"thumb":{"sha256":"$hash","bytes":42,"width":2,"height":3,"generatorVersion":"sticker-Pillow-13.0.0"}}}""")),tag)
private fun status(status:Int,etag:String?=null,code:String="")=ApiReply(status,JSONObject().put("code",code),etag)

private class Clock {
 var wall=4_000_000L
 var elapsed=4_000_000L
 fun advance(ms:Long){wall+=ms;elapsed+=ms}
}
private data class Get(val path:String,val etag:String?)
private class Model(val jobs:CoroutineScope,val clock:Clock=Clock(),val disk:MutableMap<Pair<String,String>,String> = mutableMapOf()) {
 var scope=RequestStamp("peng","device",1,"first","epoch")
 val calls=mutableListOf<Get>()
 var handle:suspend (Get)->ApiReply={rich()}
 val repo=ReferenceCatalogRepository(
  "https://catalog.invalid",jobs,{it.scopeNonce==scope.scopeNonce&&it.accountKey==scope.accountKey&&it.datasetEpoch==scope.datasetEpoch&&it.deviceId==scope.deviceId&&it.sessionGeneration==scope.sessionGeneration},
  {stamp,key->disk[stamp.accountKey to key]},
  {stamp,key,value->if(value==null)disk.remove(stamp.accountKey to key)else disk[stamp.accountKey to key]=value},
  {_,path,tag->Get(path,tag).let{calls+=it;handle(it)}},
  {_,_->},
  {clock.wall},{clock.elapsed}
 )
 suspend fun ensure(reason:ReferenceCatalogReason=ReferenceCatalogReason.OPEN,id:String?=null)=repo.ensure(scope,reason,id).join()
 fun displayed()=repo.observe(scope).value.snapshot
}

private suspend fun CoroutineScope.coalescesAndReopens() {
 val m=Model(this)
 val start=CompletableDeferred<Unit>()
 val reply=CompletableDeferred<ApiReply>()
 m.handle={start.complete(Unit);reply.await()}
 val opener=launch{m.ensure()}
 start.await()
 val waiters=(1..10).map{launch{m.ensure()}}
 opener.cancelAndJoin()
 reply.complete(rich())
 waiters.joinAll()
 check(m.calls==listOf(Get(RICH,null)))
 check(m.repo.resolveSticker(m.scope,"old-sticker")?.thumb?.sha256==oldHash)
 check(m.repo.descriptorForAsset(m.scope,"asset")?.thumb?.generatorVersion=="sticker-Pillow-13.0.0")
 m.ensure()
 check(m.calls.size==1)
 val restart=Model(this,m.clock,m.disk)
 restart.ensure()
 check(restart.calls.isEmpty())
 check(restart.displayed()?.stickers?.containsKey("old-sticker")==true)
}

private suspend fun CoroutineScope.refreshesExpiredWithoutHidingTheBody() {
 val m=Model(this)
 m.ensure()
 m.clock.advance(31*60_000)
 val restart=Model(this,m.clock,m.disk)
 val start=CompletableDeferred<Unit>()
 val reply=CompletableDeferred<ApiReply>()
 restart.handle={start.complete(Unit);reply.await()}
 val job=restart.repo.ensure(restart.scope,ReferenceCatalogReason.OPEN)
 start.await()
 val ui=restart.repo.observe(restart.scope).value
 check(ui.snapshot!=null&&ui.refreshing)
 reply.complete(status(304,oldTag))
 job.join()
 check(restart.calls==listOf(Get(RICH,oldTag)))
 check(restart.displayed()===ui.snapshot)
 val next=Model(this,m.clock,m.disk)
 next.ensure()
 check(next.calls.isEmpty())
}

private suspend fun CoroutineScope.recoversOneInvalid304() {
 val m=Model(this)
 m.handle={if(m.calls.size==1)status(304,oldTag)else rich()}
 m.ensure()
 check(m.calls==listOf(Get(RICH,null),Get(RICH,null)))
 check(m.displayed()!=null)
 val broken=Model(this)
 broken.handle={status(304,oldTag)}
 broken.ensure()
 check(broken.calls.size==2&&broken.displayed()==null&&broken.repo.observe(broken.scope).value.status!=null)
}

private suspend fun CoroutineScope.fallbackKeepsEndpointValidatorsSeparate() {
 for(rejection in listOf(status(413,code="CATALOG_MANIFEST_LIMIT"),status(404),ApiReply(200,plain(),oldTag))){
  val m=Model(this)
  m.handle={if(it.path==RICH)rejection else ApiReply(200,plain(),newTag)}
  m.ensure()
  check(m.calls==listOf(Get(RICH,null),Get(PLAIN,null)))
  check(m.displayed()?.manifest==false)
  m.clock.advance(61_000)
  m.ensure(ReferenceCatalogReason.ADMIN_CHANGED)
  check(m.calls.last()==Get(PLAIN,newTag))
  m.handle={rich()}
  m.ensure(ReferenceCatalogReason.MANUAL)
  check(m.calls.last()==Get(RICH,null)&&m.displayed()?.manifest==true)
  check(m.displayed()?.moods?.get("mood")?.getString("label")=="Happy")
 }
}

private suspend fun CoroutineScope.respectsBackoffAndClockAnomalies() {
 val m=Model(this)
 m.ensure()
 m.clock.wall-=1000
 m.handle={status(503)}
 m.ensure()
 check(m.calls.size==2&&m.displayed()!=null)
 repeat(10){m.ensure(ReferenceCatalogReason.MISSING_ID,"sticker:missing")}
 check(m.calls.size==2)
 m.clock.advance(60_001)
 m.ensure(ReferenceCatalogReason.MISSING_ID,"sticker:missing")
 repeat(10){m.ensure(ReferenceCatalogReason.MISSING_ID,"sticker:missing")}
 check(m.calls.size==3)
 m.handle={rich(newHash,newTag)}
 m.ensure(ReferenceCatalogReason.MANUAL)
 check(m.calls.size==4&&m.repo.descriptorForAsset(m.scope,"asset")?.thumb?.sha256==newHash)
 m.clock.wall-=24*60*60_000L
 val future=Model(this,m.clock,m.disk)
 future.ensure()
 check(future.calls==listOf(Get(RICH,newTag)))
}

private suspend fun CoroutineScope.denialAndAccountChangesSuppressLateResults() {
 val m=Model(this)
 m.ensure()
 m.handle={status(403)}
 m.ensure(ReferenceCatalogReason.MANUAL)
 check(m.displayed()==null&&m.disk.isEmpty()&&m.repo.observe(m.scope).value.status==403)
 val start=CompletableDeferred<Unit>()
 val reply=CompletableDeferred<ApiReply>()
 m.handle={start.complete(Unit);withContext(NonCancellable){reply.await()}}
 val old=m.scope
 val observation=m.repo.observe(old)
 val work=m.repo.ensure(old,ReferenceCatalogReason.MANUAL)
 start.await()
 m.scope=m.scope.copy(accountKey="ping",scopeNonce="second",sessionGeneration=2)
 m.repo.clear()
 check(observation.value.snapshot==null)
 reply.complete(rich())
 work.join()
 check(m.repo.descriptorForAsset(old,"asset")==null&&m.disk.isEmpty())
 m.handle={rich(newHash,newTag)}
 m.ensure()
 check(m.disk.keys.single().first=="ping")
}

private suspend fun CoroutineScope.adminChangeDuringOldRequestChecksAgain() {
 val m=Model(this)
 val start=CompletableDeferred<Unit>()
 val reply=CompletableDeferred<ApiReply>()
 m.handle={if(m.calls.size==1){start.complete(Unit);reply.await()}else rich(newHash,newTag)}
 val first=m.repo.ensure(m.scope,ReferenceCatalogReason.OPEN)
 start.await()
 val admin=m.repo.ensure(m.scope,ReferenceCatalogReason.ADMIN_CHANGED)
 reply.complete(rich())
 joinAll(first,admin)
 check(m.calls==listOf(Get(RICH,null),Get(RICH,oldTag)))
 check(m.repo.descriptorForAsset(m.scope,"asset")?.thumb?.sha256==newHash)
}

private suspend fun CoroutineScope.cacheOnlyOpeningDoesNotContactTheCatalog() {
 val m=Model(this)
 m.ensure()
 m.clock.advance(31*60_000)
 val restart=Model(this,m.clock,m.disk)
 restart.repo.ensure(restart.scope,ReferenceCatalogReason.OPEN,allowNetwork=false).join()
 check(restart.calls.isEmpty()&&restart.displayed()!=null)
 restart.handle={status(304,oldTag)}
 restart.ensure()
 check(restart.calls==listOf(Get(RICH,oldTag)))
}

private suspend fun CoroutineScope.rejectedDigestCannotBeReusedAfterA304() {
 val m=Model(this)
 m.ensure()
 val observe=m.repo.observe(m.scope)
 m.repo.rejectMedia(m.scope,"asset",oldHash)
 check(observe.value.descriptorForAsset("asset")==null)
 check(observe.value.snapshot?.manifest==true&&observe.value.snapshot?.stickers?.containsKey("old-sticker")==true)
 m.handle={status(304,oldTag)}
 m.ensure(ReferenceCatalogReason.MEDIA_MISMATCH,"asset")
 check(m.calls.last()==Get(RICH,oldTag)&&m.repo.resolveSticker(m.scope,"old-sticker")==null)
 repeat(10){m.ensure(ReferenceCatalogReason.MEDIA_MISMATCH,"asset")}
 check(m.calls.size==2)
 m.handle={rich(newHash,newTag)}
 m.ensure(ReferenceCatalogReason.MANUAL)
 check(observe.value.descriptorForAsset("asset")?.thumb?.sha256==newHash)
}

private suspend fun CoroutineScope.catalogsCannotCrossOriginsOrDeviceIdentity() {
 val m=Model(this)
 m.ensure()
 val oldKey=m.disk.keys.single()
 m.scope=m.scope.copy(deviceId="new-device",scopeNonce="rebind",sessionGeneration=2)
 m.ensure()
 check(m.calls==listOf(Get(RICH,null),Get(RICH,null)))
 check(m.disk.keys.any{it!=oldKey})
 check(ReferenceCachePolicy.catalogKey("https://other.invalid",m.scope) !in m.disk.keys.map{it.second})
}

fun main()=runBlocking {
 withTimeout(10_000){
  coalescesAndReopens()
  refreshesExpiredWithoutHidingTheBody()
  recoversOneInvalid304()
  fallbackKeepsEndpointValidatorsSeparate()
  respectsBackoffAndClockAnomalies()
  denialAndAccountChangesSuppressLateResults()
  adminChangeDuringOldRequestChecksAgain()
  cacheOnlyOpeningDoesNotContactTheCatalog()
  rejectedDigestCannotBeReusedAfterA304()
  catalogsCannotCrossOriginsOrDeviceIdentity()
 }
 println("PASS catalog coalescing, restart, expiry, 304, legacy, backoff, clock, fence, admin refresh, cache-only and media rejection")
}
