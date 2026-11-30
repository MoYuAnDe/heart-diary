package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Real App routes on the retained synthetic AVD. Only newly identified 1033 content is edited. */
class PhoneFeedback1033UiTest {
 private var scenario:ActivityScenario<MainActivity>?=null
 private var traceName="phone"
 private var traceStarted=System.nanoTime()
 private var traceSteps=org.json.JSONArray()
 private fun trace(name:String){traceName=name;traceStarted=System.nanoTime();traceSteps=org.json.JSONArray()}
 private fun mark(step:String,r:DiaryScreenModel){
  val page=r.state.value
  traceSteps.put(JSONObject().put("step",step).put("elapsedMs",(System.nanoTime()-traceStarted)/1_000_000).put("screen",page.screen.name).put("phase",page.phase).put("busy",page.busy).put("current",page.stamp?.let(r::current)?:false).put("nonce",page.stamp?.nonce?:JSONObject.NULL))
  C01Fixture.safe("1033-phone-$traceName-steps.json",JSONObject().put("steps",traceSteps))
 }
 private fun ready(r:DiaryScreenModel,screen:Screen){
  mark("ready-begin-$screen",r)
  try{D14UiFixture.waitUntil("1033 actual $screen ready",45){r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy&&r.state.value.stamp?.let(r::current)==true}}finally{mark("ready-observed-$screen",r)}
 }
 private fun nav(r:DiaryScreenModel,tag:String,to:Screen){
  mark("nav-begin-$tag-$to",r);var returned=false;val navigationStarted=System.nanoTime();val old=r.state.value.stamp?.nonce
  try{
   if(tag=="ours-drafts"){
    assertEquals(Screen.DRAFTS,to);val active=checkNotNull(scenario)
    D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    var previous:Rect?=null;var stable=0
    D14UiFixture.waitUntil("1033 ours-drafts physical target visible above navigation and settled",25){
     val node=Polish30Ui.fresh(tag);val bounds=Rect();node?.getBoundsInScreen(bounds)
     val viewport=Rect();Polish30Ui.fresh("ours-screen")?.getBoundsInScreen(viewport)
     active.onActivity{a->val screen=a.windowManager.currentWindowMetrics.bounds;val insets=a.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime());viewport.intersect(Rect(screen.left+insets.left,screen.top+insets.top,screen.right-insets.right,screen.bottom-insets.bottom))}
     val navigation=Rect();Polish30Ui.fresh("nav-ours")?.getBoundsInScreen(navigation);if(!navigation.isEmpty)viewport.bottom=minOf(viewport.bottom,navigation.top)
     stable=if(node?.isEnabled==true&&node.isVisibleToUser&&!bounds.isEmpty&&viewport.contains(bounds)&&bounds==previous)stable+1 else 0;previous=Rect(bounds);stable>=3
    }
    D14PhysicalInput.tap(active,tag)
   }else tap(tag)
   mark("nav-action-delivered-$tag-$to",r)
   D14UiFixture.waitUntil("actual route $to",90){r.state.value.stamp?.nonce!=old&&r.state.value.screen==to&&r.state.value.phase!="LOADING"}
   mark("nav-rendered-$tag-$to",r);ready(r,to)
   val root=when(to){Screen.HOME->"home-screen";Screen.STORIES->"stories-list";Screen.EDITOR->"metadata-toggle";Screen.DETAIL->"entry-detail";Screen.OURS->"ours-screen";Screen.DRAFTS->"drafts-list";else->null}
   if(root!=null)D14UiFixture.waitUntil("1033 actual $to UI rendered",30){Polish30Ui.fresh(root)!=null}
   returned=true
  }finally{
   val page=r.state.value;var same:Boolean?=null;var actual:DiaryPage?=null;var liveIdentity:Int?=null;var actualCurrent:Boolean?=null
   scenario?.onActivity{a->same=a.navigator===r;actual=a.navigator?.state?.value;liveIdentity=a.navigator?.let(System::identityHashCode);actualCurrent=a.navigator?.let{live->live.state.value.stamp?.let(live::current)}}
   C01Fixture.safe("1033-phone-$traceName-nav-$tag-$to-${System.nanoTime()}.json",JSONObject().put("tag",tag).put("expectedScreen",to.name).put("expectedPhase","READY").put("expectedCurrent",true).put("elapsedMs",(System.nanoTime()-traceStarted)/1_000_000).put("navigationElapsedMs",(System.nanoTime()-navigationStarted)/1_000_000).put("routeTimeoutSeconds",90).put("readyTimeoutSeconds",45).put("returned",returned).put("observedScreen",page.screen.name).put("observedPhase",page.phase).put("observedBusy",page.busy).put("observedCurrent",page.stamp?.let(r::current)?:false).put("observedNonce",page.stamp?.nonce?:JSONObject.NULL).put("capturedRepositoryIdentity",System.identityHashCode(r)).put("activityNavigatorSameRepository",same?:JSONObject.NULL).put("activityNavigatorIdentity",liveIdentity?:JSONObject.NULL).put("activityScreen",actual?.screen?.name?:JSONObject.NULL).put("activityPhase",actual?.phase?:JSONObject.NULL).put("activityCurrent",actualCurrent?:JSONObject.NULL).put("activityNonce",actual?.stamp?.nonce?:JSONObject.NULL))
   if(tag=="ours-drafts"||!returned)shot("nav-finally-$tag-$to-${System.nanoTime()}")
  }
 }
 private fun tap(tag:String){
  try{
   val item=Regex("^(editor-date)-(century|decade|year)-([0-9]+)$").matchEntire(tag)
   if(item!=null){
    val owner=item.groupValues[1];val kind=item.groupValues[2];val number=item.groupValues[3].toInt()
    val expected=when(kind){"century"->"century";"decade"->"decade";else->"year"}
    D14UiFixture.waitUntil("1033 real $kind grid item revealed before editor-prefixed lookup",30){
     val target=Polish30Ui.fresh(tag)
     if(target?.isVisibleToUser==true)true else{
      val grid=Polish30Ui.fresh("$owner-year-list")
      if(grid!=null&&Polish30Ui.fresh("$owner-stage-$expected")!=null){
       val values=Polish27Ui.walk(grid){it.isVisibleToUser}.mapNotNull{it.viewIdResourceName?.substringAfterLast('/')?.takeIf{v->v.startsWith("$owner-$kind-")}?.removePrefix("$owner-$kind-")?.toIntOrNull()}
       val direction=if(values.minOrNull()?.let{number<it}==true)AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
       grid.performAction(direction)
      };false
     }
    }
   }
   Polish30Ui.tap(tag)
   val next=when{
    tag=="editor-date"->"day"
    tag=="editor-date-pick-year"||tag.startsWith("editor-date-decade-")->"year"
    tag=="editor-date-year-ranges"->"century"
    tag.startsWith("editor-date-century-")->"decade"
    item?.groupValues?.get(2)=="year"->"month"
    tag.startsWith("editor-date-month-")->"day"
    else->null
   }
   if(next!=null)D14UiFixture.waitUntil("1033 actual editor date $next stage rendered",25){Polish30Ui.fresh("editor-date-dialog")?.isVisibleToUser==true&&Polish30Ui.fresh("editor-date-stage-$next")?.isVisibleToUser==true}
   val dismissed=when{
    tag=="editor-date-cancel"->"editor-date-dialog"
    tag=="delete-local-cancel"->"delete-local-dialog"
    tag=="stories-filters-close"||tag=="stories-clear-filters"->"stories-filter-panel"
    tag.startsWith("album-caption-close-")->"album-caption-dialog-${tag.removePrefix("album-caption-close-")}"
    tag=="month-all"->"month-all"
    else->null
   }
   if(dismissed!=null){var absent=0;D14UiFixture.waitUntil("1033 actual $dismissed dismissed",25){absent=if(Polish30Ui.fresh(dismissed)==null)absent+1 else 0;absent>=3}}
  }catch(t:Throwable){runCatching{shot("tap-failure-$tag-${System.nanoTime()}")};throw t}
 }
 private fun shot(name:String)=D14UiFixture.screenshot("1033-phone-$name")
 private fun reveal(tag:String){D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.waitUntil("1033 visible $tag"){Polish30Ui.fresh(tag)?.isVisibleToUser==true}}
 private suspend fun unreadCount(r:DiaryScreenModel):Int {
  val p=r.state.value.stamp!!;val reply=r.engine.api.call("GET","/api/v2/notifications?scope=unread",r.engine.pageSession(p.scope).token)
  assertEquals(reply.body.toString(),200,reply.status);return reply.body.getInt("unreadCount")
 }
 private fun bell(r:DiaryScreenModel,count:Int){
  D14UiFixture.waitUntil("1033 current shared unread total",45){val p=r.state.value.stamp!!;r.notifications.unread.value.phase=="READY"&&r.notifications.unread.value.visibleCount(r.notifications.unreadOwner(p))==count}
  val expected=if(count>0)"通知，$count 条未读"else"通知"
  // Material Badge can expose the description on a non-clickable child of its
  // tagged IconButton. Check the actual action subtree, not only its parent.
  var observed:List<String> = emptyList()
  try{D14UiFixture.waitUntil("1033 accessible bell publishes actual count"){
   val button=Polish30Ui.fresh("top-notifications")
   observed=Polish27Ui.walk(button){it.isVisibleToUser}.mapNotNull{it.contentDescription?.toString()}.filter{it.isNotBlank()}
   button?.isClickable==true&&button.isEnabled&&expected in observed
  }}finally{C01Fixture.safe("1033-phone-$traceName-bell-${System.nanoTime()}.json",JSONObject().put("expectedCount",count).put("expectedAccessibleName",expected).put("observedAccessibleNames",org.json.JSONArray(observed)))}
 }

 @Test fun realNavigationSearchFiltersAndRemovedMonthlyEntry():Unit=runBlocking {
  trace("navigation")
  D14UiFixture.launch().use{s->scenario=s
   val r=Polish30Ui.peng(s);ready(r,Screen.HOME)
   val count=unreadCount(r);bell(r,count);shot("home-bell")
   nav(r,"nav-stories",Screen.STORIES)
   if(r.state.value.searchOpen){tap("story-search-cancel");D14UiFixture.waitUntil("1033 restored search closed"){!r.state.value.searchOpen}}
   bell(r,count);shot("stories-bell")
   val keyword=r.state.value.rows.asSequence().mapNotNull{Regex("[\\p{L}\\p{N}]{2,8}").find(it.optString("text"))?.value}.first()
   tap("story-search");D14UiFixture.text("story-filter",keyword);FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("1033 real keyword accepted"){r.state.value.searchOpen&&r.state.value.filter==keyword}
   tap("stories-filters");val favorite=r.state.value.reading.favoritesOnly;tap("stories-favorites")
   D14UiFixture.waitUntil("1033 actual favorites condition changes without losing keyword"){r.state.value.reading.favoritesOnly!=favorite&&r.state.value.filter==keyword}
   tap("stories-month");tap("month-all")
   D14UiFixture.waitUntil("1033 actual month condition settles"){r.state.value.reading.month==null&&!r.state.value.reading.calendar}
   val latestReading=r.state.value.reading;tap("stories-filters-close")
   assertEquals(keyword,r.state.value.filter)
   D14UiFixture.text("story-filter","");FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("1033 clearing query keeps the search editor open"){r.state.value.searchOpen&&r.state.value.filter.isEmpty()}
   tap("story-search-cancel");D14UiFixture.waitUntil("1033 explicit search cancel closes editor"){!r.state.value.searchOpen}
   assertEquals("search cancel preserves latest explicit filters",latestReading,r.state.value.reading);shot("stories-search-keeps-filters")
   nav(r,"top-notifications",Screen.NOTIFICATIONS);shot("notifications")
   nav(r,"page-back",Screen.STORIES)
   nav(r,"nav-ours",Screen.OURS)
   assertNull(Polish30Ui.fresh("ours-monthly"));assertNull(Polish30Ui.fresh("ours-monthly_memories"))
   assertFalse("removed monthly feature is absent from ordinary OURS",D14UiFixture.visibleText("ours-screen").contains("月度回忆"));shot("ours-no-monthly")
   mark("navigation-assertions-finished",r)
   C01Fixture.safe("1033-phone-navigation-result.json",JSONObject().put("homeAndStoriesUnreadCount",count).put("searchClearStaysOpen",true).put("searchCancelKeepsLatestReading",true).put("notificationReturn",true).put("oursHasNoMonthlyEntry",true))
  }
 }

 @Test fun newDiaryDateCancelAndOnlyItsLocalDeletion():Unit=runBlocking {
  trace("draft-date-delete")
  D14UiFixture.launch().use{s->scenario=s
   val r=Polish30Ui.peng(s);val e=r.engine;ready(r,Screen.HOME)
   val originalDrafts=mutableMapOf<String,DraftRow>()
   for(id in e.db.drafts().ids("peng"))originalDrafts[id]=e.db.drafts().get("peng",id)!!
   nav(r,"home-write",Screen.EDITOR)
   val id=r.state.value.id!!;assertFalse("ordinary new action creates a fresh draft",id in originalDrafts)
   val initial=r.state.value.editor!!.fields
   val date=initial.getString("date");val time=initial.getString("time")
   assertNotNull(LocalDate.parse(date));assertTrue(time.matches(Regex("[0-9]{2}:[0-9]{2}")));assertNotNull(LocalTime.parse(time))
   val marker="1033 手机反馈合成草稿 ${UUID.randomUUID().toString().take(8)}"
   D14UiFixture.text("editor-text",marker);FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("1033 unique new diary body durably local",30){r.state.value.editor?.fields?.optString("text")==marker&&!r.state.value.formPending}
   tap("metadata-toggle");reveal("editor-date");shot("new-diary-date-time")
   tap("editor-date");tap("editor-date-pick-year");shot("date-years")
   tap("editor-date-year-ranges");tap("editor-date-century-1901");tap("editor-date-decade-1971");tap("editor-date-year-1978")
   assertNotNull(Polish30Ui.fresh("editor-date-stage-month"));shot("date-months")
   tap("editor-date-month-7");assertNotNull(Polish30Ui.fresh("editor-date-stage-day"));tap("editor-date-day-15");shot("date-day-picked")
   assertEquals("browsing and picking remain local to the date panel",date,r.state.value.editor!!.fields.getString("date"))
   tap("editor-date-cancel");assertNull(Polish30Ui.fresh("editor-date-dialog"))
   assertEquals(date,r.state.value.editor!!.fields.getString("date"));assertEquals(time,r.state.value.editor!!.fields.getString("time"));shot("date-cancel-keeps-original")
   nav(r,"page-back",Screen.HOME);nav(r,"nav-ours",Screen.OURS);nav(r,"ours-drafts",Screen.DRAFTS)
   val own=r.state.value.rows.single{it.optString("id")==id};assertEquals(marker,own.getString("text"))
   nav(r,"entry-row-$id",Screen.EDITOR)
   assertEquals(marker,r.state.value.editor!!.fields.getString("text"));assertEquals(date,r.state.value.editor!!.fields.getString("date"));assertEquals(time,r.state.value.editor!!.fields.getString("time"))
   nav(r,"page-back",Screen.DRAFTS)
   val delete="delete-local-diary-$id"
   // This existing AlertDialog does not export resource IDs in its separate window.
   // Match its actual title and button text within that same window instead.
   fun deleteWindow():AccessibilityNodeInfo? {
    val ui=D14UiFixture.instrumentation.uiAutomation;ui.clearCache()
    return ui.windows.sortedByDescending{it.layer}.mapNotNull{it.root}.firstOrNull{root->root.packageName?.toString()==C01Fixture.context.packageName&&Polish27Ui.walk(root){it.isVisibleToUser&&it.text?.toString()=="删除暂存？"}.isNotEmpty()}
   }
   fun deleteDialogAction(label:String){
    try{
     var target:AccessibilityNodeInfo?=null;var windowId=-1;var previous:String?=null;var stable=0;var bounds=Rect()
     D14UiFixture.waitUntil("1033 actual deletion eligibility dialog and $label button settled",45){
      val root=deleteWindow();val title=root?.let{Polish27Ui.walk(it){n->n.isVisibleToUser&&n.text?.toString()=="删除暂存？"}.firstOrNull()}
      var button=root?.let{Polish27Ui.walk(it){n->n.isVisibleToUser&&n.text?.toString()==label}.firstOrNull()}
      while(button!=null&&!button.isClickable)button=button.parent
      val rect=Rect();button?.getBoundsInScreen(rect);val titleRect=Rect();title?.getBoundsInScreen(titleRect)
      val key="${root?.windowId}:${titleRect.toShortString()}:${rect.toShortString()}"
      stable=if(root!=null&&title!=null&&button?.isVisibleToUser==true&&button.isEnabled&&button.windowId==root.windowId&&!rect.isEmpty&&!titleRect.isEmpty&&key==previous)stable+1 else 0
      previous=key;target=button;windowId=root?.windowId?:-1;bounds=Rect(rect);stable>=3
     }
     C01Fixture.safe("1033-phone-delete-dialog-$label.json",JSONObject().put("draftId",id).put("title","删除暂存？").put("button",label).put("windowId",windowId).put("bounds",bounds.toShortString()).put("locator","visible text in titled dialog window"))
     shot("local-delete-dialog-${if(label=="取消")"cancel"else"confirm"}-visible")
     assertTrue("real visible $label button accepts the ordinary accessibility click",checkNotNull(target).performAction(AccessibilityNodeInfo.ACTION_CLICK))
     var absent=0
     D14UiFixture.waitUntil("1033 clicked deletion dialog window $windowId actually closes",45){
      val ui=D14UiFixture.instrumentation.uiAutomation;ui.clearCache()
      absent=if(ui.windows.none{it.id==windowId}&&deleteWindow()==null)absent+1 else 0;absent>=3
     }
    }catch(t:Throwable){runCatching{shot("delete-dialog-action-failure-${if(label=="取消")"cancel"else"confirm"}-${System.nanoTime()}")};throw t}
   }
   val beforeDelete=e.db.drafts().get("peng",id)
   tap(delete);deleteDialogAction("取消");assertNotNull(e.db.drafts().get("peng",id));assertEquals("cancel preserves the complete local draft",beforeDelete,e.db.drafts().get("peng",id));assertTrue(r.state.value.rows.any{it.optString("id")==id});shot("local-delete-cancel")
   tap(delete);deleteDialogAction("删除暂存")
   D14UiFixture.waitUntil("1033 exact local draft disappears after confirmation",30){r.state.value.screen==Screen.DRAFTS&&r.state.value.phase=="READY"&&r.state.value.rows.none{it.optString("id")==id}&&deleteWindow()==null}
   assertNull(e.db.drafts().get("peng",id));shot("local-delete-confirmed")
   nav(r,"page-back",Screen.HOME);nav(r,"nav-ours",Screen.OURS);nav(r,"ours-drafts",Screen.DRAFTS)
   assertTrue("re-entered list does not resurrect deleted new draft",r.state.value.rows.none{it.optString("id")==id})
   assertNull(Polish30Ui.fresh("entry-row-$id"))
   for((existing,row)in originalDrafts)assertEquals("existing draft $existing remains unchanged",row,e.db.drafts().get("peng",existing))
   mark("draft-date-delete-assertions-finished",r)
   C01Fixture.safe("1033-phone-draft-result.json",JSONObject().put("id",id).put("marker",marker).put("defaultDate",date).put("defaultTime",time).put("dateCancelPreserved",true).put("onlyNewDraftDeleted",true).put("existingDraftsPreserved",originalDrafts.size))
  }
 }

 @Test fun newDiaryDefaultShanghaiDateAndTimeSaveAndReopen():Unit=runBlocking {
  trace("default-time-save")
  D14UiFixture.launch().use{s->scenario=s
   val r=Polish30Ui.peng(s);ready(r,Screen.HOME)
   val zone=java.time.ZoneId.of("Asia/Shanghai")
   val before=java.time.ZonedDateTime.now(zone).withSecond(0).withNano(0)
   nav(r,"home-write",Screen.EDITOR)
   val after=java.time.ZonedDateTime.now(zone).withSecond(0).withNano(0)
   val id=r.state.value.id!!;val initial=r.state.value.editor!!.fields
   val date=initial.getString("date");val time=initial.getString("time")
   assertTrue("new diary time uses HH:mm",time.matches(Regex("[0-9]{2}:[0-9]{2}")))
   val defaultMoment=java.time.LocalDateTime.of(LocalDate.parse(date),LocalTime.parse(time)).atZone(zone)
   assertTrue("default is the actual Shanghai minute at creation",!defaultMoment.isBefore(before)&&!defaultMoment.isAfter(after))
   val text="1033 默认上海日期时间保存往返 ${UUID.randomUUID()}"
   D14UiFixture.text("editor-text",text);FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("1033 default-time sample input persisted",30){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("text")==text&&Polish30Ui.fresh("submit")?.isEnabled==true}
   assertTrue(D14UiFixture.visibleText("metadata-summary").contains(time));shot("default-time-before-save")
   assertNull("fresh test sample has not submitted before ordinary save",r.state.value.editor!!.operation)
   tap("submit")
   D14UiFixture.waitUntil("1033 normal save freezes an operation for this new diary",30){r.state.value.editor?.operation?.draftId==id}
   val operation=r.state.value.editor!!.operation!!
   D14UiFixture.waitUntil("1033 same normal-save operation acknowledged",60){val current=r.state.value.editor;val pending=current?.operation;current!=null&&pending!=null&&pending.operationId==operation.operationId&&pending.state=="ACK"&&current.row.lastAckRevision==current.row.localRevision&&!r.state.value.busy}
   val p=r.state.value.stamp!!;val session=r.engine.pageSession(p.scope)
   val receipt=r.engine.api.call("GET","/api/v1/operations/${operation.operationId}",session.token)
   assertEquals(receipt.body.toString(),200,receipt.status);assertEquals(200,receipt.body.getInt("status"));assertEquals(id,receipt.body.getJSONObject("result").getString("id"))
   val saved=r.engine.api.call("GET","/api/v2/entries/$id",session.token)
   assertEquals(saved.body.toString(),200,saved.status)
   assertEquals(text,saved.body.getString("text"));assertEquals(date,saved.body.getString("date"));assertEquals(time,saved.body.getString("time"));shot("default-time-save-ack")
   nav(r,"page-back",Screen.HOME);nav(r,"nav-stories",Screen.STORIES)
   tap("stories-filters");tap("stories-clear-filters")
   D14UiFixture.waitUntil("1033 own saved sample can be searched across all reading conditions"){r.state.value.reading==StoryReading()}
   if(!r.state.value.searchOpen)tap("story-search")
   D14UiFixture.text("story-filter",text);FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("1033 exact newly saved diary appears through ordinary story search",35){r.state.value.filter==text&&Polish30Ui.fresh("entry-row-$id")!=null}
   nav(r,"entry-row-$id",Screen.DETAIL)
   assertEquals(id,r.state.value.id);assertEquals(text,D14UiFixture.visibleText("detail-body"))
   val reopened=r.state.value.entry!!;assertEquals(date,reopened.getString("date"));assertEquals(time,reopened.getString("time"))
   assertTrue(D14UiFixture.visibleText("entry-detail").contains(time));shot("default-time-reopened-detail")
   mark("default-date-time-round-trip-finished",r)
   C01Fixture.safe("1033-phone-default-time-save-result.json",JSONObject().put("id",id).put("text",text).put("date",date).put("time",time).put("zone",zone.id).put("operationId",operation.operationId).put("sameOperationAck",true).put("serverDateAndTimeConfirmed",true).put("reopenedThroughStories",true))
  }
 }

 private suspend fun receiptCommands(r:DiaryScreenModel,id:String,done:Boolean=false):List<JSONObject> {
  val p=r.state.value.stamp!!
  val ledger=r.engine.readPageCache(p.scope,"notifications-ledger|${p.scope.datasetEpoch}|${p.scope.deviceId}")?.let(::JSONObject)?:return emptyList()
  return ledger.keys().asSequence().map{ledger.getJSONObject(it)}.filter{command->
   command.optString("path")=="/api/v2/read-receipts"&&(!done||command.optBoolean("done"))&&JSONObject(command.getString("envelope")).getJSONObject("payload").optJSONArray("items")?.let{items->(0 until items.length()).any{items.getJSONObject(it).optString("contentId")==id}}==true
  }.toList()
 }
 private suspend fun authorHasReceipt(r:DiaryScreenModel,id:String):Boolean {
  val p=r.state.value.stamp!!;val reply=r.engine.api.call("GET","/api/v2/read-receipts",r.engine.pageSession(p.scope).token)
  assertEquals(reply.body.toString(),200,reply.status);val rows=reply.body.getJSONArray("readReceipts")
  return(0 until rows.length()).any{rows.getJSONObject(it).optString("contentId")==id}
 }

 @Test fun todayNoteSummaryDoesNotReadButOpeningFullPeerNoteDoes():Unit=runBlocking {
  trace("today-note")
  D14UiFixture.launch().use{s->scenario=s
   Polish30Ui.peng(s)
   var r=Polish30Ui.login(s,"ping");ready(r,r.state.value.screen)
   val p=r.state.value.stamp!!;val session=r.engine.pageSession(p.scope)
   val list=r.engine.api.call("GET","/api/v2/small-notes",session.token);assertEquals(list.body.toString(),200,list.status)
   val today=list.body.getString("today");val suffix=UUID.randomUUID().toString()
   val id="note:ping:$suffix";val text="1033 手机反馈今日纸条 ${suffix.take(8)}：愿今天的小事，也值得我们一起记住。"
   // Exact existing NotesRepository command contract; only this fresh test ID is created.
   val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",JSONObject().put("noteId",id).put("content",text).put("stickerId",JSONObject.NULL).put("businessDate",today)).toString()
   val created=r.engine.api.call("PUT",notePath(id),session.token,envelope);assertEquals(created.body.toString(),200,created.status)
   val saved=r.engine.api.call("GET",notePath(id),session.token);assertEquals(saved.body.toString(),200,saved.status)
   assertEquals(id,saved.body.getString("id"));assertEquals(text,saved.body.getString("content"));assertFalse(authorHasReceipt(r,id))
   C01Fixture.safe("1033-phone-today-note-created.json",JSONObject().put("id",id).put("date",today).put("text",text).put("role","ping").put("freshCommandOnly",true))
   r=Polish30Ui.login(s,"peng")
   if(r.state.value.screen!=Screen.HOME)nav(r,"nav-home",Screen.HOME);ready(r,Screen.HOME)
   D14UiFixture.waitUntil("1033 newly saved peer note appears in actual Home summary",45){Polish30Ui.fresh("home-today-note")!=null&&D14UiFixture.visibleText("home-today-note").contains(text)}
   reveal("home-today-note");shot("today-note-summary")
   Thread.sleep(1300)
   assertTrue("Home excerpt never freezes or sends a content read command",receiptCommands(r,id).isEmpty())
   val unreadBeforeOpen=unreadCount(r)
   assertTrue("the new peer note creates a real unread notification",unreadBeforeOpen>0)
   bell(r,unreadBeforeOpen);shot("today-note-home-unread")
   nav(r,"nav-stories",Screen.STORIES);bell(r,unreadBeforeOpen);shot("today-note-stories-same-unread")
   nav(r,"nav-home",Screen.HOME)
   D14UiFixture.waitUntil("1033 peer note summary restored after Stories",30){Polish30Ui.fresh("home-today-note")!=null&&D14UiFixture.visibleText("home-today-note").contains(text)}
   assertTrue("Home and Stories summaries leave this note unread",receiptCommands(r,id).isEmpty())
   nav(r,"home-note-open",Screen.NOTE_EDITOR)
   assertEquals(id,r.notes.state.value.id);assertEquals(text,D14UiFixture.visibleText("note-full-text"));shot("today-note-full-text")
   D14UiFixture.waitUntil("1033 actual full peer content has an acknowledged read command",40){runBlocking{receiptCommands(r,id,done=true).isNotEmpty()}}
   nav(r,"page-back",Screen.HOME)
   val unreadAfterRead=unreadCount(r);bell(r,unreadAfterRead);shot("today-note-home-current-unread-after-read")
   nav(r,"home-notes-all",Screen.NOTES)
   assertTrue("view all opens original shared note history",r.state.value.rows.any{it.optString("id")==id});reveal("note-row-$id");shot("today-note-history")
   r=Polish30Ui.login(s,"ping")
   assertTrue("author GET proves the legitimate full-body receipt reached the service",authorHasReceipt(r,id))
   C01Fixture.safe("1033-phone-today-note-result.json",JSONObject().put("id",id).put("summarySentNoReadCommand",true).put("unreadBeforeOpen",unreadBeforeOpen).put("storiesMatchedHomeUnread",true).put("unreadAfterRead",unreadAfterRead).put("actualFullTextReadAcknowledged",true).put("authorReceiptConfirmed",true).put("existingNotesUntouched",true))
  }
 }

 @Test fun albumCaptionMarkerPopupAndPhotoReturnUseOnlyANewSyntheticRecord():Unit=runBlocking {
  trace("album")
  D14UiFixture.launch().use{s->scenario=s
   val r=Polish30Ui.peng(s);val e=r.engine;val p=r.state.value.stamp!!;val session=e.pageSession(p.scope)
   val sourceId="phone1032-3b2ca918-375b-4ca7-845f-40dbc0e0762c"
   val asset="phone1032-bd7a1328-9421-44d3-b0a8-cde4eee23aa8"
   val source=e.api.call("GET","/api/v2/entries/$sourceId",session.token)
   assertEquals("existing synthetic original is authorized before reuse: ${source.body}",200,source.status)
   val sourcePhotos=source.body.getJSONArray("photos")
   assertTrue("only the explicitly identified published synthetic asset is reused",(0 until sourcePhotos.length()).any{sourcePhotos.getJSONObject(it).optString("assetId")==asset})
   fun stablePhotoBounds(tag:String,thumbnail:Boolean=true):Rect {
    var previous:Rect?=null;var stable=0;var settled=Rect()
    D14UiFixture.waitUntil("1033 actual ${if(thumbnail)"decoded thumbnail"else"photo viewport"} visible and settled: $tag",45){
     val parent=Polish30Ui.fresh(tag)
     val image=if(thumbnail)Polish27Ui.walk(parent){it.isVisibleToUser&&it.viewIdResourceName?.substringAfterLast('/')=="thumbnail-ready-$asset"}.firstOrNull()else parent
     val bounds=Rect();image?.getBoundsInScreen(bounds)
     stable=if(parent?.isVisibleToUser==true&&image?.isVisibleToUser==true&&!bounds.isEmpty&&bounds==previous)stable+1 else 0
     previous=Rect(bounds);settled=Rect(bounds);stable>=3
    }
    return settled
   }
   val id="feedback1033-${UUID.randomUUID()}";val date=LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
   val caption="  1033 相册说明 ${UUID.randomUUID()}\n保留完整说明与空白：点击说明标记后阅读，照片网格继续留给照片。  "
   fun envelope(payload:JSONObject,revision:Long?=null)=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",revision?:JSONObject.NULL).put("payload",payload).toString()
   val fields=JSONObject().put("albumId",id).put("photoDate",date).put("datePrecision","day").put("caption",caption)
   val payload=JSONObject(fields.toString()).put("assetId",asset).put("originalFilename","1033-reused-synthetic-original.png").put("originalTakenAt",JSONObject.NULL)
   val created=e.api.call("PUT",albumPath(id),session.token,envelope(payload));assertEquals(created.body.toString(),200,created.status)
   val saved=e.api.call("GET",albumPath(id),session.token);assertEquals(saved.body.toString(),200,saved.status);assertEquals(caption,saved.body.getString("caption"));assertEquals(asset,saved.body.getString("assetId"));assertTrue("new record retains the authorized synthetic original",saved.body.getBoolean("hasOriginal"))
   nav(r,"nav-ours",Screen.OURS);nav(r,"ours-album",Screen.ALBUM)
   tap("album-refresh");D14UiFixture.waitUntil("1033 new album record loaded from ordinary refresh",40){!r.state.value.busy&&r.state.value.rows.any{it.optString("id")==id}}
   val hasMore=albumString(r.state.value.panel?:JSONObject(),"nextCursor")!=null
   if(hasMore){
    val beforeIds=r.state.value.rows.map{it.getString("id")};reveal("album-more")
    D14UiFixture.instrumentation.waitForIdleSync();val position=r.state.value.scroll;tap("album-more")
    D14UiFixture.waitUntil("1033 ordinary next album page appends",45){!r.state.value.busy&&r.state.value.rows.size>beforeIds.size}
    val ids=r.state.value.rows.map{it.getString("id")}
    assertTrue(ids.containsAll(beforeIds));assertEquals("pagination contains each photo once",ids.size,ids.distinct().size)
    assertEquals("appending a page preserves the list position",position,r.state.value.scroll);shot("album-more-preserves-position")
   }
   reveal("album-caption-$id");D14UiFixture.instrumentation.waitForIdleSync()
   val position=r.state.value.scroll;val ids=r.state.value.rows.map{it.getString("id")}
   val popupPhotoBounds=stablePhotoBounds("album-photo-$id")
   assertFalse("thumbnail row shows an explanation marker rather than caption body",D14UiFixture.visibleText("album-row-$id").contains("1033 相册说明"));shot("album-caption-marker")
   tap("album-caption-$id");assertEquals(Screen.ALBUM,r.state.value.screen)
   assertEquals(caption,D14UiFixture.visibleText("album-caption-text-$id"));shot("album-caption-full-text")
   tap("album-caption-close-$id");assertNull(Polish30Ui.fresh("album-caption-dialog-$id"))
   assertEquals(position,r.state.value.scroll);assertEquals(ids,r.state.value.rows.map{it.getString("id")})
   assertEquals("closing the explanation preserves the actual visible photo position",popupPhotoBounds,stablePhotoBounds("album-photo-$id"))
   reveal("album-photo-$id");D14UiFixture.instrumentation.waitForIdleSync();val detailPosition=r.state.value.scroll
   val listPhotoBounds=stablePhotoBounds("album-photo-$id")
   nav(r,"album-photo-$id",Screen.ALBUM_DETAIL);assertEquals(id,r.state.value.entry!!.getString("id"));assertEquals(caption,D14UiFixture.visibleText("album-detail-caption"))
   reveal("album-view-photo");val detailPhotoBounds=stablePhotoBounds("album-view-photo");shot("album-photo-detail")
   val detailNonce=r.state.value.stamp!!.nonce;val detailScroll=r.state.value.scroll
   tap("album-view-photo")
   D14UiFixture.waitUntil("1033 actual authorized album original loaded in its viewer",60){
    val viewer=r.album.viewer.value?.state?.value
    viewer?.phase=="ORIGINAL"&&viewer.photos[viewer.index].optString("id")==id&&Polish30Ui.fresh("album-viewer")?.isVisibleToUser==true&&Polish30Ui.fresh("album-viewer-phase")==null
   }
   // AndroidView's Compose tag is not an exported accessibility node. Measure
   // the rendered native view in the actual dialog window instead.
   var previousOriginalBounds:Rect?=null;var stableOriginal=0;var originalBounds=Rect()
   D14UiFixture.waitUntil("1033 native original canvas visibly laid out and settled",45){
    var observed:Rect?=null
    D14UiFixture.instrumentation.runOnMainSync{
     fun find(view:android.view.View){
      if(view is cn.heartdiary.m1.lab.media.OriginalViewer&&view.isShown&&view.width>0&&view.height>0){
       val bounds=Rect();if(view.getGlobalVisibleRect(bounds)&&!bounds.isEmpty)observed=bounds
      }
      if(view is android.view.ViewGroup)for(i in 0 until view.childCount)find(view.getChildAt(i))
     }
     android.view.inspector.WindowInspector.getGlobalWindowViews().forEach(::find)
    }
    stableOriginal=if(observed!=null&&observed==previousOriginalBounds)stableOriginal+1 else 0
    previousOriginalBounds=observed;originalBounds=observed?:Rect();stableOriginal>=3
   }
   assertNull("loaded original needs no permanent success label",Polish30Ui.fresh("album-viewer-phase"));shot("album-original-viewer")
   tap("album-viewer-close");var viewerAbsent=0
   D14UiFixture.waitUntil("1033 album viewer actually dismissed before returning",25){viewerAbsent=if(r.album.viewer.value==null&&Polish30Ui.fresh("album-viewer")==null)viewerAbsent+1 else 0;viewerAbsent>=3}
   ready(r,Screen.ALBUM_DETAIL);assertEquals(id,r.state.value.entry!!.getString("id"));assertEquals(detailNonce,r.state.value.stamp!!.nonce);assertEquals(detailScroll,r.state.value.scroll)
   assertEquals(caption,D14UiFixture.visibleText("album-detail-caption"));assertEquals("closing original retains the same visible detail photo",detailPhotoBounds,stablePhotoBounds("album-view-photo"));shot("album-original-closed-same-detail")
   nav(r,"page-back",Screen.ALBUM)
   D14UiFixture.waitUntil("1033 photo detail returns to exact list and position",30){r.state.value.scroll==detailPosition&&r.state.value.rows.map{it.getString("id")}==ids}
   assertEquals("returning from the photo preserves its actual visible list position",listPhotoBounds,stablePhotoBounds("album-photo-$id"))
   shot("album-photo-return")
   // Change only this test's own description, using the current expected revision each time.
   var revision=saved.body.getLong("revision")
   for(next in listOf("",caption)){
    val update=JSONObject(fields.toString()).put("caption",next)
    val reply=e.api.call("PATCH",albumPath(id),session.token,envelope(update,revision));assertEquals(reply.body.toString(),200,reply.status);revision++
    tap("album-refresh")
    D14UiFixture.waitUntil("1033 own caption refresh updates marker presence",40){!r.state.value.busy&&r.state.value.rows.firstOrNull{it.optString("id")==id}?.optString("caption")==next}
    D14UiFixture.waitUntil("1033 own caption marker recomposed"){(Polish30Ui.fresh("album-caption-$id")!=null)==next.isNotEmpty()}
    if(next.isEmpty())assertNull("blank caption has no marker",Polish30Ui.fresh("album-caption-$id"))else assertNotNull("restored own caption has a marker",D14UiFixture.node("album-caption-$id"))
   }
   val sourceAfter=e.api.call("GET","/api/v2/entries/$sourceId",session.token);assertEquals(200,sourceAfter.status)
   for(key in listOf("revision","text","date","photos"))assertEquals("reusing an asset keeps existing source $key",source.body.get(key).toString(),sourceAfter.body.get(key).toString())
   C01Fixture.safe("1033-phone-album-result.json",JSONObject().put("id",id).put("sourceEntry",sourceId).put("assetId",asset).put("caption",caption).put("publishedAssetReused",true).put("sourceUnchanged",true).put("popupPreservesPosition",true).put("popupPhotoBounds",popupPhotoBounds.toShortString()).put("listPhotoBounds",listPhotoBounds.toShortString()).put("detailPhotoBounds",detailPhotoBounds.toShortString()).put("originalViewportBounds",originalBounds.toShortString()).put("originalViewerPhase","ORIGINAL").put("originalClosedToSameDetail",true).put("detailPreservesRowsAndPosition",true).put("markerBlankAndRestored",true).put("readOnlyMoreExercised",hasMore))
  }
 }
}
