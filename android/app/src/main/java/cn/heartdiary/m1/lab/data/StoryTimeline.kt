package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

/** null means that a section could not be read. An empty list means confirmed empty. */
internal data class StoryDayMood(val role:String,val emoji:String,val label:String)
internal data class StoryDayRead(val moods:List<StoryDayMood>?,val notes:List<JSONObject>?)

private suspend fun <T> storyRead(block:suspend ()->T):T?=try{block()}catch(e:CancellationException){throw e}catch(_:Exception){null}

internal suspend fun readStoryDay(day:String,get:suspend(String)->ApiReply):StoryDayRead=coroutineScope {
 val selected=checkNotNull(StoryReadingPolicy.date(day))
 val moods=async {storyRead {
  val r=get("/api/v2/daily-moods?date=$day")
  check(r.status==200&&r.body.optString("date")==day)
  val array=r.body.getJSONArray("dailyMoods")
  val options=r.body.getJSONArray("options")
  val labels=(0 until options.length()).map(options::getJSONObject).associate{it.getString("moodKey") to it.getString("label")}
  (0 until array.length()).map{index->
   val row=array.getJSONObject(index);val role=row.getString("role")
   check(row.getString("date")==day&&role in listOf("peng","ping"))
   StoryDayMood(role,row.optString("emoji"),labels[row.optString("moodKey")].orEmpty())
  }.also{rows->check(rows.distinctBy{it.role}.size==rows.size)}
 }}
 val notes=async {storyRead {
  val rows=linkedMapOf<String,JSONObject>();val cursors=mutableSetOf<String>()
  var cursor:String?=null;var scoped=true
  do{
   val query=listOfNotNull(if(scoped)"date=$day"else null,cursor?.let{"cursor=$it"}).joinToString("&")
   val r=get("/api/v2/small-notes"+if(query.isEmpty())""else "?$query")
   check(r.status==200)
   // Older servers ignore the date parameter. Reuse their ordered cursor
   // until the first earlier day; never present other dates as this day's notes.
   scoped=r.body.has("date")
   if(scoped)check(r.body.optString("date")==day)
   val page=r.body.getJSONArray("notes");check(page.length()<=20)
   var earlier=false
   for(i in 0 until page.length()){
    val row=page.getJSONObject(i);val date=StoryReadingPolicy.date(row.optString("date"))
    if(scoped)check(date==selected)
    if(date==selected)rows.putIfAbsent(checkedNoteId(row.getString("id")),row)
    if(date!=null&&date<selected)earlier=true
   }
   cursor=if(earlier&&!scoped)null else r.body.optString("nextCursor").takeUnless{it.isBlank()||it=="null"}?.also{check(it.matches(Regex("[A-Za-z0-9_-]{1,640}"))&&cursors.add(it))}
  }while(cursor!=null)
  rows.values.toList()
 }}
 StoryDayRead(moods.await(),notes.await())
}
