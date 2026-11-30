package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Native window + stable rendered bitmap, rather than merely the appearance of a tag. */
internal object Polish31Ui {
 fun point(tag:String){
  val cell=Regex("^(.*)-(century|decade|year)-(\\d+)$").matchEntire(tag)
  if(cell!=null){
   val prefix=cell.groupValues[1];val kind=cell.groupValues[2];val number=cell.groupValues[3].toInt()
   D14UiFixture.waitUntil("scroll actual year grid to visible cell $tag",25){
    val grid=Polish30Ui.fresh("$prefix-year-list");val g=Rect();grid?.getBoundsInScreen(g)
    val target=Polish30Ui.fresh(tag);val b=Rect();target?.getBoundsInScreen(b)
    if(target?.isVisibleToUser==true&&b.height()>0&&g.contains(b.centerX(),b.centerY()))true
    else {
     val values=Polish27Ui.walk(grid){n->n.isVisibleToUser&&n.viewIdResourceName?.substringAfterLast('/')?.startsWith("$prefix-$kind-")==true}.mapNotNull{n->val x=Rect();n.getBoundsInScreen(x);if(g.contains(x.centerX(),x.centerY()))n.viewIdResourceName?.substringAfterLast('-')?.toIntOrNull() else null}
     if(values.isNotEmpty())grid?.performAction(if(number<values.min())AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
     Thread.sleep(180);false
    }
   }
  }
  Polish30Ui.tap(tag)
 }
 suspend fun peng(s:androidx.test.core.app.ActivityScenario<MainActivity>):DiaryScreenModel {
  // A cold restored session may legitimately expire before AppNavigator creates a page.
  // Wait for either the real login form or a resolved current route; never fabricate a stamp.
  var ready:DiaryScreenModel?=null
  D14UiFixture.waitUntil("actual login or resolved restored route",90){
   var candidate:DiaryScreenModel?=null;s.onActivity{candidate=it.navigator}
   ready=candidate?.takeIf{it.state.value.phase!="LOADING"&&it.state.value.stamp?.let(it::current)==true}
   freshLogin()||ready!=null
  }
  if(freshLogin())Security1024Ui.login(s,"peng")
  return Polish30Ui.peng(s)
 }
 private fun freshLogin()=Polish30Ui.fresh("password")!=null
 fun modalShot(tag:String,name:String,controls:List<String>) {
  val u=D14UiFixture.instrumentation.uiAutomation;var last="";var stable=0
  val end=System.nanoTime()+25_000_000_000L
  while(System.nanoTime()<end){
   u.clearCache();val node=D14UiFixture.find(tag);val b=Rect();node?.getBoundsInScreen(b)
   val top=u.windows.filter{it.root?.packageName?.toString()==C01Fixture.context.packageName}.maxByOrNull{it.layer}
   val visible=node?.isVisibleToUser==true&&b.width()>150&&b.height()>150&&node.windowId==top?.id&&controls.all{D14UiFixture.find(it)?.let{n->n.windowId==node.windowId&&n.isVisibleToUser}==true}
   if(visible){
    val bitmap=checkNotNull(u.takeScreenshot());val key=buildString{append(b.toShortString());for(y in 1..18)for(x in 1..18)append(bitmap.getPixel((b.left+b.width()*x/19).coerceIn(0,bitmap.width-1),(b.top+b.height()*y/19).coerceIn(0,bitmap.height-1))).append(',')}
    stable=if(key==last)stable+1 else 0;last=key
    val edge=bitmap.getPixel(10,bitmap.height/3);val dim=Color.red(edge)<225&&Color.green(edge)<225&&Color.blue(edge)<225
    if(stable>=3&&dim&&Polish30Ui.fresh(tag)?.isVisibleToUser==true){
     C01Fixture.file("d14-screen-$name.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
     C01Fixture.safe("$name-frame.json",JSONObject().put("dialogTag",tag).put("bounds",b.toShortString()).put("windowId",node!!.windowId).put("controlsVisible",true).put("stableBitmapSamples",stable+1).put("backgroundDimObserved",dim).put("actualAndroidWindow",true));bitmap.recycle();return
    }
    bitmap.recycle()
   }else stable=0
   Thread.sleep(180)
  }
  D14UiFixture.screenshot("$name-failed-frame");fail("actual modal and stable rendered frame missing: $tag")
 }
}

class UiPolish1031Test {
 @Test fun yearsAreSelectableWithoutTyping():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish31Ui.peng(s);Polish30Ui.nav(r,"nav-ours",Screen.OURS);Polish30Ui.nav(r,"ours-album",Screen.ALBUM)
   Polish30Ui.tap("album-filter-year");Polish30Ui.tap("album-filter-value")
   Polish31Ui.modalShot("album-filter-value-dialog","1031-baseline-year-panel",listOf("album-filter-value-cancel","album-filter-value-confirm"))
   val old=Polish30Ui.fresh("album-filter-value-year");C01Fixture.safe("1031-year-before.json",JSONObject().put("mandatoryEditableYear",old?.isEditable==true).put("originalFilter",r.state.value.filter))
   assertNotNull("all years need a point-only picker, not mandatory numeric input",Polish30Ui.fresh("album-filter-value-pick-year"))
  }
 }
 @Test fun homeReminderIsLight():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish31Ui.peng(s)
   D14UiFixture.waitUntil("actual existing reminders loaded",45){Polish30Ui.fresh("core-pending-inline")!=null&&!D14UiFixture.visibleText("core-pending-inline").contains("待读取")}
   val text=Polish27Ui.walk(Polish30Ui.fresh("core-pending-inline")){it.text!=null}.joinToString(" "){it.text.toString()};D14UiFixture.screenshot("1031-home-reminder-before-or-after")
   C01Fixture.safe("1031-reminder-before.json",JSONObject().put("visibleText",text).put("screen",r.state.value.screen))
   assertFalse("home reminder must not constantly show operation and content counts",text.contains("操作")||text.contains("核对"))
  }
 }
}
