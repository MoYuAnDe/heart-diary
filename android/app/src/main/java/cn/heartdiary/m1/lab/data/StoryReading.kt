package cn.heartdiary.m1.lab.data

import java.time.LocalDate
import java.time.YearMonth

data class StoryReading(val calendar:Boolean=false,val month:String?=null,val day:String?=null,val favoritesOnly:Boolean=false,val unknownOnly:Boolean=false,val timelineDay:String?=null)
data class StorySearchOrigin(val reading:StoryReading,val scroll:Int){
 fun cancelScroll(latest:StoryReading)=if(latest==reading)scroll else 0
}
data class ReadingRow(val id:String,val date:String?,val favorite:Boolean,val text:String="",val time:String?=null)
object StoryReadingPolicy {
 fun date(raw:String?):LocalDate?=try{raw?.takeIf{it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))}?.let{LocalDate.parse(it).takeIf{d->d.year in 1..9999}}}catch(_:Exception){null}
 fun month(raw:String?):YearMonth?=try{raw?.takeIf{it.matches(Regex("[0-9]{4}-[0-9]{2}"))}?.let{YearMonth.parse(it).takeIf{m->m.year in 1..9999}}}catch(_:Exception){null}
 fun select(rows:List<ReadingRow>,selection:StoryReading,query:String=""):List<ReadingRow> = rows.filter{r->
  val d=date(r.date)
  (!selection.favoritesOnly||r.favorite)&&(query.isBlank()||r.text.contains(query))&&
   if(selection.unknownOnly)d==null else (selection.month==null||d?.let{YearMonth.from(it).toString()}==selection.month)&&(!selection.calendar||selection.day==null||d?.toString()==selection.day)
 }.sortedWith(compareByDescending<ReadingRow>{date(it.date)}.thenByDescending{if(date(it.date)!=null&&it.time?.matches(Regex("([01][0-9]|2[0-3]):[0-5][0-9]"))==true)it.time else ""})
 fun cells(month:String):List<LocalDate?> {
  val m=requireNotNull(month(month));val days=mutableListOf<LocalDate?>();repeat(m.atDay(1).dayOfWeek.value-1){days.add(null)};for(n in 1..m.lengthOfMonth())days.add(m.atDay(n));while(days.size%7!=0)days.add(null);return days
 }
 fun encode(value:StoryReading):String=(listOf(if(value.calendar)"C"else"L",value.month?:"*",value.day?:"*",if(value.favoritesOnly)"1"else"0",if(value.unknownOnly)"1"else"0")+listOfNotNull(value.timelineDay)).joinToString("|")
 fun decode(value:String?):StoryReading {
  val p=value?.split('|')?:return StoryReading();if(p.size !in 5..6||p[0] !in listOf("C","L")||p[3] !in listOf("0","1")||p[4] !in listOf("0","1")||(p[1]!="*"&&month(p[1])==null)||(p[2]!="*"&&date(p[2])==null)||(p.size==6&&date(p[5])==null))return StoryReading()
  return StoryReading(p[0]=="C",p[1].takeUnless{it=="*"},p[2].takeUnless{it=="*"},p[3]=="1",p[4]=="1",p.getOrNull(5))
 }
 fun today():LocalDate=LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
 /** Normalize selection without turning the month timeline into a one-day query. */
 fun timeline(selection:StoryReading):StoryReading {
  val selectedDay=date(selection.timelineDay)?:date(selection.day)?:today()
  val selectedMonth=month(selection.month)?:YearMonth.from(selectedDay)
  return selection.copy(month=selectedMonth.toString(),day=selectedDay.toString().takeIf{selection.calendar},unknownOnly=false,timelineDay=selectedDay.toString())
 }
 /** The previous build saved its day-only page as L|*|*|0|0|date. Keep that date in Calendar. */
 fun restore(value:String?):StoryReading {
  val saved=decode(value)
  val dayOnly=!saved.calendar&&saved.month==null&&saved.day==null&&saved.timelineDay!=null
  return timeline(if(dayOnly)saved.copy(calendar=true)else saved)
 }
}

/** Each bottom-navigation destination retains its own selection; detail/back keeps the exact reading. */
internal data class StoryReadingTabs(
 val stories:StoryReading=StoryReadingPolicy.timeline(StoryReading()),
 val calendar:StoryReading=StoryReadingPolicy.timeline(StoryReading(calendar=true))
){
 fun resolve(selection:StoryReading?):StoryReading {
  if(selection==null)return stories
  val onlyMode=selection.month==null&&selection.day==null&&selection.timelineDay==null&&!selection.favoritesOnly&&!selection.unknownOnly
  return StoryReadingPolicy.timeline(if(onlyMode)if(selection.calendar)calendar else stories else selection)
 }
 fun remember(selection:StoryReading):StoryReadingTabs {
  val normalized=StoryReadingPolicy.timeline(selection)
  return if(normalized.calendar)copy(calendar=normalized)else copy(stories=normalized)
 }
 companion object {
  fun restore(stories:String?,calendar:String?):StoryReadingTabs {
   val previous=StoryReadingPolicy.restore(stories)
   var tabs=StoryReadingTabs().remember(previous)
   if(!calendar.isNullOrBlank())tabs=tabs.remember(StoryReadingPolicy.restore(calendar).copy(calendar=true))
   return tabs
  }
 }
}
