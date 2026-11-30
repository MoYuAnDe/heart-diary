package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.HostEngine
import cn.heartdiary.m1.lab.RequestStamp
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

// Synthetic account/page and in-memory IO only. NotificationsRepository itself is real.
data class PageStamp(val scope:RequestStamp,val nonce:String="page-a")
enum class Screen { NOTIFICATIONS, HOME, SUGGESTION_EDITOR, NOTE_EDITOR, COMMENTS, DETAIL, QUESTION_DAY }
data class DiaryPage(val stamp:PageStamp?=null,val screen:Screen=Screen.NOTIFICATIONS,val id:String?=null,val phase:String="READY",val rows:List<JSONObject> = emptyList(),val panel:JSONObject?=null,val filter:String="all",val scroll:Int=0,val notice:String="",val busy:Boolean=false)
internal object ReferenceReadRuntimeProbe {suspend fun reply(p:PageStamp,path:String,status:Int){}}
class LocalDraftDeletion
class PrivateDraftSubmission
class DiaryRepository(val engine:HostEngine) {
 val state=MutableStateFlow(DiaryPage())
 var active=PageStamp(RequestStamp())
 internal val data=fixturePageData(engine)
 internal val privateReads=fixturePrivateReads(this)
 fun current(p:PageStamp)=p==active
 suspend fun scroll(p:PageStamp,value:Int){check(current(p));state.value=state.value.copy(scroll=value)}
 suspend fun go(p:PageStamp,screen:Screen,id:String,filter:String=""){check(current(p));active=p.copy(nonce="page-b");state.value=DiaryPage(active,screen,id,filter=filter)}
}
