package cn.heartdiary.m1.lab

import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Rect
import android.view.View
import android.view.Window
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import cn.heartdiary.m1.lab.ui.Dialog as PrivateDialog
import cn.heartdiary.m1.lab.ui.AlertDialog as PrivateAlertDialog
import cn.heartdiary.m1.lab.ui.LocalPrivateUiVisible
import cn.heartdiary.m1.lab.ui.DiaryTheme
import cn.heartdiary.m1.lab.ui.DiaryCanvas
import cn.heartdiary.m1.lab.ui.DiarySecondary
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Native product privacy wrappers in a labelled isolated host, with no account or diary state. */
class PrivateWindows1037UiTest {
 private val dialogTag="private-component-dialog"
 private val alertTag="private-component-alert-dialog"
 private val inputTag="private-component-input"
 private val contentWindows=mutableMapOf<String,Window>() // Accessed only on the activity thread.
 private fun nativeTitle(tag:String)="1037 isolated native owner: $tag"
 /** Capture the real product dialog window; the covered modal may have no accessible root. */
 @Composable private fun CaptureNativeOwner(tag:String){
  val view=LocalView.current
  DisposableEffect(view,tag){
   val window=checkNotNull(generateSequence(view as View?){it.parent as? View}.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window){"$tag has no native DialogWindowProvider"}
   window.setTitle(nativeTitle(tag))
   window.attributes=window.attributes.apply{setTitle(nativeTitle(tag))}
   contentWindows[tag]=window
   onDispose{if(contentWindows[tag]===window)contentWindows.remove(tag)}
  }
 }
 private data class NativeWindow(val id:Int,val rootId:Int?,val layer:Int,val type:Int,val title:String?,val active:Boolean,val focused:Boolean,val rootPackage:String?,val bounds:String,val tags:Map<String,List<Int>>){
  fun has(tag:String)=tags[tag]?.isNotEmpty()==true
  fun json()=JSONObject().put("nativeWindowId",id).put("rootNodeWindowId",rootId?:JSONObject.NULL).put("rootNull",rootId==null).put("layer",layer).put("type",type).put("title",title?:JSONObject.NULL).put("active",active).put("focused",focused).put("rootPackage",rootPackage?:JSONObject.NULL).put("bounds",bounds).put("tagNodeWindowIds",JSONObject().also{j->for((tag,ids)in tags)j.put(tag,JSONArray(ids))})
 }
 private data class Windows(val all:List<NativeWindow>,val productOwners:Map<String,Window>,val localOwners:JSONArray,val distinctShownOwners:Boolean){
  val allIds get()=all.map{it.id}
  fun has(tag:String)=all.any{it.has(tag)}
  fun owners(tag:String)=all.filter{it.type==AccessibilityWindowInfo.TYPE_APPLICATION&&it.title=="1037 isolated native owner: $tag"}.map{it.id}.distinct()
  fun json()=JSONObject().put("allNativeWindowIds",JSONArray(allIds)).put("nativeWindows",JSONArray(all.map{it.json()})).put("capturedProductWindows",localOwners).put("distinctAttachedShownNativeOwners",distinctShownOwners)
 }
 /** Match actual window titles, not descendant windowId or the accessibility of covered roots. */
 private fun windows():Windows {
  val ui=D14UiFixture.instrumentation.uiAutomation;ui.clearCache()
  val handles=ui.windows.map{window->
   val root=window.root
   val tags=mutableMapOf<String,MutableList<Int>>()
   fun visit(node:AccessibilityNodeInfo){
    val tag=node.viewIdResourceName?.substringAfterLast('/')
    if(tag in listOf(dialogTag,alertTag,inputTag))tags.getOrPut(checkNotNull(tag)){mutableListOf()}.add(node.windowId)
    for(i in 0 until node.childCount)node.getChild(i)?.let(::visit)
   }
   if(root?.packageName?.toString()==C01Fixture.context.packageName)visit(root)
   val bounds=Rect();window.getBoundsInScreen(bounds)
   NativeWindow(window.id,root?.windowId,window.layer,window.type,window.title?.toString(),window.isActive,window.isFocused,root?.packageName?.toString(),bounds.toShortString(),tags)
  }
  val local=JSONArray();var distinctShown=false;var captured:Map<String,Window> = emptyMap()
  D14UiFixture.instrumentation.runOnMainSync{
   captured=contentWindows.toMap()
   for((tag,window)in contentWindows){val decor=window.decorView
    local.put(JSONObject().put("tag",tag).put("title",window.attributes.title).put("windowIdentity",System.identityHashCode(window)).put("decorIdentity",System.identityHashCode(decor)).put("decorWindowToken",decor.windowToken?.toString()?:JSONObject.NULL).put("decorWindowId",decor.windowId?.toString()?:JSONObject.NULL).put("attached",decor.isAttachedToWindow).put("shown",decor.isShown).put("nativeLayoutType",window.attributes.type))
   }
   val dialog=contentWindows[dialogTag];val alert=contentWindows[alertTag]
   if(dialog!=null&&alert!=null){val d=dialog.decorView;val a=alert.decorView
    distinctShown=dialog!==alert&&d!==a&&d.isAttachedToWindow&&a.isAttachedToWindow&&d.isShown&&a.isShown&&d.windowToken!=null&&a.windowToken!=null&&d.windowToken!=a.windowToken&&d.windowId!=a.windowId
   }
  }
  return Windows(handles,captured,local,distinctShown)
 }
 /** Accessibility omits covered modals; retain both actual decor references to prove removal. */
 private fun priorOwnersDetached(prior:Windows):Boolean {
  var detached=false
  D14UiFixture.instrumentation.runOnMainSync{
   detached=prior.productOwners.size==2&&prior.productOwners.values.all{window->val decor=window.decorView
    !decor.isAttachedToWindow&&!decor.isShown&&decor.windowToken==null
   }
  }
  return detached
 }
 private fun awaitPrivateWindows(stage:String):Windows {
  var latest=windows();var previous:Pair<List<Window>,List<Int>>?=null;var stable=0
  try{
   D14UiFixture.waitUntil("two separate native privacy windows settled: $stage",35){
    latest=windows()
    val alert=latest.owners(alertTag)
    val top=latest.all.singleOrNull{it.id==alert.singleOrNull()}
    val signature=latest.productOwners.toSortedMap().values.toList() to alert
    // Android exposes the top modal to accessibility; two real Window/decor/token owners prove both.
    stable=if(latest.productOwners.keys==setOf(dialogTag,alertTag)&&latest.distinctShownOwners&&alert.size==1&&top?.active==true&&top.focused&&top.has(alertTag)&&signature==previous)stable+1 else 0
    previous=signature;stable>=4
   }
  }catch(failure:AssertionError){D14UiFixture.screenshot("1037-component-private-windows-$stage-failure");throw failure}
  finally{C01Fixture.safe("1037-component-private-windows-$stage-native.json",latest.json())}
  return latest
 }

