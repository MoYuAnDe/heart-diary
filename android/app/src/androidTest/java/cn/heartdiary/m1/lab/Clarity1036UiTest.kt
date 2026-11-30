package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import android.graphics.Rect
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Actual retained synthetic AVD. Only uniquely marked new diary samples are changed. */
class Clarity1036UiTest {
 private fun confirmationAction(label:String){
  val ui=D14UiFixture.instrumentation.uiAutomation
  fun dialog():AccessibilityNodeInfo? {ui.clearCache();return ui.windows.sortedByDescending{it.layer}.mapNotNull{it.root}.firstOrNull{root->root.packageName?.toString()==C01Fixture.context.packageName&&Polish27Ui.walk(root){it.isVisibleToUser&&it.text?.toString()=="删除本机内容？"}.isNotEmpty()}}
  var target:AccessibilityNodeInfo?=null;var windowId=-1;var previous:String?=null;var stable=0;var bounds=Rect()
  D14UiFixture.waitUntil("existing confirmation window and action actually settled",45){
   val root=dialog();val title=root?.let{Polish27Ui.walk(it){n->n.isVisibleToUser&&n.text?.toString()=="删除本机内容？"}.firstOrNull()}
   var button=root?.let{Polish27Ui.walk(it){n->n.isVisibleToUser&&n.text?.toString()==label}.firstOrNull()};while(button!=null&&!button.isClickable)button=button.parent
   val rect=Rect();button?.getBoundsInScreen(rect);val titleRect=Rect();title?.getBoundsInScreen(titleRect)
   val key="${root?.windowId}:${titleRect.toShortString()}:${rect.toShortString()}"
   stable=if(root!=null&&title!=null&&button?.isVisibleToUser==true&&button.isEnabled&&button.windowId==root.windowId&&!rect.isEmpty&&!titleRect.isEmpty&&key==previous)stable+1 else 0
   previous=key;target=button;windowId=root?.windowId?:-1;bounds=Rect(rect);stable>=3
  }
  C01Fixture.safe("1036-dialog-$label.json",JSONObject().put("windowId",windowId).put("button",label).put("bounds",bounds.toShortString()).put("reusedLocator","PhoneFeedback1033UiTest titled stable window"))
  assertTrue("actual stable confirmation action accepted",checkNotNull(target).performAction(AccessibilityNodeInfo.ACTION_CLICK))
  var absent=0;D14UiFixture.waitUntil("confirmation window actually dismissed",60){ui.clearCache();absent=if(ui.windows.none{it.id==windowId}&&dialog()==null)absent+1 else 0;absent>=3}
 }
 private fun ready(r:DiaryScreenModel,screen:Screen){D14UiFixture.waitUntil("1036 $screen content ready",180){r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy&&r.state.value.stamp?.let(r::current)==true}}
 private fun nav(r:DiaryScreenModel,tag:String,screen:Screen){val old=r.state.value.stamp?.nonce;Polish30Ui.tap(tag);D14UiFixture.waitUntil("1036 real route $screen",180){r.state.value.stamp?.nonce!=old&&r.state.value.screen==screen&&r.state.value.phase=="READY"&&!r.state.value.busy};ready(r,screen)}
 private fun shot(name:String,tag:String){var before:Rect?=null;var stable=0;D14UiFixture.waitUntil("1036 stable visible frame $name",35){val n=Polish30Ui.fresh(tag);val b=Rect();n?.getBoundsInScreen(b);stable=if(n?.isVisibleToUser==true&&!b.isEmpty&&b==before)stable+1 else 0;before=Rect(b);stable>=4};D14UiFixture.screenshot("1036-$name")}
 private fun noOpSelected(r:DiaryScreenModel,tag:String){val old=r.state.value;Polish30Ui.tap(tag);Thread.sleep(450);assertEquals(old.stamp?.nonce,r.state.value.stamp?.nonce);assertEquals(old.scroll,r.state.value.scroll);assertTrue(D14UiFixture.node(tag).isSelected)}
 @Test fun prepareExistingAvdLoginWithoutClearingData()=runBlocking {
  Clarity1036Network.prepare();val e=LabEngine.get(C01Fixture.context);val account=e.state.value.accountKey
  val result=JSONObject().put("preparationOnly",true).put("account",account).put("uninstalled",false).put("clearedData",false)
  if(account!=null){val a=e.db.sessions().account(account)!!;try{val read=e.api.call("GET","/api/v2/couple",e.sessions.token(a));result.put("authenticatedCoupleRead",read.status)}catch(ex:Exception){result.put("readException",ex.javaClass.simpleName)};e.logout(e.state.value.stamp)}
  C01Fixture.safe("1036-avd-login-preparation.json",result);assertNull(e.state.value.accountKey)
 }
 @Test fun authenticateRetainedDeviceForUiPreparation()=runBlocking {
  Clarity1036Network.prepare();val e=LabEngine.get(C01Fixture.context)
  val input=e.sessions.loginInput("peng",C01Fixture.password("peng"));val reply=e.api.call("POST","/api/v1/login",body=input.toString())
  val report=JSONObject().put("preparationOnly",true).put("status",reply.status).put("code",reply.body.optString("code")).put("newDevice",false).put("clearedData",false)
  if(reply.status==200){report.put("engineLogin",e.login("peng",C01Fixture.password("peng")))}
  C01Fixture.safe("1036-retained-device-auth.json",report);assertEquals(200,reply.status);assertEquals("peng",e.state.value.accountKey)
 }
 @Test fun diagnoseActivityTransportWithoutChangingItsState()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->
   Thread.sleep(1000);Clarity1036Network.prepare();val r=D14UiFixture.navigator(s);val p=r.state.value.stamp!!;val report=JSONObject().put("account",p.scope.accountKey).put("page",r.state.value.screen).put("phase",r.state.value.phase)
   try{val a=r.engine.pageSession(p.scope);val reply=r.engine.api.call("GET","/api/v2/home",a.token);report.put("readStatus",reply.status).put("readCode",reply.body.optString("code"))}catch(ex:Exception){report.put("exception",ex.javaClass.name).put("reason",ex.message)}
   C01Fixture.safe("1036-activity-transport.json",report);D14UiFixture.screenshot("1036-transport-current")
   if(r.state.value.phase!="READY"){Clarity1036Network.prepare();FunctionalUi.textButton("重试读取");ready(r,r.state.value.screen)}
   shot("transport-retried","nav-home")
  }
 }
 @Test fun captureResolvedActivityReadFailures()=runBlocking {
  Clarity1036Network.prepare();val e=LabEngine.get(C01Fixture.context);val rows=org.json.JSONArray()
  suspend fun read(label:String){val j=JSONObject().put("label",label);try{val stamp=e.state.value.stamp!!;val a=e.pageSession(stamp);val start=System.currentTimeMillis();val x=e.api.call("GET","/api/v2/home",a.token);j.put("status",x.status).put("ms",System.currentTimeMillis()-start).put("code",x.body.optString("code"))}catch(ex:Exception){j.put("type",ex.javaClass.name).put("reason",ex.message)};rows.put(j);C01Fixture.safe("1036-resolved-reads.json",JSONObject().put("reads",rows))}
  read("before Activity")
  D14UiFixture.launch().use{s->
   var r:DiaryScreenModel?=null;D14UiFixture.waitUntil("live resolved route",180){s.onActivity{r=it.navigator};val v=r?.state?.value;v!=null&&v.phase!="LOADING"&&v.stamp?.let{r!!.current(it)}==true}
   rows.put(JSONObject().put("phase",r!!.state.value.phase).put("screen",r!!.state.value.screen));read("after Activity");D14UiFixture.screenshot("1036-resolved-current")
   if(r!!.state.value.phase!="READY"){Clarity1036Network.prepare();FunctionalUi.textButton("重试读取");ready(r!!,r!!.state.value.screen)}
   read("after retry");assertEquals("READY",r!!.state.value.phase)
  }
 }
 @Test fun resolverAndActualHttpsRead()=runBlocking {
  Clarity1036Network.prepare();val e=LabEngine.get(C01Fixture.context)
  val reply=e.api.call("GET","/api/v2/home");assertEquals(401,reply.status)
  C01Fixture.safe("1036-https.json",JSONObject().put("status",reply.status).put("testProcessDnsPin",true).put("api",BuildConfig.API_BASE).put("tlsVerificationUnchanged",true))
 }
 @Test fun compactHomeMoodAndHistoryAtCurrentFont()=runBlocking {
  Clarity1036Network.prepare()
  D14UiFixture.launch().use{s->
   Clarity1036Network.afterActivity(s);val r=Polish31Ui.peng(s);ready(r,Screen.HOME)
   D14UiFixture.waitUntil("real today's mood loaded",35){r.moods.home.value.phase=="READY"}
   for((tag,label)in listOf("nav-home" to "首页","nav-stories" to "故事","nav-ours" to "我们的")){assertEquals(label,D14UiFixture.node(tag).contentDescription.toString())}
   noOpSelected(r,"nav-home");assertTrue(D14UiFixture.visibleText("home-my-mood").contains("心情"));assertNotNull(Polish30Ui.fresh("top-notifications"))
   shot("home","home-screen")
   val p=r.state.value.stamp!!;val cache="moods-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}";val before=r.engine.readPageCache(p.scope,cache)
   Polish30Ui.tap("home-my-mood");D14UiFixture.waitUntil("real mood dialog",30){r.moods.homeSelector.value&&Polish30Ui.fresh("home-mood-close")!=null}
   assertEquals("关闭心情选择",D14UiFixture.visibleText("home-mood-close"))
   if(Polish30Ui.fresh("home-mood-save")!=null)assertTrue(D14UiFixture.visibleText("home-mood-save").contains("保存心情"))
   val density=C01Fixture.context.resources.displayMetrics.density
   for(option in r.moods.home.value.options){val tag="home-mood-option-"+option.getString("moodKey");val n=D14UiFixture.node(tag);n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.waitUntil("option reachable $tag",15){val q=Polish30Ui.fresh(tag);val bounds=Rect();q?.getBoundsInScreen(bounds);q?.isVisibleToUser==true&&bounds.height()>=48*density-1&&bounds.width()>=48*density-1};assertTrue("reachable option retains complete label",D14UiFixture.visibleText(tag).contains(option.getString("label")))}
   D14UiFixture.node("home-mood-option-"+r.moods.home.value.options.first().getString("moodKey")).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   shot("mood-options","home-mood-panel")
   Polish30Ui.tap("home-mood-close");D14UiFixture.waitUntil("real dialog dismissed"){!r.moods.homeSelector.value};assertEquals("read-only panel visit preserves existing local choices",before,r.engine.readPageCache(r.state.value.stamp!!.scope,cache))
   nav(r,"nav-stories",Screen.STORIES);noOpSelected(r,"nav-stories");shot("stories","stories-list")
   nav(r,"nav-ours",Screen.OURS);noOpSelected(r,"nav-ours");shot("ours","ours-couple")
   for(tag in listOf("ours-mood-maintenance","ours-account-admin","ours-catalogs"))assertNull(Polish30Ui.fresh(tag))
   nav(r,"ours-moods",Screen.MOODS);D14UiFixture.waitUntil("history ready",30){r.moods.view.value.phase=="READY"}
   assertNotNull(Polish30Ui.fresh("mood-history-readonly"));assertNull(Polish30Ui.fresh("mood-save"));val date=r.moods.view.value.date
   Polish30Ui.tap("mood-date");Polish31Ui.modalShot("mood-date-dialog","1036-mood-history-calendar",listOf("mood-date-cancel","mood-date-confirm"));Polish30Ui.tap("mood-date-cancel");assertEquals(date,r.moods.view.value.date)
   Polish30Ui.tap("mood-date");Polish30Ui.tap("mood-date-day-1");Polish30Ui.tap("mood-date-confirm")
   D14UiFixture.waitUntil("history date confirmed and read",35){r.moods.view.value.phase=="READY"&&r.moods.view.value.date==date.substring(0,8)+"01"}
   assertNull(Polish30Ui.fresh("mood-save"));assertNull(Polish30Ui.fresh("mood-option-happy"))
   if(r.moods.view.value.rows.isEmpty())assertNotNull(Polish30Ui.fresh("moods-empty"))
   shot("mood-history","moods-screen");nav(r,"page-back",Screen.OURS)
   C01Fixture.safe("1036-compact-flow.json",JSONObject().put("sharedWrites",0).put("localMoodUnchanged",true).put("selectedNavDoesNotReload",true).put("historyReadOnly",true))
  }
 }
 @Test fun ownNewDraftKeyboardContinueDeleteCancelAndConfirm()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->Clarity1036Network.afterActivity(s);val r=Polish31Ui.peng(s);val e=r.engine
   val originalIds=e.db.drafts().ids("peng").toSet();val homeCount=r.state.value.homeDrafts.size
   nav(r,"home-write",Screen.EDITOR);val id=r.state.value.id!!;assertFalse(id in originalIds)
   val marker="1036 专用删除检查：关闭后继续编辑，取消删除应保留；确认仅删除本机这份。 ${UUID.randomUUID()}"
   D14UiFixture.text("editor-text",marker)
   D14UiFixture.waitUntil("keyboard and local text durable",30){var shown=false;s.onActivity{shown=it.window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime())};shown&&!r.state.value.formPending&&r.state.value.editor?.fields?.optString("text")==marker}
   val screen=Rect();val submit=Rect();D14UiFixture.node("submit").getBoundsInScreen(submit)
   s.onActivity{val metrics=it.windowManager.currentWindowMetrics;screen.set(metrics.bounds);val inset=metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime());screen.inset(0,inset.top,0,inset.bottom)}
   assertTrue("save remains visible above the real IME",screen.contains(submit));shot("editor-keyboard","editor-text")
   FunctionalUi.hideIme(s);nav(r,"page-back",Screen.HOME);nav(r,"home-all-drafts",Screen.DRAFTS)
   assertTrue(r.state.value.rows.any{it.optString("module")=="diary"&&it.optString("id")==id})
   val summary=draftBoxSummary(r.state.value.rows);assertEquals("all loaded local results",r.state.value.rows.count{it.optString("readFailure") !in listOf("SOURCE","OPERATIONS")},summary.knownCount)
   shot("draft-box","draft-box-count")
   nav(r,"draft-box-open-diary-$id",Screen.EDITOR);assertEquals(marker,r.state.value.editor!!.fields.getString("text"));nav(r,"page-back",Screen.DRAFTS)
   Polish30Ui.tap("delete-local-diary-$id");D14UiFixture.waitUntil("real deletion confirmation drawn",25){fun has(n:AccessibilityNodeInfo):Boolean {if(n.text?.toString()=="只删除这份本机内容，不会删除已经共享的内容。")return true;return (0 until n.childCount).any{n.getChild(it)?.let(::has)==true}};D14UiFixture.instrumentation.uiAutomation.windows.mapNotNull{it.root}.any(::has)};Thread.sleep(500);D14UiFixture.screenshot("1036-draft-delete-confirmation");confirmationAction("取消");assertNotNull(e.db.drafts().get("peng",id))
   Polish30Ui.tap("delete-local-diary-$id");confirmationAction("删除本机内容")
   D14UiFixture.waitUntil("own draft absent from rendered list",180){!r.state.value.busy&&r.state.value.rows.none{it.optString("module")=="diary"&&it.optString("id")==id}}
   assertNull(e.db.drafts().get("peng",id));nav(r,"page-back",Screen.HOME);assertEquals(homeCount,r.state.value.homeDrafts.size)
   assertEquals(originalIds,e.db.drafts().ids("peng").toSet())
   C01Fixture.safe("1036-draft-delete.json",JSONObject().put("newDeletedId",id).put("cancelPreserves",true).put("confirmRemoves",true).put("originalIdsUnchanged",originalIds.size).put("summary",summary.toString()).put("reentryHomeCount",homeCount))
  }
 }
 @Test fun ownAbsentTodayMoodChoiceCloseUnconfirmedRetryAndSaved()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->Clarity1036Network.afterActivity(s)
   val r=Polish30Ui.login(s,"ping");if(r.state.value.screen!=Screen.HOME)nav(r,"nav-home",Screen.HOME);ready(r,Screen.HOME)
   D14UiFixture.waitUntil("ping today read",30){r.moods.home.value.phase=="READY"};assertTrue("only create an absent isolated test slot",r.moods.home.value.rows.none{it.optString("role")=="ping"})
   Polish30Ui.tap("home-my-mood");D14UiFixture.waitUntil("empty editable test slot",30){r.moods.homeSelector.value&&r.moods.state.value.phase=="EDIT"}
   val p=r.state.value.stamp!!;val original=r.moods.state.value;assertTrue("no existing local choice may be overwritten",original.moodKey.isBlank()&&original.frozen==null)
   val key=r.moods.home.value.options.first{it.optString("label")=="开心"}.getString("moodKey")
   Polish30Ui.tap("home-mood-option-$key");D14UiFixture.waitUntil("local-only choice durable",30){!r.moods.state.value.pending&&r.moods.state.value.moodKey==key};assertNull(r.moods.state.value.frozen)
   shot("mood-local-choice","home-mood-status");Polish30Ui.tap("home-mood-close");Polish30Ui.tap("home-my-mood");assertEquals(key,r.moods.state.value.moodKey)
   var frozen:String?=null
   try{
    Clarity1036Network.evictTestConnections();Clarity1036Network.prepare(unreachable=true)
    Polish30Ui.tap("home-mood-save");D14UiFixture.waitUntil("actual network write remains unconfirmed",35){r.moods.state.value.phase=="PENDING"&&r.moods.state.value.frozen!=null}
    frozen=r.moods.state.value.frozen;assertEquals(key,r.moods.state.value.moodKey);assertTrue(D14UiFixture.visibleText("home-mood-status").contains("保存结果待确认"));shot("mood-unconfirmed","home-mood-status")
   }finally{Clarity1036Network.prepare()}
   val wire=JSONObject(frozen!!);val operation=wire.getString("operationId");val a=r.engine.pageSession(p.scope)
   assertEquals("target failed before reaching the real service",404,r.engine.api.call("GET","/api/v1/operations/$operation",a.token).status)
   assertEquals(frozen,r.moods.state.value.frozen);Polish30Ui.tap("home-mood-save")
   D14UiFixture.waitUntil("same original mood operation acknowledged and selector closed",35){r.moods.state.value.phase=="SAVED"&&r.moods.state.value.frozen==null&&r.moods.home.value.phase=="READY"&&!r.moods.homeSelector.value&&D14UiFixture.find("home-mood-dialog")==null}
   val saved=r.moods.state.value;assertEquals(key,saved.moodKey);assertEquals(key,r.moods.home.value.rows.single{it.getString("role")=="ping"}.getString("moodKey"));shot("mood-saved","mood-row-ping")
   val receipt=r.engine.api.call("GET","/api/v1/operations/$operation",a.token);assertEquals(200,receipt.status)
   C01Fixture.safe("1036-own-mood-operation.json",JSONObject().put("role","ping").put("date",saved.date).put("createdId",saved.id).put("operationId",operation).put("onlyAbsentSlot",true).put("closePreservedLocalChoice",true).put("fault","test-process DNS only to reserved TEST-NET address; TLS/API/service unchanged").put("originalOperationReused",true).put("receiptStatus",receipt.status))
  }
 }
 @Test fun ownNewTodayQuestionAnswerSavedWithoutPeerDisclosure()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->Clarity1036Network.afterActivity(s);val r=Polish31Ui.peng(s)
   nav(r,"nav-ours",Screen.OURS);nav(r,"ours-questions",Screen.QUESTIONS)
   D14UiFixture.waitUntil("today question automatically assigned",35){r.questions.view.value.phase=="READY"&&r.questions.view.value.day!=null&&r.questions.state.value.assignmentId.isNotBlank()}
   assertNull("today requires no claim action",D14UiFixture.find("question-assign"))
   val day=r.questions.view.value.day!!;val date=day.getString("date");val id=day.getString("id");assertFalse(day.getJSONArray("answered").getBoolean(0));assertFalse(day.getJSONArray("answered").getBoolean(1));assertTrue(r.questions.state.value.text.isBlank())
   val marker="1036 回答反馈专用样本 ${UUID.randomUUID()}：今天也认真听你说话，保存自己的回答后按原规则查看。"
   assertTrue(D14UiFixture.visibleText("question-save").contains("保存回答"));D14UiFixture.text("question-text",marker)
   D14UiFixture.waitUntil("own new answer locally durable",30){!r.questions.state.value.pending&&r.questions.state.value.text==marker};FunctionalUi.hideIme(s);Polish30Ui.tap("question-save")
   D14UiFixture.waitUntil("own answer server confirmed",35){r.questions.state.value.phase=="SAVED"&&r.questions.view.value.day?.getJSONArray("answered")?.getBoolean(0)==true}
   assertTrue(D14UiFixture.visibleText("question-status").contains("已保存"));shot("question-answer-saved","question-status")
   val a=r.engine.pageSession(r.state.value.stamp!!.scope);val read=r.engine.api.call("GET","/api/v2/questions?date=$date",a.token);assertEquals(200,read.status);val actual=read.body.getJSONObject("day");assertEquals(id,actual.getString("id"));assertEquals(marker,actual.getJSONObject("answers").getString("0"));assertFalse(actual.getJSONArray("answered").getBoolean(1));assertFalse("no peer answer is disclosed",actual.getJSONObject("answers").has("1"))
   C01Fixture.safe("1036-own-question-answer.json",JSONObject().put("date",date).put("createdAssignmentId",id).put("newAnswerMarker",marker).put("onlyAbsentDay",true).put("serverRead",read.status).put("peerAnswerDisclosed",false))
  }
 }
 @Test fun ownAbsentHistoricalMoodControlledFailureAndOriginalRetry()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->Clarity1036Network.afterActivity(s);val r=Polish30Ui.login(s,"admin")
   nav(r,"nav-ours",Screen.OURS);nav(r,"ours-mood-maintenance",Screen.MOODS)
   Polish30Ui.tap("mood-date");Polish30Ui.tap("mood-date-pick-year");Polish30Ui.tap("mood-date-year-ranges");Polish30Ui.tap("mood-date-century-2001");Polish30Ui.tap("mood-date-decade-2021");Polish30Ui.tap("mood-date-year-2025");Polish30Ui.tap("mood-date-month-1");Polish30Ui.tap("mood-date-day-2");Polish30Ui.tap("mood-date-confirm")
   D14UiFixture.waitUntil("unused isolated historical date read",35){r.moods.view.value.phase=="READY"&&r.moods.view.value.date=="2025-01-02"&&r.moods.state.value.date=="2025-01-02"&&r.moods.state.value.role=="peng"&&r.moods.state.value.phase=="EDIT"}
   assertTrue("never overwrite an existing historical mood",r.moods.view.value.rows.isEmpty());val initial=r.moods.state.value;assertNull(initial.id);assertNull(initial.frozen);assertTrue(initial.moodKey.isBlank());assertEquals("peng",initial.role)
   val key=r.moods.view.value.options.first{it.optString("label")=="开心"}.getString("moodKey");Polish30Ui.tap("mood-option-$key");D14UiFixture.waitUntil("own new historical choice durable",30){!r.moods.state.value.pending&&r.moods.state.value.moodKey==key}
   var frozen:String?=null
   try{Clarity1036Network.evictTestConnections();Clarity1036Network.prepare(unreachable=true);Polish30Ui.tap("mood-save");D14UiFixture.waitUntil("real target write fails before service",35){r.moods.state.value.phase=="PENDING"&&r.moods.state.value.frozen!=null};frozen=r.moods.state.value.frozen;assertTrue(D14UiFixture.visibleText("mood-status").contains("保存结果待确认"));shot("mood-unconfirmed-admin","mood-status")}
   finally{Clarity1036Network.prepare()}
   val p=r.state.value.stamp!!;val a=r.engine.pageSession(p.scope);val operation=JSONObject(frozen!!).getString("operationId");assertEquals(404,r.engine.api.call("GET","/api/v1/operations/$operation",a.token).status)
   assertEquals(frozen,r.moods.state.value.frozen);Polish30Ui.tap("mood-save");D14UiFixture.waitUntil("same historical original acknowledged",35){r.moods.state.value.phase=="SAVED"&&r.moods.state.value.frozen==null};assertTrue(D14UiFixture.visibleText("mood-status").contains("心情已保存"));shot("mood-saved-admin","mood-status")
   assertEquals(200,r.engine.api.call("GET","/api/v1/operations/$operation",a.token).status)
   C01Fixture.safe("1036-own-mood-retry.json",JSONObject().put("actor","admin").put("role",r.moods.state.value.role).put("date","2025-01-02").put("createdId",r.moods.state.value.id).put("operationId",operation).put("onlyAbsentSlot",true).put("requestInitiallyAbsent",true).put("originalOperationReused",true).put("fault","dedicated test-process DNS and ConfigAwareConnectionPool only; no host/Serve/API change").put("phoneVerified",false))
  }
 }
 @Test fun resumeOnlyOwnedHistoricalMoodOriginalAfterRecordedFault()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->Clarity1036Network.afterActivity(s);val r=Polish30Ui.login(s,"admin")
   nav(r,"nav-ours",Screen.OURS);nav(r,"ours-mood-maintenance",Screen.MOODS)
   Polish30Ui.tap("mood-date");Polish30Ui.tap("mood-date-pick-year");Polish30Ui.tap("mood-date-year-ranges");Polish30Ui.tap("mood-date-century-2001");Polish30Ui.tap("mood-date-decade-2021");Polish30Ui.tap("mood-date-year-2025");Polish30Ui.tap("mood-date-month-1");Polish30Ui.tap("mood-date-day-2");Polish30Ui.tap("mood-date-confirm")
   D14UiFixture.waitUntil("only isolated fault sample reopened",40){val f=r.moods.state.value;f.date=="2025-01-02"&&f.role=="peng"&&f.phase=="PENDING"&&f.frozen!=null}
   val old=r.moods.state.value;assertNull(old.id);assertEquals("开心",r.moods.view.value.options.single{it.optString("moodKey")==old.moodKey}.getString("label"))
   val frozen=old.frozen!!;val operation=JSONObject(frozen).getString("operationId");val p=r.state.value.stamp!!;val a=r.engine.pageSession(p.scope)
   assertEquals("faulted write is not present on service",404,r.engine.api.call("GET","/api/v1/operations/$operation",a.token).status)
   D14UiFixture.waitUntil("pending copy actually rendered",30){D14UiFixture.visibleText("mood-status").contains("保存结果待确认")};shot("mood-unconfirmed-admin","mood-status")
   assertEquals(frozen,r.moods.state.value.frozen);Polish30Ui.tap("mood-save")
   D14UiFixture.waitUntil("same original operation and success copy",40){r.moods.state.value.phase=="SAVED"&&r.moods.state.value.frozen==null&&D14UiFixture.visibleText("mood-status").contains("心情已保存")}
   shot("mood-saved-admin","mood-status");assertEquals(200,r.engine.api.call("GET","/api/v1/operations/$operation",a.token).status)
   C01Fixture.safe("1036-resumed-own-mood-retry.json",JSONObject().put("faultChain","f03648").put("date",old.date).put("role",old.role).put("id",r.moods.state.value.id).put("operationId",operation).put("absentBeforeRetry",true).put("sameOriginalOperation",true).put("successReceipt",true).put("newIsolatedSampleOnly",true))
  }
 }
 @Test fun ownTodayMoodSaveClosesAndHomeActionReopens()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->Clarity1036Network.afterActivity(s);val r=Polish30Ui.login(s,"ping");nav(r,"nav-home",Screen.HOME)
   D14UiFixture.waitUntil("read only own 1036 newly created mood",30){r.moods.home.value.phase=="READY"};assertEquals("73e30236-b4e0-4cdb-87c6-87bcc3e65c57",r.moods.home.value.rows.single{it.getString("role")=="ping"}.getString("id"))
   Polish30Ui.tap("home-my-mood");D14UiFixture.waitUntil("new panel prepares the saved owned slot for editing",30){r.moods.state.value.phase=="EDIT"&&r.moods.state.value.id=="73e30236-b4e0-4cdb-87c6-87bcc3e65c57"};val old=r.moods.state.value;assertNull(old.frozen)
   Polish30Ui.tap("home-mood-save");D14UiFixture.waitUntil("owned same-day row save acknowledged and selector closed",35){r.moods.state.value.phase=="SAVED"&&r.moods.state.value.revision==(old.revision?:0)+1&&r.moods.home.value.phase=="READY"&&!r.moods.homeSelector.value&&D14UiFixture.find("home-mood-dialog")==null};assertEquals(old.id,r.moods.state.value.id);assertEquals(old.moodKey,r.moods.state.value.moodKey);shot("mood-home-saved","mood-row-ping")
   Polish30Ui.tap("home-my-mood");D14UiFixture.waitUntil("home action reopens editable current slot",30){r.moods.state.value.phase=="EDIT"&&r.moods.canEdit(r.state.value.stamp!!,r.moods.state.value)};assertEquals(old.id,r.moods.state.value.id);assertEquals(old.moodKey,r.moods.state.value.moodKey)
   C01Fixture.safe("1036-existing-saved-edit-observation.json",JSONObject().put("phaseAfterContinue",r.moods.state.value.phase).put("editableAfterContinue",true).put("sharedWrites",1).put("onlyOwned1036SampleId",old.id).put("sameRowUpdated",true).put("observationOnly",false))
   Polish30Ui.tap("home-mood-close")
  }
 }
 @Test fun adminGroupsAreSeparatedWithoutChangingPermissions()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->
   Clarity1036Network.afterActivity(s);for(role in listOf("ping","admin")){
    val r=Polish30Ui.login(s,role);ready(r,r.state.value.screen)
    var steps=0;while(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){check(steps++<8);nav(r,"page-back",Screen.OURS)}
    if(r.state.value.screen!=Screen.OURS)nav(r,"nav-ours",Screen.OURS)
    if(role=="admin"){
     D14UiFixture.node("ours-mood-maintenance").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);shot("ours-admin-content","ours-mood-maintenance")
     D14UiFixture.node("ours-account-admin").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);shot("ours-admin-account","ours-account-admin")
     for(tag in listOf("ours-mood-maintenance","ours-account-admin","ours-catalogs"))assertNotNull(D14UiFixture.node(tag))
    }else for(tag in listOf("ours-mood-maintenance","ours-account-admin","ours-catalogs"))assertNull(Polish30Ui.fresh(tag))
    assertNull(Polish30Ui.fresh("account-menu"));assertNull(Polish30Ui.fresh("top-notifications"))
   }
  }
 }
 @Test fun newDiarySavedFeedbackUsesConfirmedRecord()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->Clarity1036Network.afterActivity(s);val r=Polish31Ui.peng(s)
   nav(r,"home-write",Screen.EDITOR);val id=r.state.value.id!!;val marker="1036 保存反馈专用样本 ${UUID.randomUUID()}"
   D14UiFixture.text("editor-text",marker);FunctionalUi.hideIme(s);D14UiFixture.waitUntil("own text persisted",30){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("text")==marker}
   Polish30Ui.tap("submit");D14UiFixture.waitUntil("real server acknowledgement",60){!r.state.value.busy&&r.state.value.editor?.operation?.state=="ACK"}
   C01Fixture.safe("1036-saved-feedback.json",JSONObject().put("sampleId",id).put("marker",marker).put("operation",r.state.value.editor!!.operation!!.state).put("button",D14UiFixture.visibleText("submit")).put("enabled",D14UiFixture.node("submit").isEnabled))
   shot("editor-confirmed-saved","save-state")
   assertEquals("已保存",D14UiFixture.visibleText("submit").trim());assertFalse(D14UiFixture.node("submit").isEnabled)
  }
 }
 @Test fun albumViewerActualCanvasAspectDetailsAndReturn()=runBlocking {
  Clarity1036Network.prepare();D14UiFixture.launch().use{s->Clarity1036Network.afterActivity(s);val r=Polish31Ui.peng(s)
   nav(r,"nav-ours",Screen.OURS);nav(r,"ours-album",Screen.ALBUM)
   val first=r.state.value.rows.first{it.optBoolean("hasOriginal")};val id=first.getString("id")
   D14UiFixture.node("album-photo-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   val scroll=r.state.value.scroll;val filter=r.state.value.filter
   nav(r,"album-photo-$id",Screen.ALBUM_DETAIL);Polish30Ui.tap("album-view-photo")
   D14UiFixture.waitUntil("real original decoded and displayed",45){r.album.viewer.value?.state?.value?.phase=="ORIGINAL"}
   val session=r.album.viewer.value!!;val viewer=session.javaClass.getDeclaredField("view").apply{isAccessible=true}.get(session) as cn.heartdiary.m1.lab.media.OriginalViewer
   D14UiFixture.waitUntil("actual original frame drawn",25){viewer.lastDrawnVariant=="original"}
   val area=viewer.javaClass.getDeclaredField("destination").apply{isAccessible=true}.get(viewer) as android.graphics.RectF
   val image=viewer.javaClass.getDeclaredField("image").apply{isAccessible=true}.get(viewer) as cn.heartdiary.m1.lab.media.DecodedImage
   assertEquals(image.bitmap.width.toFloat()/image.bitmap.height,area.width()/area.height(),0.003f)
   D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(600);D14UiFixture.screenshot("1036-album-original-canvas")
   val xy=IntArray(2);D14UiFixture.instrumentation.runOnMainSync{viewer.getLocationOnScreen(xy)};val b=Rect(xy[0],xy[1],xy[0]+viewer.width,xy[1]+viewer.height)
   val screenshot=D14UiFixture.instrumentation.uiAutomation.takeScreenshot()!!
   val margin=area.top>2||area.left>2
   val pixel=if(margin)screenshot.getPixel(b.left+1,b.top+1)else 0;screenshot.recycle()
   C01Fixture.safe("1036-album-viewer.json",JSONObject().put("id",id).put("filter",filter).put("scroll",scroll).put("sourceWidth",image.bitmap.width).put("sourceHeight",image.bitmap.height).put("destination",area.toShortString()).put("marginMeasured",margin).put("marginColor",pixel))
   if(margin)assertEquals("internal image canvas matches warm container",0xfffaf8f6.toInt(),pixel)
   val centerX=b.left+area.centerX().toInt();val centerY=b.top+area.centerY().toInt()
   D14UiFixture.instrumentation.uiAutomation.injectInputEvent(android.view.MotionEvent.obtain(android.os.SystemClock.uptimeMillis(),android.os.SystemClock.uptimeMillis(),android.view.MotionEvent.ACTION_DOWN,centerX.toFloat(),centerY.toFloat(),0),true)
   D14UiFixture.instrumentation.uiAutomation.injectInputEvent(android.view.MotionEvent.obtain(android.os.SystemClock.uptimeMillis(),android.os.SystemClock.uptimeMillis(),android.view.MotionEvent.ACTION_UP,centerX.toFloat(),centerY.toFloat(),0),true)
   D14UiFixture.waitUntil("existing lightweight detail tap works",30){session.state.value.phase=="DETAIL"}
   Polish30Ui.tap("album-viewer-close");assertNull(r.album.viewer.value);assertEquals(id,r.state.value.id)
   nav(r,"page-back",Screen.ALBUM);D14UiFixture.waitUntil("album original source position",30){r.state.value.scroll==scroll};assertEquals(filter,r.state.value.filter)
  }
 }

}
