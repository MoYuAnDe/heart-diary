package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.KeyEvent
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowInsets
import androidx.test.core.app.ActivityScenario
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.heartdiary.m1.lab.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*

/** Existing retained AVD + original HTTPS TLS relay. No transport, auth, page or account state injection. */
internal object Home1037Ui {
 fun prepare()=Clarity1036Network.prepare()
 fun fresh(tag:String):AccessibilityNodeInfo? {D14UiFixture.instrumentation.uiAutomation.clearCache();return D14UiFixture.find(tag)}
 fun ready(repo:DiaryScreenModel,screen:Screen){D14UiFixture.waitUntil("1037 actual $screen content ready",180){repo.state.value.screen==screen&&repo.state.value.phase=="READY"&&!repo.state.value.busy&&repo.state.value.stamp?.let(repo::current)==true}}

 /** Re-scroll real offscreen controls after retained scroll, IME or image layout changes. */
 fun reveal(tag:String):AccessibilityNodeInfo {
  val ui=D14UiFixture.instrumentation.uiAutomation
  var target:AccessibilityNodeInfo?=null;var bounds=Rect();var safe=Rect();var previous:String?=null
  var stable=0;var lastScroll=0L;var recoveryDirection=-1;var page:DiaryPage?=null
  var scroller:AccessibilityNodeInfo?=null;var lastMissingSignature:String?=null
  val samples=JSONArray();val actions=JSONArray()
  fun viewport(node:AccessibilityNodeInfo?):Rect {
   val area=Rect()
   D14UiFixture.instrumentation.runOnMainSync{
    val activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
    if(activity!=null){
     area.set(activity.windowManager.currentWindowMetrics.bounds)
     val inset=activity.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
     area.inset(inset.left,inset.top,inset.right,inset.bottom)
     page=activity.navigator?.state?.value
    }
   }
   // Dialog IME insets can belong to a different native window from the Activity.
   for(window in ui.windows.filter{it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD}){
    val ime=Rect();window.getBoundsInScreen(ime)
    if(!ime.isEmpty&&ime.top>area.top&&ime.top<area.bottom&&ime.bottom>=area.bottom&&ime.width()>=area.width()/2)area.bottom=ime.top
   }
   val window=ui.windows.firstOrNull{it.id==node?.windowId};val windowBounds=Rect();window?.getBoundsInScreen(windowBounds)
   if(!windowBounds.isEmpty&&!area.intersect(windowBounds))area.setEmpty()
   if(!tag.startsWith("nav-")){
    val bar=D14UiFixture.find("nav-home");val barBounds=Rect();bar?.getBoundsInScreen(barBounds)
    if(bar?.isVisibleToUser==true&&bar.windowId==node?.windowId&&!barBounds.isEmpty&&barBounds.top>area.top)area.bottom=minOf(area.bottom,barBounds.top)
   }
   var ancestor=node?.parent
   while(ancestor!=null){
    if(ancestor.isScrollable){val clip=Rect();ancestor.getBoundsInScreen(clip);if(!clip.isEmpty&&!area.intersect(clip))area.setEmpty()}
    ancestor=ancestor.parent
   }
   return area
  }
  fun imeShown():Boolean {
   var inset=false
   D14UiFixture.instrumentation.runOnMainSync{
    val activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
    inset=activity?.window?.decorView?.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true
   }
   return inset||ui.windows.any{it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD}
  }
  fun settleObstructingIme(){
   if(!imeShown())return
   D14UiFixture.instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
   var quiet=0
   D14UiFixture.waitUntil("1037 obstructing real keyboard hidden and settled",30){
    ui.clearCache();quiet=if(!imeShown())quiet+1 else 0;quiet>=3
   }
  }
  fun visibleScroller(node:AccessibilityNodeInfo?):AccessibilityNodeInfo? {
   if(node==null)return null
   val rect=Rect();node.getBoundsInScreen(rect)
   if(node.isScrollable&&node.isVisibleToUser&&!rect.isEmpty)return node
   for(i in 0 until node.childCount)visibleScroller(node.getChild(i))?.let{return it}
   return null
  }
  fun scrollViewport(node:AccessibilityNodeInfo?):Rect? {
   scroller=null
   var ancestor=node?.parent
   while(ancestor!=null){
    val rect=Rect();ancestor.getBoundsInScreen(rect)
    if(ancestor.isScrollable&&ancestor.isVisibleToUser&&!rect.isEmpty){if(rect.intersect(safe)){scroller=ancestor;return rect}}
    ancestor=ancestor.parent
   }
   // Clipped Compose descendants may disappear entirely. Recover through the
   // visible page scroller rather than retaining a now-missing node's ancestors.
   val known=listOf("review-dialog","editor-date-dialog","home-screen","entry-editor","note-editor","notes-screen","ours-screen")
   for(anchor in known){
    val scroll=visibleScroller(D14UiFixture.find(anchor))?:continue
    val rect=Rect();scroll.getBoundsInScreen(rect);if(rect.intersect(safe)){scroller=scroll;return rect}
   }
   for(root in ui.windows.sortedByDescending{it.layer}.mapNotNull{it.root}.filter{it.packageName?.toString()==C01Fixture.context.packageName}){
    val scroll=visibleScroller(root)?:continue
    val rect=Rect();scroll.getBoundsInScreen(rect);if(rect.intersect(safe)){scroller=scroll;return rect}
   }
   return null
  }
  fun scrollSignature():String {
   val frame=StringBuilder();var count=0
   fun visit(node:AccessibilityNodeInfo?){
    if(node==null||count>=100)return
    val rect=Rect();node.getBoundsInScreen(rect)
    if(node.isVisibleToUser&&!rect.isEmpty){frame.append(node.viewIdResourceName).append(rect.toShortString());count++}
    for(i in 0 until node.childCount)visit(node.getChild(i))
   }
   visit(scroller);return frame.toString()
  }
  fun swipe(area:Rect,direction:Int,distance:Float){
   val amount=distance.coerceIn(64f,(area.height()/3f).coerceAtLeast(64f))
   // Prefer the outer gutter so a nested multiline text field does not consume the drag.
   val x=area.right-minOf(12f*C01Fixture.context.resources.displayMetrics.density,area.width()/8f)
   val center=area.exactCenterY();val from=center+direction*amount/2f;val to=center-direction*amount/2f
   val started=android.os.SystemClock.uptimeMillis()
   fun send(action:Int,y:Float){
    val event=MotionEvent.obtain(started,android.os.SystemClock.uptimeMillis(),action,x,y,0).apply{source=InputDevice.SOURCE_TOUCHSCREEN}
    try{assertTrue("1037 bounded native scroll accepted",ui.injectInputEvent(event,true))}finally{event.recycle()}
   }
   send(MotionEvent.ACTION_DOWN,from)
   for(step in 1..6){Thread.sleep(40);send(MotionEvent.ACTION_MOVE,from+(to-from)*step/6f)}
   // Hold at the destination to end with zero velocity rather than fling past it.
   Thread.sleep(180);send(MotionEvent.ACTION_MOVE,to)
   send(MotionEvent.ACTION_UP,to)
  }
  try{
   D14UiFixture.waitUntil("1037 native target enabled with stable full bounds inside its safe viewport: $tag",45){
    val node=fresh(tag);bounds=Rect();node?.getBoundsInScreen(bounds);safe=viewport(node)
    val reachable=node?.isVisibleToUser==true&&!bounds.isEmpty&&!safe.isEmpty&&safe.contains(bounds)
    val inside=reachable&&node?.isEnabled==true
    val key="${node?.windowId}:${bounds.toShortString()}:${safe.toShortString()}"
    if(samples.length()<100)samples.put(JSONObject().put("bounds",bounds.toShortString()).put("viewport",safe.toShortString()).put("windowId",node?.windowId).put("visible",node?.isVisibleToUser).put("enabled",node?.isEnabled).put("inside",inside))
    if(inside){stable=if(key==previous)stable+1 else 1;previous=key;target=node;stable>=3}
    else{
     stable=0
     val now=android.os.SystemClock.uptimeMillis()
     if(!reachable&&imeShown()){
      // Hiding the actual keyboard is an ordinary user action. It avoids a
      // full-page scroll racing the focused field's bring-into-view animation.
      actions.put(JSONObject().put("action","systemBackHideObstructingIme").put("bounds",bounds.toShortString()).put("viewport",safe.toShortString()))
      settleObstructingIme();previous=null;lastScroll=android.os.SystemClock.uptimeMillis()
     }else if(!reachable&&now-lastScroll>=700){
      lastScroll=now
      val knownBounds=node!=null&&!bounds.isEmpty
      val area=scrollViewport(node)
      if(area!=null&&area.height()>=192){
       if(!knownBounds){val signature=scrollSignature();if(signature==lastMissingSignature)recoveryDirection=-recoveryDirection;lastMissingSignature=signature}else lastMissingSignature=null
       val direction=if(knownBounds&&bounds.top<safe.top)-1 else if(knownBounds&&bounds.bottom>safe.bottom)1 else recoveryDirection
       if(knownBounds)recoveryDirection=-direction
       val gap=if(knownBounds&&direction<0)safe.top-bounds.top else if(knownBounds)bounds.bottom-safe.bottom else area.height()/4
       actions.put(JSONObject().put("action","boundedNativeSwipe").put("direction",direction).put("targetBoundsKnown",knownBounds).put("bounds",bounds.toShortString()).put("scrollViewport",area.toShortString()))
       swipe(area,direction,(gap+24*C01Fixture.context.resources.displayMetrics.density).toFloat())
      }
     }
     false
    }
   }
   return checkNotNull(target)
  }catch(failure:Throwable){
   val name=tag.replace(Regex("[^A-Za-z0-9_-]"),"_").take(80)
   C01Fixture.safe("1037-reveal-failure-$name.json",JSONObject().put("target",tag).put("screen",page?.screen).put("phase",page?.phase).put("busy",page?.busy).put("formPending",page?.formPending).put("bounds",bounds.toShortString()).put("viewport",safe.toShortString()).put("imeWindow",ui.windows.any{it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD}).put("samples",samples).put("actions",actions))
   D14UiFixture.screenshot("1037-reveal-failure-$name")
   throw failure
  }
 }
 fun tap(tag:String){
  val node=reveal(tag);assertTrue("1037 actual UI click: $tag",node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
  D14UiFixture.instrumentation.waitForIdleSync()
 }
 /** The lock screen has no diary toolbar's hide-keyboard button; use the real system Back/IME path. */
 fun hideIme(scenario:ActivityScenario<MainActivity>){
  fun shown():Boolean {
   D14UiFixture.instrumentation.uiAutomation.clearCache()
   var inset=false;scenario.onActivity{inset=it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true}
   return inset||D14UiFixture.instrumentation.uiAutomation.windows.any{it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD}
  }
  if(shown()){
   D14UiFixture.instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
   D14UiFixture.waitUntil("1037 real keyboard hides without requiring a diary toolbar",30){!shown()}
  }
 }
 fun nav(repo:DiaryScreenModel,tag:String,screen:Screen){
  val before=repo.state.value.stamp?.nonce;tap(tag)
  D14UiFixture.waitUntil("1037 actual route $screen",180){repo.state.value.stamp?.nonce!=before&&repo.state.value.screen==screen&&repo.state.value.phase=="READY"&&!repo.state.value.busy}
  ready(repo,screen)
 }
 fun home(repo:DiaryScreenModel){if(repo.state.value.screen!=Screen.HOME)nav(repo,"nav-home",Screen.HOME);ready(repo,Screen.HOME);reveal("home-moods")}

 /** MainActivity's network initialization clears the address cache, including after recreate(). */
 fun afterActivity(scenario:ActivityScenario<MainActivity>){
  D14UiFixture.waitUntil("1037 actual authenticated route or device-access/login page",90){
   var repository:DiaryScreenModel?=null;scenario.onActivity{repository=it.navigator}
   repository!=null||fresh("device-access-screen")!=null||fresh("password")!=null||fresh("app-lock-gate")!=null
  }
  var repository:DiaryScreenModel?=null;scenario.onActivity{repository=it.navigator}
  Thread.sleep(1800);prepare();Clarity1036Network.evictTestConnections()
  val existing=repository?:return
  val engine=existing.engine
  D14UiFixture.waitUntil("1037 initial read resolves or expired restored session leaves account",120){engine.state.value.accountKey==null||existing.state.value.phase!="LOADING"}
  if(engine.state.value.accountKey==null)return
  if(existing.state.value.phase!="READY"){
   prepare();FunctionalUi.textButton("重试读取")
   D14UiFixture.waitUntil("1037 ordinary retry resolves or expired account reaches real login",120){engine.state.value.accountKey==null||existing.state.value.phase=="READY"}
  }
  if(engine.state.value.accountKey!=null)ready(existing,existing.state.value.screen)
 }

 private fun legacyLogin(){
  if(fresh("password")!=null)return
  assertNull("retained app lock is never bypassed by UI preparation",fresh("app-lock-gate"))
  D14UiFixture.waitUntil("1037 device access page before explicit compatibility entry",60){fresh("device-access-screen")!=null||fresh("password")!=null}
  if(fresh("password")!=null)return
  prepare();Clarity1036Network.evictTestConnections()
  D14UiFixture.waitUntil("1037 binding availability check settled",90){fresh("device-access-check")?.isEnabled==true}
  if(fresh("device-access-legacy")==null){tap("device-access-check");D14UiFixture.waitUntil("1037 original service explicitly reports binding unavailable",90){fresh("device-access-legacy")!=null}}
  assertTrue("compatibility login is exposed only by actual UNSUPPORTED state",D14UiFixture.visibleText("device-access-title").contains("尚未启用"))
  tap("device-access-legacy")
  D14UiFixture.waitUntil("1037 explicit legacy login visible",30){fresh("password")!=null}
 }

 suspend fun login(scenario:ActivityScenario<MainActivity>,role:String):DiaryScreenModel {
  require(role in listOf("peng","ping","admin"));afterActivity(scenario)
  val engine=LabEngine.get(C01Fixture.context)
  if(engine.state.value.accountKey!=null&&engine.state.value.accountKey!=role){
   val old=D14UiFixture.navigator(scenario);returnToTabs(old)
   if(old.state.value.screen!=Screen.OURS)nav(old,"nav-ours",Screen.OURS)
   tap("logout")
   D14UiFixture.waitUntil("1037 ordinary logout completes",60){engine.state.value.accountKey==null&&(fresh("password")!=null||fresh("device-access-screen")!=null)}
  }
  if(engine.state.value.accountKey==null){legacyLogin();prepare();Security1024Ui.login(scenario,role);Clarity1036Network.afterActivity(scenario)}
  val repo=D14UiFixture.navigator(scenario)
  D14UiFixture.waitUntil("1037 real repository is current for requested account",90){repo.state.value.stamp?.let{it.scope.accountKey==role&&repo.current(it)}==true&&repo.state.value.phase!="LOADING"}
  returnToTabs(repo)
  return repo
 }
 fun returnToTabs(repo:DiaryScreenModel){
  var parents=0
  while(repo.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){
   check(parents++<8){"1037_RESTORED_PARENT_ROUTE_MISSING"}
   val previous=repo.state.value.stamp?.nonce;tap("page-back")
   D14UiFixture.waitUntil("1037 restored page returns through its real parent",180){repo.state.value.stamp?.nonce!=previous&&repo.state.value.phase=="READY"&&!repo.state.value.busy&&repo.state.value.stamp?.let(repo::current)==true}
  }
  ready(repo,repo.state.value.screen)
 }
 suspend fun peng(scenario:ActivityScenario<MainActivity>):DiaryScreenModel {val repo=login(scenario,"peng");FunctionalUi.hideIme(scenario);home(repo);return repo}
 fun shot(name:String,tag:String){
  val bounds=Rect();reveal(tag).getBoundsInScreen(bounds)
  assertEquals("1037 screenshots use the default system font",1f,C01Fixture.context.resources.configuration.fontScale,.01f)
  D14UiFixture.screenshot("1037-$name")
  C01Fixture.safe("1037-$name-frame.json",JSONObject().put("tag",tag).put("bounds",bounds.toShortString()).put("actualAndroidFrame",true).put("fontScale",C01Fixture.context.resources.configuration.fontScale).put("originalHttps",BuildConfig.API_BASE))
 }
}
