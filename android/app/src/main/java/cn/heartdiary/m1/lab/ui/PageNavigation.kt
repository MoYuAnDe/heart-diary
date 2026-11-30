package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.LabEngine
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.PageMotion
import cn.heartdiary.m1.lab.data.PageTransition
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.FeatureListReturn
import cn.heartdiary.m1.lab.data.StoryFolds
import cn.heartdiary.m1.lab.data.StoryReading
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import cn.heartdiary.m1.lab.data.StoryReadingTabs
import cn.heartdiary.m1.lab.data.StorySearchOrigin
import cn.heartdiary.m1.lab.data.checkedEntryId
import cn.heartdiary.m1.lab.data.checkedAlbumId
import cn.heartdiary.m1.lab.data.checkedCommentId
import cn.heartdiary.m1.lab.data.checkedMoodDate
import cn.heartdiary.m1.lab.data.checkedNoteId
import cn.heartdiary.m1.lab.data.checkedSuggestionId
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

private data class PageTarget(val screen:Screen,val id:String?=null,val filter:String="",val scroll:Int=0,val reading:StoryReading=StoryReading(),val searchOpen:Boolean=false,val searchOrigin:StorySearchOrigin?=null,val storyFolds:StoryFolds=StoryFolds(),val albumAnchor:String?=null,val storyAnchor:String?=null,val featureListReturn:FeatureListReturn=FeatureListReturn(),val editorIsNew:Boolean?=null)
internal data class TabViewport(val scroll:Int,val storyAnchor:String?=null)
internal class PreparedPageFrame(val publish:()->Boolean,val discard:()->Unit)

private enum class RootTab { HOME, STORIES, CALENDAR, OURS }
private fun rootTab(screen:Screen,calendar:Boolean)=when(screen){
 Screen.HOME->RootTab.HOME
 Screen.STORIES->if(calendar)RootTab.CALENDAR else RootTab.STORIES
 Screen.OURS->RootTab.OURS
 else->null
}
private fun PageTarget.rootTab()=rootTab(screen,reading.calendar)

private val retiredAdminScreens=setOf(
 Screen.ACCOUNT_SECURITY,Screen.PASSWORD_CHANGE,Screen.ACCOUNT_DEVICES,
 Screen.ACCOUNT_ADMIN,Screen.CATALOG_ADMIN,Screen.QUESTION_CATALOG,Screen.START_DATE
)
private fun appDestinationAllowed(screen:Screen,filter:String)=screen !in retiredAdminScreens&&
 !(screen==Screen.MOODS&&filter=="maintenance")

