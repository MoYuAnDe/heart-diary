package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.DraftPresentation
import cn.heartdiary.m1.lab.DraftReview
import cn.heartdiary.m1.lab.OutboxView
import cn.heartdiary.m1.lab.RequestStamp
import org.json.JSONObject
import java.util.UUID

enum class Screen { ABOUT, ACCOUNT_SECURITY, PASSWORD_CHANGE, ACCOUNT_ADMIN, ACCOUNT_DEVICES, CATALOG_ADMIN, MONTHLY_MEMORIES, MONTHLY_MEMORY, MONTHLY_EDITOR, ALBUM, ALBUM_DETAIL, ALBUM_EDITOR, FOOTPRINTS, FOOTPRINT_CITY, SUGGESTIONS, SUGGESTION_EDITOR, NOTIFICATIONS, HOME, OURS, EVENTS, EVENT_EDITOR, WISHES, WISH_EDITOR, NOTES, NOTE_EDITOR, COMMENTS, COMMENT_EDITOR, MOODS, QUESTIONS, QUESTION_DAY, QUESTION_CATALOG, PROFILE, START_DATE, STORIES, DRAFTS, DETAIL, EDITOR, HISTORY, TRASH, CONFLICTS }
data class PageStamp(val scope:RequestStamp,val nonce:String=UUID.randomUUID().toString())
data class StoryFolds(val notes:Boolean=false,val undated:Boolean=false)
enum class PageMotion { TAB, FORWARD, BACK }
data class PageTransition(val motion:PageMotion,val fromNonce:String)

data class DiaryPage(val stamp:PageStamp?=null,val screen:Screen=Screen.STORIES,val id:String?=null,val phase:String="LOADING",val entry:JSONObject?=null,val rows:List<JSONObject> = emptyList(),val editor:DraftPresentation?=null,val history:List<JSONObject> = emptyList(),val operations:List<OutboxView> = emptyList(),val filter:String="",val scroll:Int=0,val notice:String="",val busy:Boolean=false,val progress:Map<String,Long> = emptyMap(),val catalogs:JSONObject?=null,val formPending:Boolean=false,val editorReviewRequired:Boolean=false,val trashPreviews:Map<String,TrashPreview> = emptyMap(),val panel:JSONObject?=null,val reading:StoryReading=StoryReading(),val commentParentPhase:String="IDLE",val catalogPhase:String="IDLE",val searchOpen:Boolean=false,val refreshing:Boolean=false,val refreshFailed:Boolean=false,val homeDrafts:List<JSONObject> = emptyList(),val searchSession:Long=0,val focusSearch:Boolean=false,val searchOrigin:StorySearchOrigin?=null,val savedHomeEntryId:String?=null,val storyFolds:StoryFolds=StoryFolds(),val albumAnchor:String?=null,val storyAnchor:String?=null,val featureListReturn:FeatureListReturn=FeatureListReturn(),val catalogRefreshing:Boolean=false,
 val transition:PageTransition?=null,val tabReselection:Long=0)
/** Test-only response ordering at the real GET boundary, never a substitute response. */
internal object ReferenceReadRuntimeProbe {
 @Volatile var afterReply:(suspend(PageStamp,String,Int)->Unit)?=null
 suspend fun reply(p:PageStamp,kind:String,status:Int){if(cn.heartdiary.m1.lab.BuildConfig.DEBUG)afterReply?.invoke(p,kind,status)}
}
class PageCommand internal constructor(val stamp:PageStamp,val id:String,val method:String,val path:String,val envelope:String,val confirmation:String?=null)
class ConflictReview internal constructor(val page:PageStamp,val local:DraftReview,val remote:JSONObject)


/** Projection of the active page. The presentation owns the flow and the page scope. */
internal class PageAccess(
    val current: (PageStamp) -> Boolean,
    private val snapshot: () -> DiaryPage,
    private val publish: (DiaryPage) -> Unit,
    val localDraftRemoved: (PageStamp, String) -> Unit,
) {
    var value: DiaryPage
        get() = snapshot()
        set(value) = publish(value)
}
