package cn.heartdiary.m1.lab.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.R
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.location.CoupleLocationSummary
import cn.heartdiary.m1.lab.location.LocationSharingCoordinator
import cn.heartdiary.m1.lab.location.LocationSharingPage
import cn.heartdiary.m1.lab.location.LocationSharingService
import cn.heartdiary.m1.lab.update.UpdateAboutPage
import cn.heartdiary.m1.lab.update.UpdateController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.json.JSONObject

@Composable fun AppNavigator(engine:LabEngine,onRepository:(DiaryScreenModel?)->Unit,onAppLockSettings:(()->Unit)?=null,unauthenticated:(@Composable ()->Unit)?=null,privacyLocked:Boolean=false,managedIdentity:Boolean=false,onSignedOut:(()->Unit)?=null,onMessagePermission:(()->Unit)?=null,systemNotification:Pair<String,Long>?=null,onSystemNotificationHandled:(()->Unit)?=null,messageDeliveries:Long=0,foreground:Boolean=true,identityOffline:Boolean=false,onLocationPermission:(()->Unit)?=null,locationNotificationScope:String?=null,onLocationNotificationHandled:(()->Unit)?=null,locationActionsAllowed:Boolean=true,restoreDestination:Boolean=true){
 val ui by engine.state.collectAsState();val jobs=rememberCoroutineScope();val keyboardOpen=WindowInsets.ime.getBottom(LocalDensity.current)>0;val keyboard=LocalSoftwareKeyboardController.current;val focus=LocalFocusManager.current
 val viewModelOwner=LocalView.current.findViewTreeViewModelStoreOwner()
 val dateFeedback=remember(viewModelOwner){viewModelOwner?.let{ViewModelProvider(it)[ImportantDateFeedback::class.java]}?:ImportantDateFeedback()}
 SideEffect{dateFeedback.updateSession(ui.stamp?.scopeNonce)}
 Column(Modifier.fillMaxSize().semantics{testTagsAsResourceId=true}){
  if(ui.accountKey==null){if(!privacyLocked){if(unauthenticated!=null)unauthenticated()else LoginPage(engine,jobs)};return@Column}
  val identity="${ui.accountKey}|${ui.stamp?.scopeNonce}"
  key(identity){
   val repo=remember(identity){DiaryScreenModel(engine)};val s by repo.state.collectAsState();val p=s.stamp
   val origins=repo.navigationOrigins()
   val footprintOverview=if(s.screen in setOf(Screen.FOOTPRINTS,Screen.FOOTPRINT_CITY)||origins.any{it.first==Screen.FOOTPRINTS}) {
    remember(repo){FootprintOverviewState()}
   }else null
   val detailCityAlbum=footprintOverview?.cityAlbum?.takeIf{origins.lastOrNull()?.first==Screen.FOOTPRINT_CITY}
   val currentTab=sitesNavigationTab(s.screen,s.reading,origins)
   val notificationTarget=sitesNotificationTarget(s.screen,repo.navigationOrigins())
   val notificationSurface=s.screen==Screen.NOTIFICATIONS||notificationTarget
   val featureOverlay=s.screen in setOf(Screen.EVENT_EDITOR,Screen.QUESTION_DAY,Screen.SUGGESTION_EDITOR,Screen.ALBUM_EDITOR)
   val overlayRoute=sitesOverlayRoute(s.screen,s.filter,repo.navigationOrigins())
   val hostVisibleNow=LocalPrivateUiVisibleNow.current
   val currentLocked by rememberUpdatedState(privacyLocked)
   val context=LocalContext.current
   val locationSharing=remember(context,onLocationPermission!=null){
    onLocationPermission?.let { LocationSharingCoordinator.get(context) }
   }
   val locationState=if(locationSharing!=null)rememberSaveableStateHolder()else null
   var locationOpen by remember { mutableStateOf(false) }
   val emotionVisible=foreground&&!privacyLocked&&!locationOpen&&LocalPrivateUiVisible.current
   val emotionWindow=remember(emotionVisible){if(emotionVisible)Any()else null}
   val entryEmotionWindow=remember(p){emotionWindow}
   val privateVisibleNow={ !locationOpen&&hostVisibleNow() }
   val currentVisibility by rememberUpdatedState(privateVisibleNow)
   val locationScope=ui.stamp?.copy(mediaGeneration=null)
   val locationActions by rememberUpdatedState(locationActionsAllowed&&foreground&&!privacyLocked)
   fun locationAvailableNow()=locationActions&&hostVisibleNow()&&locationScope?.let(engine::isCurrentOperation)==true
   fun openLocation(){
    if(locationSharing==null||!locationAvailableNow())return
    focus.clearFocus();keyboard?.hide()
    locationOpen=true
   }
   fun closeLocation(){
    locationOpen=false
    locationState?.removeState("location-sharing")
   }
   fun backdropVisible():Boolean {
    val live=engine.state.value
    return !currentLocked&&currentVisibility()&&"${live.accountKey}|${live.stamp?.scopeNonce}"==identity
   }
   val backdrop=rememberSitesBackdrop(identity,::backdropVisible)
   val noteBackdrop=rememberSitesBackdrop("$identity|note-history",::backdropVisible)
   val motionBackdrop=rememberSitesBackdrop("$identity|page-motion",::backdropVisible)
   val editorBackdrop=rememberSitesBackdrop("$identity|editor-motion",::backdropVisible)
   var createBounds by remember{mutableStateOf<Rect?>(null)}
   var createOrigin by remember{mutableStateOf<EditorMotionOrigin?>(null)}
   var editorPanel by remember{mutableStateOf<EditorMotionFrame?>(null)}
   var editorExit by remember{mutableStateOf<EditorMotionFrame?>(null)}
   val editorOrigin=createOrigin?.takeIf{s.screen==Screen.EDITOR&&it.matches(s.transition)}
   val albumPhotos=remember(repo){AlbumPhotoTransition()}
   var albumFadeSourceNonce by remember{mutableStateOf<String?>(null)}
   val pageMotionAllowed=!overlayRoute&&!privacyLocked&&!locationOpen&&foreground&&LocalPrivateUiVisible.current
   var coveredSourceNonce by remember{mutableStateOf<String?>(null)}
   DisposableEffect(repo,backdrop,noteBackdrop,motionBackdrop,editorBackdrop){
    val capture:suspend (DiaryPage,Screen,PageMotion?)->PreparedPageFrame?={from,target,motion->
     val source=from.stamp
     albumPhotos.pending?.takeIf{it.from!=source}?.let(albumPhotos::discard)
     val fromOverlay=sitesOverlayRoute(from.screen,from.filter,repo.navigationOrigins())
     coveredSourceNonce=source?.nonce?.takeIf{fromOverlay}
     val albumPair=!fromOverlay&&(from.screen==Screen.ALBUM&&target==Screen.ALBUM_DETAIL||
      from.screen==Screen.ALBUM_DETAIL&&from.filter.isBlank()&&target==Screen.ALBUM)
     albumFadeSourceNonce=source?.nonce?.takeIf{albumPair}
     // These are potential overlay destinations. An ordinary history/detail route
     // releases the extra frame on entry; no unseen source page is composed.
     val targetOverlay=sitesOverlayRoute(target)||target==Screen.MOODS||
      (target==Screen.ALBUM_DETAIL&&from.screen!=Screen.ALBUM)
     val leavingEditor=editorPanel?.takeIf{it.page==source&&from.screen==Screen.EDITOR&&motion==PageMotion.BACK}
     editorExit=null
     if(source!=null&&leavingEditor!=null&&!targetOverlay&&ValueAnimator.areAnimatorsEnabled()){
      editorBackdrop.prepareFrame(source,Screen.EDITOR,MotionTokens.MaxPageSnapshotPixels){
       repo.current(source)&&backdropVisible()
      }?.also{editorExit=leavingEditor}
     }else if(source!=null&&targetOverlay){
      val layer=if(from.screen==Screen.NOTES&&target==Screen.NOTE_EDITOR)noteBackdrop else backdrop
      if(!fromOverlay||layer===noteBackdrop){
       var captured=layer.capture(source,from.screen){repo.current(source)&&backdropVisible()}
       // A new draft can adopt its entity before the first frame with that stamp.
       // Await one actual draw instead of swapping to an empty imitation page.
       if(!captured&&repo.current(source)&&backdropVisible()){
        withFrameNanos { };captured=layer.capture(source,from.screen){repo.current(source)&&backdropVisible()}
       }
       check(captured){"SOURCE_PAGE_NOT_DRAWN"}
      }
      null
     }else if(source!=null&&!fromOverlay&&!albumPair&&motion!=null&&ValueAnimator.areAnimatorsEnabled()){
      motionBackdrop.prepareFrame(source,from.screen,MotionTokens.MaxPageSnapshotPixels){repo.current(source)&&backdropVisible()}
     }else null
    }
    repo.beforeNavigation=capture
    onDispose{if(repo.beforeNavigation===capture)repo.beforeNavigation={_,_,_->null}}
   }
   LaunchedEffect(p?.nonce,overlayRoute){
    if(!overlayRoute&&backdrop.hasSnapshot)backdrop.clear()
    if(s.screen!=Screen.NOTE_EDITOR&&noteBackdrop.hasSnapshot)noteBackdrop.clear()
   }
   LaunchedEffect(p?.nonce,privacyLocked,foreground,locationOpen){
    if(privacyLocked||!foreground||locationOpen){
     editorBackdrop.clear()
     editorExit=null
     // Keep the active sheet and its photo result launcher mounted while DocumentsUI is in front.
     if(s.screen!=Screen.EDITOR)createOrigin=null
    }else if(s.screen!=Screen.EDITOR&&editorExit?.page?.nonce!=s.transition?.fromNonce){
     editorBackdrop.clear()
     editorExit=null
    }
   }
   var profileHome by remember(identity){mutableStateOf<JSONObject?>(null)}
   LaunchedEffect(s.panel,s.screen){
    val panel=s.panel
    if(panel?.optJSONObject("couple")?.optJSONArray("profiles")!=null)profileHome=JSONObject(panel.toString())
    else if(s.screen==Screen.OURS&&panel?.optJSONArray("profiles")!=null)profileHome=JSONObject().put("couple",JSONObject(panel.toString()))
   }
   val profileForm by repo.couple.state.collectAsState()
   LaunchedEffect(s.screen,profileForm.revision,profileForm.publishedName,profileForm.publishedAvatar){
    if(s.screen==Screen.PROFILE&&p!=null&&repo.current(p)&&profileForm.target==p.scope.accountKey&&profileForm.revision!=null){
     val home=profileHome?.let{JSONObject(it.toString())}?:JSONObject().put("couple",JSONObject().put("profiles",org.json.JSONArray()))
     val people=home.getJSONObject("couple").getJSONArray("profiles")
     val own=(0 until people.length()).map{people.getJSONObject(it)}.firstOrNull{it.optString("role")==profileForm.target}
      ?:JSONObject().put("role",profileForm.target).also{people.put(it)}
     own.put("name",profileForm.publishedName).put("avatarAssetId",profileForm.publishedAvatar?:JSONObject.NULL)
     profileHome=home
    }
   }
   val coreReading=s.screen in listOf(Screen.HOME,Screen.STORIES,Screen.DETAIL)
   var feedback by remember(p?.nonce){mutableStateOf(PageFeedback())}
   val blockingRead=s.phase=="LOADING"
   val retryRefresh=s.refreshFailed&&p!=null&&s.screen!=Screen.HOME
   val pageNotice=s.notice.takeIf{it.isNotBlank()&&s.phase=="READY"&&s.screen!=Screen.EDITOR&&!(coreReading&&coreReadExplanationCovered(s.phase,s.refreshFailed,it))}?.let(::pageNoticeCopy).orEmpty()
   val overlayNotice=feedback.message.ifBlank{if(retryRefresh)"内容暂未更新，可以重试。"else pageNotice}
   var noticeDismissed by rememberPageNoticeDismissal(p?.nonce,feedback,s.notice,s.refreshFailed,s.busy)
   var editorFooterHeightPx by remember(p?.nonce,s.screen){mutableIntStateOf(0)}
   val noticeBottomInset=with(LocalDensity.current){if(s.screen==Screen.EDITOR)editorFooterHeightPx.toDp()else 0.dp}
   val showBottomNavigation=!keyboardOpen&&p!=null&&!overlayRoute
   var navigationHeightPx by remember{mutableIntStateOf(0)}
   val navigationInset=with(LocalDensity.current){if(showBottomNavigation)navigationHeightPx.toDp()else 0.dp}
   CompositionLocalProvider(LocalPrivateUiVisibleNow provides privateVisibleNow,LocalEmotionFeedbackWindow provides emotionWindow){
   Box(Modifier.fillMaxSize().align(Alignment.CenterHorizontally)){
   Box(Modifier.matchParentSize()
    .then(backdrop.recordFor(p)).then(if(s.screen==Screen.NOTES)noteBackdrop.recordFor(p)else Modifier)){
   DisposableEffect(repo){onRepository(repo);onDispose{repo.close();onRepository(null)}}
   DisposableEffect(repo){
    val guard:(RequestStamp,String,String?)->Boolean={stamp,kind,id->
     val page=repo.state.value
     page.stamp?.scope?.scopeNonce==stamp.scopeNonce&&
      (if(kind=="diary")page.screen!=Screen.EDITOR||page.id!=id
       else !PrivateDraftForms.blockedOn(kind,page.screen.name))
    }
    engine.privateDraftEditorAllows=guard
    onDispose{if(engine.privateDraftEditorAllows===guard)engine.privateDraftEditorAllows={_,_,_->false}}
   }
   LaunchedEffect(repo){repo.homeLoads.setOffline(identityOffline);try{repo.start(checkNotNull(ui.stamp),restoreDestination)}catch(e:CancellationException){throw e}catch(_:Exception){}}
   LaunchedEffect(repo,ui.stamp?.sessionGeneration){ui.stamp?.let{repo.adoptRenewedSession(it)}}
   LaunchedEffect(s.screen,s.id){engine.privateDraftSync.changed()}
   LaunchedEffect(repo,ui.localRevision,ui.ackRevision,ui.message,foreground,privacyLocked){
    if(!foreground||privacyLocked)return@LaunchedEffect
    val active=repo.state.value
    val captured=active.stamp
    if(captured!=null&&active.screen==Screen.EDITOR&&active.phase=="READY"&&repo.current(captured))
     try{repo.refreshEditor(captured)}catch(_:IllegalStateException){}
   }
   DisposableEffect(repo,context){
    val lifecycle=(context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
    val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(!managedIdentity&&event==androidx.lifecycle.Lifecycle.Event.ON_RESUME){val active=repo.state.value;val captured=active.stamp;if(captured!=null)jobs.launch{try{repo.resume(captured)}catch(e:CancellationException){throw e}catch(_:Exception){}}}}
    val editorObserver=androidx.lifecycle.LifecycleEventObserver{_,event->
     val active=repo.state.value
     val captured=active.stamp
     if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP&&active.screen==Screen.EDITOR&&captured!=null&&repo.current(captured))
      jobs.launch(start=CoroutineStart.UNDISPATCHED){
       try{repo.prepareEditorDecision(captured)}catch(e:CancellationException){throw e}catch(_:Exception){}
      }
    }
    val moodsObserver=androidx.lifecycle.LifecycleEventObserver{_,event->val active=repo.state.value;val captured=active.stamp;if(captured!=null&&active.screen in listOf(Screen.HOME,Screen.MOODS)&&event==androidx.lifecycle.Lifecycle.Event.ON_STOP)jobs.launch{try{repo.moods.flushPending(captured);repo.moods.cancelLeaving(captured)}catch(_:Exception){}}}
    val notesObserver=androidx.lifecycle.LifecycleEventObserver{_,event->val active=repo.state.value;val captured=active.stamp;if(captured!=null&&active.screen in listOf(Screen.HOME,Screen.NOTE_EDITOR)&&event==androidx.lifecycle.Lifecycle.Event.ON_STOP)jobs.launch{try{repo.notes.flushPending(captured);repo.notes.cancelLeaving(captured)}catch(_:Exception){}}}
    val profileObserver=androidx.lifecycle.LifecycleEventObserver{_,event->val active=repo.state.value;val captured=active.stamp;if(captured!=null&&active.screen in listOf(Screen.PROFILE,Screen.START_DATE)&&event==androidx.lifecycle.Lifecycle.Event.ON_STOP)jobs.launch{try{repo.couple.flushPending(captured);repo.couple.cancelLeaving(captured)}catch(_:Exception){}}}
    lifecycle?.addObserver(profileObserver)
    lifecycle?.addObserver(notesObserver)
    val commentsObserver=androidx.lifecycle.LifecycleEventObserver{_,event->val active=repo.state.value;val captured=active.stamp;if(captured!=null&&active.screen in listOf(Screen.COMMENT_EDITOR,Screen.DETAIL,Screen.HOME,Screen.STORIES)&&event==androidx.lifecycle.Lifecycle.Event.ON_STOP)jobs.launch{try{repo.comments.flushPending(captured);repo.comments.cancelLeaving(captured)}catch(_:Exception){}}}
    val suggestionsObserver=androidx.lifecycle.LifecycleEventObserver{_,event->val active=repo.state.value;val captured=active.stamp;if(captured!=null&&active.screen==Screen.SUGGESTION_EDITOR&&event==androidx.lifecycle.Lifecycle.Event.ON_STOP)jobs.launch{try{repo.suggestions.flushPending(captured);repo.suggestions.cancelLeaving(captured)}catch(_:Exception){}}}
    val albumObserver=androidx.lifecycle.LifecycleEventObserver{_,event->val active=repo.state.value;val captured=active.stamp;if(captured!=null&&active.screen in listOf(Screen.ALBUM_EDITOR,Screen.ALBUM,Screen.ALBUM_DETAIL)&&event==androidx.lifecycle.Lifecycle.Event.ON_STOP)jobs.launch{
     try{if(active.screen==Screen.ALBUM_EDITOR){repo.album.flushPending(captured);repo.album.cancelLeaving(captured)}
      else{repo.album.comments.flushPending(captured);repo.album.comments.cancelLeaving(captured)}}catch(_:Exception){}
    }}
    lifecycle?.addObserver(albumObserver)
    lifecycle?.addObserver(suggestionsObserver)
    lifecycle?.addObserver(commentsObserver)
    val questionsObserver=androidx.lifecycle.LifecycleEventObserver{_,event->val active=repo.state.value;val captured=active.stamp;if(captured!=null&&active.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY)&&event==androidx.lifecycle.Lifecycle.Event.ON_STOP)jobs.launch{try{repo.questions.flushPending(captured);repo.questions.cancelLeaving(captured)}catch(_:Exception){}}}
    lifecycle?.addObserver(questionsObserver);lifecycle?.addObserver(moodsObserver);lifecycle?.addObserver(editorObserver)
    lifecycle?.addObserver(observer);onDispose{lifecycle?.removeObserver(profileObserver);lifecycle?.removeObserver(notesObserver);lifecycle?.removeObserver(albumObserver);lifecycle?.removeObserver(suggestionsObserver);lifecycle?.removeObserver(observer);lifecycle?.removeObserver(commentsObserver);lifecycle?.removeObserver(moodsObserver);lifecycle?.removeObserver(questionsObserver);lifecycle?.removeObserver(editorObserver)}
   }
   LaunchedEffect(repo,privacyLocked){if(managedIdentity&&!privacyLocked&&repo.state.value.screen!=Screen.HOME){
    val active=repo.state.value.stamp
    if(active!=null&&repo.current(active))try{repo.resume(active)}catch(e:CancellationException){throw e}catch(_:Exception){}
   }}
   LaunchedEffect(repo,systemNotification){
    if(systemNotification==null)return@LaunchedEffect
    val source=snapshotFlow{
     s.stamp?.takeIf{s.phase=="READY"&&!currentLocked&&hostVisibleNow()&&repo.current(it)}
    }.filterNotNull().first()
    if(locationOpen)closeLocation()
    try{repo.openSystemNotification(source,systemNotification.first,systemNotification.second){currentVisibility()}}
    catch(e:CancellationException){throw e}catch(_:Exception){}
    onSystemNotificationHandled?.invoke()
   }
   LaunchedEffect(locationNotificationScope,locationActionsAllowed,foreground,privacyLocked,locationScope?.scopeNonce,systemNotification){
    if(locationSharing!=null&&locationNotificationScope!=null&&locationScope!=null&&systemNotification==null&&locationAvailableNow()){
     if(locationNotificationScope==LocationSharingService.pageScope(locationScope))openLocation()
     onLocationNotificationHandled?.invoke()
    }
   }
   var observedDeliveries by remember(repo){mutableLongStateOf(messageDeliveries)}
   LaunchedEffect(repo,messageDeliveries,privacyLocked,locationOpen,p?.nonce,s.phase){
    if(observedDeliveries!=messageDeliveries&&p!=null&&s.phase=="READY"&&!privacyLocked&&privateVisibleNow()){
     observedDeliveries=messageDeliveries
     try{
      if(s.screen==Screen.NOTIFICATIONS)repo.notifications.load(p,refresh=true,preservePosition=true)
      else repo.notifications.refreshUnreadCount(p)
     }catch(e:CancellationException){throw e}catch(_:Exception){}
    }
   }
   val homeVisible=s.screen==Screen.HOME&&!privacyLocked&&!locationOpen&&foreground&&LocalPrivateUiVisible.current
   val homeRefresh by repo.homeLoads.refresh.collectAsState()
   SideEffect{repo.homeLoads.setOffline(identityOffline)}
   LaunchedEffect(repo,p?.nonce,homeVisible,identityOffline){
    if(p==null||s.screen!=Screen.HOME)return@LaunchedEffect
    if(homeVisible&&privateVisibleNow()&&repo.current(p))repo.homeLoads.all(p,HomeTrigger.RESUME)
    else if(!homeVisible)repo.homeLoads.pause()
   }
   HomeReconnect(repo,p?.takeIf{homeVisible},homeRefresh,privateVisibleNow)
   if(p!=null)NotificationDelivery(repo,p,foreground&&!privacyLocked&&LocalPrivateUiVisible.current&&!identityOffline)
   val updater=remember(context){UpdateController.get(context)}
   LaunchedEffect(repo,p?.nonce,s.screen,foreground,privacyLocked){if(foreground&&!privacyLocked&&p!=null&&s.screen in listOf(Screen.HOME,Screen.MOODS,Screen.QUESTIONS,Screen.QUESTION_DAY,Screen.EVENTS)){while(true){val zone=java.time.ZoneId.of("Asia/Shanghai");val now=java.time.ZonedDateTime.now(zone);delay(java.time.Duration.between(now,now.toLocalDate().plusDays(1).atStartOfDay(zone)).toMillis().coerceAtLeast(1));if(currentVisibility()&&repo.current(p))repo.resume(p,force=true)}}}
   var review by remember(p?.nonce){mutableStateOf<DraftReview?>(null)};var command by remember(p?.nonce){mutableStateOf<PageCommand?>(null)};var conflict by remember(p?.nonce){mutableStateOf<ConflictReview?>(null)}
   var needs by remember(p?.nonce){mutableStateOf<Int?>(null)}
   var pendingChanges by remember(p?.nonce){mutableStateOf<List<PageCommand>>(emptyList())}
   var operationsKnown by remember(p?.nonce){mutableStateOf(false)};var countsFailed by remember(p?.nonce){mutableStateOf(false)};var countRefresh by remember(p?.nonce){mutableStateOf(0)}
   val pendingSummary=CorePendingSummary(if(operationsKnown)pendingChanges.size else null,needs,countsFailed,pendingChanges.map(::pendingOperationName).toSet())
   var showPendingChanges by remember(p?.nonce){mutableStateOf(false)}
   val pendingFavorite=s.id!=null&&pendingChanges.any{it.method=="PATCH"&&it.id==s.id}
   LaunchedEffect(p?.nonce,s.phase,s.busy,s.entry?.optLong("revision"),s.notice,ui.stamp?.requestId,countRefresh){if(p!=null&&s.phase!="LOADING"){
    countsFailed=false
    try{val values=repo.pendingChanges(p,forCurrentEntry=false);if(repo.current(p)){pendingChanges=values;operationsKnown=true}}catch(e:CancellationException){throw e}catch(_:Exception){if(repo.current(p)){operationsKnown=false;countsFailed=true}}
    if(s.screen in listOf(Screen.HOME,Screen.STORIES,Screen.DETAIL,Screen.OURS,Screen.EDITOR))try{val count=withContext(Dispatchers.IO){pendingDiaryIds(engine.pageOperations(p.scope),engine.pageReviewDraftIds(p.scope)).size};if(repo.current(p)){needs=count}}catch(e:CancellationException){throw e}catch(_:Exception){if(repo.current(p)){needs=null;countsFailed=true}}
   }}
   LaunchedEffect(s.stamp?.nonce,s.editor?.row?.lastAckRevision,s.editor?.operation?.state,s.editor?.pendingSelection,s.busy,s.formPending){
    // Navigation changes this effect's page key. Own the entire transition in
    // the navigator scope so re-composition cannot cancel the home load/feedback.
    val saved=s.stamp;if(saved!=null&&s.screen==Screen.EDITOR)jobs.launch{
     try{repo.completeEditorSave(saved)}catch(e:CancellationException){throw e}catch(_:Exception){if(repo.current(saved))feedback=feedback.next("已保存，暂时无法返回原页面，请重试。")}
    }
   }
   fun act(action:suspend ()->Unit){if(privacyLocked||managedIdentity&&!privateVisibleNow())return;jobs.launch{try{if(p!=null)check(repo.current(p)){"STALE_PAGE_SCOPE"};action();feedback=feedback.next("")}catch(e:CancellationException){throw e}catch(e:Exception){if(p!=null&&repo.current(p)){repo.notes.cancelLeaving(p);repo.comments.cancelLeaving(p);repo.album.comments.cancelLeaving(p);repo.couple.cancelLeaving(p);repo.cancelEditorLeaving(p)};if(p!=null&&repo.current(p))feedback=feedback.next(if(e.message=="ENTRY_TRASH_FORBIDDEN")"只能将自己的日记移入回收站。"else"暂时无法完成操作，请查看页面提示后重试。")}}}
   val homeFailure=homeRefresh.nonce==p?.nonce&&homeRefresh.sharedFailure
   LaunchedEffect(repo,homeRefresh.manualFailure){
    if(homeRefresh.manualFailure!=null&&p!=null&&repo.current(p)&&privateVisibleNow())
     android.widget.Toast.makeText(context,"部分内容暂未更新",android.widget.Toast.LENGTH_SHORT).show()
   }
   fun logout(){val captured=ui.stamp;act{try{if(p!=null&&repo.state.value.screen==Screen.PROFILE)repo.couple.flushPending(p);if(p!=null&&repo.state.value.screen==Screen.ALBUM_EDITOR)repo.album.flushPending(p);if(p!=null&&repo.state.value.screen in listOf(Screen.ALBUM,Screen.ALBUM_DETAIL))repo.album.comments.flushPending(p);if(p!=null&&repo.state.value.screen==Screen.EVENT_EDITOR)repo.events.flushPending(p);if(p!=null&&repo.state.value.screen in listOf(Screen.WISH_EDITOR,Screen.WISHES))repo.wishes.flushPending(p);if(p!=null&&repo.state.value.screen==Screen.SUGGESTION_EDITOR)repo.suggestions.flushPending(p);if(p!=null&&repo.state.value.screen in listOf(Screen.HOME,Screen.NOTE_EDITOR))repo.notes.flushPending(p);if(p!=null&&repo.state.value.screen in listOf(Screen.COMMENT_EDITOR,Screen.DETAIL,Screen.HOME,Screen.STORIES))repo.comments.flushPending(p);if(p!=null&&repo.state.value.screen in listOf(Screen.HOME,Screen.MOODS))repo.moods.flushPending(p);if(p!=null&&repo.state.value.screen in listOf(Screen.QUESTIONS,Screen.QUESTION_DAY))repo.questions.flushPending(p);onSignedOut?.invoke();engine.logout(captured)}catch(e:Exception){if(p!=null){repo.couple.cancelLeaving(p);repo.album.cancelLeaving(p);repo.album.comments.cancelLeaving(p)};if(p!=null)repo.events.cancelLeaving(p);if(p!=null)repo.wishes.cancelLeaving(p);if(p!=null)repo.suggestions.cancelLeaving(p);if(p!=null)repo.notes.cancelLeaving(p);if(p!=null)repo.comments.cancelLeaving(p);if(p!=null)repo.moods.cancelLeaving(p);if(p!=null)repo.questions.cancelLeaving(p);throw e}}}
   val draftDecisions=rememberSitesDraftDecisions(repo,::act,
    isDirty={sitesEditorHasUnsavedChanges(repo.state.value)},
    closeEditor={latest->repo.back(latest)},createDraft={latest,date->repo.newDraft(latest,date);Unit})
   val draftDecisionState by draftDecisions.state.collectAsState()
   LaunchedEffect(p?.nonce,draftDecisionState.prompt,draftDecisionState.busy){
    if(s.screen!=Screen.EDITOR&&draftDecisionState.prompt==null&&!draftDecisionState.busy)createOrigin=null
   }
   var backPending by remember(p?.nonce){mutableStateOf(false)}
   fun goBack(){
     val page=p?:return
     if(backPending||!repo.current(page)||privacyLocked||managedIdentity&&!privateVisibleNow())return
    if(repo.state.value.screen==Screen.EDITOR){draftDecisions.requestClose();return}
    backPending=true
    act{
     val active=repo.state.value
     val interrupted=albumPhotos.pending?.takeIf{it.from!=page}
     interrupted?.let(albumPhotos::discard)
     val request=if(interrupted==null&&active.screen==Screen.ALBUM_DETAIL&&active.filter.isBlank()&&!overlayRoute&&
      repo.navigationOrigins().lastOrNull()?.first==Screen.ALBUM)
      albumPhotos.begin(page,AlbumPhotoKey.read(active.entry),Screen.ALBUM,::backdropVisible)else null
     try{if(active.screen in setOf(Screen.ALBUM_EDITOR,Screen.ALBUM_DETAIL))closeAlbumFeature(repo,page)else repo.back(page)}
     finally{if(repo.state.value.stamp==page)albumPhotos.discard(request);backPending=false}
    }
   }
   BackHandler(enabled=!privacyLocked&&!locationOpen&&draftDecisionState.prompt==null){if(repo.viewer.value!=null||repo.album.viewer.value!=null)repo.closeViewer()else if(keyboardOpen){focus.clearFocus();keyboard?.hide()}else goBack()}
   var detailActions by remember(p?.nonce,s.screen,s.phase){mutableStateOf(false)}
   val sharedHeader=s.screen in setOf(Screen.HOME,Screen.STORIES,Screen.OURS,Screen.ALBUM,Screen.WISHES,
    Screen.EVENTS,Screen.SUGGESTIONS,Screen.QUESTIONS,Screen.QUESTION_DAY,Screen.PROFILE,Screen.EDITOR,
    Screen.MONTHLY_MEMORIES,Screen.MONTHLY_MEMORY)
   @Composable fun BrandHeader(gutter:Dp){
    Column(Modifier.fillMaxWidth().testTag("sites-brand-header")){
    Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=gutter),
     verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
     Image(painterResource(R.drawable.diary_logo),"双页心动",Modifier.size(28.dp))
     Text("心动日记",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium.copy(fontSize=17.sp,letterSpacing=1.sp),maxLines=1)
     if(homeFailure&&s.screen==Screen.HOME&&p!=null)IconButton(onClick={act{repo.refreshHome(p,HomeTrigger.MANUAL)}},modifier=Modifier.size(40.dp).testTag("home-refresh")){DiaryIcon("refresh","重试首页",tint=DiaryRose)}
     if(p!=null){
      NotificationBell(repo,p,::act)
      val people=profileHome?.optJSONObject("couple")?.optJSONArray("profiles")
      val own=people?.let{a->(0 until a.length()).map{a.getJSONObject(it)}.singleOrNull{it.optString("role")==p.scope.accountKey}}
      Row(Modifier.heightIn(min=48.dp).clickable{act{repo.go(p,Screen.PROFILE,p.scope.accountKey)}}
       .semantics{contentDescription="编辑我的资料"}.testTag("sites-profile"),
       verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
       CoupleAvatar(repo,p,own?:JSONObject().put("role",p.scope.accountKey),29,false)
       Text(own?.optString("name")?.takeUnless{it.isBlank()||it=="null"}?:roleName(p.scope.accountKey),
        modifier=Modifier.widthIn(max=88.dp),style=MaterialTheme.typography.labelSmall,maxLines=1,
        overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
      }
     }
    }
    HorizontalDivider(color=DiaryDivider.copy(alpha=if(s.screen==Screen.HOME)0f else 1f))
    if(p!=null&&s.screen==Screen.HOME)HomeMoodSelector(repo,p,::act,showTrigger=false)
   }}
   val scrollableBrandHeader=sharedHeader&&s.phase=="READY"&&s.screen !in setOf(Screen.EDITOR,Screen.MONTHLY_MEMORIES,Screen.MONTHLY_MEMORY)
   Column(Modifier.fillMaxHeight().widthIn(max=if(coreReading&&!overlayRoute)680.dp else Dp.Infinity).fillMaxWidth().align(Alignment.Center)){
   @Composable fun PageHeader(){
   if(!overlayRoute){
   if(sharedHeader){if(!scrollableBrandHeader)BrandHeader(20.dp)}else{
   Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically){
    if(s.screen in listOf(Screen.HOME,Screen.STORIES,Screen.OURS))Image(painterResource(R.drawable.diary_logo),"双页心动",Modifier.size(28.dp))else IconButton(onClick=::goBack,modifier=Modifier.size(48.dp).testTag("page-back")){DiaryIcon("back","返回")}
    if(s.screen==Screen.HOME){
     Column(Modifier.weight(1f)){
      Text("心动日记",style=MaterialTheme.typography.titleLarge,maxLines=1)
      if(homeFailure)Text("暂未更新",style=MaterialTheme.typography.labelSmall,color=DiarySecondary,maxLines=1,modifier=Modifier.testTag("home-connection"))
     }
     if(p!=null)IconButton(onClick={act{repo.refreshHome(p,HomeTrigger.MANUAL)}},modifier=Modifier.size(48.dp).testTag("home-refresh")){
      DiaryIcon("refresh",if(homeFailure)"连接暂未恢复，重试首页"else"刷新首页",tint=if(homeFailure)DiaryRose else DiarySecondary)
     }
    }else Text(when(s.screen){Screen.ABOUT->"关于心动日记";Screen.MONTHLY_MEMORIES,Screen.MONTHLY_MEMORY,Screen.MONTHLY_EDITOR->"月度回忆已移除";Screen.FOOTPRINTS->"我们的足迹";Screen.FOOTPRINT_CITY->"城市足迹";Screen.ALBUM->"纪念册";Screen.ALBUM_DETAIL->"照片详情";Screen.ALBUM_EDITOR->"整理照片";Screen.SUGGESTIONS->"建议箱";Screen.SUGGESTION_EDITOR->"建议详情";Screen.NOTIFICATIONS->"通知中心";Screen.OURS->"我们的";Screen.MOODS->if(s.filter=="history")"心情回看"else"今日心情";Screen.QUESTIONS,Screen.QUESTION_DAY->"每日一问";Screen.COMMENTS->"留言";Screen.COMMENT_EDITOR->"留言";Screen.NOTES->"以前的小纸条";Screen.NOTE_EDITOR->"小纸条";Screen.WISHES->"共同愿望";Screen.WISH_EDITOR->"编辑愿望";Screen.EVENTS->"纪念日与见面日";Screen.EVENT_EDITOR->"编辑日期";Screen.PROFILE->"编辑资料";Screen.STORIES->"故事";Screen.EDITOR->if(s.editor?.row?.remoteRevision!=null)"编辑这一刻"else"留住这一刻";Screen.DRAFTS->"草稿箱";Screen.TRASH->"回收站";Screen.HISTORY->"修改历史";Screen.CONFLICTS->"待你核对";else->"日记"},modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
    if(s.screen==Screen.DETAIL&&s.phase=="READY"&&p!=null){
     s.entry?.let{entry->
      if(ownsDiaryEntry(p.scope.accountKey,entry)){
       IconButton(onClick={act{repo.editRemote(p)}},enabled=!s.busy,modifier=Modifier.size(48.dp).testTag("detail-edit")){DiaryIcon("pen","编辑")}
      }
      if(entry.optInt("apiVersion")==2){
       val favorite=entry.optBoolean("favorite")
       IconToggleButton(checked=favorite,onCheckedChange={act{repo.favorites.toggle(p,JSONObject(entry.toString()))}},enabled=!s.busy,modifier=Modifier.size(48.dp).testTag("detail-favorite").semantics{
        contentDescription=if(pendingFavorite)"重试收藏操作"else if(favorite)"取消收藏"else"收藏"
        stateDescription=if(pendingFavorite)"暂时无法确认操作结果"else if(favorite)"已收藏"else"未收藏"
       }){DiaryIcon("couple-heart",tint=if(favorite)DiaryRose else LocalContentColor.current,filled=favorite)}
      }
      IconButton(onClick={detailActions=true},modifier=Modifier.size(48.dp).testTag("detail-actions")){DiaryIcon("more","操作")}
     }
    }
    if(p!=null&&s.screen==Screen.HOME)HomeMoodSelector(repo,p,::act,showTrigger=false)
    if(p!=null&&s.screen in listOf(Screen.STORIES,Screen.NOTIFICATIONS))IconButton(onClick={showPendingChanges=true},modifier=Modifier.size(48.dp).testTag("sync-details")){
     DiaryIcon("refresh","同步与待办")
    }
    if(p!=null&&s.screen in listOf(Screen.HOME,Screen.STORIES))NotificationBell(repo,p,::act)
    if(p!=null&&s.screen==Screen.HOME)HomeProfileAction(repo,p,s.panel,::act)
    if(keyboardOpen)IconButton(onClick={focus.clearFocus();keyboard?.hide()},modifier=Modifier.size(48.dp).testTag("hide-keyboard")){DiaryIcon("keyboard","收起键盘")}

   }
   }
   }
   }
   if(showPendingChanges&&p!=null)CorePendingDialog(pendingSummary,pendingChanges,countsFailed,{countRefresh++},{showPendingChanges=false;act{repo.go(p,Screen.CONFLICTS)}},{c->showPendingChanges=false;if(c.method=="PATCH")act{repo.favorites.execute(p,c)}else act{command=repo.reviewPendingChange(p,c);countRefresh++}},{showPendingChanges=false}){NotificationSyncDetails(repo,p)}
   CompositionLocalProvider(LocalSitesBrandHeader provides {gutter->BrandHeader(gutter)},LocalSitesProfiles provides profileHome?.optJSONObject("couple")?.optJSONArray("profiles"),LocalSitesParentTab provides currentTab,
    LocalSitesNewEntry provides {date->createOrigin=null;draftDecisions.requestCreate(date)},
    LocalSitesBackdrop provides {
     val shown=if(s.screen==Screen.NOTE_EDITOR&&repo.navigationOrigins().lastOrNull()?.first==Screen.NOTES&&noteBackdrop.hasSnapshot)noteBackdrop else backdrop
     Box(Modifier.fillMaxSize().testTag("sites-page-backdrop-${shown.sourceScreen?.name?:"NONE"}")){shown.Draw()}
    }){
   val albumFade=remember(p?.nonce){s.transition?.fromNonce?.let{it==albumFadeSourceNonce}==true}
   SitesPageMotion(Modifier.weight(1f).fillMaxWidth(),p,s.transition?.takeUnless{it.fromNonce==coveredSourceNonce}?.let{
    if(albumFade)it.copy(motion=PageMotion.TAB)else it},
    motionBackdrop,pageMotionAllowed,::backdropVisible){
   Column(Modifier.fillMaxSize()){
   PageHeader()
   SitesPageFrame(Modifier.weight(1f).fillMaxWidth(),loading=blockingRead,refreshing=s.refreshing,
    notice=if(s.screen==Screen.EDITOR||noticeDismissed)""else overlayNotice,warning=feedback.message.isNotBlank()||retryRefresh,
    onDismissNotice={noticeDismissed=true},noticeBottomInset=noticeBottomInset,
    onRetryNotice=if(retryRefresh)({p?.let{act{if(coreReading)repo.refreshPage(it)else repo.resume(it,force=true)}}})else null){
     @Composable fun ReadFeedback(){
     if(blockingRead)Column(Modifier.fillMaxWidth().padding(vertical=48.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
      CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp,color=DiaryRose)
      Text("正在加载…",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
     }
     if(s.phase !in listOf("READY","LOADING")){
      val canRetry=s.phase=="NETWORK_ERROR"
      Notice(when(s.phase){
       "FORBIDDEN"->"无权查看此内容。"
       "NOT_FOUND"->when(s.screen){
        Screen.SUGGESTION_EDITOR->"找不到这条建议。"
        Screen.DETAIL,Screen.HISTORY->"找不到这篇日记。"
        else->"找不到此内容。"
       }
       "CHANGED"->s.notice.ifBlank{"内容已变化，请返回后重新打开核对。"}
       "AUTH_REQUIRED"->"暂时无法验证身份。"
       else->"暂时无法加载。"
      },true,Modifier.padding(20.dp).testTag("page-error"))
      if(p!=null)TextButton(enabled=!backPending,onClick={
       if(canRetry)act{repo.go(p,s.screen,s.id,s.filter,s.scroll,push=false,reading=s.reading,searchOpen=s.searchOpen,
        searchOrigin=s.searchOrigin,storyFolds=s.storyFolds,albumAnchor=s.albumAnchor,storyAnchor=s.storyAnchor)}
       else goBack()
      },modifier=Modifier.padding(horizontal=12.dp).heightIn(min=48.dp).testTag(if(canRetry)"page-error-retry"else"page-error-back")){
       Text(if(canRetry)"重试"else"返回")
      }
     }
     }
     if(p!=null){key(p.nonce){
     @Composable fun ColumnScope.ActivePage(){if(s.phase!="READY"){ReadFeedback();return};when(s.screen){Screen.ABOUT->if(!privacyLocked)UpdateAboutPage(updater,privateVisibleNow);Screen.ACCOUNT_SECURITY,Screen.PASSWORD_CHANGE,Screen.ACCOUNT_DEVICES,Screen.ACCOUNT_ADMIN,Screen.CATALOG_ADMIN,Screen.QUESTION_CATALOG,Screen.START_DATE->Unit;Screen.MONTHLY_MEMORIES,Screen.MONTHLY_MEMORY,Screen.MONTHLY_EDITOR->RemovedMonthlyPage(repo,p,::act);Screen.FOOTPRINTS,Screen.FOOTPRINT_CITY->FootprintsPage(repo,p,s.id,::act,checkNotNull(footprintOverview));Screen.ALBUM->AlbumPage(repo,p,s,::act,albumPhotos);Screen.ALBUM_DETAIL->AlbumDetail(repo,p,s,::act,albumPhotos.takeUnless{overlayRoute},detailCityAlbum);Screen.ALBUM_EDITOR->AlbumEditor(repo,p,::act);Screen.SUGGESTIONS->SuggestionsPage(repo,p,s,::act);Screen.SUGGESTION_EDITOR->SuggestionEditor(repo,p,::act);Screen.NOTIFICATIONS->NotificationsPage(repo,p,s,::act);Screen.HOME->HomePage(repo,p,s,::act,pendingSummary){showPendingChanges=true};
      Screen.EVENTS->EventsPage(repo,p,s,dateFeedback,entryEmotionWindow!=null&&entryEmotionWindow===emotionWindow,::act)
      Screen.EVENT_EDITOR->EventEditor(repo,p,::act);Screen.MOODS->DailyMoodPage(repo,p,::act);Screen.QUESTIONS,Screen.QUESTION_DAY->QuestionsPage(repo,p,::act);Screen.COMMENTS->CommentsPage(repo,p,s,::act);Screen.COMMENT_EDITOR->CommentEditor(repo,p,::act);Screen.NOTES->NotesPage(repo,p,s,::act);Screen.NOTE_EDITOR->NoteEditor(repo,p,::act);Screen.WISHES->WishesPage(repo,p,s,::act);Screen.WISH_EDITOR->WishEditor(repo,p,::act);Screen.OURS->OursPage(repo,p,s,::act,::logout,pendingSummary,{showPendingChanges=true},onAppLockSettings,onMessagePermission){
      if(locationSharing!=null&&locationScope!=null&&onLocationPermission!=null){
       CoupleLocationSummary(locationSharing,locationActions&&!locationOpen,
        { !locationOpen&&repo.state.value.screen==Screen.OURS&&locationAvailableNow() },locationScope,::openLocation)
      }
     };Screen.PROFILE->SitesProfilePage(repo,p,s,::act,::logout,onAppLockSettings,onMessagePermission);Screen.STORIES->StoryBrowser(repo,p,s,::act){if(pendingSummary.visible)CorePendingButton(pendingSummary,"core-pending-inline"){showPendingChanges=!showPendingChanges}};Screen.DRAFTS->DraftBoxPage(repo,p,s,::act);Screen.CONFLICTS->DraftList(repo,p,s,::act);Screen.TRASH->TrashScreen(repo,p,s,::act){command=it};Screen.DETAIL->EntryDetail(repo,p,s,::act,pendingFavorite);Screen.EDITOR->Unit;Screen.HISTORY->HistoryScreen(repo,p,s,::act){command=it}}}
     val detailControls: (@Composable RowScope.() -> Unit)? = if(s.screen==Screen.DETAIL&&s.phase=="READY") s.entry?.let{entry->
      {
       if(ownsDiaryEntry(p.scope.accountKey,entry))IconButton(onClick={act{repo.editRemote(p)}},enabled=!s.busy,modifier=Modifier.size(48.dp).testTag("detail-edit")){DiaryIcon("pen","编辑")}
       if(entry.optInt("apiVersion")==2){
        val favorite=entry.optBoolean("favorite")
        IconToggleButton(checked=favorite,onCheckedChange={act{repo.favorites.toggle(p,JSONObject(entry.toString()))}},enabled=!s.busy,modifier=Modifier.size(48.dp).testTag("detail-favorite").semantics{contentDescription=if(favorite)"取消收藏"else"收藏"}){DiaryIcon("couple-heart",tint=if(favorite)DiaryRose else LocalContentColor.current,filled=favorite)}
       }
       IconButton(onClick={detailActions=true},modifier=Modifier.size(48.dp).testTag("detail-actions")){DiaryIcon("more","操作")}
      }
     }else null
     if(notificationSurface){
      SitesFeatureSurface("新动态","TA 在我们的小空间里留下的事。",onClose={
       if(!backPending){backPending=true;act{try{repo.closeNotifications(p)}finally{backPending=false}}}
      },interactive=!backPending&&!privacyLocked,tag="notifications-sheet",headerActions=detailControls){
       if(notificationTarget)TextButton(onClick=::goBack,contentPadding=PaddingValues(0.dp),
        modifier=Modifier.padding(horizontal=20.dp).heightIn(min=44.dp).testTag("notifications-back")){
        DiaryIcon("back",size=16.dp);Spacer(Modifier.width(8.dp));Text("返回新动态")
       }
       CompositionLocalProvider(LocalSitesNotificationTarget provides notificationTarget){
        Column(Modifier.weight(1f,fill=false).fillMaxWidth()){ActivePage()}
       }
      }
     }else if(s.screen in setOf(Screen.NOTES,Screen.NOTE_EDITOR,Screen.DETAIL)||s.screen==Screen.MOODS&&s.filter !in setOf("history","maintenance","draft")){
      SitesFeatureSurface(when(s.screen){Screen.NOTES->"以前的小纸条";Screen.NOTE_EDITOR->"小纸条";Screen.MOODS->"今天的心情";else->"那天的心动"},
       "",onClose=::goBack,sheet=s.screen!=Screen.DETAIL,interactive=!backPending&&!privacyLocked,
       tag=when(s.screen){Screen.NOTES->"notes-history-sheet";Screen.NOTE_EDITOR->"note-editor-sheet";Screen.MOODS->"mood-editor-sheet";else->"entry-detail-surface"},headerActions=detailControls){
       Column(Modifier.weight(1f,fill=false).fillMaxWidth()){ActivePage()}
      }
     }else if(s.screen==Screen.EDITOR){
      SitesEditorSheet(
       previous=currentTab,onClose=::goBack,
       editing=s.editor?.row?.remoteRevision!=null,
       interactive=!backPending&&!privacyLocked&&LocalPrivateUiVisible.current&&(!managedIdentity||foreground),
       buttonBounds=editorOrigin?.button,
       motionReady=draftDecisionState.prompt==null,
       onPanelBounds={bounds->editorPanel=editorOrigin?.let{origin->bounds?.let{EditorMotionFrame(p,it,origin.button)}}},
       record=if(editorOrigin==null)Modifier else editorBackdrop.recordFor(p)
      ){
       if(s.phase!="READY")ReadFeedback()
       else SitesPageFrame(Modifier.weight(1f).fillMaxWidth(),notice=if(noticeDismissed)""else overlayNotice,
        warning=feedback.message.isNotBlank(),onDismissNotice={noticeDismissed=true},noticeBottomInset=noticeBottomInset){
        EntryEditor(repo,p,s,ui,::act,onFooterHeightChanged={editorFooterHeightPx=it},onConflict={conflict=it}){review=it}
       }
      }
     }else if(s.screen==Screen.ALBUM_DETAIL&&s.filter=="delete"&&s.phase!="READY"){
      SitesFeatureSurface("删除这张照片？","",onClose=::goBack,sheet=false,interactive=!backPending&&!privacyLocked){ReadFeedback()}
     }else if(featureOverlay&&s.phase!="READY"){
      SitesFeatureSurface(when(s.screen){Screen.EVENT_EDITOR->"记住一个特别的日子";Screen.QUESTION_DAY->"以前的回答";Screen.SUGGESTION_EDITOR->"建议箱";else->"整理照片"},
       "把关于我们的记忆，放在一起。",onClose=::goBack,sheet=s.screen in setOf(Screen.SUGGESTION_EDITOR,Screen.ALBUM_EDITOR),interactive=!backPending&&!privacyLocked){ReadFeedback()}
     }else ActivePage()
     }}else ReadFeedback()
   }}}
   }
   if(showBottomNavigation&&p!=null)Box(Modifier.onSizeChanged{navigationHeightPx=it.height}){
    SitesBottomNavigation(currentTab,onSelect={tab->act{repo.selectTab(p,tab)}},onCreate={
     createOrigin=createBounds?.takeUnless{it.isEmpty}?.let{EditorMotionOrigin(p.nonce,it)}
     draftDecisions.requestCreate(null)
    },onCreateBounds={createBounds=it})
   }
   review?.let{r->RecoveryDialog(repo,p!!,r,onClose={review=null},onAdopt={receipt->review=null;jobs.launch{try{repo.adoptReview(p,receipt)}catch(_:Exception){feedback=feedback.next("新草稿已保留，可到草稿箱查看。")}}})}
   conflict?.let{r->ConflictDialog(repo,p!!,r){conflict=null}}
   if(detailActions&&s.screen==Screen.DETAIL&&s.phase=="READY"&&p!=null){
    EntryDetailActions(repo,p,s,::act,onClose={detailActions=false}){command=it}
   }
   command?.let{c->
    val restoreRevision=c.method=="POST"&&c.path.endsWith("/restore")&&runCatching{
     JSONObject(c.envelope).optJSONObject("payload")?.has("historyId")==true
    }.getOrDefault(false)
    AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("change-dialog"),onDismissRequest={command=null},title={Text(if(c.path.endsWith("/purge"))"永久删除这篇日记？"else if(c.method=="DELETE")"移入回收站？"else if(restoreRevision)"恢复这份修改？"else"恢复这篇日记？")},text={Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())){Text(if(c.path.endsWith("/purge"))"永久删除后将无法在应用内找回。"
     else if(c.method=="DELETE")"这篇日记将移入回收站，随时可以恢复。"
     else if(restoreRevision)c.confirmation?:"请先重新查看要恢复的历史版本。"else"这篇日记将重新回到故事列表。")}},confirmButton={TextButton(enabled=!restoreRevision||!c.confirmation.isNullOrBlank(),onClick={act{if(repo.executeChange(p!!,c)){command=null;when{c.method=="DELETE"&&s.screen==Screen.DETAIL->repo.back(p);c.method=="DELETE"||c.path.endsWith("/purge")->repo.go(p,Screen.TRASH,push=false);else->repo.go(p,Screen.DETAIL,c.id)}}}},modifier=Modifier.heightIn(min=48.dp).testTag("change-confirm")){Text(when{c.path.endsWith("/purge")->"永久删除";c.method=="DELETE"->"移入回收站";restoreRevision->"恢复此版本";else->"恢复日记"},color=if(c.path.endsWith("/purge")||c.method=="DELETE")MaterialTheme.colorScheme.error else LocalContentColor.current)}},dismissButton={TextButton(onClick={command=null},modifier=Modifier.heightIn(min=48.dp)){Text("取消")}})}
   val removedMonthly by repo.notifications.removedMonthly.collectAsState()
   if(removedMonthly)AlertDialog(onDismissRequest={repo.notifications.removedMonthly.value=false},title={Text("月度回忆已移除")},text={Text("月度回忆功能已移除，原有资料仍保留。查看此通知不会将其标为已读。")},confirmButton={TextButton(onClick={repo.notifications.removedMonthly.value=false}){Text("关闭")}})
   } // Page column; viewers remain full-size overlays in this same recorded window.
   val shownAlbumPage=s
   AlbumPhotoLayer(albumPhotos,shownAlbumPage,pageMotionAllowed,{
    val live=repo.state.value
    backdropVisible()&&p!=null&&repo.current(p)&&(live===shownAlbumPage||albumPhotos.arrives(live))
   },Modifier.matchParentSize())
   val exitingEditor=editorExit
   if(exitingEditor!=null&&pageMotionAllowed&&s.transition?.fromNonce==exitingEditor.page.nonce&&
    editorBackdrop.metadata?.source==exitingEditor.page){
    SitesEditorExitLayer(exitingEditor,editorBackdrop,draftDecisionState.prompt==null,::backdropVisible,Modifier.matchParentSize())
   }
   SitesDraftDecisionDialogs(draftDecisions)
   val viewer by repo.viewer.collectAsState();viewer?.let{EntryViewerDialog(repo,it){repo.closeViewer()}}
   val albumViewer by repo.album.viewer.collectAsState();albumViewer?.let{session->AlbumViewerDialog(session,
    onEdit=if(p!=null&&!session.isCityAlbum)({photo->act{
     val origin=repo.album.captureViewerReturn(p,photo)
     repo.go(p,Screen.ALBUM_EDITOR,photo.getString("id"),onEnter={repo.album.bindViewerReturn(it,origin)})
    }})else null,
    onDelete=if(p!=null&&!session.isCityAlbum)({photo->act{
     val origin=repo.album.captureViewerReturn(p,photo)
     repo.go(p,Screen.ALBUM_DETAIL,photo.getString("id"),filter="delete",onEnter={repo.album.bindViewerReturn(it,origin)})
    }})else null,
    onDetails=if(p!=null&&session.isCityAlbum&&s.screen==Screen.FOOTPRINT_CITY)({photo->
     act{repo.go(p,Screen.ALBUM_DETAIL,photo.getString("id"))}
    })else null,
   ){repo.album.closeViewer()}}
   }
   // Keep the receipt out of page snapshots so a quick page switch cannot replay it.
   PageSuccessFeedback(repo.pageSuccesses,p?.takeIf{s.phase=="READY"},
    allowed=emotionVisible&&!retryRefresh&&(overlayNotice.isBlank()||noticeDismissed),
    accepts={emotionVisible&&backdropVisible()&&repo.current(it)},
    modifier=Modifier.align(Alignment.BottomCenter).padding(bottom=16.dp+noticeBottomInset+navigationInset))
   }
   }
   if(locationOpen&&locationSharing!=null&&locationState!=null&&locationScope!=null&&onLocationPermission!=null&&!privacyLocked){
    locationState.SaveableStateProvider("location-sharing") {
     Dialog(onDismissRequest=::closeLocation,
      properties=DialogProperties(dismissOnClickOutside=false,usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
      Surface(Modifier.fillMaxSize().safeDrawingPadding().semantics{testTagsAsResourceId=true},color=DiaryCanvas){
       LocationSharingPage(locationSharing,locationActions,{locationOpen&&locationAvailableNow()},::closeLocation,onLocationPermission,locationScope)
      }
     }
    }
   }
  }
 }
}