/** Owns the return stack and the nonce used to reject stale page work. */
internal class PageNavigation(
 private val engine:LabEngine,
 private val state:MutableStateFlow<DiaryPage>,
 private val flush:suspend (PageStamp)->Unit,
 private val beforeSwitch:()->Unit,
 private val enter:suspend (PageStamp)->Unit,
 private val beforeTransition:suspend (DiaryPage,Screen,Boolean,PageMotion?)->PreparedPageFrame?={_,_,_,_->null}
){
 private val navigation=Mutex()
 private var returningNonce:String?=null
 private val stack=mutableListOf<PageTarget>()
 @Volatile private var nonce=UUID.randomUUID().toString()
 @Volatile private var closed=false
 private var storyTabs=StoryReadingTabs()
 private val tabPositions=mutableMapOf<RootTab,PageTarget>()
 internal var readTabViewport:((PageStamp)->TabViewport?)?=null
 // Captured on entry, before a first ACK can turn a new draft into a remote entry.
 private var activeEditorIsNew:Boolean?=null

 fun current(p:PageStamp)=ownsNonce(p)&&engine.isCurrentOperation(p.scope)
 fun ownsNonce(p:PageStamp)=!closed&&nonce==p.nonce

 suspend fun adoptRenewedSession(scope:RequestStamp) {
  val reload=navigation.withLock {
   val page=state.value
   val current=page.stamp?:return@withLock null
   if(!ownsNonce(current)||current.scope.sessionGeneration>=scope.sessionGeneration)return@withLock null
   // Keep the route and viewport. Old page work still fails the generation fence.
   val next=PageStamp(current.scope.copy(sessionGeneration=scope.sessionGeneration),current.nonce)
   if(!engine.isCurrentOperation(next.scope))return@withLock null
   state.value=page.copy(stamp=next,busy=false)
   next.takeIf{page.phase=="LOADING"}
  }
  if(reload!=null&&current(reload))enter(reload)
 }
 fun renewNonce():String=UUID.randomUUID().toString().also{nonce=it}
 fun clearStack(){stack.clear()}
 internal fun origins():List<Pair<Screen,StoryReading>> = stack.map{it.screen to it.reading}
 fun close(){closed=true;renewNonce();readTabViewport=null;tabPositions.clear()}

 private fun DiaryPage.target()=PageTarget(screen,id,filter,scroll,reading,searchOpen,searchOrigin,storyFolds,albumAnchor,storyAnchor,featureListReturn,activeEditorIsNew.takeIf{screen==Screen.EDITOR})
 private fun target()=state.value.target()
 private fun departingTarget(p:PageStamp):PageTarget {
  val target=target()
  if(target.rootTab()==null)return target
  val viewport=readTabViewport?.invoke(p)?:return target
  return target.copy(scroll=viewport.scroll.coerceAtLeast(0),storyAnchor=viewport.storyAnchor.takeIf{target.screen==Screen.STORIES})
 }
 private fun navKey(p:PageStamp)="ui-nav|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun list(j:JSONArray)=(0 until j.length()).map{j.getJSONObject(it)}
 private fun PageTarget.timeline():PageTarget {
  if(screen!=Screen.STORIES)return this
  // An old result list's pixel offset is not a timeline position.
  val oldSearch=searchOpen||filter.isNotBlank()
  return copy(filter="",reading=StoryReadingPolicy.timeline(reading),searchOpen=false,searchOrigin=null,
   scroll=if(oldSearch)searchOrigin?.cancelScroll(reading)?.coerceAtLeast(0)?:0 else scroll,
   storyFolds=if(oldSearch)StoryFolds()else storyFolds,storyAnchor=if(oldSearch)null else storyAnchor)
 }
 private fun navTarget(j:JSONObject):PageTarget {
  val original=Screen.valueOf(j.getString("screen"));val id=j.optString("id").takeIf(String::isNotBlank)
  val screen=if(original==Screen.COMMENTS&&id!=null)Screen.DETAIL else original
  val filter=j.optString("filter").ifBlank{if(screen!=original)"inline-comments" else ""}
  val savedReading=j.optString("reading")
  val restored=if(screen==Screen.STORIES&&savedReading.isBlank())storyTabs.stories else StoryReadingPolicy.restore(savedReading)
  return PageTarget(screen,id,filter,if(screen!=original)0 else j.optInt("scroll").coerceAtLeast(0),
   restored,j.optBoolean("searchOpen",filter.isNotBlank()&&screen==Screen.STORIES),
   storyFolds=StoryFolds(j.optBoolean("storyNotesOpen"),j.optBoolean("storyUndatedOpen")),albumAnchor=if(screen==Screen.ALBUM)j.optString("albumAnchor").take(250).ifBlank{null}else null,
   storyAnchor=j.optString("storyAnchor").takeIf{screen==Screen.STORIES&&it.length in 1..110},
   featureListReturn=if(screen in setOf(Screen.WISHES,Screen.EVENTS,Screen.SUGGESTIONS))FeatureListReturn(j.optString("listAnchor").takeIf{it.length in 1..120},j.optInt("listAnchorOffset"),j.optBoolean("listDraftsOpen"))else FeatureListReturn(),
   editorIsNew=(j.opt("editorIsNew") as? Boolean).takeIf{screen==Screen.EDITOR}).timeline()
 }
 private fun PageTarget.encode()=JSONObject().put("screen",screen.name).put("id",id?:"").put("filter",filter)
  .put("scroll",scroll).put("searchOpen",searchOpen).put("reading",StoryReadingPolicy.encode(reading))
  .put("storyNotesOpen",storyFolds.notes).put("storyUndatedOpen",storyFolds.undated).put("albumAnchor",albumAnchor?:"").put("storyAnchor",storyAnchor?:"").put("listAnchor",featureListReturn.anchor?:"").put("listAnchorOffset",featureListReturn.anchorOffset).put("listDraftsOpen",featureListReturn.draftsOpen).put("editorIsNew",editorIsNew?:JSONObject.NULL)
 suspend fun start(scope:RequestStamp,restoreDestination:Boolean=true){
  val fresh=engine.pageBoundary(scope);val p=PageStamp(fresh);nonce=p.nonce;state.value=DiaryPage(stamp=p)
  val saved=try{engine.readPageCache(fresh,navKey(p))?.let{JSONObject(it)}}catch(_:Exception){null}
  if(!current(p))return
  storyTabs=StoryReadingTabs.restore(saved?.optString("stories"),saved?.optString("calendar"))
  val route=saved?.takeIf{restoreDestination}
  tabPositions.clear()
  route?.optJSONArray("rootTabs")?.let{tabs->
   for(i in 0 until minOf(tabs.length(),RootTab.entries.size)){
    val tab=runCatching{navTarget(tabs.getJSONObject(i))}.getOrNull()?:continue
    tab.rootTab()?.let{tabPositions[it]=tab}
   }
  }
  var t=try{route?.let(::navTarget)?.takeIf{appDestinationAllowed(it.screen,it.filter)}}catch(_:Exception){null}?:PageTarget(Screen.HOME)
  if(route!=null)try{for(x in list(route.optJSONArray("stack")?:JSONArray())){
   val page=navTarget(x);if(appDestinationAllowed(page.screen,page.filter))stack.add(page)
  }}catch(_:Exception){stack.clear()}
  suspend fun restorable(target:PageTarget)=target.screen!=Screen.EDITOR||
   target.id?.let{engine.restorableDiaryDraft(p.scope,it)}==true
  val retained=stack.filter{restorable(it)}
  stack.clear();stack.addAll(retained)
  if(!restorable(t))t=if(stack.isNotEmpty())stack.removeAt(stack.lastIndex)else PageTarget(Screen.HOME)
  // Earlier builds could save a copy of today's tab above the real origin.
  if(t.screen==Screen.QUESTIONS)while(stack.lastOrNull()?.screen==Screen.QUESTIONS)stack.removeAt(stack.lastIndex)
  if(t.screen==Screen.QUESTION_DAY){
   val history=stack.lastOrNull()?.takeIf{it.screen==Screen.QUESTIONS}
   if(history!=null){stack.removeAt(stack.lastIndex);while(stack.lastOrNull()?.screen==Screen.QUESTIONS)stack.removeAt(stack.lastIndex);stack.add(history)}
  }
  go(p,t.screen,t.id,t.filter,t.scroll,push=false,reading=t.reading,storyFolds=t.storyFolds,albumAnchor=t.albumAnchor,storyAnchor=t.storyAnchor,featureListReturn=t.featureListReturn,editorIsNew=t.editorIsNew,prepareTransition=false)
 }
 private suspend fun save(p:PageStamp){
  if(!current(p))return
  val t=target();val j=t.encode().put("stories",StoryReadingPolicy.encode(storyTabs.stories)).put("calendar",StoryReadingPolicy.encode(storyTabs.calendar)).put("stack",JSONArray(stack.takeLast(16).map{it.encode()}))
  j.put("rootTabs",JSONArray(tabPositions.values.map{it.encode()}))
  engine.writePageCache(p.scope,navKey(p),j.toString(),current={current(p)&&target()==t})
 }
 suspend fun go(p:PageStamp,screen:Screen,id:String?=null,filter:String="",scroll:Int=0,push:Boolean=true,reading:StoryReading?=null,searchOpen:Boolean?=null,searchOrigin:StorySearchOrigin?=null,storyFolds:StoryFolds=StoryFolds(),albumAnchor:String?=null,storyAnchor:String?=null,featureListReturn:FeatureListReturn=FeatureListReturn(),onEnter:((PageStamp)->Unit)?=null,editorIsNew:Boolean?=null,prepareTransition:Boolean=true){
  val destination=PageTarget(screen,id,filter.take(200),scroll.coerceAtLeast(0),if(screen==Screen.STORIES)storyTabs.resolve(reading)else reading?:StoryReading(),
   screen==Screen.STORIES&&(searchOpen?:filter.isNotBlank()),searchOrigin,storyFolds,albumAnchor.takeIf{screen==Screen.ALBUM},storyAnchor.takeIf{screen==Screen.STORIES},featureListReturn,editorIsNew).timeline()
  val previous=state.value
  val motion=PageMotion.FORWARD.takeIf{prepareTransition&&push&&(previous.screen!=screen||previous.id!=id)}
  move(p,destination,push,onEnter=onEnter,prepareTransition=prepareTransition,motion=motion)
 }
 private suspend fun move(p:PageStamp,destination:PageTarget,push:Boolean,popOrigins:Int=0,onEnter:((PageStamp)->Unit)?=null,prepareTransition:Boolean=true,motion:PageMotion?=null){
  val screen=destination.screen;val id=destination.id;val filter=destination.filter
  check(appDestinationAllowed(screen,filter)){"WEB_ADMIN_REQUIRED"}
  check(current(p)){"STALE_PAGE_SCOPE"};id?.let{if(screen in listOf(Screen.MONTHLY_MEMORIES,Screen.MONTHLY_MEMORY,Screen.MONTHLY_EDITOR))Unit else if(screen==Screen.FOOTPRINT_CITY)require(it.matches(Regex("[0-9]{6}")))else if(screen in listOf(Screen.ALBUM_DETAIL,Screen.ALBUM_EDITOR))checkedAlbumId(it)else if(screen in listOf(Screen.MOODS,Screen.QUESTIONS,Screen.QUESTION_DAY))checkedMoodDate(it)else if(screen==Screen.SUGGESTION_EDITOR)checkedSuggestionId(it)else if(screen==Screen.COMMENT_EDITOR)checkedCommentId(it)else if(screen==Screen.NOTE_EDITOR)checkedNoteId(it)else if(screen==Screen.WISH_EDITOR)require(it.matches(Regex("[A-Za-z0-9_-]{1,80}")))else checkedEntryId(it)}
  flush(p);check(current(p)){"STALE_PAGE_SCOPE"}
  // Startup restoration has no previously displayed page. Every user transition,
  // including one from a loading/error page, must prepare its actually drawn frame.
  val preparedFrame=if(prepareTransition)beforeTransition(state.value,screen,push,motion)else null
  val next=try {
   check(current(p)){"STALE_PAGE_SCOPE"}
   val origin=departingTarget(p);val ticket=renewNonce();beforeSwitch()
   navigation.withLock {
    check(!closed&&nonce==ticket&&engine.isCurrentOperation(p.scope)){"STALE_PAGE_SCOPE"}
    var bound=engine.pageBoundary(p.scope,renew=true)
    if(screen==Screen.EDITOR){check(id!=null&&engine.selectDraftStamped(bound,id)){"DRAFT_NOT_IN_ACCOUNT"};bound=engine.pageBoundary(checkNotNull(engine.state.value.stamp))}
    val n=PageStamp(bound,ticket);check(current(n)){"STALE_PAGE_SCOPE"}
    val enteringEditorIsNew=if(screen==Screen.EDITOR){destination.editorIsNew
     ?:origin.editorIsNew.takeIf{origin.screen==Screen.EDITOR&&origin.id==id}
     ?:engine.draftPresentation(bound,checkNotNull(id)).row.remoteRevision.let{it==null}
    }else null
    check(current(n)){"STALE_PAGE_SCOPE"}
    // Index removal works with java.util.List on pre-35 Android runtimes.
    if(popOrigins>0)repeat(popOrigins){stack.removeAt(stack.lastIndex)}
    else if(push&&screen in listOf(Screen.DRAFTS,Screen.TRASH,Screen.CONFLICTS,Screen.ABOUT,Screen.ACCOUNT_SECURITY,Screen.PASSWORD_CHANGE,Screen.ACCOUNT_ADMIN,Screen.ACCOUNT_DEVICES,Screen.CATALOG_ADMIN,Screen.MONTHLY_MEMORIES,Screen.MONTHLY_MEMORY,Screen.MONTHLY_EDITOR,Screen.ALBUM,Screen.ALBUM_DETAIL,Screen.ALBUM_EDITOR,Screen.FOOTPRINTS,Screen.FOOTPRINT_CITY,Screen.SUGGESTIONS,Screen.SUGGESTION_EDITOR,Screen.NOTIFICATIONS,Screen.DETAIL,Screen.EDITOR,Screen.HISTORY,Screen.PROFILE,Screen.START_DATE,Screen.EVENTS,Screen.EVENT_EDITOR,Screen.WISHES,Screen.WISH_EDITOR,Screen.NOTES,Screen.NOTE_EDITOR,Screen.COMMENTS,Screen.COMMENT_EDITOR,Screen.MOODS,Screen.QUESTIONS,Screen.QUESTION_DAY,Screen.QUESTION_CATALOG))stack.add(origin)
    else if(push)stack.clear()
    if(prepareTransition)origin.rootTab()?.let{tabPositions[it]=origin}
    activeEditorIsNew=enteringEditorIsNew
    preparedFrame?.publish?.invoke()
    state.value=DiaryPage(n,screen,id,filter=destination.filter,scroll=destination.scroll,reading=destination.reading,storyFolds=destination.storyFolds,albumAnchor=destination.albumAnchor,storyAnchor=destination.storyAnchor,featureListReturn=destination.featureListReturn,
     transition=motion?.let{PageTransition(it,p.nonce)})
    if(screen==Screen.STORIES)storyTabs=storyTabs.remember(destination.reading)
    save(n);n
   }
  }finally{
   preparedFrame?.discard?.invoke()
  }
  if(current(next)){onEnter?.invoke(next);enter(next)}
 }
 suspend fun openStoryDay(p:PageStamp,day:String){
  check(current(p)){"STALE_PAGE_SCOPE"}
  val date=checkNotNull(StoryReadingPolicy.date(day))
  go(p,Screen.STORIES,reading=storyTabs.calendar.copy(calendar=true,month=java.time.YearMonth.from(date).toString(),day=date.toString(),timelineDay=date.toString()),searchOpen=false)
 }
 suspend fun back(p:PageStamp){
  if(!current(p)||returningNonce==p.nonce)return
  returningNonce=p.nonce
  try{
   val previous=stack.lastOrNull()
   // V58 resets notification scroll; other pages keep their anchor and offset.
   val destination=previous?.let{if(it.screen==Screen.NOTIFICATIONS)it.copy(scroll=0)else it}
   // Keep the origin available when flushing input or capturing the backdrop fails.
   if(destination==null&&state.value.screen==Screen.HOME)return
   move(p,destination?:tabPositions[RootTab.HOME]?:PageTarget(Screen.HOME),push=false,
    popOrigins=if(previous!=null)1 else 0,motion=PageMotion.BACK)
  }finally{
   if(returningNonce==p.nonce)returningNonce=null
  }
 }
 internal suspend fun closeNotifications(p:PageStamp){
  check(current(p)){"STALE_PAGE_SCOPE"}
  val notification=if(state.value.screen==Screen.NOTIFICATIONS)stack.size else stack.indexOfLast{it.screen==Screen.NOTIFICATIONS}
  check(notification>=0){"NOT_A_NOTIFICATION_ROUTE"}
  val baseIndex=notification-1
  val origin=stack.getOrNull(baseIndex)?:PageTarget(Screen.HOME)
  // Close the whole surface in one transition, without reloading the intermediate list.
  move(p,origin,push=false,popOrigins=if(baseIndex>=0)stack.size-baseIndex else stack.size,motion=PageMotion.BACK)
 }
 internal suspend fun editorSaved(p:PageStamp){
  check(current(p)&&state.value.screen==Screen.EDITOR){"STALE_EDITOR_SAVE"}
  if(activeEditorIsNew==false)back(p)else go(p,Screen.HOME)
 }
 internal suspend fun selectTab(p:PageStamp,screen:Screen,calendar:Boolean=false){
  check(current(p)){"STALE_PAGE_SCOPE"}
  val tab=checkNotNull(rootTab(screen,calendar))
  val current=target()
  if(current.rootTab()==tab){reselectTab(p);return}
  val reading=if(screen==Screen.STORIES)storyTabs.resolve(StoryReading(calendar=calendar))else StoryReading()
  val destination=tabPositions[tab]?:PageTarget(screen,reading=reading)
  move(p,destination,push=current.screen!=screen,motion=PageMotion.TAB)
 }
 internal suspend fun reselectTab(p:PageStamp){
  check(current(p)&&state.value.screen in setOf(Screen.HOME,Screen.STORIES,Screen.OURS)){"NOT_A_ROOT_TAB"}
  val page=state.value
  state.value=page.copy(scroll=0,storyAnchor=null,tabReselection=page.tabReselection+1)
  save(p)
 }
 internal suspend fun backToDiaryComments(p:PageStamp,entryId:String){
  check(current(p)&&state.value.screen==Screen.COMMENT_EDITOR){"STALE_COMMENT_PAGE"}
  val previous=stack.lastOrNull()
  if(previous?.screen==Screen.DETAIL&&previous.id==entryId)back(p)
  else go(p,Screen.DETAIL,entryId,filter="inline-comments",push=false)
 }
 internal suspend fun questionDateSelected(p:PageStamp,date:String){check(current(p)&&state.value.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY));state.value=state.value.copy(id=checkedMoodDate(date));save(p)}
 internal suspend fun questionTabSelected(p:PageStamp,filter:String,date:String?,position:Int){
  check(current(p)&&state.value.screen==Screen.QUESTIONS&&filter in listOf("","all","incomplete"))
  state.value=state.value.copy(id=date?.let(::checkedMoodDate),filter=filter,scroll=position.coerceAtLeast(0));save(p)
 }
 internal suspend fun questionTabPosition(p:PageStamp,history:Boolean,incomplete:Boolean,position:Int){
  if(!current(p))return
  if(state.value.screen==Screen.QUESTIONS){val filter=state.value.filter;if(history!=(filter in listOf("all","incomplete"))||incomplete!=(filter=="incomplete"))return}
  scroll(p,position)
 }
 internal suspend fun moodDateSelected(p:PageStamp,date:String){check(current(p)&&state.value.screen==Screen.MOODS);state.value=state.value.copy(id=checkedMoodDate(date));save(p)}
 internal suspend fun featureListPosition(p:PageStamp,scroll:Int,anchor:String?,anchorOffset:Int,draftsOpen:Boolean){
  check(current(p)){"STALE_PAGE_SCOPE"}
  check(state.value.screen in setOf(Screen.WISHES,Screen.EVENTS,Screen.SUGGESTIONS))
  val position=FeatureListReturn(anchor?.takeIf{it.length in 1..120},anchorOffset,draftsOpen)
  if(state.value.scroll==scroll&&state.value.featureListReturn==position)return
  state.value=state.value.copy(scroll=scroll.coerceAtLeast(0),featureListReturn=position)
  save(p)
 }
 suspend fun scroll(p:PageStamp,scroll:Int){check(current(p)){"STALE_PAGE_SCOPE"};state.value=state.value.copy(scroll=scroll.coerceAtLeast(0));save(p)}
 internal suspend fun albumPosition(p:PageStamp,anchor:String,offset:Int){
  val page=state.value
  if(!current(p)||page.screen!=Screen.ALBUM)return
  val pixels=offset.coerceAtLeast(0)
  if(page.albumAnchor==anchor&&page.scroll==pixels)return
  state.value=page.copy(albumAnchor=anchor,scroll=pixels)
  save(p)
 }
 suspend fun reading(p:PageStamp,value:StoryReading){
  check(current(p)&&state.value.screen==Screen.STORIES){"STALE_READING_PAGE"}
  val next=storyTabs.resolve(value);val before=state.value
  if(next==before.reading)return
  go(p,Screen.STORIES,push=false,reading=next)
 }
 private fun currentStoryDay(p:PageStamp,day:String)=current(p)&&state.value.screen==Screen.STORIES&&state.value.reading.timelineDay==day
 suspend fun storyPosition(p:PageStamp,day:String,scroll:Int,anchor:String?=null){
  if(!currentStoryDay(p,day))return
  val page=state.value
  if(page.scroll==scroll&&page.storyAnchor==anchor)return
  state.value=page.copy(scroll=scroll.coerceAtLeast(0),storyAnchor=anchor)
  save(p)
 }
 suspend fun openStoryContent(p:PageStamp,day:String,scroll:Int,target:Screen,id:String,anchor:String?=null){
  require(target in listOf(Screen.DETAIL,Screen.NOTE_EDITOR))
  storyPosition(p,day,scroll,anchor)
  if(currentStoryDay(p,day))go(p,target,id)
 }
 suspend fun storyFolds(p:PageStamp,day:String,value:StoryFolds){
  if(!currentStoryDay(p,day))return
  state.value=state.value.copy(storyFolds=value);save(p)
 }
 // Keep old test callers compilable. No live UI may resurrect the retired search state.
 @Deprecated("Story search has been replaced by month/favorite and calendar reading")
 suspend fun searching(p:PageStamp,open:Boolean){check(current(p)&&state.value.screen==Screen.STORIES);if(!open)clearReading(p)}
 @Deprecated("Story search has been replaced by month/favorite and calendar reading")
 suspend fun clearReading(p:PageStamp){
  check(current(p)&&state.value.screen==Screen.STORIES)
  val t=target().timeline();storyTabs=storyTabs.remember(t.reading)
  state.value=state.value.copy(reading=t.reading,filter=t.filter,scroll=t.scroll,searchOpen=false,searchOrigin=null,storyFolds=t.storyFolds);save(p)
 }
 suspend fun position(p:PageStamp,filter:String,scroll:Int,searchSession:Long?=null){
  check(current(p)){"STALE_PAGE_SCOPE"}
  if(searchSession!=null)return
  if(state.value.screen==Screen.STORIES){this.scroll(p,scroll);return}
  state.value=state.value.copy(filter=filter.take(200),scroll=if(filter!=state.value.filter)0 else scroll.coerceAtLeast(0));save(p)
 }
}
