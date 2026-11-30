package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.ReadingEngine
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray

private fun wire(seed:Map<*,*>):JSONObject=JSONObject().put("id",seed["id"]).put("revision",seed["revision"])
    .put("orderRevision",seed["orderRevision"]).put("date",StoryReadingPolicy.date(seed["date"] as? String)?.toString()?:JSONObject.NULL)
    .put("time",seed["time"]?:JSONObject.NULL).put("authorRole",seed["owner_role"]?:"unknown")
    .put("textPreview",seed["text"]).put("textTruncated",false).put("favorite",seed["favorite"]?:false)
    .put("mood",JSONObject.NULL).put("moodOptionId",JSONObject.NULL).put("stickerId",JSONObject.NULL).put("memorial",false)
    .put("photos",JSONObject(JsonOutput.toJson(seed)).optJSONArray("photos")?:JSONArray())
private fun response(rows:List<JSONObject>,cursor:String?,snapshot:String="snapshot-one")=
    JSONObject().put("snapshot",snapshot).put("entries",JSONArray(rows)).put("nextCursor",cursor?:JSONObject.NULL)

private fun readingFor(query:DiaryEntryQuery):StoryReading {
    val day=query.date?:query.from?:LocalDate.parse("2026-11-11")
    return StoryReading(calendar=query.date!=null,month=YearMonth.from(day).toString(),
        timelineDay=day.toString(),favoritesOnly=query.favorite)
}

private data class CachedMutation(
    val name:String,val date:LocalDate?,val previousDate:LocalDate?=null,
    val removed:Boolean=false,val favorite:Boolean?=null,val undated:Boolean=false
)

/** A fresh repository must invalidate durable pages even though its remembered map is empty. */
private suspend fun coldMutationCacheChecks(card:JSONObject):List<String> {
    val day=LocalDate.parse("2026-11-11")
    val prior=LocalDate.parse("2026-10-31")
    val mutations=listOf(
        CachedMutation("cold unfavorite",day,favorite=false),
        CachedMutation("cold delete",day,removed=true),
        CachedMutation("cross-month edit",day,previousDate=prior),
        CachedMutation("undated to dated",day,undated=true),
        CachedMutation("dated to undated",null,previousDate=day,undated=true),
        CachedMutation("undated unfavorite",null,favorite=false,undated=true)
    )
    val failures=mutableListOf<String>()
    for(change in mutations){
        val api=HostApi()
        val engine=ReadingEngine(api)
        val warmRepo=DiaryRepository(engine)
        val warmReads=DiaryReadRepository(warmRepo)
        val dates=setOfNotNull(change.date,change.previousDate)
        val queries=buildList {
            for(date in dates)for(favorite in listOf(false,true)){
                add(DiaryEntryQuery(date=date,favorite=favorite))
                val month=YearMonth.from(date)
                add(DiaryEntryQuery(from=month.atDay(1),to=month.atEndOfMonth(),favorite=favorite))
            }
            if(change.undated)for(favorite in listOf(false,true))add(DiaryEntryQuery(undated=true,favorite=favorite))
        }.distinct()
        for(query in queries){
            val cachedDay=dates.firstOrNull(query::acceptsDay)
            val row=JSONObject(card.toString()).put("date",cachedDay?.toString()?:JSONObject.NULL).put("favorite",true)
            api.bodies[query.path()]=response(listOf(row),null)
            warmRepo.state.value=warmRepo.state.value.copy(reading=readingFor(query))
            warmReads.refreshStory(warmRepo.stamp,undated=query.undated)
            check(warmRepo.privateReads.snapshot(warmRepo.stamp,query.path())!=null){"Regression setup must persist a real page"}
        }
        val reopened=DiaryRepository(engine)
        reopened.state.value=reopened.state.value.copy(screen=Screen.DETAIL)
        DiaryReadRepository(reopened).changed(reopened.stamp,card.getString("id"),change.date,
            previousDate=change.previousDate,removed=change.removed,favorite=change.favorite,revision=3,orderRevision=2)
        for(query in queries){
            api.statuses[query.path()]=0
            val offline=DiaryRepository(engine)
            offline.state.value=offline.state.value.copy(reading=readingFor(query))
            val offlineReads=DiaryReadRepository(offline)
            offlineReads.refreshStory(offline.stamp,undated=query.undated)
            val lane=if(query.undated)offlineReads.story.value.undated else offlineReads.story.value.dated
            check(lane.failed){"Regression setup must perform an offline read"}
            if(lane.rows.any{it.getString("id")==card.getString("id")})failures+="${change.name} revived ${query.path()}"
        }
    }
    return failures
}

