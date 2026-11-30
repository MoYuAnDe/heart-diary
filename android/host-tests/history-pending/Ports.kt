package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp
import org.json.JSONObject
data class PageStamp(val scope:RequestStamp=RequestStamp(),val nonce:String="page")
enum class Screen {HISTORY,TRASH,STORIES}
data class Preview(val date:String?=null)
data class DiaryPage(val stamp:PageStamp?=null,val phase:String="READY",val id:String?="entry-one",val entry:JSONObject?=null,val rows:List<JSONObject> = emptyList(),val history:List<JSONObject> = emptyList(),val screen:Screen=Screen.HISTORY,val notice:String="",val trashPreviews:Map<String,Preview> = emptyMap())
class PageCommand(val stamp:PageStamp,val id:String,val method:String,val path:String,val envelope:String,val confirmation:String?=null)
fun checkedEntryId(id:String)=id.also{check(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")))}
fun ownsDiaryEntry(role:String,value:JSONObject)=true
object StoryReadingPolicy{fun date(value:String?)=value}
