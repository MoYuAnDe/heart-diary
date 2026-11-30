package cn.heartdiary.m1.lab.data

fun main(){
 val rows=listOf(ReadingRow("year-end","2023-12-31",true),ReadingRow("new-year","2024-01-01",false),ReadingRow("leap-a","2024-02-29",true),ReadingRow("leap-b","2024-02-29",false),ReadingRow("unknown",null,true),ReadingRow("empty","",false),ReadingRow("bad-leap","2023-02-29",false),ReadingRow("later","2025-02-28",true))
 var passed=0
 fun checkCase(name:String,body:()->Unit){try{body();println("ok - $name");passed++}catch(e:Throwable){println("not ok - $name");throw e}}
 fun ids(s:StoryReading)=StoryReadingPolicy.select(rows,s).map{it.id}
 checkCase("month uses diary date and keeps same-day stories"){check(ids(StoryReading(month="2024-02"))==listOf("leap-a","leap-b"))}
 checkCase("shared favorites intersect month"){check(ids(StoryReading(month="2024-02",favoritesOnly=true))==listOf("leap-a"))}
 checkCase("unfiltered list keeps unknown dates"){check(ids(StoryReading()).toSet()==rows.map{it.id}.toSet())}
 checkCase("unknown and impossible dates are explicitly available"){check(ids(StoryReading(unknownOnly=true))==listOf("unknown","empty","bad-leap"));check(ids(StoryReading(unknownOnly=true,favoritesOnly=true))==listOf("unknown"))}
 checkCase("empty day differs from a month with multiple stories"){check(ids(StoryReading(calendar=true,month="2024-02",day="2024-02-28")).isEmpty());check(ids(StoryReading(calendar=true,month="2024-02",day="2024-02-29")).size==2)}
 checkCase("cross-year month and selected date do not mix"){check(ids(StoryReading(month="2023-12"))==listOf("year-end"));check(ids(StoryReading(calendar=true,month="2024-01",day="2023-12-31")).isEmpty())}
 checkCase("strict calendar date without upload-time fallback"){check(StoryReadingPolicy.date("2024-02-29")!=null);for(raw in listOf(null,"","2023-02-29","2024-13-01","2024-01-01T00:00:00Z"," 2024-01-01","0000-01-01"))check(StoryReadingPolicy.date(raw)==null)}
 checkCase("real leap grid, Monday first"){val grid=StoryReadingPolicy.cells("2024-02");check(grid.take(3).all{it==null});check(grid.filterNotNull().size==29);check(grid.last{it!=null}!!.dayOfMonth==29);check(grid.size%7==0);check(StoryReadingPolicy.cells("2100-02").filterNotNull().size==28)}
 checkCase("query composes with calendar filters"){check(StoryReadingPolicy.select(rows.map{it.copy(text=it.id)},StoryReading(month="2024-02"),"leap-b").single().id=="leap-b")}
 checkCase("same selection survives durable navigation"){val s=StoryReading(true,"2024-02","2024-02-29",true);check(StoryReadingPolicy.decode(StoryReadingPolicy.encode(s))==s);check(StoryReadingPolicy.decode("bad") == StoryReading());check(StoryReadingPolicy.decode("C|2024-99|2024-02-29|1|0")==StoryReading())}
 checkCase("original story ordering uses date descending, unknown dates retained last"){check(ids(StoryReading())==listOf("later","leap-a","leap-b","new-year","year-end","unknown","empty","bad-leap"))}
 checkCase("same-day times descending, tied times keep original ordinal"){val tied=listOf(ReadingRow("morning","2024-02-29",false,time="08:00"),ReadingRow("night-a","2024-02-29",false,time="21:00"),ReadingRow("night-b","2024-02-29",false,time="21:00"));check(StoryReadingPolicy.select(tied,StoryReading()).map{it.id}==listOf("night-a","night-b","morning"))}
 checkCase("normalizing calendar keeps its month, favorite filter and selected date"){
  val old=StoryReading(calendar=true,month="2024-02",day="2024-02-28",favoritesOnly=true,unknownOnly=true,timelineDay="2024-02-29")
  val current=StoryReadingPolicy.timeline(old)
  check(current==StoryReading(calendar=true,month="2024-02",day="2024-02-29",favoritesOnly=true,timelineDay="2024-02-29"))
  check(ids(current)==listOf("leap-a"))
 }
 checkCase("restoring an older date filter without a timeline day still preserves its date"){
  check(StoryReadingPolicy.timeline(StoryReading(calendar=true,day="2024-01-01"))==StoryReading(calendar=true,month="2024-01",day="2024-01-01",timelineDay="2024-01-01"))
 }
 println("$passed reading cases passed")
}