 @Test fun privacyGateRemovesBothNativeWindowsAndRestoresThemWithoutLosingInput(){
  Home1037Ui.prepare();val marker="1037 私密窗口组件本机输入 ${UUID.randomUUID()}"
  D14UiFixture.launch().use{s->
   s.onActivity{activity->activity.setContent{
    var visible by remember{mutableStateOf(true)};var opened by remember{mutableStateOf(false)}
    var value by remember{mutableStateOf("")}
    DiaryTheme{Surface(Modifier.fillMaxSize(),color=DiaryCanvas){Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().semantics{testTagsAsResourceId=true}){
     Text("隐私窗口组件隔离演示 · 不含私人数据",modifier=Modifier.fillMaxWidth().padding(12.dp).testTag("private-component-label"),style=MaterialTheme.typography.labelMedium,color=DiarySecondary)
     Box(Modifier.weight(1f).fillMaxWidth()){
      Column(if(visible)Modifier.fillMaxSize().padding(24.dp)else Modifier.fillMaxSize().padding(24.dp).clearAndSetSemantics{},verticalArrangement=Arrangement.spacedBy(16.dp)){
       OutlinedTextField(value,{value=it},label={Text("隔离组件输入")},modifier=Modifier.fillMaxWidth().testTag("private-component-input"))
       Button(onClick={opened=true},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("private-component-open")){Text("打开测试窗口")}
      }
      if(!visible)Surface(Modifier.fillMaxSize().testTag("private-component-gate"),color=DiaryCanvas){Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
       Text("组件已锁定 · 不显示输入或私密窗口",style=MaterialTheme.typography.titleMedium)
       Button(onClick={visible=true},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("private-component-restore")){Text("在测试宿主恢复显示")}
      }}
     }
     CompositionLocalProvider(LocalPrivateUiVisible provides visible){
      if(opened){
       PrivateDialog(onDismissRequest={},properties=DialogProperties(usePlatformDefaultWidth=false)){
        CaptureNativeOwner(dialogTag)
        Surface(Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().padding(24.dp).semantics{testTagsAsResourceId=true}.testTag("private-component-dialog"),verticalArrangement=Arrangement.spacedBy(12.dp)){
         Text("隔离组件 · Dialog",style=MaterialTheme.typography.titleMedium)
         Text("此处仅有合成测试内容，没有私人日记。")
        }}
       }
       PrivateAlertDialog(onDismissRequest={},modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("private-component-alert-dialog"),title={CaptureNativeOwner(alertTag);Text("隔离组件 · AlertDialog")},text={Text("锁定应同时移除两个原生窗口，输入组件继续保留。")},confirmButton={TextButton(onClick={visible=false},modifier=Modifier.heightIn(min=48.dp).testTag("private-component-lock")){Text("锁定组件")}},dismissButton={TextButton(onClick={opened=false},modifier=Modifier.heightIn(min=48.dp).testTag("private-component-dismiss")){Text("收起测试窗口")}})
      }
     }
    }}}
   }}
   D14UiFixture.waitUntil("1037 labelled privacy component host ready",30){Home1037Ui.fresh("private-component-input")!=null}
   D14UiFixture.text("private-component-input",marker);Home1037Ui.hideIme(s)
   assertTrue(D14UiFixture.visibleText("private-component-input").contains(marker))
   Home1037Ui.tap("private-component-open")
   val initial=awaitPrivateWindows("initial")
   val initialIds=(initial.owners(dialogTag)+initial.owners(alertTag)).distinct()
   assertEquals("Dialog and AlertDialog occupy two actual native windows",2,initial.productOwners.size)
   assertTrue("both native windows have distinct attached/shown decor tokens",initial.distinctShownOwners)
   Home1037Ui.shot("component-private-windows-visible","private-component-alert-dialog")
   Home1037Ui.tap("private-component-lock")
   D14UiFixture.waitUntil("gate detaches both prior native decors and removes their accessible handles",30){val current=windows();priorOwnersDetached(initial)&&!current.has(dialogTag)&&!current.has(alertTag)&&current.localOwners.length()==0&&initialIds.none{it in current.allIds}&&Home1037Ui.fresh("private-component-gate")!=null}
   val gated=windows();assertFalse("private input is removed from accessibility while gated",gated.has(inputTag))
   C01Fixture.safe("1037-component-private-windows-gated-native.json",gated.json().put("bothPriorNativeDecorsDetached",priorOwnersDetached(initial)))
   Home1037Ui.shot("component-private-windows-hidden","private-component-gate")
   Home1037Ui.tap("private-component-restore")
   val restored=awaitPrivateWindows("restored")
   val restoredIds=(restored.owners(dialogTag)+restored.owners(alertTag)).distinct()
   assertEquals("restoring recreates two separate actual product windows",2,restored.productOwners.size)
   assertTrue("restored windows have distinct attached/shown native tokens",restored.distinctShownOwners)
   Home1037Ui.shot("component-private-windows-restored","private-component-alert-dialog")
   Home1037Ui.tap("private-component-dismiss")
   D14UiFixture.waitUntil("both native windows detached to persistent input",30){val current=windows();priorOwnersDetached(restored)&&!current.has(dialogTag)&&!current.has(alertTag)&&current.localOwners.length()==0&&restoredIds.none{it in current.allIds}&&Home1037Ui.fresh("private-component-input")!=null}
   assertTrue("existing input remains composed through hide/restore",D14UiFixture.visibleText("private-component-input").contains(marker))
   C01Fixture.safe("1037-component-private-windows.json",JSONObject().put("componentOnly",true).put("actualProductWrappers",true).put("initialNativeProductWindowCount",initial.productOwners.size).put("restoredNativeProductWindowCount",restored.productOwners.size).put("initialAccessibleNativeWindowIds",JSONArray(initialIds)).put("restoredAccessibleNativeWindowIds",JSONArray(restoredIds)).put("allWindowsRemovedWhileLocked",priorOwnersDetached(initial)).put("bothWindowsRestored",restored.distinctShownOwners).put("restoredWindowsDetachedOnDismiss",priorOwnersDetached(restored)).put("inputPreserved",true).put("authIntegrationVerified",false).put("fontScale",C01Fixture.context.resources.configuration.fontScale))
  }
 }
}
