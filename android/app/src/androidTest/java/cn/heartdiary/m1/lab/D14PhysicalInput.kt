package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.os.SystemClock
import android.view.*
import androidx.test.core.app.ActivityScenario
import org.json.*
import org.junit.Assert.*

/** Touches are injected at measured coordinates and checked against the current safe area. */
internal object D14PhysicalInput {
 private val touches=JSONArray()
 fun tap(s:ActivityScenario<MainActivity>,id:String):JSONObject{
  D14UiFixture.node(id).performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  D14UiFixture.instrumentation.waitForIdleSync()
  val bounds=Rect();var safe=Rect();var ime=false;var orientation=0;var last:Rect?=null;var stable=0;val started=SystemClock.uptimeMillis()
  // SHOW_ON_SCREEN starts a real scroll animation. Sample its settled bounds instead
  // of touching the still moving list or measuring the button before it arrives.
  D14UiFixture.waitUntil("physical target did not settle: $id"){
   val node=D14UiFixture.find(id);if(node==null)false else{
    node.getBoundsInScreen(bounds)
    s.onActivity{a->val i=checkNotNull(a.window.decorView.rootWindowInsets);val inset=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime());val screen=a.windowManager.currentWindowMetrics.bounds;safe=Rect(screen.left+inset.left,screen.top+inset.top,screen.right-inset.right,screen.bottom-inset.bottom);ime=i.isVisible(WindowInsets.Type.ime());orientation=a.resources.configuration.orientation}
    stable=if(last==bounds)stable+1 else 0;last=Rect(bounds)
    stable>=3&&SystemClock.uptimeMillis()-started>=800
   }
  }
  // A scrollable story card may be partly visible; touch only its visible content.
  // Save/close/keyboard controls still require their entire bounds inside the safe area.
  if(id.startsWith("entry-row-")){val page=listOf("stories-list","drafts-list","trash-screen","conflicts-screen").firstNotNullOfOrNull{D14UiFixture.find(it)};val viewport=Rect();checkNotNull(page).getBoundsInScreen(viewport);assertTrue(bounds.intersect(viewport));assertTrue(bounds.intersect(safe))}
  val viewport=Rect();var inViewport=true
  if(id=="submit"){D14UiFixture.node("entry-editor").getBoundsInScreen(viewport);inViewport=bounds.bottom<=viewport.top&&safe.contains(bounds)}
  if(bounds.isEmpty||!safe.contains(bounds)||!inViewport){C01Fixture.safe("unsafe-touch.json",JSONObject().put("tag",id).put("bounds",bounds.toShortString()).put("safe",safe.toShortString()).put("viewport",viewport.toShortString()).put("imeVisible",ime).put("orientation",orientation));D14UiFixture.screenshot("unsafe-touch")}
  assertFalse("empty physical target $id",bounds.isEmpty);assertTrue("physical target overlaps system/IME area: $id",safe.contains(bounds));assertTrue("physical target outside the visible top action area: $id",inViewport)
  val x=bounds.exactCenterX();val y=bounds.exactCenterY();val t=SystemClock.uptimeMillis()
  for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,x,y,0).apply{source=InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(D14UiFixture.instrumentation.uiAutomation.injectInputEvent(event,true));if(action==MotionEvent.ACTION_DOWN)Thread.sleep(60)}finally{event.recycle()}}
  val record=JSONObject().put("tag",id).put("bounds",bounds.toShortString()).put("safe",safe.toShortString()).put("imeVisible",ime).put("orientation",orientation).put("x",x).put("y",y);touches.put(record);C01Fixture.safe("d14-physical-touches.json",JSONObject().put("events",touches));return record
 }
 fun type(s:ActivityScenario<MainActivity>,id:String,value:String){tap(s,id);D14UiFixture.waitUntil("real IME not visible after physical field touch"){var visible=false;s.onActivity{visible=it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true};visible};D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(150);val events=checkNotNull(KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(value.toCharArray())){"INPUT_CHARACTER_UNSUPPORTED"};for(e in events){val fresh=KeyEvent.changeTimeRepeat(e,SystemClock.uptimeMillis(),0).apply{source=InputDevice.SOURCE_KEYBOARD};assertTrue(D14UiFixture.instrumentation.uiAutomation.injectInputEvent(fresh,true));Thread.sleep(12)};D14UiFixture.instrumentation.waitForIdleSync()}
 fun requireImeAndHiddenEvidence(){val values=(0 until touches.length()).map{touches.getJSONObject(it).getBoolean("imeVisible")}.toSet();assertEquals("physical touches must cover visible and hidden IME",setOf(false,true),values)}
 fun back(){D14UiFixture.instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)}
}
