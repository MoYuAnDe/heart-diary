package cn.heartdiary.m1.lab
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.*

/** Scrolls the real catalog controls; editor choices are now three-column rows/dialogs. */
internal object MaterialsUiChoices {
 fun clickCatalog(s:ActivityScenario<MainActivity>,tag:String){
  fun fullyVisible():Boolean{val n=D14UiFixture.find(tag)?:return false;val b=android.graphics.Rect();n.getBoundsInScreen(b);var safe=android.graphics.Rect();s.onActivity{val inset=it.window.decorView.rootWindowInsets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime());val screen=it.windowManager.currentWindowMetrics.bounds;safe=android.graphics.Rect(screen.left+inset.left,screen.top+inset.top,screen.right-inset.right,screen.bottom-inset.bottom)};return n.isVisibleToUser&&!b.isEmpty&&safe.contains(b)}
  fun settle(){D14UiFixture.instrumentation.waitForIdleSync();var previous="";var stable=0;D14UiFixture.waitUntil("catalog scroll content settled"){val root=D14UiFixture.find("catalog-admin");fun signature(n:AccessibilityNodeInfo?):String{if(n==null)return "";val b=android.graphics.Rect();n.getBoundsInScreen(b);return if(!n.isVisibleToUser)"" else (n.viewIdResourceName.orEmpty()+b.toShortString()+(0 until n.childCount).joinToString{signature(n.getChild(it))})};val now=signature(root);stable=if(previous==now)stable+1 else 0;previous=now;stable>=2}}
  fun scroll(action:Int):Boolean{val n=D14UiFixture.find("catalog-admin")?:return false;val accepted=n.performAction(action);settle();return accepted}
  try{
   if(!fullyVisible()){
    // Start at the real top, then traverse the actual directory. A stale
    // SHOW_ON_SCREEN node can otherwise disappear after a long-list reflow.
    for(i in 0 until 45){if(!scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))break;assertTrue("bounded catalog return to top",i<44)}
    for(i in 0 until 45){if(fullyVisible())break;val moved=scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);assertTrue("catalog action reachable through real scrolling: $tag",moved&&i<44)}
   }
   assertTrue("catalog action fully visible before click: $tag",fullyVisible());D14UiFixture.click(tag)
  }catch(e:AssertionError){C01Fixture.safe("materials-catalog-scroll-failure.json",org.json.JSONObject().put("tag",tag).put("fullyVisible",fullyVisible()));D14UiFixture.screenshot("materials-catalog-scroll-failure");throw e}
 }
 fun expand(s:ActivityScenario<MainActivity>){
  FunctionalUi.hideIme(s)
  val toggle=D14UiFixture.node("metadata-toggle")
  if(toggle.stateDescription?.toString()=="已收起")D14UiFixture.click("metadata-toggle")
  D14UiFixture.waitUntil("metadata expansion is actually drawn"){D14UiFixture.find("metadata-toggle")?.stateDescription?.toString()=="已展开"}
 }
 fun choose(s:ActivityScenario<MainActivity>,prefix:String,id:String){
  if(prefix=="editor-sticker"){
   FunctionalUi.hideIme(s)
   D14UiFixture.node("editor-sticker-open").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   D14UiFixture.click("editor-sticker-open")
   var steps=0
   D14UiFixture.waitUntil("real sticker grid option reachable: $id",20){
    if(D14UiFixture.find("$prefix-$id")!=null)true else{
     assertTrue("bounded vertical sticker traversal",steps++<30)
     D14UiFixture.node("$prefix-grid").performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
     false
    }
   }
   D14UiFixture.click("$prefix-$id")
   return
  }
  FunctionalUi.hideIme(s)
  if(prefix=="editor-mood-option")D14UiFixture.click("editor-mood-open")
  D14UiFixture.node("$prefix-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  D14UiFixture.click("$prefix-$id")
 }
}