/** Thirteen distinct reads evict the first window while its cursor paths are still tracked. */
private suspend fun evictedMutationCursorChecks(cards:Map<String,JSONObject>):List<String> {
    val failures=mutableListOf<String>()
    val day=LocalDate.parse("2026-11-11")
    val month=YearMonth.from(day)
    for(undated in listOf(false,true))for(favorite in listOf(false,true)){
        val api=HostApi()
        val repo=DiaryRepository(ReadingEngine(api))
        val reads=DiaryReadRepository(repo)
        val query=if(undated)DiaryEntryQuery(undated=true,favorite=favorite)
            else DiaryEntryQuery(from=month.atDay(1),to=month.atEndOfMonth(),favorite=favorite)
        fun row(id:String)=JSONObject(cards.getValue(id).toString())
            .put("date",if(undated)JSONObject.NULL else day.toString()).put("favorite",true)
        val cursor="evicted-page.signature"
        api.bodies[query.path()]=response(listOf(row("entry-a")),cursor)
        api.bodies[query.path(cursor)]=response(listOf(row("entry-c")),null)
        repo.state.value=repo.state.value.copy(reading=readingFor(query))
        reads.refreshStory(repo.stamp,undated=undated)
        reads.moreStory(repo.stamp,undated=undated)
        check(repo.privateReads.snapshot(repo.stamp,query.path(cursor))!=null){"Regression setup must persist a cursor page"}
        var unrelatedPath=""
        repeat(12){index->
            val other=YearMonth.of(2025,index+1)
            val otherQuery=DiaryEntryQuery(from=other.atDay(1),to=other.atEndOfMonth())
            unrelatedPath=otherQuery.path()
            api.bodies[unrelatedPath]=response(emptyList(),null,"unrelated-$index")
            repo.state.value=repo.state.value.copy(reading=readingFor(otherQuery))
            reads.refreshStory(repo.stamp)
        }
        repo.state.value=repo.state.value.copy(screen=Screen.DETAIL)
        reads.changed(repo.stamp,"entry-c",if(undated)null else day,removed=true)
        if(repo.privateReads.snapshot(repo.stamp,query.path())!=null)failures+="evicted first page retained ${query.path()}"
        api.statuses[query.path(cursor)]=0
        var revived=false
        try{
            repo.privateReads.get(repo.stamp,query.path(cursor)){cached->
                val rows=cached.getJSONArray("entries")
                revived=(0 until rows.length()).any{rows.getJSONObject(it).getString("id")=="entry-c"}
            }
        }catch(_:java.io.IOException){}
        if(revived)failures+="evicted cursor revived ${query.path(cursor)}"
        check(repo.privateReads.snapshot(repo.stamp,unrelatedPath)!=null){"Unrelated month cache must survive invalidation"}
    }
    return failures
}

