package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.sync.allowedLabApiPath
import java.time.LocalDate
import java.time.YearMonth
import java.io.File
import groovy.json.JsonSlurper
import groovy.json.JsonOutput
import org.json.JSONObject
import org.json.JSONArray

private fun json(value: Any?): JSONObject = JSONObject(JsonOutput.toJson(value))
private fun card(seed: JSONObject): JSONObject = JSONObject()
    .put("id",seed.getString("id")).put("revision",seed.getLong("revision")).put("orderRevision",seed.getLong("orderRevision"))
    .put("date",StoryReadingPolicy.date(seed.optString("date"))?.toString()?:JSONObject.NULL)
    .put("time",seed.opt("time")?:JSONObject.NULL).put("authorRole",seed.optString("owner_role","unknown"))
    .put("textPreview",seed.getString("text")).put("textTruncated",false)
    .put("mood",JSONObject.NULL).put("moodOptionId",JSONObject.NULL).put("stickerId",JSONObject.NULL)
    .put("favorite",seed.optBoolean("favorite")).put("memorial",seed.optBoolean("memorial"))
    .put("photos",seed.optJSONArray("photos")?:JSONArray()).also { if(seed.has("assetId"))it.put("assetId",seed.getString("assetId")) }

private fun query(values: Map<*,*>): DiaryEntryQuery = DiaryEntryQuery(
    date=(values["date"] as? String)?.let(LocalDate::parse),from=(values["from"] as? String)?.let(LocalDate::parse),
    to=(values["to"] as? String)?.let(LocalDate::parse),undated=values["undated"]=="1",favorite=values["favorite"]=="1",
    author=values["author"] as? String,text=values["q"] as? String,limit=(values["limit"] as? Number)?.toInt()?:24
)

private fun page(rows: List<JSONObject>,cursor: String?,snapshot:String="same-snapshot"): JSONObject = JSONObject()
    .put("snapshot",snapshot).put("entries",JSONArray(rows)).put("nextCursor",cursor?:JSONObject.NULL)

private fun expectRejected(block:()->Unit) {
    var rejected=false
    try{block()}catch(_:IllegalStateException){rejected=true}catch(_:IllegalArgumentException){rejected=true}
    check(rejected){"Invalid page must be rejected"}
}

