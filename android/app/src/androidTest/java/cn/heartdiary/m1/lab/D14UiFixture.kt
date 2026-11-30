package cn.heartdiary.m1.lab
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import org.json.JSONObject
import org.junit.Assert.*
internal object D14UiFixture {
 private var activeRepository:DiaryScreenModel?=null
 private val recordedWindows=mutableSetOf<String>()
 val instrumentation get()=InstrumentationRegistry.getInstrumentation()
 private fun appRoots():List<AccessibilityNodeInfo>{val u=instrumentation.uiAutomation;val info=u.serviceInfo;if((info.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS)==0){info.flags=info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;u.serviceInfo=info};val active=u.rootInActiveWindow;val roots=u.windows.sortedByDescending{it.layer}.mapNotNull{it.root}.filter{it.packageName?.toString()==C01Fixture.context.packageName};val anchors=setOf("album-viewer","nav-pending","entry-refresh","stories-filters-close","stories-list","entry-detail","hide-keyboard","account-menu","entry-editor","password","nav-stories","viewer-close","conflict-review","review-dialog","device-confirm-dialog","device-reconfirm","change-confirm","pending-changes-list","device-binding-admin","app-lock-settings","app-lock-gate","device-access-screen");fun hasAppContent(n:AccessibilityNodeInfo):Boolean{if(n.viewIdResourceName?.substringAfterLast('/') in anchors||n.viewIdResourceName?.substringAfterLast('/')?.endsWith("-dialog")==true)return true;for(i in 0 until n.childCount)if(n.getChild(i)?.let(::hasAppContent)==true)return true;return false};val chosen=roots.firstOrNull(::hasAppContent)?.let{listOf(it)}?:listOfNotNull(active).filter{it.packageName?.toString()==C01Fixture.context.packageName};if(active?.packageName?.toString()!=C01Fixture.context.packageName){val key="${active?.packageName}->${chosen.map{it.windowId}}";if(recordedWindows.add(key))println("D14_OWNED_WINDOW_SELECTION "+JSONObject().put("activePackage",active?.packageName).put("ownedWindows",chosen.size).put("instrumentationScopedOnly",true))};return chosen}
 fun find(id:String):AccessibilityNodeInfo? {fun walk(n:AccessibilityNodeInfo):AccessibilityNodeInfo?{if(n.viewIdResourceName==id||n.viewIdResourceName?.endsWith("/$id")==true)return n;for(i in 0 until n.childCount){val x=n.getChild(i)?:continue;walk(x)?.let{return it}};return null};for(root in appRoots())walk(root)?.let{return it};return null}
 fun waitUntil(message:String,seconds:Int=20,check:()->Boolean){val until=System.nanoTime()+seconds*1_000_000_000L;while(!check()){assertTrue(message,System.nanoTime()<until);Thread.sleep(100)}}
 fun storyFilter(value:String){text("story-filter",value)}
 fun visibleText(id:String):String {
  fun collect(n:AccessibilityNodeInfo):String {
   val parts=mutableListOf<String>()
   n.text?.toString()?.let{parts.add(it)}
   n.contentDescription?.toString()?.let{parts.add(it)}
   for(i in 0 until n.childCount)n.getChild(i)?.let{parts.add(collect(it))}
   return parts.joinToString(" ")
  }
  return collect(node(id))
 }
 private fun reveal(id:String){
  if(find(id)!=null)return
  // 1035 moved logout to the scrollable Our page; there is no global menu.
  if(id=="logout"&&find("ours-screen")!=null)return
  if(id in listOf("entry-history","entry-delete")&&find("detail-actions")!=null){click("detail-actions");return}
  if(id.startsWith("nav-")||id in listOf("logout","entry-history","entry-delete")){
   find("hide-keyboard")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   waitUntil("ordinary menu or requested item available"){find(id)!=null||find("account-menu")!=null};if(find(id)==null)click("account-menu")
  }
  if(id=="story-filter"&&find(id)==null){find("story-search")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)}
  if(id.startsWith("editor-")&&id!="editor-text"&&!id.startsWith("editor-photo-")){
   instrumentation.waitForIdleSync()
   val toggle=node("metadata-toggle");when(toggle.stateDescription?.toString()){"已收起"->click("metadata-toggle");"已展开"->Unit;else->error("METADATA_EXPANSION_STATE_MISSING")}
  }
  if(id.startsWith("photo-up-")||id.startsWith("photo-down-")||id.startsWith("photo-remove-")){
   instrumentation.waitForIdleSync()
   val toggle=node("photo-order-toggle");when(toggle.stateDescription?.toString()){"已收起"->click("photo-order-toggle");"已展开"->Unit;else->error("PHOTO_ORDER_EXPANSION_STATE_MISSING")}
  }
 }
 fun node(id:String):AccessibilityNodeInfo {reveal(id);var found:AccessibilityNodeInfo?=null;var attempt=0;fun scroll(n:AccessibilityNodeInfo,direction:Int):Boolean{if(n.isScrollable&&n.performAction(direction))return true;for(i in 0 until n.childCount){val c=n.getChild(i)?:continue;if(scroll(c,direction))return true};return false};waitUntil("actual UI node missing: $id"){val n=find(id);if(n!=null){found=n;true}else{val direction=if((attempt++/12)%2==0)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;val page=listOf("conflict-review","review-dialog","entry-editor","entry-detail","stories-list","drafts-list","trash-screen","conflicts-screen","history-screen").firstNotNullOfOrNull{find(it)};if(page!=null)scroll(page,direction)else appRoots().any{scroll(it,direction)};false}};return checkNotNull(found)}
 fun click(id:String){try{node(id).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);waitUntil("actual visible UI click refused: $id"){var n:AccessibilityNodeInfo?=find(id);var accepted=false;while(n!=null&&!accepted){accepted=n.performAction(AccessibilityNodeInfo.ACTION_CLICK);n=n.parent};accepted}}catch(e:AssertionError){val n=find(id);val p=activeRepository?.state?.value;val j=JSONObject().put("requestedClick",id).put("enabled",n?.isEnabled).put("visible",n?.isVisibleToUser).put("pageEntry",p?.id).put("pagePhase",p?.phase).put("busy",p?.busy).put("formPending",p?.formPending).put("sourceCurrent",p?.editor?.sourceCurrent).put("pendingSelection",p?.editor?.pendingSelection).put("operationState",p?.editor?.operation?.state).put("verifiedPhotos",p?.editor?.photos?.count{it.verified}).put("revision",p?.editor?.row?.localRevision).put("engineRevision",activeRepository?.engine?.state?.value?.stamp?.draftRevision).put("pageCurrent",p?.stamp?.let{activeRepository?.current(it)});C01Fixture.safe("d14-ui-failure.json",j);println("D14_UI_CLICK_DIAGNOSTIC "+j);screenshot("failure");throw e}}
 fun text(id:String,value:String){val args=Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}
  try{val first=node(id);first.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);first.performAction(AccessibilityNodeInfo.ACTION_CLICK);waitUntil("actual text action refused after visible focus and fresh-node retry: $id"){val n=find(id);n!=null&&n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)}}catch(e:AssertionError){val n=find(id);val page=activeRepository?.state?.value;val d=page?.editor;val j=JSONObject().put("requestedNode",id).put("activeWindowPackage",instrumentation.uiAutomation.rootInActiveWindow?.packageName).put("enabled",n?.isEnabled).put("editable",n?.isEditable).put("visible",n?.isVisibleToUser).put("class",n?.className).put("actions",n?.actionList?.map{it.id}.toString()).put("pageEntry",page?.id).put("pagePhase",page?.phase).put("sourceCurrent",d?.sourceCurrent).put("rowSourceDevice",d?.row?.sourceDeviceId).put("pageDevice",page?.stamp?.scope?.deviceId).put("rowSourceEpoch",d?.row?.sourceEpoch).put("pageEpoch",page?.stamp?.scope?.datasetEpoch).put("revision",d?.row?.localRevision).put("remoteRevision",d?.row?.remoteRevision).put("remoteOrderRevision",d?.row?.remoteOrderRevision).put("formPending",page?.formPending);C01Fixture.safe("d14-ui-failure.json",j);println("D14_UI_TEXT_DIAGNOSTIC "+j.toString());screenshot("failure");throw e}
 }
 fun screenshot(name:String){instrumentation.waitForIdleSync();Thread.sleep(200);val bitmap=checkNotNull(instrumentation.uiAutomation.takeScreenshot());C01Fixture.file("d14-screen-$name.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()}
 fun navigator(s:ActivityScenario<MainActivity>):DiaryScreenModel {var repo:DiaryScreenModel?=null;waitUntil("activity real navigator not ready"){s.onActivity{repo=it.navigator};repo?.state?.value?.stamp!=null};activeRepository=repo;return repo!!}
 fun launch()=ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java))
 suspend fun nineRemote(e:LabEngine):String {val f=C01Fixture.file("d14-remote-nine-private.json");val a=e.db.sessions().account("peng")!!;if(f.exists()){val id=JSONObject(f.readText()).getString("id");if(e.api.call("GET","/api/v2/entries/$id",e.sessions.token(a)).status==200)return id};val id=D13Fixture.copyNine(e,"synthetic D14 nine viewer and editor");val op=e.freezeSubmission(e.state.value.stamp!!);assertTrue(e.reconcile(op));f.writeText(JSONObject().put("id",id).toString());return id}
 suspend fun remote(e:LabEngine,text:String):String {val a=e.db.sessions().account(e.state.value.accountKey!!)!!;val id=java.util.UUID.randomUUID().toString();val wire=JSONObject().put("apiVersion",2).put("operationId",java.util.UUID.randomUUID()).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",D13Fixture.fields(text).put("entryId",id).put("photos",org.json.JSONArray()).put("expectedOrderRevision",0));assertEquals(200,e.api.call("PUT","/api/v2/entries/$id",e.sessions.token(a),wire.toString()).status);return id}
}
