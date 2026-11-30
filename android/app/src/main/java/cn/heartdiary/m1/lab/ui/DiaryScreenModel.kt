package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import cn.heartdiary.m1.lab.message.MessageNotifications
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.*
import java.util.UUID

/** Authenticated presentation, recreated with the account and dataset scope. */
class DiaryScreenModel(val engine:LabEngine) {
 val state=MutableStateFlow(DiaryPage())
 private val successEvents=MutableSharedFlow<PageSuccess>(extraBufferCapacity=1,onBufferOverflow=BufferOverflow.DROP_OLDEST)
 internal val pageSuccesses=successEvents.asSharedFlow()
 internal fun reportPageSuccess(p:PageStamp,message:String){if(current(p))successEvents.tryEmit(PageSuccess(p,message))}
 private val data=engine.pageData
 private val mediaFiles=engine.mediaFiles
 internal var beforeNavigation:suspend (DiaryPage,Screen,PageMotion?)->PreparedPageFrame?={_,_,_->null}
 private val navigation=PageNavigation(engine,state,::flushPending,::beforeSwitch,::enterPage){from,target,_,motion->beforeNavigation(from,target,motion)}
 internal fun bindTabViewport(read:(PageStamp)->TabViewport?):()->Unit {
  navigation.readTabViewport=read
  return { if(navigation.readTabViewport===read)navigation.readTabViewport=null }
 }
 private val pageAccess=PageAccess(::current,{state.value},{state.value=it},{p,id->localDraftRemoved(p,id)})
 private val diary=DiaryRepository(data,data,mediaFiles,::current,engine::hasLocalDraft,engine::importRemoteDraft)
 internal val privateReads=diary.privateReads
 internal val persistentPictures=PersistentPictures(data,data,mediaFiles.http)
 internal val thumbnails=ThumbnailReads(data,mediaFiles)
 internal val diaryReads=DiaryReadRepository(pageAccess,privateReads,diary::request)
 private val readingEntries=ReadingEntryAccess(pageAccess,::readingRow,diary::request,diary::validateEntry)
 internal val readingCardDenied get()=readingEntries.denied
 private val references=engine.referenceCatalogs
 val catalogs=CatalogsRepository(data,mediaFiles,pageAccess){scope->references.ensure(scope,ReferenceCatalogReason.ADMIN_CHANGED)}
 val couple=CoupleRepository(data,mediaFiles,pageAccess)
 val events=EventsRepository(data,pageAccess)
 val suggestions=SuggestionsRepository(data,pageAccess)
 val wishes=WishesRepository(data,pageAccess)
 internal val pendingWishCount=MutableStateFlow<Int?>(null)
 val notifications=NotificationsRepository(data,pageAccess,privateReads){stamp,refs->
  MessageNotifications.get(engine.applicationContext).confirmReads(stamp,refs)
 }
 val notes=NotesRepository(data,pageAccess,privateReads,::refreshCatalogs,::catalogSelectionRejected)
 val comments=CommentsRepository(data,pageAccess,privateReads,::refreshCatalogs,::catalogSelectionRejected)
 val album=AlbumRepository(data,mediaFiles,pageAccess,privateReads,persistentPictures,comments::trimmed)
 val moods=DailyMoodsRepository(data,pageAccess,privateReads,navigation::moodDateSelected,bundledOptions={
  withContext(Dispatchers.IO){engine.applicationContext.assets.open("daily-mood-options.json").bufferedReader(Charsets.UTF_8).use{it.readText()}}
 })
 val questions=QuestionsRepository(data,pageAccess,privateReads,navigation::questionDateSelected,navigation::questionTabSelected)
 val draftBox=DraftBoxRepository(data,engine.privateDraftSync,pageAccess,::localDraftDeletion,::deleteLocalDraft)
 val monthly=MonthlyMemoriesRepository(data,pageAccess)
 val security=AccountSecurityRepository(data,pageAccess)
 val favorites=EntryFavoritesRepository(data,pageAccess,diaryReads,{pendingChanges(it)},::closeViewer,{if(state.value.screen==Screen.HOME)refreshHome(it)else refreshPage(it)})
 internal val homeLoads=HomeLoads(pageAccess,privateReads,notes,moods,questions,notifications,{refreshPage(it)},::loadHomeCatalog)
 private var pageReadGeneration=0L
 private val foregroundReads=Mutex()
 private var foregroundNonce=""
 private var foregroundAt=0L
 suspend fun resume(p:PageStamp,force:Boolean=false){
  if(current(p)&&state.value.screen==Screen.HOME){homeLoads.all(p,if(force)HomeTrigger.DAY else HomeTrigger.RESUME);return}
  if(!current(p)||state.value.phase=="LOADING"&&state.value.screen!=Screen.HOME||state.value.busy||!foregroundReads.tryLock())return
  try{
   val now=android.os.SystemClock.elapsedRealtime()
   if(!force&&foregroundNonce==p.nonce&&now-foregroundAt<1000)return
   foregroundNonce=p.nonce;foregroundAt=now
   when(state.value.screen){
    Screen.HOME->Unit
    Screen.STORIES,Screen.DETAIL->{if(state.value.phase!="LOADING")refreshPage(p)}
    Screen.MOODS->moods.resume(p)
    Screen.QUESTIONS,Screen.QUESTION_DAY->questions.resume(p)
    Screen.ALBUM->{album.loadList(p,refresh=true);album.comments.refresh(p)}
    Screen.NOTES->notes.loadHistory(p,refresh=true,preservePosition=true)
    Screen.NOTIFICATIONS->notifications.load(p,refresh=true,preservePosition=true)
    Screen.ACCOUNT_DEVICES->if(!security.state.value.busy&&security.state.value.phase!="UNCERTAIN")security.refresh(p,preserve=true)
    Screen.OURS,Screen.EVENTS,Screen.WISHES,Screen.SUGGESTIONS,Screen.COMMENTS,Screen.DRAFTS,Screen.TRASH,Screen.CONFLICTS->load(p)
    // Visible editor fields and their frozen requests are never replaced on resume.
    else->Unit
   }
   if(current(p)&&state.value.screen==Screen.STORIES)notifications.refreshUnreadCount(p)
  }catch(e:CancellationException){throw e}catch(_:Exception){if(current(p))state.value=state.value.copy(refreshFailed=true)}finally{foregroundReads.unlock()}
 }
 val viewer=MutableStateFlow<EntryViewerSession?>(null)
 private val edits=Mutex();private val changes=Mutex()
 private val catalogObservers=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
 private var catalogObserver:Job?=null
 private var catalogNonce:String?=null
 private var commentParentRead=0L
 private var editSequence=0L
 private var editorLeaving=false
 private var editorInputFlusher:Pair<String,suspend ()->Unit>?=null
 internal fun registerEditorInput(p:PageStamp,flush:suspend ()->Unit):()->Unit {
  editorInputFlusher=p.nonce to flush
  return {if(editorInputFlusher?.first==p.nonce)editorInputFlusher=null}
 }
 private suspend fun flushEditorInput(p:PageStamp){
  check(current(p)){"STALE_PAGE_SCOPE"};editorLeaving=true
  try{
   editorInputFlusher?.takeIf{it.first==p.nonce}?.second?.invoke()
   check(!state.value.formPending){"EDITOR_INPUT_NOT_DURABLE"}
  }catch(e:Exception){cancelEditorLeaving(p);throw e}
 }
 /** A close/discard decision must observe the last keystroke, without leaving the page. */
 internal suspend fun prepareEditorDecision(p:PageStamp){
  check(current(p)&&state.value.screen==Screen.EDITOR){"STALE_EDITOR_DECISION"}
  try{flushEditorInput(p)}finally{cancelEditorLeaving(p)}
 }
 internal fun cancelEditorLeaving(p:PageStamp){if(current(p))editorLeaving=false}
 internal suspend fun persistEditorInput(p:PageStamp,fields:JSONObject){
  check(current(p)){"STALE_PAGE_SCOPE"}
  if(state.value.formPending||state.value.editor?.fields?.toString()!=fields.toString()){
   state.value=state.value.copy(formPending=true);edit(p,fields,++editSequence)
  }
  check(!state.value.formPending){"EDITOR_INPUT_NOT_DURABLE"}
 }
 /** Called with the privacy/checking gate blocking new input, before token/role rotation. */
 suspend fun flushBeforeDeviceCheck(){
  val shown=state.value
  if(shown.stamp==null)return
  // start/go can invalidate the old nonce before publishing its replacement.
  // The opaque gate blocks new input; await that current page rather than
  // treating a normal navigation transition as a failed local save.
  fun settled(page:DiaryPage)=page.stamp?.let(::current)==true&&(page.phase!="LOADING"||page.screen==Screen.HOME)
  val settled=if(settled(shown))shown else withTimeoutOrNull(15_000){state.first(::settled)}
  val p=checkNotNull(settled?.stamp){"DEVICE_CHECK_PAGE_NOT_SETTLED"}
  check(current(p)){"STALE_PAGE_SCOPE"}
  when(state.value.screen){
   Screen.EDITOR->try{flushEditorInput(p)}finally{cancelEditorLeaving(p)}
   Screen.PROFILE,Screen.START_DATE->try{couple.flushPending(p)}finally{couple.cancelLeaving(p)}
   Screen.HOME->{if(notes.ownsHome(p)){notes.flushPending(p);notes.cancelLeaving(p)};moods.flushPending(p);moods.cancelLeaving(p);try{comments.flushPending(p)}finally{comments.cancelLeaving(p)}}
   Screen.NOTE_EDITOR->{notes.flushPending(p);notes.cancelLeaving(p)}
   Screen.COMMENT_EDITOR,Screen.DETAIL,Screen.STORIES->{try{comments.flushPending(p)}finally{comments.cancelLeaving(p)}}
   Screen.ALBUM_EDITOR->{album.flushPending(p);album.cancelLeaving(p)}
   Screen.ALBUM,Screen.ALBUM_DETAIL->{album.comments.flushPending(p);album.comments.cancelLeaving(p)}
   Screen.EVENT_EDITOR->{events.flushPending(p);events.cancelLeaving(p)}
   Screen.WISH_EDITOR->{wishes.flushPending(p);wishes.cancelLeaving(p)}
   Screen.WISHES->try{wishes.flushInlinePending(p)}finally{wishes.cancelInlineLeaving(p)}
   Screen.SUGGESTION_EDITOR->{suggestions.flushPending(p);suggestions.cancelLeaving(p)}
   Screen.CATALOG_ADMIN->{catalogs.flushPending(p);catalogs.cancelLeaving(p)}
   Screen.MOODS->{moods.flushPending(p);moods.cancelLeaving(p)}
   Screen.QUESTIONS,Screen.QUESTION_DAY->{questions.flushPending(p);questions.cancelLeaving(p)}
   else->Unit
  }
  check(current(p)){"STALE_PAGE_SCOPE"}
 }
 fun current(p:PageStamp)=navigation.current(p)
 /** Invalidate delayed editor events immediately after a local removal, keeping the visible page. */
 internal fun localDraftRemoved(p:PageStamp,id:String,scope:RequestStamp=p.scope){
  check(navigation.ownsNonce(p)&&scope.accountKey==p.scope.accountKey&&scope.scopeNonce==p.scope.scopeNonce){"STALE_PAGE_SCOPE"}
  val nonce=navigation.renewNonce();closeViewer();editSequence++
  val s=state.value;val panel=s.panel?.let{JSONObject(it.toString())}
  panel?.let{value->value.optJSONArray("drafts")?.let{a->value.put("drafts",JSONArray((0 until a.length()).map{a.getJSONObject(it)}.filter{it.optString("id")!=id&&it.optString("month")!=id}))}}
  state.value=s.copy(stamp=PageStamp(scope,nonce),busy=false,formPending=false,panel=panel,rows=if(s.screen in listOf(Screen.DRAFTS,Screen.CONFLICTS))s.rows.filter{it.optString("id")!=id}else s.rows,operations=if(s.screen==Screen.CONFLICTS)s.operations.filter{it.draftId!=id}else s.operations,homeDrafts=s.homeDrafts.filter{it.optString("id")!=id},notice="已删除这份本机暂存；共享内容保留")
 }
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion{check(current(p)){"STALE_PAGE_SCOPE"};return engine.localDraftDeletion(p.scope,id)}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=edits.withLock {withContext(NonCancellable){
  check(current(p)){"STALE_PAGE_SCOPE"}
  val deleted=engine.deleteLocalDraft(p.scope,id)
  if(deleted)localDraftRemoved(p,id,engine.pageBoundary(checkNotNull(engine.state.value.stamp)))
  deleted
 }}
 private var readingViewerObserver:Job?=null
 fun closeViewer(){readingViewerObserver?.cancel();readingViewerObserver=null;viewer.value?.close();viewer.value=null;album.closeViewer()}
 fun close(){homeLoads.close();catalogObservers.cancel();security.clear();questions.clear();moods.clear();comments.clearInline();readingEntries.clear();navigation.close();closeViewer()}
 suspend fun openViewer(p:PageStamp,attachmentId:String)=openViewer(p,attachmentId,null)
 internal suspend fun openViewer(p:PageStamp,attachmentId:String,thumbnail:ViewerThumbnail?){check(current(p)){"STALE_PAGE_SCOPE"};closeViewer();val s=state.value;val photos:List<ViewerPhoto>;val revision:Long;val binding:String?
  if(s.screen==Screen.EDITOR){val draft=engine.draftPresentation(p.scope,checkNotNull(s.id));photos=draft.photos.map{ViewerPhoto(it.attachmentId,it.assetId,it.local)};revision=draft.row.localRevision;binding=null}
  else{check(s.screen==Screen.DETAIL&&s.phase=="READY");val e=checkNotNull(s.entry);validateEntry(e,checkNotNull(s.id));photos=list(e.optJSONArray("photos")?:JSONArray()).map{ViewerPhoto(it.getString("attachmentId"),it.getString("assetId"))};revision=e.getLong("revision");binding=entryBinding(e)}
  check(current(p)){"STALE_PAGE_SCOPE"}
  val initial=thumbnail?.pixelsFor(p,photos.firstOrNull{it.attachmentId==attachmentId}?.assetId)
  viewer.value=EntryViewerSession(data,mediaFiles,{engine.state.value.stamp},pageAccess,persistentPictures,{page,binding->validateRemote(page,binding,allowCached=true)},p,checkNotNull(s.id),revision,photos,attachmentId,binding,initial)
 }
 private fun list(j:JSONArray)=(0 until j.length()).map{j.getJSONObject(it)}
 private suspend fun flushPending(p:PageStamp){
  if(state.value.screen==Screen.EDITOR)flushEditorInput(p)
  if(state.value.screen in listOf(Screen.PROFILE,Screen.START_DATE))couple.flushPending(p)
  if(state.value.screen==Screen.CATALOG_ADMIN)catalogs.flushPending(p)
  if(state.value.screen==Screen.ALBUM_EDITOR)album.flushPending(p)
  if(state.value.screen in listOf(Screen.ALBUM,Screen.ALBUM_DETAIL))album.comments.flushPending(p)
  if(state.value.screen==Screen.EVENT_EDITOR)events.flushPending(p)
  if(state.value.screen==Screen.WISH_EDITOR)wishes.flushPending(p)
  if(state.value.screen==Screen.WISHES)wishes.flushInlinePending(p)
  if(state.value.screen==Screen.SUGGESTION_EDITOR)suggestions.flushPending(p)
  if(state.value.screen in listOf(Screen.HOME,Screen.NOTE_EDITOR))notes.flushPending(p)
  if(state.value.screen in listOf(Screen.COMMENT_EDITOR,Screen.DETAIL,Screen.HOME,Screen.STORIES))comments.flushPending(p)
  if(state.value.screen in listOf(Screen.HOME,Screen.MOODS))moods.flushPending(p)
  if(state.value.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY))questions.flushPending(p)
 }
 private fun beforeSwitch(){
  editorLeaving=false;homeLoads.leave();catalogObserver?.cancel();catalogNonce=null;closeViewer();questions.clear();moods.clear();security.clear();comments.clearInline();readingEntries.clear()
 }
 private suspend fun enterPage(next:PageStamp){
  foregroundNonce=next.nonce;foregroundAt=android.os.SystemClock.elapsedRealtime()
  if(state.value.screen in setOf(Screen.DETAIL,Screen.EDITOR,Screen.HISTORY,Screen.NOTES,Screen.NOTE_EDITOR,Screen.COMMENTS,Screen.COMMENT_EDITOR,Screen.CONFLICTS))ensureCatalog(next)
  try{load(next)}catch(e:CancellationException){throw e}catch(_:Exception){if(current(next))state.value=state.value.copy(phase="NETWORK_ERROR",notice="暂时无法读取，请重试")}
 }
 suspend fun start(scope:RequestStamp,restoreDestination:Boolean=true)=navigation.start(scope,restoreDestination)
 internal suspend fun adoptRenewedSession(scope:RequestStamp)=navigation.adoptRenewedSession(scope)
 suspend fun go(p:PageStamp,screen:Screen,id:String?=null,filter:String="",scroll:Int=0,push:Boolean=true,reading:StoryReading?=null,searchOpen:Boolean?=null,searchOrigin:StorySearchOrigin?=null,storyFolds:StoryFolds=StoryFolds(),albumAnchor:String?=null,storyAnchor:String?=null,onEnter:((PageStamp)->Unit)?=null)=
  navigation.go(p,screen,id,filter,scroll,push,reading,searchOpen,searchOrigin,storyFolds,albumAnchor,storyAnchor,onEnter=onEnter)
 internal suspend fun goFromNotification(p:PageStamp,screen:Screen,id:String,filter:String="",onEnter:(PageStamp)->Unit)=
  navigation.go(p,screen,id,filter,onEnter=onEnter)
 suspend fun openStoryDay(p:PageStamp,day:String)=navigation.openStoryDay(p,day)
 suspend fun back(p:PageStamp)=navigation.back(p)
 internal suspend fun closeNotifications(p:PageStamp)=navigation.closeNotifications(p)
 internal suspend fun selectTab(p:PageStamp,tab:SitesTab)=when(tab){
  SitesTab.HOME->navigation.selectTab(p,Screen.HOME)
  SitesTab.STORIES->navigation.selectTab(p,Screen.STORIES)
  SitesTab.CALENDAR->navigation.selectTab(p,Screen.STORIES,calendar=true)
  SitesTab.OURS->navigation.selectTab(p,Screen.OURS)
 }
 internal fun navigationOrigins():List<Pair<Screen,StoryReading>> = navigation.origins()
 internal suspend fun backToDiaryComments(p:PageStamp,entryId:String)=navigation.backToDiaryComments(p,entryId)
 internal suspend fun questionTabPosition(p:PageStamp,history:Boolean,incomplete:Boolean,position:Int)=navigation.questionTabPosition(p,history,incomplete,position)
 suspend fun scroll(p:PageStamp,scroll:Int)=navigation.scroll(p,scroll)
 internal suspend fun featureListPosition(p:PageStamp,scroll:Int,anchor:String?,anchorOffset:Int,draftsOpen:Boolean)=navigation.featureListPosition(p,scroll,anchor,anchorOffset,draftsOpen)
 internal suspend fun albumPosition(p:PageStamp,anchor:String,offset:Int)=navigation.albumPosition(p,anchor,offset)
 suspend fun reading(p:PageStamp,value:StoryReading)=navigation.reading(p,value)
 suspend fun storyPosition(p:PageStamp,day:String,scroll:Int,anchor:String?=null)=navigation.storyPosition(p,day,scroll,anchor)
 suspend fun openStoryContent(p:PageStamp,day:String,scroll:Int,target:Screen,id:String,anchor:String?=null)=navigation.openStoryContent(p,day,scroll,target,id,anchor)
 suspend fun storyFolds(p:PageStamp,day:String,value:StoryFolds)=navigation.storyFolds(p,day,value)
 suspend fun searching(p:PageStamp,open:Boolean)=navigation.searching(p,open)
 suspend fun clearReading(p:PageStamp)=navigation.clearReading(p)
 suspend fun position(p:PageStamp,filter:String,scroll:Int,searchSession:Long?=null)=navigation.position(p,filter,scroll,searchSession)
 internal suspend fun request(p:PageStamp,path:String)=diary.request(p,path)
 internal suspend fun storyDay(p:PageStamp,day:String):StoryDayRead=readStoryDay(day){path->
  fun active()=current(p)&&state.value.screen==Screen.STORIES&&state.value.reading.timelineDay==day
  check(active());val response=request(p,path);check(active());response
 }
 private fun error(p:PageStamp,r:ApiReply):Boolean{if(r.status==200)return false;if(current(p))state.value=state.value.copy(phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404->"NOT_FOUND";else->"NETWORK_ERROR"});return true}
 private fun showCatalog(p:PageStamp,catalog:ReferenceCatalogState){
  if(!current(p))return
  val phase=when {
   catalog.refreshing&&catalog.snapshot==null->"LOADING"
   catalog.refreshing->"READY"
   else->when(catalog.status){null->"IDLE";200->"READY";401->"AUTH_REQUIRED";403->"FORBIDDEN";404,410->"NOT_FOUND";409,412,426->"CHANGED";else->"NETWORK_ERROR"}
  }
  state.value=state.value.copy(catalogs=catalog.snapshot?.body,catalogPhase=phase,catalogRefreshing=catalog.refreshing)
 }
 private fun ensureCatalog(p:PageStamp,reason:ReferenceCatalogReason=ReferenceCatalogReason.OPEN,id:String?=null,allowNetwork:Boolean=true):Job? {
  if(!current(p))return null
  val observed=references.observe(p.scope)
  if(catalogNonce!=p.nonce){
   catalogObserver?.cancel();catalogNonce=p.nonce
   catalogObserver=catalogObservers.launch {observed.collect{showCatalog(p,it)}}
  }
  showCatalog(p,observed.value)
  return references.ensure(p.scope,reason,id,allowNetwork)
 }
 suspend fun refreshCatalogs(p:PageStamp,announce:Boolean=true){
  if(announce)retryCatalogs(p,announce=true) else ensureCatalog(p)
 }
 internal suspend fun retryCatalogs(p:PageStamp,announce:Boolean=false){
  ensureCatalog(p,ReferenceCatalogReason.MANUAL)?.join()?:return
  if(!current(p))return
  val result=references.observe(p.scope).value
  result.status?.let{ReferenceReadRuntimeProbe.reply(p,"catalog",it)}
  if(!current(p))return
  showCatalog(p,result)
  if(announce)state.value=state.value.copy(notice=if(result.status==200)"表情包与心情资料已刷新，已选内容保留"else"表情包与心情资料读取失败；已选内容保留，请重试")
 }
 private fun loadHomeCatalog(p:PageStamp,manual:Boolean,cacheOnly:Boolean){
  ensureCatalog(p,if(manual)ReferenceCatalogReason.MANUAL else ReferenceCatalogReason.OPEN,allowNetwork=!cacheOnly)
 }
 internal fun missingCatalogId(p:PageStamp,kind:String,id:String){
  if(id.isNotBlank())ensureCatalog(p,ReferenceCatalogReason.MISSING_ID,"$kind:$id")
 }
 internal fun catalogOption(p:PageStamp,kind:String,id:String):JSONObject?=
  if(current(p))references.option(p.scope,kind,id) else null
 private fun catalogSelectionRejected(p:PageStamp){
  ensureCatalog(p,ReferenceCatalogReason.MEDIA_MISMATCH,"business:catalog")
 }
 internal fun stickerDescriptor(p:PageStamp,assetId:String):StickerDescriptor?=
  if(current(p))references.descriptorForAsset(p.scope,assetId) else null
 internal fun stickerManifestAvailable(p:PageStamp)=current(p)&&references.manifestAvailable(p.scope)
 internal suspend fun refreshStickerCatalog(p:PageStamp,assetId:String):StickerDescriptor? {
  ensureCatalog(p,ReferenceCatalogReason.MEDIA_MISMATCH,assetId)?.join()?:return null
  return stickerDescriptor(p,assetId)
 }
 suspend fun refreshCommentParent(p:PageStamp){
  check(current(p)&&state.value.screen==Screen.COMMENT_EDITOR){"STALE_PAGE_SCOPE"};val form=comments.state.value;val generation=++commentParentRead
  fun active()=current(p)&&generation==commentParentRead&&state.value.screen==Screen.COMMENT_EDITOR&&state.value.id==form.id&&comments.state.value.id==form.id&&comments.state.value.entryId==form.entryId
  state.value=state.value.copy(entry=null,commentParentPhase="LOADING")
  try{val r=request(p,"/api/v2/entries/${checkedEntryId(form.entryId)}");ReferenceReadRuntimeProbe.reply(p,"parent",r.status)
   if(active()){val valid=r.status==200&&r.body.optString("id")==form.entryId;state.value=state.value.copy(entry=if(valid)r.body else null,commentParentPhase=when{valid->"READY";r.status==401->"AUTH_REQUIRED";r.status==403->"FORBIDDEN";r.status==404->"NOT_FOUND";r.status in listOf(409,412)->"CHANGED";else->"NETWORK_ERROR"})}
  }catch(e:CancellationException){throw e}catch(_:Exception){if(active())state.value=state.value.copy(entry=null,commentParentPhase="NETWORK_ERROR")}
 }
 private fun wishRows(body:JSONObject,confirmed:Boolean):List<JSONObject>{
  val rows=list(body.getJSONArray("wishes"))
  if(confirmed||pendingWishCount.value==null)pendingWishCount.value=countPendingWishes(rows)
  return rows
 }

 private suspend fun refreshWishCount(p:PageStamp){
  try{
   val r=privateReads.get(p,"/api/v2/wishes"){wishRows(it,confirmed=false)}
   if(!current(p))return
   if(r.status==200)wishRows(r.body,confirmed=true)
   else if(r.status in missingPrivateRead)pendingWishCount.value=null
  }catch(e:CancellationException){throw e}catch(_:Exception){/* Keep the last confirmed count on a transient failure. */}
 }

 suspend fun load(p:PageStamp){
  check(current(p)){"STALE_PAGE_SCOPE"};val s=state.value
  if(s.screen==Screen.HOME){homeLoads.all(p);return}
  if(s.screen in listOf(Screen.STORIES,Screen.DETAIL)){refreshPage(p,initial=true);return}
  when(s.screen){
   Screen.ABOUT->{if(current(p))state.value=state.value.copy(phase="READY")}
   Screen.ACCOUNT_SECURITY,Screen.PASSWORD_CHANGE,Screen.ACCOUNT_ADMIN,Screen.ACCOUNT_DEVICES->{security.load(p)}
   Screen.CATALOG_ADMIN->{if(p.scope.accountKey=="admin")catalogs.load(p)else state.value=state.value.copy(phase="FORBIDDEN")}
   Screen.MONTHLY_MEMORIES,Screen.MONTHLY_MEMORY,Screen.MONTHLY_EDITOR->{if(current(p))state.value=state.value.copy(phase="READY",notice="月度回忆已移除")}
   Screen.FOOTPRINTS,Screen.FOOTPRINT_CITY->{if(current(p))state.value=state.value.copy(phase="READY")}
   Screen.ALBUM->{album.loadList(p)}
   Screen.ALBUM_DETAIL->{album.loadDetail(p,checkNotNull(s.id))}
   Screen.ALBUM_EDITOR->{album.loadEditor(p,checkNotNull(s.id));if(current(p))state.value=state.value.copy(phase="READY")}
   Screen.SUGGESTIONS->{suggestions.loadList(p)}
   Screen.SUGGESTION_EDITOR->{val loaded=suggestions.load(p,checkNotNull(s.id));if(loaded&&current(p))state.value=state.value.copy(phase="READY")}
   Screen.NOTIFICATIONS->{notifications.load(p)}
   Screen.EVENTS->{val drafts=events.drafts(p);try{val r=request(p,"/api/v2/events");if(r.status==200&&current(p))state.value=state.value.copy(phase="READY",rows=list(r.body.getJSONArray("events")),panel=JSONObject(r.body.toString()).put("drafts",JSONArray(drafts)))else if(current(p))state.value=state.value.copy(phase="READY",panel=JSONObject(state.value.panel?.toString()?:"{}").put("drafts",JSONArray(drafts)),notice="读取共享事件失败（${r.status}）；下方本机暂存仍可查看") }catch(e:CancellationException){throw e}catch(_:Exception){if(current(p))state.value=state.value.copy(phase="READY",panel=JSONObject(state.value.panel?.toString()?:"{}").put("drafts",JSONArray(drafts)),notice="无法读取共享事件；下方本机暂存仍可查看")}}

   Screen.MOODS->{moods.load(p,s.id.takeIf{s.filter in listOf("history","maintenance","draft")})}
   Screen.QUESTIONS->{questions.enter(p)}
   Screen.QUESTION_DAY->{questions.enter(p)}
   Screen.QUESTION_CATALOG->{questions.loadCatalog(p)}
   Screen.COMMENTS->{comments.loadList(p)}
   Screen.COMMENT_EDITOR->{val loaded=comments.load(p,checkNotNull(s.id));if(loaded&&current(p)){state.value=state.value.copy(phase="READY");refreshCommentParent(p);if(current(p))refreshCatalogs(p,announce=false)}}
   Screen.NOTES->{notes.loadHistory(p)}
   Screen.NOTE_EDITOR->{val loaded=notes.load(p,checkNotNull(s.id));if(loaded&&current(p)){state.value=state.value.copy(phase="READY");refreshCatalogs(p,announce=false)}}
   Screen.WISHES->{state.value=state.value.copy(busy=true);var drafts=emptyList<JSONObject>();try{drafts=wishes.drafts(p);val r=privateReads.get(p,"/api/v2/wishes"){cached->state.value=state.value.copy(phase="READY",rows=wishRows(cached,confirmed=false),panel=JSONObject(cached.toString()).put("drafts",JSONArray(drafts)))};if(r.status==200&&current(p))state.value=state.value.copy(phase="READY",rows=wishRows(r.body,confirmed=true),panel=JSONObject(r.body.toString()).put("drafts",JSONArray(drafts)))else if(current(p)){if(r.status in missingPrivateRead)state.value=state.value.copy(rows=emptyList(),panel=null,phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404,410->"NOT_FOUND";else->"CHANGED"})else state.value=state.value.copy(phase="READY",panel=JSONObject(state.value.panel?.toString()?:"{}").put("drafts",JSONArray(drafts)),notice="暂时无法读取共同愿望，本机暂存仍可查看")}}catch(e:CancellationException){throw e}catch(_:Exception){if(current(p)&&state.value.phase !in listOf("AUTH_REQUIRED","FORBIDDEN","CHANGED"))state.value=state.value.copy(phase="READY",panel=JSONObject(state.value.panel?.toString()?:"{}").put("drafts",JSONArray(drafts)),notice="暂时无法读取共同愿望，本机暂存仍可查看")}finally{if(current(p))state.value=state.value.copy(busy=false)}}
   Screen.WISH_EDITOR->{val loaded=wishes.load(p,checkNotNull(s.id));if(loaded&&current(p))state.value=state.value.copy(phase="READY")}
   Screen.EVENT_EDITOR->{val loaded=events.load(p,checkNotNull(s.id));if(loaded&&current(p))state.value=state.value.copy(phase="READY")}
   Screen.HOME,Screen.OURS,Screen.PROFILE,Screen.START_DATE->{
    val path=if(s.screen==Screen.HOME)"/api/v2/home"else"/api/v2/couple"
    val r=if(s.screen==Screen.OURS)try{privateReads.get(p,path){if(state.value.panel==null)state.value=state.value.copy(phase="READY",panel=it)}}catch(e:CancellationException){throw e}catch(e:Exception){if(current(p)&&state.value.panel!=null){state.value=state.value.copy(refreshFailed=true);return};throw e}else request(p,path)
    if(s.screen==Screen.OURS&&state.value.phase=="READY"&&r.status !in listOf(200,401,403,404,409,412)){if(current(p))state.value=state.value.copy(refreshFailed=true);return}
    if(!error(p,r)&&current(p)){
     if(s.screen in listOf(Screen.PROFILE,Screen.START_DATE)){val target=if(s.screen==Screen.START_DATE)"start"else checkNotNull(s.id);couple.load(p,target,CoupleRepository.selected(r.body,target))}
     if(current(p))state.value=state.value.copy(phase="READY",panel=r.body,refreshFailed=false,notice="",homeDrafts=if(s.screen==Screen.HOME)engine.pageContinueDrafts(p.scope)else emptyList())
     if(s.screen==Screen.OURS&&current(p))refreshWishCount(p)
    }
   }
   Screen.EDITOR->{var v=engine.draftPresentation(p.scope,checkNotNull(s.id));if(current(p))state.value=state.value.copy(phase="READY",editor=v)
    try{val remote=request(p,"/api/v2/entries/${checkedEntryId(s.id)}");if(remote.status==200)EditorReadRuntimeProbe.observed(checkNotNull(s.id),remote.body.getLong("revision"));val marker=engine.readPageCache(p.scope,"entry|${p.scope.datasetEpoch}|${s.id}")?.let{JSONObject(it).optBoolean("requiresReview") }==true
     if(current(p)){if(remote.status==200)validateEntry(remote.body,checkNotNull(s.id));v=engine.draftPresentation(p.scope,checkNotNull(s.id));val olderThanOwnAck=remote.status==200&&(v.row.lastAckRevision?:0)>0&&(v.row.remoteRevision?:0)>remote.body.getLong("revision");val changed=remote.status==200&&!olderThanOwnAck&&(v.row.remoteRevision!=remote.body.getLong("revision")||v.row.remoteOrderRevision!=remote.body.optLong("orderRevision",0));val locked=changed||marker;state.value=state.value.copy(entry=remote.body.takeIf{remote.status==200&&!olderThanOwnAck},editorReviewRequired=marker,editor=if(locked)DraftPresentation(v.row,v.fields,v.photos,false,v.pendingSelection,v.operation)else v,notice=if(locked)"服务端版本已有变化。本机内容独立保留，请明确核对另建草稿。"else state.value.notice)}
    }catch(e:CancellationException){throw e}catch(_:Exception){/* offline Room draft remains available; server CAS still guards submission */}
   }
   Screen.DRAFTS->{draftBox.load(p)}
   Screen.CONFLICTS->{
    val ops=engine.pageOperations(p.scope)
    val pendingIds=ops.mapTo(mutableSetOf()){it.draftId}
    val rows=engine.pageDrafts(p.scope).filter{it.optBoolean("needsReview")||it.optBoolean("pendingSelection")||it.optString("id") in pendingIds}
    if(current(p))state.value=state.value.copy(phase="READY",operations=ops,rows=rows)
   }
   Screen.STORIES->Unit
   Screen.DETAIL->{val r=request(p,"/api/v2/entries/${checkedEntryId(checkNotNull(s.id))}");if(!error(p,r)&&current(p)){validateEntry(r.body,s.id);state.value=state.value.copy(phase="READY",entry=r.body)
   }}
   Screen.HISTORY->{diaryReads.loadHistory(p,checkedEntryId(checkNotNull(s.id)))}
   Screen.TRASH->{val r=request(p,"/api/v1/trash");if(!error(p,r)&&current(p)){
    val tombstones=list(r.body.getJSONArray("entries"));state.value=state.value.copy(phase="READY",rows=tombstones)
    // Newest/selected entries appear first; one authorized read at a time. A failed
    // summary stays unknown, and original tombstones remain the confirmation input.
    for(tombstone in tombstones.filter{s.id==null||it.optString("id")==s.id}.sortedByDescending{it.optLong("deleted_at")}){
     if(!current(p))return
     try{val id=checkedEntryId(tombstone.getString("id"));val h=request(p,"/api/v1/entries/$id/history");if(!current(p))return
      if(h.status==200)trashPreview(tombstone,h.body)?.let{preview->state.value=state.value.copy(trashPreviews=state.value.trashPreviews+(id to preview))}
     }catch(e:CancellationException){throw e}catch(_:Exception){/* No invented date/text or extra write authority on a missing snapshot. */}
    }
   }}
  }
 }
 /** Preserve same-page authorized content on transient failure; denial is never an offline cache hit. */
 suspend fun refreshPage(p:PageStamp,initial:Boolean=false){
  check(current(p)){"STALE_PAGE_SCOPE"};val before=state.value
  if(before.screen==Screen.STORIES){
   if(!initial)ensureCatalog(p,ReferenceCatalogReason.EXPIRED)
   diaryReads.refreshStory(p);return
  }
  if(before.screen==Screen.HOME){refreshHomeBase(p);return}
  check(before.screen==Screen.DETAIL)
  val generation=++pageReadGeneration
  fun active()=current(p)&&pageReadGeneration==generation
  fun available()=state.value.phase=="READY"
  // A blocking read and a revalidation of visible data are separate states.
  // Cache delivery promotes a blocking read to revalidation atomically.
  state.value=before.copy(refreshing=available(),refreshFailed=false,notice="")
  try{
   val path="/api/v2/entries/${checkedEntryId(checkNotNull(before.id))}"
   suspend fun show(body:JSONObject,cached:Boolean){
    if(!active())return
    validateEntry(body,checkNotNull(before.id));if(cached)body.remove("activityNotifications")
    val shown=state.value.entry
    if(!cached&&shown!=null&&entryBinding(shown)!=entryBinding(body))closeViewer()
    if(active())state.value=state.value.copy(phase="READY",refreshing=cached,entry=shown?.takeIf{it.toString()==body.toString()}?:body)
   }
   val response=privateReads.get(p,path,::active){body->if(!available())show(body,true)}
   if(!active())return
   if(response.status==200){
    show(response.body,false)
   }else if(response.status in missingPrivateRead){
    if(before.screen==Screen.DETAIL&&response.status in setOf(404,410)){
     forgetHomeEntryReads(p)
     privateReads.forget(p,"/api/v2/entries","$path/comments")
    }
    if(!active())return
    closeViewer();state.value=state.value.copy(phase=when(response.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404,410->"NOT_FOUND";else->"CHANGED"},entry=null,rows=emptyList(),panel=null,homeDrafts=emptyList(),refreshing=false,refreshFailed=false,notice="")
   }else state.value=state.value.copy(phase=if(available())"READY"else"NETWORK_ERROR",refreshing=false,refreshFailed=available(),notice=if(available())"更新失败，以下仍是上次读取的内容。请重试刷新。"else"暂时无法读取，请重试")
  }catch(e:CancellationException){
   throw e
  }catch(_:Exception){if(active())state.value=state.value.copy(phase=if(available())"READY"else"NETWORK_ERROR",refreshing=false,refreshFailed=available(),notice=if(available())"暂时无法更新，以下仍是上次读取的内容。请重试刷新。"else"暂时无法读取，请重试")}
  finally{if(active()){
   state.value=state.value.copy(refreshing=false)
   val entry=state.value.entry
   if(before.screen==Screen.DETAIL&&entry!=null&&(!entry.isNull("stickerId")||!entry.isNull("moodOptionId")))ensureCatalog(p)
  }}
 }
 private suspend fun forgetHomeEntryReads(p:PageStamp) {
  val today=StoryReadingPolicy.today()
  privateReads.forget(p,HOME_PATH,homeRecentTodayQuery(today).path(),homeRecentHistoryQuery(today).path())
 }
 private suspend fun refreshHomeBase(p:PageStamp){
  val context=homeReadContext()
  val today=context?.date?:StoryReadingPolicy.today().toString()
  val date=checkNotNull(StoryReadingPolicy.date(today))
  fun active()=current(p)&&state.value.screen==Screen.HOME&&context?.current?.invoke()!=false
  if(!active())return
  val sameDay=state.value.panel?.optString("today")==today
  state.value=state.value.copy(phase="READY",panel=state.value.panel.takeIf{sameDay},refreshing=false)
  try{
   val drafts=engine.pageContinueDrafts(p.scope)
   if(active())state.value=state.value.copy(homeDrafts=drafts)
  }catch(e:CancellationException){throw e}catch(_:Exception){/* Shared reads do not depend on the local draft index. */}
  fun show(body:JSONObject,rows:List<JSONObject>?){
   check(body.getString("today")==today){"HOME_DATE_UNCONFIRMED"}
   if(!active())return
   val panel=JSONObject()
   for(key in body.keys())if(key!="entries")panel.put(key,body.get(key))
   if(rows!=null)panel.put("entries",JSONArray(rows))
   state.value=state.value.copy(panel=state.value.panel?.takeIf{it.toString()==panel.toString()}?:panel)
  }
  val historyQuery=homeRecentHistoryQuery(date)
  val todayQuery=homeRecentTodayQuery(date)
  val couplePath="/api/v2/couple"
  var recentStatus:Int?=null
  suspend fun cachedRows(query:DiaryEntryQuery):List<JSONObject>?=try {
   readHomeDiaryRows(query){privateReads.snapshot(p,it)}
  }catch(e:CancellationException){throw e}catch(_:Exception){null}
  suspend fun networkRows(query:DiaryEntryQuery):List<JSONObject>?{
   var reload=false
   suspend fun read(path:String):JSONObject?{
    val reply=privateReads.get(p,path,::active)
    recentStatus=reply.status
    reload=path!=query.path()&&reply.body.optString("code") in setOf("CURSOR_STALE","INVALID_CURSOR")
    return reply.body.takeIf{reply.status==200}
   }
   val rows=readHomeDiaryRows(query,::read)
   return if(reload)readHomeDiaryRows(query,::read)else rows
  }
  fun finish(fresh:Boolean,status:Int?=null){
   if(active())state.value=state.value.copy(refreshFailed=!fresh,panel=state.value.panel.takeUnless{status in missingPrivateRead})
  }
  suspend fun showLegacy(body:JSONObject,cached:Boolean):Boolean{
   check(body.getString("today")==today){"HOME_DATE_UNCONFIRMED"}
   val (selected,needsHistory)=homeRecentSelection(body,date)
   if(!needsHistory){show(body,selected);return true}
   val legacy=checkNotNull(selected)
   fun matches(rows:List<JSONObject>)=rows.isNotEmpty()&&rows.size<=historyQuery.limit&&
    rows.all{row->StoryReadingPolicy.date(row.optString("date"))?.let{it<date}==true}&&legacy.indices.all{index->
     val row=rows.getOrNull(index)
     row?.optString("id")==legacy[index].optString("id")&&row?.optLong("revision")==legacy[index].optLong("revision")
    }
   val retained=cachedRows(historyQuery)?.takeIf(::matches)?:
    state.value.panel?.optJSONArray("entries")?.let(::list)?.takeIf(::matches)
   show(body,retained?:legacy.takeIf{cached})
   if(cached)return false
   val history=try{networkRows(historyQuery)}
   catch(e:CancellationException){throw e}catch(e:Exception){show(body,retained?:legacy);throw e}
   if(recentStatus in missingPrivateRead){
    show(body,null)
    if(active())privateReads.forget(p,HOME_PATH)
    return false
   }
   show(body,history?:retained?:legacy)
   return history!=null
  }
  suspend fun showCachedPaged(){
   try{
    val couple=privateReads.snapshot(p,couplePath)?.takeIf{it.optString("today")==today}?:return
    val current=cachedRows(todayQuery)?:return
    val rows=if(current.isNotEmpty())current else cachedRows(historyQuery)?:return
    show(JSONObject().put("today",today).put("couple",couple),rows)
   }catch(e:CancellationException){throw e}catch(_:Exception){/* Keep the existing verified snapshot. */}
  }
  suspend fun refreshPaged(){
   val couple=privateReads.get(p,couplePath,::active){if(state.value.panel==null)showCachedPaged()}
   if(couple.status!=200){finish(false,couple.status);return}
   check(couple.body.getString("today")==today){"HOME_DATE_UNCONFIRMED"}
   val current=networkRows(todayQuery)
   val rows=if(current?.isEmpty()==true)networkRows(historyQuery)else current
   if(rows!=null||state.value.panel==null||recentStatus in missingPrivateRead)
    show(JSONObject().put("today",today).put("couple",couple.body),rows)
   finish(rows!=null)
  }
  try{
   val r=try {
    privateReads.get(p,HOME_PATH,::active){if(state.value.panel==null&&it.optString("today")==today)showLegacy(it,cached=true)}
   }catch(e:IllegalStateException){
    if(e.message!="RESPONSE_LIMIT")throw e
    // The legacy Home response includes full bodies for the entire day.
    context?.failure=null
    refreshPaged()
    return
   }
   if(!active())return
   if(r.status==200)finish(showLegacy(r.body,cached=false))
   else {
    if(r.status !in missingPrivateRead&&state.value.panel==null)showCachedPaged()
    finish(false,r.status)
   }
  }catch(e:CancellationException){throw e}catch(e:Exception){
   if(context?.failure==null)context?.failure=readFailureKind(e)
   if(active()){
    if(state.value.panel==null)showCachedPaged()
    finish(false)
   }
  }
 }
 internal suspend fun refreshHome(p:PageStamp,trigger:HomeTrigger=HomeTrigger.CONTENT_CHANGED){check(state.value.screen==Screen.HOME);homeLoads.all(p,trigger)}
 internal fun validateEntry(j:JSONObject,id:String)=diary.validateEntry(j,id)
 private fun readingRow(p:PageStamp,id:String):JSONObject? {
  if(!current(p))return null
  val page=state.value
  return when(page.screen){
   Screen.HOME->page.panel?.optJSONArray("entries")?.let(::list)?.firstOrNull{it.optString("id")==id}
   Screen.STORIES->{val story=diaryReads.story.value.takeIf{it.nonce==p.nonce};sequenceOf(story?.dated?.rows.orEmpty(),story?.undated?.rows.orEmpty(),page.rows).flatten().firstOrNull{it.optString("id")==id}}
   else->null
  }
 }
 internal fun readingCardCurrent(p:PageStamp,shown:JSONObject)=readingEntries.current(p,shown)
 internal fun inlineComments(p:PageStamp,shown:JSONObject)=comments.inline(p,shown.getString("id")){readingCardCurrent(p,shown)}
 internal suspend fun readCardFull(p:PageStamp,shown:JSONObject,authorOnly:Boolean=false)=readingEntries.read(p,shown,authorOnly)
 internal suspend fun displayCardFull(p:PageStamp,shown:JSONObject,refresh:Boolean=false)=readingEntries.display(p,shown,refresh)
 internal suspend fun openCardViewer(p:PageStamp,shown:JSONObject,attachmentId:String,thumbnail:ViewerThumbnail?=null){
  val full=readCardFull(p,shown);val selected=readingPhotoSet(full,attachmentId)
  check(readingCardCurrent(p,shown)){"STALE_READING_ENTRY"}
  val bound=PageAccess({current(it)&&readingEntries.current(it,shown)&&!readingEntries.unavailable(it,shown)},{state.value},{state.value=it},pageAccess.localDraftRemoved)
  closeViewer()
  val photo=selected.photos[selected.selectedIndex]
  val created=EntryViewerSession(data,mediaFiles,{engine.state.value.stamp},bound,persistentPictures,
   {page,binding->readingEntries.validatePhotos(page,shown,binding)},p,full.getString("id"),full.getLong("revision"),
   selected.photos.map{ViewerPhoto(it.attachmentId,it.assetId)},photo.attachmentId,entryBinding(full),thumbnail?.pixelsFor(p,photo.assetId))
  viewer.value=created
  readingViewerObserver=catalogObservers.launch{
   combine(state,diaryReads.story,readingEntries.denied){_,_,_->bound.current(p)}.collect{valid->
    if(!valid&&viewer.value===created)closeViewer()
   }
  }
 }
 internal suspend fun favoriteCard(p:PageStamp,shown:JSONObject){
  val full=readCardFull(p,shown)
  favorites.toggleReading(p,full){readingCardCurrent(p,shown)}
 }
 internal suspend fun editCard(p:PageStamp,shown:JSONObject){
  val full=readCardFull(p,shown,authorOnly=true)
  var copying=false
  try{
   diary.prepareRemoteDraft(p,full,{state.value=state.value.copy(busy=true);copying=true}){binding->
    entryBinding(readCardFull(p,shown,authorOnly=true))==binding
   }
   check(readingCardCurrent(p,shown)){"STALE_READING_ENTRY"}
   navigation.go(p,Screen.EDITOR,full.getString("id"),editorIsNew=false)
  }finally{if(copying&&current(p))state.value=state.value.copy(busy=false)}
 }
 internal suspend fun prepareCardDelete(p:PageStamp,displayed:JSONObject):PageCommand=changes.withLock {
  val full=readCardFull(p,displayed,authorOnly=true)
  check(canonical(full)==canonical(displayed)){"DISPLAYED_CHANGE_CONFLICT"}
  pendingChanges(p).firstOrNull{it.id==displayed.getString("id")&&it.method=="DELETE"}?.let{return@withLock it}
  val id=checkedEntryId(full.getString("id"));val operation=UUID.randomUUID().toString()
  val envelope=JSONObject().put("operationId",operation).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch)
   .put("expectedRevision",full.getLong("revision")).put("payload",JSONObject().put("entryId",id)).toString()
  val command=PageCommand(p,id,"DELETE","/api/v1/entries/$id",envelope)
  check(data.writePageCache(p.scope,"ui-command|${p.scope.datasetEpoch}|${p.scope.deviceId}|$operation",JSONObject().put("method",command.method).put("path",command.path).put("envelope",envelope).toString(),immutable=true,current={current(p)}))
  command
 }
 internal suspend fun deleteCard(p:PageStamp,command:PageCommand):Boolean=changes.withLock {
  check(current(p)&&p==command.stamp&&state.value.screen in listOf(Screen.HOME,Screen.STORIES)&&command.method=="DELETE"){"STALE_COMMAND_SCOPE"}
  val reply=diary.deliverChange(p,command,JSONObject(command.envelope).getString("operationId"))
  if(reply.status!=200){if(current(p))state.value=state.value.copy(notice=when(reply.status){403->"你无权删除这篇日记。";409,412->"这篇日记已变化，原删除确认未应用。请重新读取后核对。";else->"删除结果尚未确认，原操作保留，可重试确认。"});return@withLock false}
  val done=acknowledgeChange(p,command,reply)
  if(done&&current(p)){if(state.value.screen==Screen.HOME)refreshHome(p)else refreshPage(p);reportPageSuccess(p,"日记已删除")}
  done
 }
 internal fun entryBinding(j:JSONObject)=cn.heartdiary.m1.lab.data.entryBinding(j)
 internal suspend fun validateRemote(p:PageStamp,binding:String,allowCached:Boolean=false):Boolean{if(!current(p))return false;val j=JSONObject(binding);val path="/api/v2/entries/${checkedEntryId(j.getString("id"))}";val r=if(!allowCached)request(p,path)else try{privateReads.get(p,path)}catch(e:CancellationException){throw e}catch(e:java.io.IOException){return current(p)&&privateReads.snapshot(p,path)?.let{entryBinding(it)==binding}==true};if(!current(p))return false;if(r.status!=200){if(r.status in missingPrivateRead){state.value=state.value.copy(entry=null,phase=when(r.status){401->"AUTH_REQUIRED";403->"FORBIDDEN";404,410->"NOT_FOUND";else->"CHANGED"});return false};if(allowCached&&r.status>=500)return privateReads.snapshot(p,path)?.let{entryBinding(it)==binding}==true;throw java.io.IOException("ENTRY_VALIDATION_UNCONFIRMED_${r.status}")};validateEntry(r.body,j.getString("id"));val same=entryBinding(r.body)==binding;if(!same)state.value=state.value.copy(phase="CHANGED",notice="条目版本或图片顺序已变化，请重新打开");return same}
 suspend fun newDraft(p:PageStamp,date:String?=null):String{
  check(current(p)){"STALE_PAGE_SCOPE"}
  // The central create action always means today. Calendar's dated action passes
  // its selected day explicitly instead of changing every create action's date.
  val chosen=date
  // Creating a diary rotates mediaGeneration. Keep the old PageStamp valid until
  // every visible inline input is durable; a failed flush must not create a diary.
  flushPending(p)
  check(current(p)){"STALE_PAGE_SCOPE"}
  val id=checkNotNull(engine.createDraftStamped("",p.scope,chosen)){"STALE_PAGE_SCOPE"}
  val created=checkNotNull(engine.state.value.stamp)
  check(navigation.ownsNonce(p)&&created.scopeNonce==p.scope.scopeNonce&&created.entityId==id){"STALE_PAGE_SCOPE"}
  val adopted=PageStamp(engine.pageBoundary(created),p.nonce)
  state.value=state.value.copy(stamp=adopted)
  navigation.go(adopted,Screen.EDITOR,id,editorIsNew=true)
  return id
 }
 suspend fun adoptReview(p:PageStamp,receipt:DraftReviewReceipt){val accepted=checkNotNull(receipt.stamp);check(!receipt.reconciled&&navigation.ownsNonce(p)&&accepted.scopeNonce==p.scope.scopeNonce&&engine.isCurrentMedia(accepted)){"STALE_REVIEW_RECEIPT"};val adopted=PageStamp(engine.pageBoundary(accepted),p.nonce);state.value=state.value.copy(stamp=adopted);go(adopted,Screen.EDITOR,receipt.id)}
 suspend fun editRemote(p:PageStamp){
  check(current(p)){"STALE_PAGE_SCOPE"};val entry=JSONObject(checkNotNull(state.value.entry).toString());val id=entry.getString("id");validateEntry(entry,id)
  var copying=false
  try{
   diary.prepareRemoteDraft(p,entry,{state.value=state.value.copy(busy=true);copying=true}){binding->validateRemote(p,binding)}
   navigation.go(p,Screen.EDITOR,id,editorIsNew=false)
  }finally{if(copying&&current(p))state.value=state.value.copy(busy=false)}
 }
 suspend fun refreshEditor(p:PageStamp){check(current(p)){"STALE_PAGE_SCOPE"};val stamp=checkNotNull(engine.state.value.stamp);check(stamp.scopeNonce==p.scope.scopeNonce&&stamp.entityId==state.value.id){"STALE_PAGE_SCOPE"};val adopted=PageStamp(engine.pageBoundary(stamp),p.nonce);val v=engine.draftPresentation(adopted.scope,checkNotNull(state.value.id));val observed=state.value.entry;val ownAckMatches=v.sourceCurrent&&!state.value.editorReviewRequired&&(v.row.lastAckRevision?:0)>0&&observed!=null&&v.row.remoteRevision==observed.optLong("revision")&&v.row.remoteOrderRevision==observed.optLong("orderRevision",0);val protected=if(state.value.editor?.sourceCurrent==false&&!ownAckMatches)DraftPresentation(v.row,v.fields,v.photos,false,v.pendingSelection,v.operation)else v;state.value=state.value.copy(stamp=adopted,editor=protected,notice=if(ownAckMatches)""else state.value.notice)}
 suspend fun reviewConflict(p:PageStamp):ConflictReview {
  check(current(p)&&state.value.screen==Screen.EDITOR&&state.value.editor?.operation?.state=="CONFLICT"){"CONFLICT_REVIEW_REQUIRED"}
  val local=engine.reviewOldDraft(checkNotNull(engine.state.value.stamp));val remote=request(p,"/api/v2/entries/${checkedEntryId(checkNotNull(state.value.id))}")
  check(remote.status==200&&current(p)){"CONFLICT_REMOTE_UNAVAILABLE"};validateEntry(remote.body,checkNotNull(state.value.id))
  return ConflictReview(p,local,JSONObject(remote.body.toString()))
 }
 suspend fun reviewCatalogRejection(p:PageStamp,operation:String)=checkDiarySave(p,operation,catalogRejected=true)
 suspend fun checkDiarySave(p:PageStamp,operation:String,catalogRejected:Boolean=false){
  check(current(p)&&state.value.screen==Screen.EDITOR&&state.value.editor?.let{d->d.sourceCurrent&&d.operation?.let{
   it.operationId==operation&&it.canCheckSave&&(it.state=="CATALOG_REJECTED")==catalogRejected
  }==true}==true){"DIARY_SAVE_CHECK_REQUIRED"}
  cancelEditorSaveReturn(p)
  try{
   flushEditorInput(p);state.value=state.value.copy(busy=true)
   val result=engine.checkDiarySave(checkNotNull(engine.state.value.stamp),operation,catalogRejected)
   if(current(p)){
    refreshEditor(p)
    state.value=state.value.copy(notice=when(result){"EDIT"->"上次没有保存。请更换或移除不可用的心情或表情，再保存。";"ACK"->"";else->"仍无法确认上次是否保存，草稿仍在。"})
    if(result=="ACK")reportPageSuccess(p,"上次保存已确认")
    if(result=="EDIT")refreshCatalogs(p,announce=false)
   }
  }finally{if(current(p)){cancelEditorLeaving(p);state.value=state.value.copy(busy=false)}}
 }
 suspend fun confirmConflict(p:PageStamp,review:ConflictReview){
  check(current(p)&&p==review.page){"STALE_CONFLICT_REVIEW"}
  val live=request(p,"/api/v2/entries/${checkedEntryId(checkNotNull(state.value.id))}")
  check(live.status==200&&current(p)&&entryBinding(live.body)==entryBinding(review.remote)){"CONFLICT_REMOTE_CHANGED_AGAIN"}
  val operation=engine.confirmConflict(review.local,review.remote.getLong("revision"),review.remote.getLong("orderRevision"))
  if(!current(p))return
  // The exact local set and the displayed server version have now been explicitly approved.
  // Deliver this frozen operation; do not reinterpret the old page's sourceCurrent flag.
  val currentDraft=engine.draftPresentation(p.scope,checkNotNull(state.value.id))
  if(!current(p))return
  state.value=state.value.copy(editor=currentDraft,busy=true)
  try{
   val result=engine.deliverSubmitted(operation)
   if(current(p)){
    val status=if(result==SubmissionDelivery.RETRY)null else engine.outbox(operation).state
    if(current(p)){
     state.value=state.value.copy(notice=when(status){null->"已确认的操作等待自动补传；本机内容保留";"ACK"->"";else->submissionMessage(status)})
     if(status=="ACK")reportPageSuccess(p,"日记已保存")
    }
   }
  }
  finally{if(current(p)){refreshEditor(p);state.value=state.value.copy(busy=false)}}
 }
 suspend fun retryPrevious(p:PageStamp,operation:String){check(current(p)){"STALE_PAGE_SCOPE"};val shown=checkNotNull(state.value.editor?.operation);check(shown.operationId==operation&&shown.draftId==state.value.id){"STALE_OPERATION_SCOPE"};state.value=state.value.copy(busy=true)
  try{
   val result=engine.retryConfirmedOperation(operation,p.scope)
   if(current(p)){
    val status=if(result==SubmissionDelivery.RETRY)null else engine.outbox(operation).state
    if(current(p)){
     state.value=state.value.copy(notice=when(status){null->"上次已确认内容等待补传；当前新修改未提交";"ACK"->"";else->"上次操作："+submissionMessage(status)})
     if(status=="ACK")reportPageSuccess(p,"上次保存已确认")
    }
   }
  }
  finally{if(current(p)){refreshEditor(p);state.value=state.value.copy(busy=false)}}
 }
 fun cancelEditorSaveReturn(p:PageStamp){if(current(p))editorSaveReturn=null}
 fun nextEditSequence(p:PageStamp):Long{check(current(p)&&!editorLeaving){"STALE_PAGE_SCOPE"};cancelEditorSaveReturn(p);state.value=state.value.copy(formPending=true);return ++editSequence}
 suspend fun pendingChanges(p:PageStamp,forCurrentEntry:Boolean=true):List<PageCommand>{check(current(p)){"STALE_PAGE_SCOPE"};return engine.pageCommands(p.scope).mapNotNull{raw->val j=JSONObject(raw);val envelope=j.getString("envelope");val body=JSONObject(envelope);val id=checkedEntryId(body.getJSONObject("payload").getString("entryId"));val method=j.getString("method");val path=j.getString("path");check(body.getString("deviceId")==p.scope.deviceId&&body.getString("datasetEpoch")==p.scope.datasetEpoch&&((method=="DELETE"&&path=="/api/v1/entries/$id")||(method=="POST"&&path=="/api/v1/entries/$id/restore")||(method=="POST"&&path=="/api/v1/entries/$id/purge")||(method=="PATCH"&&path=="/api/v2/entries/$id/favorite"))){"FIXED_PENDING_CHANGE_REQUIRED"};if(forCurrentEntry&&state.value.id!=null&&state.value.id!=id)null else PageCommand(p,id,method,path,envelope,(j.opt("confirmation") as? String)?.takeIf{it.isNotBlank()})}}
 suspend fun edit(p:PageStamp,fields:JSONObject,sequence:Long)=edits.withLock {check(current(p)){"STALE_PAGE_SCOPE"};if(sequence<editSequence)return@withLock;val current=engine.draftPresentation(p.scope,checkNotNull(state.value.id));check(current.sourceCurrent&&state.value.editor?.sourceCurrent==true){"DRAFT_REVIEW_REQUIRED"};val stamp=checkNotNull(engine.state.value.stamp);check(stamp.entityId==state.value.id&&stamp.scopeNonce==p.scope.scopeNonce){"STALE_PAGE_SCOPE"};if(current.fields.toString()!=fields.toString())check(engine.persistEntryFields(stamp,fields)){"DRAFT_CHANGED"};refreshEditor(p);if(this.current(p)&&sequence==editSequence)state.value=state.value.copy(formPending=false)}
 private var editorSaveReturn:EditorSaveReturn?=null
 suspend fun submitAndReturnHome(p:PageStamp){
  check(current(p)&&state.value.screen==Screen.EDITOR){"STALE_EDITOR_SAVE"}
  val shown=checkNotNull(state.value.editor);val revision=p.scope.draftRevision?:shown.row.localRevision
  editorSaveReturn=EditorSaveReturn(p,checkNotNull(state.value.id),revision)
  submit(p)
  state.value.stamp?.let{completeEditorSave(it)}
 }
 suspend fun completeEditorSave(p:PageStamp){
  if(!current(p)||state.value.screen!=Screen.EDITOR)return
  val target=editorSaveReturn?:return;val s=state.value;val d=s.editor?:return
  if(!target.acknowledged(p,s.id,d.row.localRevision,d.row.lastAckRevision,d.operation?.state,d.sourceCurrent,s.busy,s.formPending,d.pendingSelection))return
  editorSaveReturn=null
  try{diaryReads.changed(p,target.id,StoryReadingPolicy.date(d.fields.optString("date")),StoryReadingPolicy.date(s.entry?.optString("date")))}
  catch(e:CancellationException){throw e}catch(_:Exception){/* The acknowledged write remains saved. The next authenticated read revalidates. */}
  navigation.editorSaved(p)
  val destination=state.value
  val next=destination.stamp?:return
  if(!current(next)||destination.transition?.fromNonce!=p.nonce)return
  if(destination.screen==Screen.HOME)state.value=destination.copy(savedHomeEntryId=target.id)
  reportPageSuccess(next,"日记已保存")
 }
 suspend fun submit(p:PageStamp){
  check(current(p)){"STALE_PAGE_SCOPE"}
  edits.withLock{
   check(current(p));check(!state.value.formPending){"VISIBLE_FIELDS_NOT_PERSISTED"}
   val shown=checkNotNull(state.value.editor);check(shown.sourceCurrent){"DRAFT_REVIEW_REQUIRED"}
   val expected=p.scope.draftRevision?:shown.row.localRevision
   val stamp=checkNotNull(engine.state.value.stamp)
   check(stamp.entityId==state.value.id&&(p.scope.entityId==null||p.scope.entityId==stamp.entityId)&&stamp.draftRevision==expected){"STALE_DRAWN_REVISION"}
   val op=try{engine.freezeSubmission(stamp)}catch(e:EntrySubmissionRejected){
    if(current(p)){editorSaveReturn=null;state.value=state.value.copy(notice="上次未提交："+checkNotNull(e.message))}
    return@withLock
   }
   state.value=state.value.copy(busy=true,notice="正在保存，请稍候…")
   var primary:Throwable?=null
   try{
    val result=engine.deliverSubmitted(op){asset,n->if(current(p))state.value=state.value.copy(progress=state.value.progress+(asset to n))}
    if(current(p)){
     val status=if(result==SubmissionDelivery.RETRY)null else engine.outbox(op).state
     if(current(p)){
      state.value=state.value.copy(notice=when(status){null->"网络未确认；已提交操作会自动补传，原件和新修改留在本机";"ACK"->"";else->submissionMessage(status)})
      if(status=="ACK"&&shown.operation?.state!="ACK"&&editorSaveReturn==null)reportPageSuccess(p,"日记已保存")
     }
    }
   }catch(e:Throwable){primary=e;throw e}finally{
    if(current(p)){
     try{refreshEditor(p)}catch(refresh:Throwable){if(primary!=null)primary.addSuppressed(refresh)else throw refresh}
     finally{if(current(p))state.value=state.value.copy(busy=false)}
    }
   }
  }
 }
 /** Snapshot supplied by the rendered page, never silently replaced by a later GET. */
 fun shownChange(s:DiaryPage,historyId:String?=null):ChangeVersion {
  check(s.phase=="READY"){"DISPLAYED_CHANGE_REQUIRED"};val id=checkedEntryId(checkNotNull(s.id));val visible=s.entry?:s.rows.single{it.getString("id")==id}
  val h=historyId?.let{selected->s.history.single{it.getString("historyId")==selected}.also{check(!it.getJSONObject("snapshot").getBoolean("deleted"))}}
  return ChangeVersion(id,if(visible.has("revision"))visible.getLong("revision")else visible.getLong("deleted_revision"),if(visible.has("orderRevision"))visible.getLong("orderRevision")else null,canonical(visible),historyId,h?.let{canonical(it)})
 }
 private fun canonical(value:Any?):String=when(value){is JSONObject->value.keys().asSequence().toList().sorted().joinToString(prefix="{",postfix="}"){JSONObject.quote(it)+":"+canonical(value.get(it))};is JSONArray->(0 until value.length()).joinToString(prefix="[",postfix="]"){canonical(value.get(it))};is String->JSONObject.quote(value);null,JSONObject.NULL->"null";else->value.toString()}
 fun thumbnailIdentity(p:PageStamp,row:JSONObject,photo:JSONObject)=ThumbnailIdentity(p.scope.accountKey,p.scope.datasetEpoch,p.scope.deviceId,p.nonce,row.getString("id"),row.getLong("revision"),photo.getString("attachmentId"),photo.getString("assetId"),photo.getInt("sortOrder"))
 fun currentThumbnail(p:PageStamp,captured:ThumbnailIdentity,attempt:Int,currentAttempt:Int):Boolean {
  if(!current(p)||state.value.phase!="READY"||state.value.screen!=Screen.STORIES)return false
  val row=state.value.rows.singleOrNull{it.optString("id")==captured.entryId}?:return false
  val photo=list(row.optJSONArray("photos")?:JSONArray()).singleOrNull{it.optString("attachmentId")==captured.attachmentId}?:return false
  return canPublishThumbnail(captured,thumbnailIdentity(p,row,photo),attempt,currentAttempt)
 }
 suspend fun prepareChange(p:PageStamp,delete:Boolean=false,historyId:String?=null,displayed:ChangeVersion=shownChange(state.value,historyId),confirmation:String?=null):PageCommand=changes.withLock {
  check(current(p)){"STALE_PAGE_SCOPE"};val shown=displayed.copy();val id=checkedEntryId(shown.entryId);check((id==state.value.id||state.value.screen==Screen.TRASH&&state.value.rows.any{it.optString("id")==id})&&shown.historyId==historyId){"DISPLAYED_CHANGE_CONFLICT"}
  val live=request(p,"/api/v2/entries/$id");val visible=if(live.status==200)live.body else{check(live.status==404);val trash=request(p,"/api/v1/trash");check(trash.status==200);list(trash.body.getJSONArray("entries")).singleOrNull{it.getString("id")==id}?:run{if(current(p))state.value=state.value.copy(phase="CHANGED");error("DISPLAYED_CHANGE_CONFLICT")}}
  check(!delete||live.status==200);check(!delete||ownsDiaryEntry(p.scope.accountKey,visible)){"ENTRY_TRASH_FORBIDDEN"};val histories=if(historyId!=null)listOf(diaryReads.historySnapshot(p,id,historyId,fresh=true))else emptyList()
  check(current(p)){"STALE_PAGE_SCOPE"}
  val revision=try{revisionForChange(shown,shownChange(state.value.copy(id=id,entry=visible,history=histories),historyId))}catch(e:IllegalStateException){if(current(p))state.value=state.value.copy(phase="CHANGED",notice="内容已变化，请重新打开核对。本机草稿和原操作保留。");throw e}
  val summary=historyId?.let{historyRestoreSummary(JSONObject(shown.content),JSONObject(checkNotNull(shown.historySnapshot)))}
  check(confirmation==null||confirmation==summary){"DISPLAYED_CHANGE_CONFLICT"}
  val op=UUID.randomUUID().toString();val payload=JSONObject().put("entryId",id);historyId?.let{payload.put("historyId",it)};val envelope=JSONObject().put("operationId",op).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",revision).put("payload",payload).toString();val c=PageCommand(p,id,if(delete)"DELETE"else"POST","/api/v1/entries/$id"+(if(delete)""else"/restore"),envelope,summary);check(engine.writePageCache(p.scope,"ui-command|${p.scope.datasetEpoch}|${p.scope.deviceId}|$op",JSONObject().put("method",c.method).put("path",c.path).put("envelope",envelope).put("confirmation",summary).toString(),immutable=true,current={current(p)}));c
 }
 suspend fun preparePurge(p:PageStamp,displayed:ChangeVersion):PageCommand=changes.withLock {
  check(current(p)&&state.value.screen==Screen.TRASH){"STALE_PAGE_SCOPE"}
  val id=checkedEntryId(displayed.entryId)
  check(p.scope.accountKey=="admin"||state.value.rows.single{it.getString("id")==id}.optString("owner_role")==p.scope.accountKey){"PURGE_FORBIDDEN"}
  val r=request(p,"/api/v1/trash");check(current(p)&&r.status==200){"PURGE_READ_UNCONFIRMED"}
  val visible=list(r.body.getJSONArray("entries")).singleOrNull{it.getString("id")==id}?:error("DISPLAYED_CHANGE_CONFLICT")
  check(canonical(visible)==displayed.content&&visible.getLong("deleted_revision")==displayed.revision){"DISPLAYED_CHANGE_CONFLICT"}
  val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",displayed.revision).put("payload",JSONObject().put("entryId",id).put("confirm","这个操作无法撤销。")).toString()
  val c=PageCommand(p,id,"POST","/api/v1/entries/$id/purge",envelope)
  check(engine.writePageCache(p.scope,"ui-command|${p.scope.datasetEpoch}|${p.scope.deviceId}|${JSONObject(envelope).getString("operationId")}",JSONObject().put("method",c.method).put("path",c.path).put("envelope",envelope).toString(),immutable=true,current={current(p)}))
  c
 }
 suspend fun executeChange(p:PageStamp,c:PageCommand):Boolean=changes.withLock {
  check(current(p)&&current(c.stamp)&&p==c.stamp){"STALE_COMMAND_SCOPE"}
  check(historyRestoreId(c)==null||!c.confirmation.isNullOrBlank()){"HISTORY_RESTORE_REVIEW_REQUIRED"}
  val j=JSONObject(c.envelope);val reply=diary.deliverChange(p,c,j.getString("operationId"))
  if(reply.status==409&&current(p))state.value=state.value.copy(phase="CHANGED",notice="原确认已冲突；请取消并重新读取内容，再作新的明确确认。原操作保留。");check(c.method!="DELETE"||reply.status!=403){"ENTRY_TRASH_FORBIDDEN"}
  acknowledgeChange(p,c,reply)
 }
 suspend fun reviewPendingChange(p:PageStamp,c:PageCommand):PageCommand?=changes.withLock {
  check(current(p)&&current(c.stamp)&&p==c.stamp){"STALE_COMMAND_SCOPE"}
  try{
   val reviewed=reviewPendingHistoryRestore(c,{current(p)&&current(c.stamp)}){path->request(p,path)}
   if(reviewed.receipt!=null){if(acknowledgeChange(p,c,reviewed.receipt))reportPageSuccess(p,"原恢复操作已确认完成");null}else reviewed.command
  }catch(e:CancellationException){throw e}catch(e:Exception){
   if(current(p))state.value=state.value.copy(notice=if(e.message=="HISTORY_RESTORE_VERSION_CHANGED")"当前版本已变化，原恢复请求已保留。请重新打开日记核对后再选择恢复版本。"else"暂时无法核对原恢复版本，请从同步与待办重试。原请求已保留，本次核对未重发。")
   throw e
  }
 }
 private suspend fun acknowledgeChange(p:PageStamp,c:PageCommand,reply:ApiReply):Boolean {
  val j=JSONObject(c.envelope);val result=checkedChangeReceipt(c,reply);if(!current(p)||!current(c.stamp)||p!=c.stamp)return false
  val removed=result.getBoolean("deleted")
  if(removed&&state.value.screen==Screen.HOME){
   homeLoads.pause()
   val panel=state.value.panel
   val rows=panel?.optJSONArray("entries")?.let(::list)
   if(rows?.any{it.optString("id")==c.id}==true){
    val remaining=rows.filterNot{it.optString("id")==c.id}
    val next=JSONObject(panel.toString())
    if(remaining.isEmpty())next.remove("entries")else next.put("entries",JSONArray(remaining))
    state.value=state.value.copy(panel=next)
   }
  }
  engine.remoteChanged(p.scope,c.id,result.getLong("revision"));engine.writePageCache(p.scope,"entry|${p.scope.datasetEpoch}|${c.id}",JSONObject().put("requiresReview",true).put("remoteRevision",result.getLong("revision")).toString(),current={current(p)});engine.writePageCache(p.scope,"ui-command-state|${j.getString("operationId")}","ACK",current={current(p)})
  val previousDate=StoryReadingPolicy.date(state.value.entry?.optString("date")?:state.value.trashPreviews[c.id]?.date)
  diaryReads.changed(p,c.id,previousDate,removed=removed)
  forgetHomeEntryReads(p)
  privateReads.forget(p,"/api/v2/entries/${c.id}","/api/v2/entries/${c.id}/comments")
  return true
 }
}
