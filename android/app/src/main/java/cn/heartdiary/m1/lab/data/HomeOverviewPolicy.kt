package cn.heartdiary.m1.lab.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal data class HomeRelationship(val value:String,val detail:String="")
internal data class HomeMeeting(val id:String,val date:String,val title:String,val days:Long)

/** Read-only presentation of existing home/events data. No device clock or persisted state. */
internal object HomeOverviewPolicy {
 private val datePattern=Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
 private val idPattern=Regex("[A-Za-z0-9_-]{1,80}")
 private val quotes=listOf(
  "今天发生的小事，也可以写给彼此。",
  "平常的一天，也有值得记下的事。",
  "忙归忙，也别忘了好好吃饭。",
  "今天也记得对自己好一点。",
  "慢慢来，日子里的小事可以慢慢分享。",
  "见面前，想说的话先记在这里。",
  "一天结束时，记得和彼此说声晚安。",
  "认真生活的样子，也值得被记下来。",
  "不用每天都特别，平常的日子也值得记录。",
  "愿今天有一件小事，让你心情好一点。",
  "我们的故事，就在这些普通的日子里。",
  "有空时，听听彼此今天过得怎么样。"
 )

 private fun date(value:Any?):LocalDate? {
  if(value !is String||!datePattern.matches(value))return null
  return try{LocalDate.parse(value).takeIf{it.toString()==value}}catch(_:Exception){null}
 }

 fun relationship(home:JSONObject):HomeRelationship {
  val unavailable=HomeRelationship("在一起的天数暂时无法获取")
  val couple=home.optJSONObject("couple")?:return unavailable
  val start=couple.optJSONObject("start")?:return unavailable
  if(start.has("date")&&start.isNull("date"))return HomeRelationship("还未设置","相恋起点尚未设置")
  val startDate=date(start.opt("date"))?:return unavailable
  val raw=couple.opt("daysTogether") as? Number?:return unavailable
  val days=raw.toLong()
  if(!raw.toDouble().isFinite()||raw.toDouble()!=days.toDouble()||days<0)return unavailable
  // The server already handles inclusive counting and future starts. Never recompute it here.
  return HomeRelationship(if(days==0L)"设置相恋起点后开始记录"else"第${days}天",startDate.toString().replace('-','.')+" 起")
 }

 /** Match events-contract.mjs: explicit meeting takes precedence over legacy title inference. */
 private fun validMeeting(event:JSONObject):LocalDate? {
  if(!event.isNull("deletedAt")||event.optJSONObject("display")?.optString("phase")=="invalid")return null
  val id=event.opt("id") as? String?:return null
  val title=event.opt("title") as? String?:return null
  val annual=event.opt("annual") as? Boolean?:return null
  if(!idPattern.matches(id)||title.trim().length !in 1..60)return null
  if(event.has("sample")&&event.opt("sample") !is Boolean)return null
  if(event.has("meeting")&&event.opt("meeting") !is Boolean)return null
  val meeting=if(event.has("meeting"))event.opt("meeting")==true else !annual&&title.contains("见面")
  if(!meeting||annual)return null
  val start=date(event.opt("date"))?:return null
  if(event.has("endDate")){
   val end=event.opt("endDate") as? String?:return null
   if(end.isNotEmpty()&&(date(end)?.let{it>=start}!=true))return null
  }
  return start
 }

 fun nearestMeeting(today:String,events:JSONArray):HomeMeeting? {
  val businessDay=requireNotNull(date(today)){"INVALID_HOME_BUSINESS_DATE"}
  return (0 until events.length()).mapNotNull { index->
   val event=events.optJSONObject(index)?:return@mapNotNull null
   val start=validMeeting(event)?:return@mapNotNull null
   if(start<businessDay)return@mapNotNull null
   HomeMeeting(event.getString("id"),start.toString(),event.getString("title"),start.toEpochDay()-businessDay.toEpochDay())
  }.minWithOrNull(compareBy<HomeMeeting>{it.date}.thenBy{it.id})
 }

 fun dailyQuote(today:String):String? {
  val businessDay=date(today)?:return null
  return quotes[Math.floorMod(businessDay.toEpochDay(),quotes.size.toLong()).toInt()]
 }
}