fun main(args:Array<String>)=runBlocking{
    val fixture=JsonSlurper().parse(File(args.single())) as Map<*,*>
    val seed=fixture["seed"] as Map<*,*>
    val cases=(fixture["fixtures"] as List<*>).map{it as Map<*,*>}.associateBy{it["fixtureId"] as String}
    fun expected(case:String,field:String)=((cases.getValue(case)["expected"] as Map<*,*>)[field] as List<*>).map{it as String}
    val cards=(seed["entries"] as List<*>).map{wire(it as Map<*,*>)}.associateBy{it.getString("id")}
    val first=listOf(cards.getValue("entry-a"),cards.getValue("entry-b"))
    val next=listOf(cards.getValue("entry-c"),cards.getValue("entry-unknown-time"))
    val query=DiaryEntryQuery(date=LocalDate.parse("2026-11-11"))
    val cursor="page-two.signature"
    val detailRepo=DiaryRepository(ReadingEngine(HostApi()))
    val sharedDetail=cards.getValue("entry-a")
    detailRepo.validateEntry(sharedDetail,sharedDetail.getString("id"))
    for(photos in listOf(
        JSONArray(listOf(JSONObject().put("attachmentId","same-attachment").put("assetId","asset-a").put("sortOrder",0),JSONObject().put("attachmentId","same-attachment").put("assetId","asset-b").put("sortOrder",1))),
        JSONArray(listOf(JSONObject().put("attachmentId","attachment").put("assetId","asset-a").put("sortOrder",1)))
    )){
        var rejected=false
        try{detailRepo.validateEntry(JSONObject(sharedDetail.toString()).put("photos",photos),"entry-a")}catch(_:IllegalStateException){rejected=true}
        check(rejected){"Detail keeps unique attachment identities and contiguous sortOrder"}
    }
    val marksApi=HostApi()
    val marksRepo=DiaryRepository(ReadingEngine(marksApi))
    val marksReads=DiaryReadRepository(marksRepo)
    val markMonth=YearMonth.parse("2026-11")
    val markPath=diaryDaysPath(markMonth)
    marksApi.bodies[markPath]=JSONObject().put("snapshot","marker-generation").put("days",JSONArray(listOf(JSONObject().put("date","2026-11-11").put("count",4)))).put("undatedCount",1)
    val marksArrived=CompletableDeferred<Unit>();val marksReleased=CompletableDeferred<Unit>()
    marksApi.before={path->if(path==markPath&&!marksArrived.isCompleted){marksArrived.complete(Unit);marksReleased.await()}}
    val oldMarks=async{marksReads.readMarks(marksRepo.stamp,markMonth)}
    marksArrived.await();marksRepo.activeNonce="new-page"
    marksReads.readMarks(PageStamp(nonce="new-page"),markMonth)
    marksReleased.complete(Unit);oldMarks.await()
    check(marksApi.requests.count{it.path==markPath}==2&&marksReads.marks.value[markMonth]?.marks?.dates?.size==1&&marksReads.marks.value[markMonth]?.failed==false){
        "A new page must supersede an old in-flight month marker request"
    }
    val cachedNextApi=HostApi()
    val cachedNextRepo=DiaryRepository(ReadingEngine(cachedNextApi))
    val cachedNextReads=DiaryReadRepository(cachedNextRepo)
    cachedNextApi.bodies[query.path()]=response(first,cursor)
    cachedNextApi.bodies[query.path(cursor)]=response(next,null)
    cachedNextReads.refreshStory(cachedNextRepo.stamp)
    cachedNextRepo.privateReads.get(cachedNextRepo.stamp,query.path(cursor))
    cachedNextApi.statuses[query.path(cursor)]=503
    cachedNextReads.moreStory(cachedNextRepo.stamp)
    check(cachedNextRepo.state.value.rows.size==4&&cachedNextReads.story.value.dated.failed)
    val beforeRetry=cachedNextApi.requests.size
    cachedNextApi.statuses.remove(query.path(cursor))
    cachedNextReads.moreStory(cachedNextRepo.stamp)
    check(cachedNextApi.requests.size==beforeRetry+1&&cachedNextApi.requests.last().path==query.path(cursor)&&!cachedNextReads.story.value.dated.failed){
        "Retry must revalidate the original failed cursor after displaying a terminal cached page"
    }
    val malformedApi=HostApi()
    val malformedRepo=DiaryRepository(ReadingEngine(malformedApi))
    malformedApi.bodies[query.path()]=response(listOf(cards.getValue("entry-prior")),null)
    malformedRepo.privateReads.get(malformedRepo.stamp,query.path())
    malformedApi.bodies[query.path()]=response(first,cursor)
    DiaryReadRepository(malformedRepo).refreshStory(malformedRepo.stamp)
    check(malformedRepo.state.value.phase=="READY"&&malformedRepo.state.value.rows.size==2){"Malformed cached query data must permit a fresh network read"}
    val anchoredApi=HostApi()
    val anchoredRepo=DiaryRepository(ReadingEngine(anchoredApi))
    anchoredRepo.state.value=anchoredRepo.state.value.copy(storyAnchor="entry-row-entry-c")
    anchoredApi.bodies[query.path()]=response(first,cursor)
    anchoredApi.bodies[query.path(anchorId="entry-c")]=response(next,null)
    val anchoredReads=DiaryReadRepository(anchoredRepo)
    anchoredReads.refreshStory(anchoredRepo.stamp)
    check(anchoredRepo.state.value.rows.map{it.getString("id")}==listOf("entry-c","entry-unknown-time")) {
        "A persisted uncached anchor must use the bounded v3 anchor window"
    }
    check(anchoredApi.requests.map{it.path}==listOf(query.path(),query.path(anchorId="entry-c")))
    val api=HostApi()
    val repo=DiaryRepository(ReadingEngine(api))
    val reads=DiaryReadRepository(repo)
    api.bodies[query.path()]=response(first,cursor)
    api.bodies[query.path(cursor)]=response(next,null)
    reads.refreshStory(repo.stamp)
    check(repo.state.value.phase=="READY"&&repo.state.value.rows.map{it.getString("id")}==listOf("entry-a","entry-b"))
    api.statuses[query.path(cursor)]=503
    reads.moreStory(repo.stamp)
    check(reads.story.value.dated.failed&&reads.story.value.dated.more)
    check(repo.state.value.rows.map{it.getString("id")}==expected("arch02-page-retry","retainedIds"))
    api.statuses.remove(query.path(cursor))
    reads.moreStory(repo.stamp)
    check(repo.state.value.rows.map{it.getString("id")}==expected("arch02-page-retry","finalIds"))
    val count=api.requests.size
    reads.moreStory(repo.stamp)
    check(api.requests.size==count)
    check(repo.state.value.rows.map{it.getString("id")}==expected("arch02-no-more","unchangedIds"))
    reads.refreshStory(repo.stamp)
    check(api.requests.last().validator!=null&&repo.state.value.rows.size==4)
    api.statuses[query.path()]=0
    repo.state.value=repo.state.value.copy(storyAnchor="entry-row-entry-c")
    reads.refreshStory(repo.stamp)
    check(reads.story.value.dated.failed&&repo.state.value.rows.size==4&&repo.state.value.storyAnchor=="entry-row-entry-c")
    check(repo.state.value.rows.map{it.getString("id")}==expected("arch02-offline-return","retainedIds"))
    check(api.requests.none{it.path=="/api/v2/entries"})
    val cold=DiaryRepository(repo.engine)
    cold.state.value=cold.state.value.copy(storyAnchor="entry-row-entry-c")
    val coldReads=DiaryReadRepository(cold)
    coldReads.refreshStory(cold.stamp)
    check(cold.state.value.rows.map{it.getString("id")}==repo.state.value.rows.map{it.getString("id")})
    val other=DiaryRepository(repo.engine,PageStamp(RequestScope(accountKey="ping")))
    val otherReads=DiaryReadRepository(other)
    otherReads.refreshStory(other.stamp)
    check(other.state.value.phase=="NETWORK_ERROR"&&other.state.value.rows.isEmpty())

    val prior=DiaryEntryQuery(date=LocalDate.parse("2026-11-10"))
    api.bodies[prior.path()]=response(listOf(cards.getValue("entry-prior")),null,"prior-snapshot")
    val arrived=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
    api.before={path->if(path==query.path()){arrived.complete(Unit);release.await()}}
    api.statuses.remove(query.path())
    val delayed=async{reads.refreshStory(repo.stamp)}
    arrived.await()
    repo.activeNonce="page-two"
    val second=PageStamp(nonce="page-two")
    repo.state.value=repo.state.value.copy(reading=StoryReading(calendar=true,timelineDay="2026-11-10"))
    reads.refreshStory(second)
    release.complete(Unit);delayed.await();api.before=null
    check(repo.state.value.rows.map{it.getString("id")}==expected("arch02-change-day","finalIds"))

    repo.state.value=repo.state.value.copy(reading=StoryReading(calendar=true,timelineDay="2026-11-11"))
    reads.refreshStory(second)
    reads.changed(second,"entry-a",LocalDate.parse("2026-11-11"),favorite=false,revision=3,orderRevision=2)
    check(repo.privateReads.snapshot(second,prior.path())!=null){"An unrelated date cache must survive favorite invalidation"}
    val month=YearMonth.parse("2026-11")
    api.bodies[diaryDaysPath(month)]=JSONObject().put("snapshot","marks-snapshot").put("days",JSONArray(listOf(JSONObject().put("date","2026-11-11").put("count",4)))).put("undatedCount",1)
    reads.readMarks(second,month)
    check(reads.marks.value[month]?.marks?.dates==setOf(LocalDate.parse("2026-11-11")))
    api.statuses[diaryDaysPath(month)]=0
    reads.readMarks(second,month)
    check(reads.marks.value[month]?.failed==true&&reads.marks.value[month]?.marks?.dates?.size==1)
    val legacyApi=HostApi()
    val legacyRepo=DiaryRepository(ReadingEngine(legacyApi))
    legacyApi.statuses[query.path()]=404
    legacyApi.bodies["/api/v2/entries"]=JSONObject().put("entries",JSONArray(cards.values.toList()))
    val legacyReads=DiaryReadRepository(legacyRepo)
    legacyReads.refreshStory(legacyRepo.stamp)
    check(legacyRepo.state.value.phase=="READY"&&legacyReads.story.value.dated.window?.snapshot==null)
    check(legacyApi.requests.map{it.path}==listOf(query.path(),"/api/v2/entries"))
    legacyApi.statuses[query.path()]=0
    legacyApi.statuses["/api/v2/entries"]=0
    val legacyOffline=DiaryRepository(legacyRepo.engine)
    DiaryReadRepository(legacyOffline).refreshStory(legacyOffline.stamp)
    check(legacyOffline.state.value.phase=="READY"&&legacyOffline.state.value.refreshFailed)
    check(legacyApi.requests.last().path==query.path())
    for((status,code)in listOf(409 to "CURSOR_STALE",400 to "INVALID_CURSOR")){
        val staleApi=HostApi()
        val staleRepo=DiaryRepository(ReadingEngine(staleApi))
        val staleReads=DiaryReadRepository(staleRepo)
        staleApi.bodies[query.path()]=response(first,cursor)
        staleReads.refreshStory(staleRepo.stamp)
        staleApi.bodies[query.path()]=response(listOf(JSONObject(cards.getValue("entry-a").toString()).put("id","entry-new"),cards.getValue("entry-a")),"fresh-page.signature","fresh-snapshot")
        staleApi.statuses[query.path(cursor)]=status
        staleApi.bodies[query.path(cursor)]=JSONObject().put("code",code)
        staleReads.moreStory(staleRepo.stamp)
        check(staleReads.story.value.dated.rows.take(2).map{it.getString("id")}==expected("arch02-stale-chain","freshFirstIds")){"$code must rebuild the current query"}
        check(staleReads.story.value.dated.rows.map{it.getString("id")}.distinct().size==staleReads.story.value.dated.rows.size)
        check(staleApi.requests.none{it.path=="/api/v2/entries"})
    }
    api.statuses[query.path()]=403
    reads.refreshStory(second)
    check(repo.state.value.phase=="FORBIDDEN"&&repo.state.value.rows.isEmpty())
    val historySeed=(seed["history"] as List<*>).single() as Map<*,*>
    val historyId=historySeed["historyId"] as String
    val historyEntry=historySeed["entryId"] as String
    val historyRow=JSONObject().put("historyId",historyId).put("fromRevision",historySeed["fromRevision"])
        .put("toRevision",historySeed["toRevision"]).put("actorRole",historySeed["actorRole"]).put("deleted",historySeed["deleted"])
    val historyApi=HostApi()
    val historyRepo=DiaryRepository(ReadingEngine(historyApi))
    historyRepo.state.value=historyRepo.state.value.copy(screen=Screen.HISTORY)
    historyApi.bodies[diaryHistoryPath(historyEntry)]=JSONObject().put("snapshot","history-one").put("history",JSONArray(listOf(historyRow))).put("nextCursor",JSONObject.NULL)
    historyApi.bodies[diaryHistoryPath(historyEntry,historyId=historyId)]=JSONObject(historyRow.toString())
        .put("snapshot",JSONObject().put("entry",JSONObject().put("id",historyEntry).put("text",historySeed["text"]))
            .put("links",JSONArray()).put("deleted",historySeed["deleted"]))
    val historyReads=DiaryReadRepository(historyRepo)
    historyApi.bodies["/api/v2/entries/$historyEntry"]=cards.getValue(historyEntry)
    historyReads.loadHistory(historyRepo.stamp,historyEntry)
    check(historyRepo.state.value.history.map{it.getString("historyId")}==expected("arch02-history-snapshot","historyIds"))
    val historical=historyReads.historySnapshot(historyRepo.stamp,historyEntry,historyId,fresh=false)
    check(historical.getJSONObject("snapshot").getJSONObject("entry").getString("text")== (cases.getValue("arch02-history-snapshot")["expected"] as Map<*,*>)["text"])
    historyApi.statuses[diaryHistoryPath(historyEntry,historyId=historyId)]=0
    check(historyReads.historySnapshot(historyRepo.stamp,historyEntry,historyId,fresh=false).toString()==historical.toString())
    var freshFailed=false
    try{historyReads.historySnapshot(historyRepo.stamp,historyEntry,historyId,fresh=true)}catch(_:java.io.IOException){freshFailed=true}
    check(freshFailed){"Restore verification must freshly read its selected snapshot"}
    historyApi.statuses["/api/v2/entries/$historyEntry"]=0
    historyApi.statuses[diaryHistoryPath(historyEntry)]=0
    val offlineHistoryRepo=DiaryRepository(historyRepo.engine)
    offlineHistoryRepo.state.value=offlineHistoryRepo.state.value.copy(screen=Screen.HISTORY)
    val offlineHistoryReads=DiaryReadRepository(offlineHistoryRepo)
    offlineHistoryReads.loadHistory(offlineHistoryRepo.stamp,historyEntry)
    check(offlineHistoryRepo.state.value.phase=="READY"&&offlineHistoryReads.history.value.failed&&offlineHistoryRepo.state.value.history.size==1){"A cached history index and current-entry metadata remain readable offline"}
    val mutationFailures=coldMutationCacheChecks(sharedDetail)+evictedMutationCursorChecks(cards)
    check(mutationFailures.isEmpty()){"Mutation invalidation leaked cached rows:\n"+mutationFailures.joinToString("\n")}
    println("Mutation cache invalidation checks passed (6 cold mutation scenarios, 4 evicted cursor scenarios)")
    println("ARCH-02 actual Android repository/cache/scoping host checks passed")
}