fun main(args: Array<String>) {
    check(allowedLabApiPath("GET", "/api/v3/entries?date=2026-11-11&limit=24")) {
        "LabApi must allow a v3 diary date query"
    }
    check(allowedLabApiPath("GET", "/api/v3/entry-days?month=2026-11"))
    check(allowedLabApiPath("GET", "/api/v3/entries/entry-a/history"))
    check(allowedLabApiPath("GET", "/api/v3/entries/entry-a/history/version-a"))
    check(!allowedLabApiPath("PUT", "/api/v3/entries/entry-a"))
    check(!allowedLabApiPath("GET", "/api/v3/entries/entry-a/unknown"))
    check(DiaryEntryQuery(author="unknown").path().contains("author=unknown"))
    val source=JsonSlurper().parse(File(args.single())) as Map<*,*>
    val seeds=source["seed"] as Map<*,*>
    val entries=(seeds["entries"] as List<*>).map(::json).associate{it.getString("id") to card(it)}
    val fixtures=(source["fixtures"] as List<*>).map{it as Map<*,*>}
    val loaded=mutableMapOf<String,DiaryReadWindow>()
    for(fixture in fixtures){
        val input=fixture["input"] as Map<*,*>
        val expected=fixture["expected"] as Map<*,*>
        when(input["check"]){
            "list"->{
                val query=query(input["query"] as Map<*,*>)
                val pages=expected["pages"] as List<*>
                var window:DiaryReadWindow?=null
                for((index,value)in pages.withIndex()){
                    val ids=(value as List<*>).map{it as String}
                    val next=if(index+1==pages.size)null else "page${index+1}.signature"
                    val decoded=readDiaryEntries(page(ids.map(entries::getValue),next),query)
                    window=window?.append(checkNotNull(window.nextCursor),decoded,"id")?:decoded
                    check(decoded.rows.map{it.getString("id")}==ids)
                }
                val result=checkNotNull(window)
                check(result.nextCursor==null)
                loaded[fixture["fixtureId"] as String]=result
            }
            "days"->{
                val values=input["query"] as Map<*,*>
                val month=(values["month"] as? String)?.let(YearMonth::parse)?:YearMonth.from(LocalDate.parse(values["from"] as String))
                val body=json(expected).put("snapshot","calendar-snapshot")
                val marks=readDiaryDays(body,month)
                check(marks.undatedCount==(expected["undatedCount"] as Number).toLong())
                check(marks.dates== (expected["days"] as List<*>).map{LocalDate.parse((it as Map<*,*>)["date"] as String)}.toSet())
            }
            "error"->expectRejected{query(input["query"] as Map<*,*>).path(cursor=(input["query"] as Map<*,*>)["cursor"] as String)}
            "history"->{
                val historySeeds=(seeds["history"] as List<*>).map(::json)
                val rows=historySeeds.map{JSONObject().put("historyId",it.getString("historyId")).put("fromRevision",it.getLong("fromRevision")).put("toRevision",it.getLong("toRevision")).put("actorRole",it.getString("actorRole")).put("deleted",it.getBoolean("deleted"))}
                val body=JSONObject().put("snapshot","history-snapshot").put("history",JSONArray(rows)).put("nextCursor",JSONObject.NULL)
                val decoded=readDiaryHistory(body)
                check(decoded.rows.map{it.getString("historyId")}==expected["historyIds"])
                val h=historySeeds.single()
                val detail=JSONObject(rows.single().toString()).put("snapshot",JSONObject().put("entry",JSONObject().put("id",h.getString("entryId")).put("text",h.getString("text"))).put("links",JSONArray()).put("deleted",h.getBoolean("deleted")))
                val value=readDiarySnapshot(detail,h.getString("entryId"),h.getString("historyId"))
                check(value.getJSONObject("snapshot").getJSONObject("entry").getString("text")==expected["text"])
            }
        }
    }
    val complete=loaded.getValue("arch02-ordered-journey")
    val query=DiaryEntryQuery(date=LocalDate.parse("2026-11-11"),limit=2)
    val first=readDiaryEntries(page(listOf(entries.getValue("entry-a"),entries.getValue("entry-b")),"page1.signature"),query)
    check(complete.resumed(first).rows.map{it.getString("id")}==complete.rows.map{it.getString("id")})
    val repeated=readDiaryEntries(page(listOf(entries.getValue("entry-c")),"page1.signature"),query)
    expectRejected{first.append("page1.signature",repeated,"id")}
    expectRejected{first.append("page1.signature",readDiaryEntries(page(listOf(entries.getValue("entry-a")),null),query),"id")}
    val changed=readDiaryEntries(page(first.rows,null,"changed-snapshot"),query)
    expectRejected{first.append("page1.signature",changed,"id")}
    check(complete.resumed(changed).snapshot=="changed-snapshot")
    expectRejected{readDiaryEntries(page(listOf(entries.getValue("entry-prior")),null),query)}
    val legacy=loaded.getValue("arch02-undated").rows.single()
    check(legacy.getString("assetId")=="asset-legacy"&&legacy.getJSONArray("photos").length()==0)
    val multi=entries.getValue("entry-a").getJSONArray("photos")
    check(multi.length()==3&&multi.getJSONObject(0).getString("assetId")==multi.getJSONObject(1).getString("assetId"))
    val contractCases=fixtures.count{(it["input"] as Map<*,*>)["check"] in setOf("list","days","history","error")}
    println("ARCH-02 Android shared fixture route/parser/window checks passed ($contractCases contract cases)")
}
