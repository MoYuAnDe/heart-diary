package cn.heartdiary.m1.lab

import android.os.Bundle
import android.os.Build
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import cn.heartdiary.m1.lab.ui.*
import cn.heartdiary.m1.lab.auth.*
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.update.StartupUpdateDialog
import cn.heartdiary.m1.lab.update.UpdateController
import cn.heartdiary.m1.lab.message.MessageNotifications
import cn.heartdiary.m1.lab.message.MessageOpenRequest
import cn.heartdiary.m1.lab.message.MessageSyncService
import cn.heartdiary.m1.lab.message.messageServiceIdentity
import cn.heartdiary.m1.lab.location.LocationPermission
import cn.heartdiary.m1.lab.location.LocationSharingCoordinator
import cn.heartdiary.m1.lab.location.LocationSharingService
import cn.heartdiary.m1.lab.permissions.PermissionOffer
import androidx.core.os.BundleCompat
import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

class MainActivity:ComponentActivity(){
 var navigator:DiaryScreenModel?=null
  internal set
 private lateinit var appLock:AppLockStore
 private lateinit var updates:UpdateController
 private lateinit var messageNotifications:MessageNotifications
 private val locationSharing by lazy { LocationSharingCoordinator.get(applicationContext) }
 private val hasLocationService by lazy { packageManager.resolveService(Intent(this,LocationSharingService::class.java),0)!=null }
 private var messageLaunch by mutableStateOf<Pair<Intent,MessageOpenRequest>?>(null)
 private var locationLaunch by mutableStateOf<String?>(null)
 private var restoreNavigationOnStart=false
 private var navigationOwner:String?=null
 private val notificationOffer by lazy { PermissionOffer(getSharedPreferences("system-message-settings",MODE_PRIVATE)) }
 private var messagePermissionPending by mutableStateOf(false)
 private var messageNotificationsAllowed by mutableStateOf(false)
 private var returnedWithinLockGrace=false
 private var locationPermissionPending by mutableStateOf(false)
 private val messagePermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){
  messagePermissionPending=false;refreshNotificationPermission()
 }
 private val locationOffer by lazy { PermissionOffer(getSharedPreferences("system-location-settings",MODE_PRIVATE)) }
 private val locationPermission=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
  locationPermissionPending=false;refreshLocationPermission()
 }

 private fun readNotificationIntent(intent:Intent?) {
  if(intent==null)return
  MessageNotifications.openRequest(intent)?.let{messageLaunch=intent to it}
  if(hasLocationService&&intent.getBooleanExtra(LocationSharingService.OPEN_PAGE_EXTRA,false))
   locationLaunch=intent.getStringExtra(LocationSharingService.OPEN_PAGE_SCOPE_EXTRA)?.takeIf{it.length<=240}
 }

 private fun requestMessagePermission(automatic:Boolean=false):Boolean {
  if(!notificationOffer.takeRequest(messageNotifications.runtimePermissionMissing(),automatic))return false
  messagePermissionPending=true
  messagePermission.launch(Manifest.permission.POST_NOTIFICATIONS)
  return true
 }

 private fun openMessageSettings(){
  if(requestMessagePermission())return
  val settings=if(messageNotifications.channelBlocked())Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
   .putExtra(Settings.EXTRA_CHANNEL_ID,MessageNotifications.CHANNEL_ID) else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
  startActivity(settings.putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
 }

 private fun refreshNotificationPermission(){
  messageNotificationsAllowed=messageNotifications.canPost()
  if(messageNotificationsAllowed)notificationOffer.markGranted()
 }

 private fun requestLocationPermission(automatic:Boolean=false):Boolean {
  if(!hasLocationService||!locationOffer.takeRequest(locationSharing.permission()==LocationPermission.NONE,automatic))return false
  locationPermissionPending=true
  locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))
  return true
 }

 private fun openLocationSettings(){
  if(!hasLocationService||requestLocationPermission())return
  startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",packageName,null)))
 }

 private fun refreshLocationPermission(){
  if(!hasLocationService)return
  locationSharing.recheck()
  if(locationSharing.permission()!=LocationPermission.NONE)locationOffer.markGranted()
 }
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  // Hide task previews while allowing ordinary foreground screenshots on API33+.
  if(Build.VERSION.SDK_INT>=33)setRecentsScreenshotEnabled(false)
  else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  appLock=AppLockStore.get(applicationContext)
  updates=UpdateController.get(applicationContext)
  messageNotifications=MessageNotifications.get(applicationContext)
  refreshNotificationPermission()
  val fromLauncher=intent?.let{it.action==Intent.ACTION_MAIN&&it.hasCategory(Intent.CATEGORY_LAUNCHER)}==true
  if(savedInstanceState==null)readNotificationIntent(intent)
  else {
   readNotificationIntent(BundleCompat.getParcelable(savedInstanceState,PENDING_MESSAGE,Intent::class.java))
   if(hasLocationService)locationLaunch=savedInstanceState.getString(PENDING_LOCATION)
  }
  // Android can keep the task's saved bundle after killing the app process.
  // Restore its page only when the Activity was recreated in this process.
  val sameProcessState=savedInstanceState?.takeIf{it.getString(NAVIGATION_PROCESS)==navigationProcess}
  restoreNavigationOnStart=sameProcessState?.getBoolean(RESTORE_NAVIGATION)?:!fromLauncher
  navigationOwner=sameProcessState?.getString(NAVIGATION_OWNER)
  WindowCompat.setDecorFitsSystemWindows(window,false)
  WindowCompat.getInsetsController(window,window.decorView).apply{isAppearanceLightStatusBars=true;isAppearanceLightNavigationBars=true}
  window.statusBarColor=android.graphics.Color.TRANSPARENT;window.navigationBarColor=DiaryCanvas.toArgb()
  setContent{
   val updateState by updates.state.collectAsState()
   var engine by remember{mutableStateOf<LabEngine?>(null)};var failed by remember{mutableStateOf(false)};var engineAttempt by remember{mutableIntStateOf(0)}
   val device=remember{DeviceAuthController.get(applicationContext)}
   LaunchedEffect(engineAttempt){failed=false;try{engine=LabEngine.get(applicationContext,restoreQueue=false)}catch(e:CancellationException){throw e}catch(_:Exception){failed=true}}
   DiaryTheme{Surface(Modifier.fillMaxSize(),color=DiaryCanvas){
    engine?.let{DiaryRoot(it,device,updateState.showStartupOffer,fromLauncher)}?:Box(
     Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
     contentAlignment=androidx.compose.ui.Alignment.Center,
    ){
     Column(horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
      if(failed){
       Text("暂时无法打开心动日记，数据仍保留在这台设备上。",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
       Button(onClick={engineAttempt++},shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=48.dp)){Text("重试")}
      }else{
       CircularProgressIndicator(color=DiaryRose)
       Text("正在打开心动日记…",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
      }
     }
    }
    if(updateState.showStartupOffer)StartupUpdateDialog(updates)
   }}
  }
 }
 override fun onSaveInstanceState(outState:Bundle){
  super.onSaveInstanceState(outState)
  outState.putString(NAVIGATION_PROCESS,navigationProcess)
  outState.putBoolean(RESTORE_NAVIGATION,restoreNavigationOnStart)
  if(navigator==null||navigator?.state?.value?.stamp!=null)outState.putString(NAVIGATION_OWNER,navigationOwner)
  messageLaunch?.let{outState.putParcelable(PENDING_MESSAGE,it.first)}
  if(hasLocationService)outState.putString(PENDING_LOCATION,locationLaunch)
 }
 override fun onNewIntent(intent:Intent){super.onNewIntent(intent);readNotificationIntent(intent)}
 override fun onStart(){returnedWithinLockGrace=appLock.enterForeground();super.onStart()}
 override fun onResume(){super.onResume();refreshNotificationPermission();refreshLocationPermission();updates.enterForeground(this);messageNotifications.refreshReadCards()}
 override fun onPause(){messageNotifications.detach(this);if(hasLocationService)locationSharing.setForeground(false);updates.leaveForeground(this);super.onPause()}
 override fun onStop(){appLock.leaveForeground();returnedWithinLockGrace=false;super.onStop()}
 @Composable private fun DiaryRoot(engine:LabEngine,device:DeviceAuthController,updateShowing:Boolean,fromLauncher:Boolean){
  val access by device.state.collectAsState();val lock by appLock.state.collectAsState()
  val ui by engine.state.collectAsState()
  val deliveries by messageNotifications.deliveries.collectAsState()
  val jobs=rememberCoroutineScope();val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
  var rootReady by remember{mutableStateOf(false)}
  var hostedScope by remember{mutableStateOf<String?>(null)}
  var settingsEpoch by remember{mutableStateOf<Long?>(null)}
  var verifySettingsOpen by remember{mutableStateOf(false)}
  var legacyLogin by remember{mutableStateOf(false)}
  var identityChecking by remember{mutableStateOf(false)};var identityReadFailed by remember{mutableStateOf(false)};var identityFlushFailed by remember{mutableStateOf(false)}
  var identityCheckRunning by remember{mutableStateOf(false)}
  var foreground by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
  fun eligible(account:String?,deviceState:DeviceAccessState)=account in listOf("peng","ping")&&
   (deviceState.localAccess&&deviceState.role==account||BuildConfig.LEGACY_FIXTURE_LOGIN)
  fun lockOpen(policy:AppLockState)=policy.allowsContent||BuildConfig.LEGACY_FIXTURE_LOGIN&&policy.phase==AppLockPhase.FIRST_SETUP
  val privateAccount=eligible(ui.accountKey,access)
  val needsGate=privateAccount&&!lockOpen(lock)
  // The same privacy decision is read again by a queued read observation, even
  // before a StateFlow emission has caused the next composition.
  fun privateUiVisibleNow():Boolean {
   val now=device.state.value
   val active=engine.state.value.accountKey
   val policy=appLock.state.value
   return rootReady&&!identityChecking&&active!=null&&eligible(active,now)&&
    lockOpen(policy)
  }
  val privateBlocked=!rootReady||needsGate||identityChecking||!privateAccount
  val stamp=ui.stamp
  val actionsReady=foreground&&rootReady&&!needsGate&&!identityChecking&&!updateShowing&&!identityReadFailed&&settingsEpoch!=lock.generation
  val featureActionsAllowed=actionsReady&&privateAccount
  val pendingMessage=messageLaunch
  val pendingLocation=locationLaunch
  val messageRequest=pendingMessage?.second?.takeIf{stamp!=null&&it.matches(stamp)}
  val routeOwner=stamp?.let{"${it.accountKey}|${it.deviceId}|${it.datasetEpoch}"}
  if(rootReady&&!identityChecking&&!identityReadFailed&&!privateAccount)SideEffect{
   restoreNavigationOnStart=false
   navigationOwner=null
  }
  LaunchedEffect(fromLauncher,actionsReady,messagePermissionPending,locationPermissionPending){
   if(fromLauncher&&actionsReady&&messageLaunch==null&&locationLaunch==null&&
    !messagePermissionPending&&!locationPermissionPending){
    if(!requestMessagePermission(automatic=true)&&hasLocationService)requestLocationPermission(automatic=true)
   }
  }
  LaunchedEffect(engine,rootReady,access.phase,access.role,stamp?.scopeNonce,stamp?.sessionGeneration){
   if(!rootReady||access.phase=="CHECKING")return@LaunchedEffect
   val active=engine.state.value.stamp
   val confirmed=device.state.value
   if(active!=null&&confirmed.localAccess&&confirmed.role==active.accountKey&&confirmed.phase in setOf("BOUND","OFFLINE")){
    // A diary selection can rotate media ownership without changing the authenticated device.
    val identity=active.copy(entityId=null,draftRevision=null,submitRevision=null,mediaGeneration=null)
    val token:suspend ()->String={engine.pageSession(identity).token}
    val current={engine.isCurrentOperation(identity)}
    updates.bindDevice(identity,token,current)
    if(hasLocationService)locationSharing.bind(identity,token,current)
   }else{
    updates.unbindDevice()
    if(hasLocationService)locationSharing.unbind()
   }
  }
  val messageBinding=messageServiceIdentity(stamp,
   bound=rootReady&&access.phase in setOf("BOUND","OFFLINE")&&access.localAccess&&access.role==stamp?.accountKey,
   notificationsAllowed=true)
  LaunchedEffect(foreground,messageBinding,messageNotificationsAllowed){
   if(!messageNotificationsAllowed){
    MessageSyncService.stop(applicationContext)
    if(foreground&&messageBinding!=null)messageNotifications.bind(this@MainActivity,engine,messageBinding){
     lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)&&!messageNotifications.canPost()
    }else messageNotifications.detach(this@MainActivity)
   }else{
    messageNotifications.detach(this@MainActivity)
    if(foreground&&messageBinding!=null)MessageSyncService.start(applicationContext)
   }
  }
  LaunchedEffect(featureActionsAllowed){if(hasLocationService)locationSharing.setForeground(featureActionsAllowed)}
  LaunchedEffect(featureActionsAllowed,stamp?.scopeNonce,messageLaunch,messageRequest){
   if(featureActionsAllowed&&stamp!=null&&messageLaunch!=null&&messageRequest==null)messageLaunch=null
  }
  suspend fun checkIdentity(blocking:Boolean=true){
   if(identityCheckRunning)return
   val wasAuthorized=eligible(engine.state.value.accountKey,device.state.value)
   identityCheckRunning=true
   if(blocking)identityChecking=true
   identityReadFailed=false;identityFlushFailed=false
   try{
    if(blocking){
     // Publish the opaque/input gate before awaiting the final visible editor snapshot.
     focus.clearFocus();keyboard?.hide();withFrameNanos{}
    }
    appLock.refresh()
    try{navigator?.flushBeforeDeviceCheck()}catch(e:CancellationException){throw e}catch(_:Exception){identityFlushFailed=true;throw IllegalStateException("FLUSH_FAILED")}
    device.refresh(engine.deviceSessions)
    if(wasAuthorized&&!eligible(engine.state.value.accountKey,device.state.value))appLock.lock()
   }catch(e:CancellationException){throw e}catch(_:Exception){identityReadFailed=true}
   finally{rootReady=true;identityChecking=false;identityCheckRunning=false}
  }
  LaunchedEffect(engine){checkIdentity(blocking=true)}
  LaunchedEffect(access.phase){if(access.phase !in listOf("IDLE","CHECKING","UNSUPPORTED"))legacyLogin=false}
  LaunchedEffect(privateBlocked){if(privateBlocked){focus.clearFocus();keyboard?.hide()}}
  LaunchedEffect(ui.stamp?.scopeNonce,privateBlocked){if(!privateBlocked)try{engine.resumeVerifiedDeviceQueue()}catch(e:CancellationException){throw e}catch(_:Exception){}}
  LaunchedEffect(ui.stamp?.scopeNonce,privateBlocked,foreground){
   val scope=ui.stamp
   if(scope!=null&&!privateBlocked&&foreground)engine.privateDraftSync.foreground(scope){
    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)&&privateUiVisibleNow()
   }
  }
  LaunchedEffect(ui.accountKey,rootReady){
   if(ui.accountKey==null&&rootReady&&device.state.value.phase=="IDLE")checkIdentity(blocking=true)
  }
  DisposableEffect(engine){
   val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_PAUSE)foreground=false else if(event==Lifecycle.Event.ON_RESUME){
    if(rootReady){
     val silentStamp=engine.state.value.stamp?.takeIf{
      returnedWithinLockGrace&&lockOpen(appLock.state.value)&&device.canRecheckSilently(it)
     }
     returnedWithinLockGrace=false
     jobs.launch(start=kotlinx.coroutines.CoroutineStart.UNDISPATCHED){
      if(silentStamp!=null)device.recheckSilently(engine.deviceSessions,silentStamp)
      else checkIdentity()
     }
    }
    foreground=true
   }}
   lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
  }
  Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().semantics{testTagsAsResourceId=true}){
   // Own the hit region as well as the pixels. Controls in the opaque gate
   // receive their events first; empty space cannot hit the retained editor.
   val gate=Modifier.fillMaxSize().pointerInput(Unit){awaitPointerEventScope{
    while(true)awaitPointerEvent(PointerEventPass.Final).changes.forEach{it.consume()}
   }}
   // Keep the editor composed under an opaque gate so ON_STOP can flush its final
   // visible snapshot under its original page identity. Remove its accessibility tree.
   val currentScope=ui.stamp?.scopeNonce
   if(!privateBlocked&&currentScope!=null)SideEffect{hostedScope=currentScope}
   if(currentScope!=null&&(!privateBlocked||hostedScope==currentScope)){
    Column(if(privateBlocked)Modifier.fillMaxSize().graphicsLayer{alpha=0f}.clearAndSetSemantics{hideFromAccessibility()}else Modifier.fillMaxSize()){
     CompositionLocalProvider(
      LocalPrivateUiVisible provides (!privateBlocked&&!updateShowing),
      LocalPrivateUiVisibleNow provides { foreground&&!updates.state.value.showStartupOffer&&privateUiVisibleNow() }
     ){
      AppNavigator(engine,{navigator=it;if(it!=null){restoreNavigationOnStart=false;navigationOwner=routeOwner}},privacyLocked=privateBlocked,managedIdentity=true,onAppLockSettings={
       if(lock.method!=null)verifySettingsOpen=true
       else settingsEpoch=appLock.state.value.generation
      },onSignedOut={appLock.lock();verifySettingsOpen=false;settingsEpoch=null;navigationOwner=null},
       onMessagePermission={if(featureActionsAllowed)openMessageSettings()},
       systemNotification=messageRequest?.takeIf{featureActionsAllowed}?.let{it.id to it.revision},
       onSystemNotificationHandled={if(messageLaunch==pendingMessage)messageLaunch=null},messageDeliveries=deliveries,
       foreground=foreground,identityOffline=access.phase=="OFFLINE",
       locationActionsAllowed=featureActionsAllowed,
       onLocationPermission=if(hasLocationService){{if(featureActionsAllowed)openLocationSettings()}}else null,
       locationNotificationScope=pendingLocation?.takeIf{featureActionsAllowed},
       onLocationNotificationHandled={if(locationLaunch==pendingLocation)locationLaunch=null},
       restoreDestination=restoreNavigationOnStart||(routeOwner!=null&&routeOwner==navigationOwner))
     }
    }
   }
   if(!rootReady||identityChecking)Surface(gate,color=DiaryCanvas){Column(Modifier.fillMaxSize().padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp,androidx.compose.ui.Alignment.CenterVertically),horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally){CircularProgressIndicator(color=DiaryRose);Text("正在确认身份…",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)}}
   else if(needsGate)Surface(gate,color=DiaryCanvas){AppLockGate(appLock,{device.recoverAppLock(engine.deviceSessions)},{},verifyingSettings=false)}
   else if(verifySettingsOpen&&lock.method!=null)Surface(gate,color=DiaryCanvas){
    AppLockGate(appLock,{device.recoverAppLock(engine.deviceSessions)},onUnlocked={
     verifySettingsOpen=false
     settingsEpoch=appLock.state.value.generation
    },verifyingSettings=true,onCancelSettings={verifySettingsOpen=false})
   }
   else if(!privateAccount){
    if(BuildConfig.LEGACY_FIXTURE_LOGIN&&legacyLogin)LoginPage(engine,jobs)
    else DeviceAccessPage(engine.deviceSessions,device,if(BuildConfig.LEGACY_FIXTURE_LOGIN){{legacyLogin=true}}else null)
   }
   if(identityReadFailed&&!privateBlocked)androidx.compose.material3.AlertDialog(onDismissRequest={identityReadFailed=false},title={Text(if(identityFlushFailed)"内容尚未保存"else"连接暂未确认")},text={Text(if(identityFlushFailed)"当前页面有内容尚未保存，请先处理后再试。"else"暂时无法确认设备连接，请重试。")},confirmButton={TextButton(onClick={jobs.launch{checkIdentity(blocking=false)}}){Text("重试")}},dismissButton={TextButton(onClick={identityReadFailed=false}){Text("关闭")}})
   if(settingsEpoch==lock.generation&&!privateBlocked)androidx.compose.ui.window.Dialog(onDismissRequest={settingsEpoch=null},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
    Surface(Modifier.fillMaxSize(),color=DiaryCanvas){Box(Modifier.fillMaxSize().safeDrawingPadding()){AppLockSettings(appLock,onDone={settingsEpoch=null})}}
   }
  }
 }

 private companion object {
  val navigationProcess=java.util.UUID.randomUUID().toString()
  const val NAVIGATION_PROCESS="navigation_process"
  const val RESTORE_NAVIGATION="restore_navigation"
  const val NAVIGATION_OWNER="navigation_owner"
  const val PENDING_MESSAGE="pending_message"
  const val PENDING_LOCATION="pending_location"
 }
}
