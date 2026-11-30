package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.InputDevice
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import android.view.WindowInsets
import org.junit.Assert.*
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import org.json.JSONObject

internal object FunctionalUi {
 fun hideIme(s:ActivityScenario<MainActivity>){var shown=false;s.onActivity{shown=it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true};if(shown){D14UiFixture.click("hide-keyboard");D14UiFixture.waitUntil("keyboard hidden without navigating back"){var visible=false;s.onActivity{visible=it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true};!visible}}}
 fun zoomDisplayedOriginal(s:ActivityScenario<MainActivity>,repo:DiaryScreenModel){
  val view=checkNotNull(repo.viewer.value?.view);val position=IntArray(2);val bounds=Rect();var safe=Rect()
  D14UiFixture.instrumentation.runOnMainSync{assertTrue(view.isShown);view.getLocationOnScreen(position);bounds.set(position[0],position[1],position[0]+view.width,position[1]+view.height)}
  s.onActivity{val screen=it.windowManager.currentWindowMetrics.bounds;val insets=it.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime());safe=Rect(screen.left+insets.left,screen.top+insets.top,screen.right-insets.right,screen.bottom-insets.bottom)}
  assertTrue("actual original touch inside safe screen",safe.contains(bounds));val time=SystemClock.uptimeMillis()
  for((action,t)in listOf(MotionEvent.ACTION_DOWN to time,MotionEvent.ACTION_UP to time+60)){val event=MotionEvent.obtain(time,t,action,bounds.exactCenterX(),bounds.exactCenterY(),0).apply{source=InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(automation.injectInputEvent(event,true))}finally{event.recycle()}}
  C01Fixture.safe("functional-original-touch.json",JSONObject().put("actualViewBounds",bounds.toShortString()).put("safeBounds",safe.toShortString()).put("physicalScreenTouch",true).put("engineZoomCalled",false))
 }
 private val automation get()=D14UiFixture.instrumentation.uiAutomation
 private fun find(n:AccessibilityNodeInfo?,test:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo?{if(n==null)return null;if(test(n))return n;for(i in 0 until n.childCount)find(n.getChild(i),test)?.let{return it};return null}
 private fun click(n:AccessibilityNodeInfo){n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);var at:AccessibilityNodeInfo?=n;while(at!=null){if(at.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;at=at.parent};val bounds=Rect();n.getBoundsInScreen(bounds);assertFalse(bounds.isEmpty);val time=SystemClock.uptimeMillis();for((action,t)in listOf(MotionEvent.ACTION_DOWN to time,MotionEvent.ACTION_UP to time+60)){val e=MotionEvent.obtain(time,t,action,bounds.exactCenterX(),bounds.exactCenterY(),0).apply{source=InputDevice.SOURCE_TOUCHSCREEN};try{assertTrue(automation.injectInputEvent(e,true))}finally{e.recycle()}}}
 private fun scroll(n:AccessibilityNodeInfo?,direction:Int=AccessibilityNodeInfo.ACTION_SCROLL_FORWARD):Boolean{if(n==null)return false;if(n.isScrollable&&n.performAction(direction))return true;for(i in 0 until n.childCount)if(scroll(n.getChild(i),direction))return true;return false}
 fun textButton(text:String){if(text=="修改记录"&&D14UiFixture.find("detail-history")==null)D14UiFixture.node("entry-history");if(text=="移入回收站")D14UiFixture.node("entry-delete");var result:AccessibilityNodeInfo?=null;var tries=0;D14UiFixture.waitUntil("visible ordinary action: $text"){val roots=automation.windows.mapNotNull{it.root}.filter{it.packageName?.toString()==C01Fixture.context.packageName};result=roots.firstNotNullOfOrNull{find(it){n->n.text?.toString()==text}};if(result!=null)true else{val page=listOf("entry-editor","entry-detail","history-screen","trash-screen","conflict-review").firstNotNullOfOrNull{D14UiFixture.find(it)};val direction=if((tries++/12)%2==0)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;if(page!=null)scroll(page,direction);false}};click(result!!)}
 fun select(i:Int,trigger:String="choose-image")=selectDocument(D13Fixture.document(i),trigger)
 fun selectDocument(document:String,trigger:String){D13Fixture.control("grant:$document");D14UiFixture.click(trigger);D14UiFixture.waitUntil("Android file picker"){automation.rootInActiveWindow?.packageName?.toString()=="com.android.documentsui"}
  fun named(n:AccessibilityNodeInfo)=n.text?.toString()=="known-grid.$document"||n.contentDescription?.toString()?.startsWith("known-grid.$document,")==true
  if(find(automation.rootInActiveWindow,::named)==null){val drawer=find(automation.rootInActiveWindow){it.contentDescription?.toString()?.let{v->v.contains("Show roots",true)||v.contains("显示根",true)}==true};if(drawer!=null){click(drawer);var root:AccessibilityNodeInfo?=null;D14UiFixture.waitUntil("synthetic picker source"){root=find(automation.rootInActiveWindow){it.text?.toString()=="M1 synthetic"};root!=null};click(root!!)}}
  var row:AccessibilityNodeInfo?=null;var tries=0;D14UiFixture.waitUntil("select exact synthetic original $document"){row=find(automation.rootInActiveWindow,::named);if(row!=null)true else{scroll(automation.rootInActiveWindow,if((tries++/12)%2==0)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);false}};click(row!!)
 }
 fun login(s:ActivityScenario<MainActivity>,e:LabEngine,role:String="peng",reconfirm:Boolean=false){
  if(!reconfirm){kotlinx.coroutines.runBlocking{Security1024Ui.login(s,role)};return}
  if(e.state.value.accountKey!=null){val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("initial page settled"){e.state.value.accountKey==null||(r.state.value.phase!="LOADING"&&r.state.value.stamp?.let{r.current(it)}==true)};if(e.state.value.accountKey!=null){D14UiFixture.click("logout");D14UiFixture.waitUntil("ordinary logout"){e.state.value.accountKey==null}}}
  if(role=="admin"&&D14UiFixture.find("role-admin")==null)textButton("管理账号登录");D14UiFixture.click("role-$role");if(reconfirm){D14UiFixture.click("login-help");D14UiFixture.click("device-reconfirm");D14UiFixture.click("device-confirm")};D14UiFixture.text("password",C01Fixture.password(role));D14UiFixture.click("login");Thread.sleep(300);if(D14UiFixture.find("device-confirm-dialog")!=null){D14UiFixture.click("device-confirm");D14UiFixture.click("login")};D14UiFixture.waitUntil("ordinary form login"){e.state.value.accountKey==role}
  val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ordinary restored page resolved"){r.state.value.phase!="LOADING"}
  val before=r.state.value.stamp?.nonce;D14UiFixture.click("nav-stories");D14UiFixture.waitUntil("ordinary stories loaded"){r.state.value.stamp?.nonce!=before&&r.state.value.screen==cn.heartdiary.m1.lab.data.Screen.STORIES&&r.state.value.phase=="READY"&&r.state.value.stamp?.let{r.current(it)}==true}
 }
}
