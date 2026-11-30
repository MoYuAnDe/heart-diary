package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.ui.ThumbnailRuntimeProbe
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import android.view.accessibility.AccessibilityNodeInfo
import java.util.UUID

/** Ordinary rendered business controls; API/repository access observes state only. */
class NotificationsUiTest {
 private fun ready(r:DiaryScreenModel,screen:Screen){D14UiFixture.waitUntil("notifications journey ready $screen"){r.state.value.screen==screen&&r.state.value.phase=="READY"&&r.state.value.stamp?.let{r.current(it)}==true}}
 private fun hideIme(){
  // IME can open after the text action/first idle; wait for that transition before
  // using the actual rendered hide control, then require a stable clear viewport.
  D14UiFixture.instrumentation.waitForIdleSync();Thread.sleep(350)
  var quiet=0
  D14UiFixture.waitUntil("ordinary keyboard hide and viewport settled"){
   D14UiFixture.instrumentation.waitForIdleSync()
   D14UiFixture.find("hide-keyboard")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   var visible=false
   D14UiFixture.instrumentation.runOnMainSync{
    val a=androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().singleOrNull()
    visible=a?.window?.decorView?.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true
   }
   D14UiFixture.instrumentation.waitForIdleSync()
   val imeWindow=D14UiFixture.instrumentation.uiAutomation.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD}
   quiet=if(!visible&&!imeWindow&&D14UiFixture.find("hide-keyboard")==null)quiet+1 else 0
   quiet>=3
  }
 }
 private fun nav(r:DiaryScreenModel,tag:String,screen:Screen){hideIme();val before=r.state.value.stamp?.nonce;D14UiFixture.click(tag);D14UiFixture.waitUntil("new current page $tag"){r.state.value.stamp?.nonce!=before&&r.state.value.stamp?.let{r.current(it)}==true&&r.state.value.screen==screen&&r.state.value.phase=="READY"};ready(r,screen);if(screen==Screen.COMMENTS)D14UiFixture.waitUntil("actual shared comments and reference catalog settled"){!r.state.value.busy&&r.state.value.catalogs!=null}}
 private fun ours(r:DiaryScreenModel){nav(r,"nav-stories",Screen.STORIES);nav(r,"nav-ours",Screen.OURS)}
 private fun center(r:DiaryScreenModel){ours(r);nav(r,"ours-notifications",Screen.NOTIFICATIONS);D14UiFixture.waitUntil("center network settled"){!r.state.value.busy&&r.state.value.panel!=null}}
 private fun notes(r:DiaryScreenModel){ours(r);nav(r,"ours-notes",Screen.NOTES)}
 private fun login(s:ActivityScenario<MainActivity>,e:LabEngine,role:String):DiaryScreenModel{hideIme();FunctionalUi.login(s,e,role);return D14UiFixture.navigator(s)}
 private fun sendNote(r:DiaryScreenModel,text:String):String{notes(r);nav(r,"note-new",Screen.NOTE_EDITOR);D14UiFixture.text("note-text",text);hideIme();D14UiFixture.waitUntil("note text durable"){!r.notes.state.value.pending};D14UiFixture.click("note-save");D14UiFixture.waitUntil("note actually synchronized"){r.notes.state.value.phase=="SAVED"};return r.notes.state.value.id}
 private suspend fun receiptRows(r:DiaryScreenModel):List<JSONObject>{val p=r.state.value.stamp!!;val a=r.engine.pageSession(p.scope);val reply=r.engine.api.call("GET","/api/v2/read-receipts",a.token);assertEquals(200,reply.status);val rows=reply.body.getJSONArray("readReceipts");return(0 until rows.length()).map{rows.getJSONObject(it)}}
 private suspend fun hasReceipt(r:DiaryScreenModel,id:String)=receiptRows(r).any{it.optString("contentId")==id}
 private suspend fun currentCommandDone(r:DiaryScreenModel,path:String,contentId:String?=null,requireDone:Boolean=true):Boolean{
  val p=r.state.value.stamp!!;val j=r.engine.readPageCache(p.scope,"notifications-ledger|${p.scope.datasetEpoch}|${p.scope.deviceId}")?.let(::JSONObject)?:return false
  return j.keys().asSequence().any{key->val c=j.getJSONObject(key);val payload=JSONObject(c.getString("envelope")).getJSONObject("payload");val signature=UUID.nameUUIDFromBytes((p.nonce+"|"+path+"|"+payload.toString()).toByteArray()).toString();key==signature&&c.optString("path")==path&&(!requireDone||c.optBoolean("done"))&&(contentId==null||(payload.optJSONArray("items")?.let{a->(0 until a.length()).any{a.getJSONObject(it).optString("contentId")==contentId}}==true))}
 }
 private fun awaitContent(r:DiaryScreenModel,id:String){try{D14UiFixture.waitUntil("current exact content command confirmed"){runBlocking{currentCommandDone(r,"/api/v2/read-receipts",id)}}}catch(t:Throwable){C01Fixture.safe("notifications-visible-wait-failure.json",JSONObject().put("screen",r.state.value.screen.name).put("noteId",id).put("nonce",r.state.value.stamp?.nonce).put("notice",r.state.value.notice).put("pendingCount",r.notifications.pendingCount.value).put("message",r.notifications.message.value));D14UiFixture.screenshot("notifications-visible-wait-failure");throw t}}
 private fun notification(r:DiaryScreenModel,id:String)=r.state.value.rows.firstOrNull{it.optString("entityId")==id}?:throw AssertionError("ordinary source activity must be listed for $id")
 private fun openCard(r:DiaryScreenModel,j:JSONObject,screen:Screen){nav(r,"notification-row-${j.getString("id")}",screen)}
 private fun openEntry(r:DiaryScreenModel,id:String){
  nav(r,"nav-stories",Screen.STORIES)
  if(r.state.value.reading.favoritesOnly){D14UiFixture.click("stories-favorites");D14UiFixture.waitUntil("favorites filter removed"){!r.state.value.reading.favoritesOnly}}
  D14UiFixture.click("stories-month");D14UiFixture.click("month-all");D14UiFixture.waitUntil("all months visible"){r.state.value.reading.month==null&&!r.state.value.reading.calendar&&!r.state.value.reading.unknownOnly}
  D14UiFixture.waitUntil("month chooser actually dismissed"){D14UiFixture.find("month-all")==null};D14UiFixture.instrumentation.waitForIdleSync()
  // The dedicated fixture parent has this ordinary searchable title. Filter first
  // so a restored deep reading position cannot prune the exact target mid-layout.
  val search="通知与内容已读体验日记 1015"
  if(D14UiFixture.find("story-filter")==null){D14UiFixture.click("story-search");D14UiFixture.waitUntil("actual search field composed after toggle"){D14UiFixture.find("story-filter")!=null}}
  D14UiFixture.storyFilter(search);D14UiFixture.waitUntil("fixture parent ordinary search applied"){r.state.value.filter==search};hideIme()
  var visible=0
  D14UiFixture.waitUntil("exact fixture row visible after filtered layout"){
   D14UiFixture.find("entry-row-$id")?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   visible=if(D14UiFixture.find("entry-row-$id")?.isVisibleToUser==true)visible+1 else 0;visible>=2
  }
  nav(r,"entry-row-$id",Screen.DETAIL)
 }
 private fun addComment(r:DiaryScreenModel,text:String):String{nav(r,"comment-new",Screen.COMMENT_EDITOR);D14UiFixture.text("comment-text",text);hideIme();D14UiFixture.waitUntil("comment text durable"){!r.comments.state.value.pending};D14UiFixture.click("comment-save");D14UiFixture.waitUntil("comment synchronized"){r.comments.state.value.phase=="SAVED"};val id=r.comments.state.value.id;nav(r,"comment-done",Screen.COMMENTS);return id}

 @Test fun centerEntryIsReachable()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->val r=login(s,e,"peng");ours(r);assertNotNull("ordinary OURS provides notification center entrance",D14UiFixture.find("ours-notifications"))}
 }
 @Test fun ordinaryNoteNotificationJourney()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val text="今天也想把小小心事告诉你 1015 "+UUID.randomUUID().toString().take(8)
  D14UiFixture.launch().use{s->var r=login(s,e,"peng");val id=sendNote(r,text);assertFalse(hasReceipt(r,id));D14UiFixture.screenshot("notifications-01-a-note-sent")
   r=login(s,e,"ping");center(r);val card=notification(r,id);assertTrue(D14UiFixture.visibleText("notification-row-${card.getString("id")}").contains(text));assertNotNull(D14UiFixture.find("notifications-unread-count"));D14UiFixture.screenshot("notifications-02-b-list-only")
   // Author projection remains empty after both actual card visibility and mark-all.
   r=login(s,e,"peng");assertFalse("notification list never reads the full note",hasReceipt(r,id))
   r=login(s,e,"ping");center(r);D14UiFixture.click("notifications-read-all");D14UiFixture.waitUntil("mark all acknowledged"){runBlocking{currentCommandDone(r,"/api/v2/notifications/read-all")}};nav(r,"notifications-all",Screen.NOTIFICATIONS);D14UiFixture.waitUntil("all list settled"){!r.state.value.busy};val target=notification(r,id);openCard(r,target,Screen.NOTE_EDITOR);assertEquals(text,D14UiFixture.visibleText("note-full-text"));awaitContent(r,id);D14UiFixture.screenshot("notifications-03-b-full-note")
   nav(r,"page-back",Screen.NOTIFICATIONS);assertEquals("all",r.state.value.filter);assertNotNull(D14UiFixture.find("notification-row-${target.getString("id")}"))
   r=login(s,e,"peng");D14UiFixture.waitUntil("author sees legitimate receipt"){runBlocking{hasReceipt(r,id)}};notes(r);nav(r,"note-row-$id",Screen.NOTE_EDITOR);D14UiFixture.waitUntil("server-backed read badge"){D14UiFixture.visibleText("receipt-small_note-$id").contains("成员二已阅读")};D14UiFixture.screenshot("notifications-04-a-legitimate-read-status")
   D14UiFixture.text("note-text",text+" 后来补上一句");hideIme();D14UiFixture.waitUntil("edited text durable"){!r.notes.state.value.pending};D14UiFixture.click("note-save");D14UiFixture.waitUntil("note edit synchronized"){r.notes.state.value.phase=="SAVED"};D14UiFixture.waitUntil("earlier version immediately identified on SAVED before navigation"){D14UiFixture.visibleText("receipt-small_note-$id").contains("较早版本")};D14UiFixture.screenshot("notifications-05-earlier-version-label")
  }
 }
 @Test fun groupedCommentNotificationSelectsActualRow()=runBlocking {
  val fixture=JSONObject(C01Fixture.file("notifications-fixture.json").readText());val entry=fixture.getString("entryId");val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->var r=login(s,e,"peng");openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);val first=addComment(r,"第一句小留言 1015 "+UUID.randomUUID().toString().take(8));val selected=addComment(r,"第二句送给你 1015 "+UUID.randomUUID().toString().take(8));D14UiFixture.screenshot("notifications-06-a-grouped-comments")
   r=login(s,e,"ping");center(r);val group=r.state.value.rows.first{it.optString("type")=="entry_comment_created"&&it.optString("parentEntityId")==entry};openCard(r,group,Screen.COMMENTS);D14UiFixture.waitUntil("notification selects exact comment viewport"){D14UiFixture.find("notification-selected-comment")?.isVisibleToUser==true};assertTrue("selected notification comment belongs to exact existing entry",r.state.value.id==entry);assertTrue(r.state.value.filter=="notification-comment:$selected"||r.state.value.filter=="notification-comment:$first");D14UiFixture.screenshot("notifications-07-b-selected-comment")
   val picked=r.state.value.filter.removePrefix("notification-comment:");Thread.sleep(900);nav(r,"page-back",Screen.NOTIFICATIONS);assertNotNull(D14UiFixture.node("notifications-unread"));r=login(s,e,"peng");D14UiFixture.waitUntil("selected visible comment has actual receipt"){runBlocking{hasReceipt(r,picked)}};openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);D14UiFixture.waitUntil("author comment read badge"){D14UiFixture.visibleText("receipt-entry_comment-$picked").contains("成员二已阅读")};D14UiFixture.screenshot("notifications-08-a-comment-read-status")
  }
 }
 @Test fun deletedTargetShowsSafeMessage()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");val text="删除后不能打开的原文 "+UUID.randomUUID();val id=sendNote(r,text);r=login(s,e,"ping");center(r);val card=notification(r,id);C01Fixture.safe("notifications-delete-request.json",JSONObject().put("noteId",id).put("notificationId",card.getString("id")));C01Fixture.waitFor("notifications-deleted");D14UiFixture.click("notification-row-${card.getString("id")}");D14UiFixture.waitUntil("missing target safely explained"){r.state.value.notice.contains("删除")};assertEquals(Screen.NOTIFICATIONS,r.state.value.screen);assertNull(D14UiFixture.find("note-full-text"));assertFalse("deleted body scrubbed from cached notification card",D14UiFixture.visibleText("notifications-screen").contains(text));D14UiFixture.screenshot("notifications-09-deleted-target-safe")}
 }
 @Test fun ordinaryEntryVisibilityAcknowledgesActivityWithoutContentReceipt()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->val r=login(s,e,"ping");nav(r,"nav-stories",Screen.STORIES)
   C01Fixture.safe("notifications-ordinary-activity-request.json",JSONObject().put("role","ping").put("screen",r.state.value.screen.name));C01Fixture.waitFor("notifications-ordinary-activity-ready")
   val fixture=JSONObject(C01Fixture.file("notifications-ordinary-activity-fixture.json").readText());val id=fixture.getString("entryId");val search=fixture.getString("searchText");val notificationId=fixture.getString("notificationId")
   suspend fun activity():JSONObject{val p=r.state.value.stamp!!;val a=e.pageSession(p.scope);val reply=e.api.call("GET","/api/v2/notifications?scope=all",a.token);assertEquals(200,reply.status);val rows=reply.body.getJSONArray("notifications");return(0 until rows.length()).map{rows.getJSONObject(it)}.single{it.getString("id")==notificationId}}
   assertEquals("entry_created",activity().getString("type"));assertTrue("ordinary activity starts unread before its body is shown",activity().isNull("readAt"))
   nav(r,"nav-stories",Screen.STORIES) // Re-enter after the peer creates the diary; search filters the loaded list.
   if(r.state.value.reading.favoritesOnly){D14UiFixture.click("stories-favorites");D14UiFixture.waitUntil("ordinary entry favorites filter removed"){!r.state.value.reading.favoritesOnly}}
   D14UiFixture.click("stories-month");D14UiFixture.click("month-all");D14UiFixture.waitUntil("ordinary entry all months applied"){r.state.value.reading.month==null&&!r.state.value.reading.calendar&&!r.state.value.reading.unknownOnly}
   D14UiFixture.waitUntil("ordinary entry month modal dismissed"){D14UiFixture.find("month-all")==null};D14UiFixture.instrumentation.waitForIdleSync()
   if(D14UiFixture.find("story-filter")==null){D14UiFixture.click("story-search");D14UiFixture.waitUntil("ordinary entry search field rendered"){D14UiFixture.find("story-filter")!=null}}
   D14UiFixture.storyFilter(search);D14UiFixture.waitUntil("ordinary entry exact search applied"){r.state.value.filter==search};hideIme()
   var shown=0;D14UiFixture.waitUntil("fresh ordinary entry exact row rendered"){D14UiFixture.find("entry-row-$id")?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);shown=if(D14UiFixture.find("entry-row-$id")?.isVisibleToUser==true)shown+1 else 0;shown>=2}
   D14UiFixture.node("story-excerpt-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   D14UiFixture.waitUntil("ordinary story body renders without opening detail"){D14UiFixture.find("story-excerpt-$id")?.text?.toString()?.contains(search)==true}
   D14UiFixture.waitUntil("visible diary acknowledged on the server"){runBlocking{!activity().isNull("readAt")}}
   assertEquals(Screen.STORIES,r.state.value.screen)
   assertTrue("content receipts remain only the two supported types",receiptRows(r).all{it.getString("contentType") in listOf("small_note","entry_comment")});assertFalse("entry never creates a content receipt",receiptRows(r).any{it.getString("contentId")==id})
   C01Fixture.safe("notifications-ordinary-activity-result.json",JSONObject().put("entryId",id).put("notificationId",notificationId).put("readAt",activity().get("readAt")).put("ordinaryCard",true));D14UiFixture.screenshot("notifications-final-ordinary-entry-read")
  }
 }
 @Test fun staleAutomaticNotificationObserversDoNotWriteOrCrash()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->val r=login(s,e,"ping");nav(r,"nav-stories",Screen.STORIES);val stale=r.state.value.stamp!!;nav(r,"nav-ours",Screen.OURS);assertFalse(r.current(stale))
   val current=r.state.value.stamp!!;val ledgerKey="notifications-ledger|${current.scope.datasetEpoch}|${current.scope.deviceId}";val ledger=e.readPageCache(current.scope,ledgerKey);val receiptPage=r.notifications.receiptPage.value;val receiptPhase=r.notifications.receiptPhase.value;val receipts=r.notifications.receipts.value.map{it.toString()}
   kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main){
    r.notifications.authorReceipts(stale,refresh=true)
    r.notifications.activityVisible(stale,"entry","old-target")
    r.notifications.contentVisible(stale,"small_note",JSONObject())
   }
   assertTrue(r.current(current));assertEquals(receiptPage,r.notifications.receiptPage.value);assertEquals(receiptPhase,r.notifications.receiptPhase.value);assertEquals(receipts,r.notifications.receipts.value.map{it.toString()});assertEquals(ledger,e.readPageCache(current.scope,ledgerKey))
   C01Fixture.safe("notifications-stale-observers-result.json",JSONObject().put("staleNonce",stale.nonce).put("currentNonce",current.nonce).put("ledgerUnchanged",true));D14UiFixture.screenshot("notifications-final-stale-observers-safe")
  }
 }
 @Test fun deletedNoteBetweenTargetAndFetchNeverShowsBody()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val held=AtomicBoolean(false)
  try{D14UiFixture.launch().use{s->var r=login(s,e,"peng");val text="目标核对后删除的正文 "+UUID.randomUUID();val id=sendNote(r,text)
   r=login(s,e,"ping");center(r);val card=notification(r,id);val page=r.state.value.stamp!!
   NotificationsRuntimeProbe.afterTargetResponse={p->if(p.nonce==page.nonce&&held.compareAndSet(false,true)){assertTrue(r.current(p));entered.complete(Unit);release.await();assertTrue(r.current(p))}}
   D14UiFixture.click("notification-row-${card.getString("id")}");D14UiFixture.waitUntil("real successful target response held before navigation"){entered.isCompleted}
   assertEquals(Screen.NOTIFICATIONS,r.state.value.screen);assertEquals(page.nonce,r.state.value.stamp!!.nonce)
   C01Fixture.safe("notifications-target-race-request.json",JSONObject().put("noteId",id).put("notificationId",card.getString("id")))
   C01Fixture.waitFor("notifications-target-race-deleted");release.complete(Unit);ready(r,Screen.NOTE_EDITOR)
   D14UiFixture.waitUntil("fresh deleted note clearly explained"){r.notes.state.value.phase=="REMOTE_DELETED"&&D14UiFixture.visibleText("note-status").contains("原内容已删除")}
   assertEquals("",r.notes.state.value.text);assertEquals("",r.notes.state.value.stickerId);assertFalse(r.notes.state.value.remote!!.toString().contains(text))
   assertFalse(D14UiFixture.visibleText("note-editor").contains(text));assertTrue(r.notes.state.value.remote!!.isNull("content"));assertTrue(r.notes.state.value.remote!!.isNull("stickerId"))
   Thread.sleep(900);assertFalse("deleted detail never freezes a content receipt",currentCommandDone(r,"/api/v2/read-receipts",id,requireDone=false));D14UiFixture.screenshot("notifications-final-target-race-safe")
  }}finally{release.complete(Unit);NotificationsRuntimeProbe.afterTargetResponse=null}
 }
 @Test fun readAllFailureRetriesExactFrozenSnapshot()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");val id=sendNote(r,"故障时也保留原通知请求 "+UUID.randomUUID());r=login(s,e,"ping");center(r);assertNotNull(notification(r,id));Thread.sleep(900);C01Fixture.safe("notifications-loss-request.json",JSONObject().put("noteId",id).put("snapshot",r.state.value.panel!!.getString("snapshot")));C01Fixture.waitFor("notifications-loss-ready");D14UiFixture.click("notifications-read-all");D14UiFixture.waitUntil("failed notification command retained"){r.notifications.pendingCount.value>0&&r.notifications.message.value.isNotBlank()};D14UiFixture.waitUntil("ordinary notification page offers sync recovery"){D14UiFixture.find("notifications-retry-sync")!=null};assertNull(D14UiFixture.find("notifications-delivery-message"));val p=r.state.value.stamp!!;val key="notifications-ledger|${p.scope.datasetEpoch}|${p.scope.deviceId}";val before=JSONObject(e.readPageCache(p.scope,key)!!);val pending=before.keys().asSequence().map{before.getJSONObject(it)}.first{!it.optBoolean("done")&&it.optString("path")=="/api/v2/notifications/read-all"};val frozen=pending.getString("envelope");C01Fixture.safe("notifications-loss-received.json",JSONObject().put("operationId",JSONObject(frozen).getString("operationId")).put("envelope",frozen));C01Fixture.waitFor("notifications-loss-online");s.recreate();r=D14UiFixture.navigator(s);ready(r,Screen.NOTIFICATIONS);D14UiFixture.click("sync-details");D14UiFixture.click("notification-retry");D14UiFixture.waitUntil("exact original snapshot replay resolved"){runBlocking{val active=r.state.value.stamp!!;val j=JSONObject(e.readPageCache(active.scope,key)!!);j.keys().asSequence().map{j.getJSONObject(it)}.any{it.getString("envelope")==frozen&&it.optBoolean("done")}}};val now=r.state.value.stamp!!;val after=JSONObject(e.readPageCache(now.scope,key)!!);val originalRetained=after.keys().asSequence().map{after.getJSONObject(it)}.any{it.getString("envelope")==frozen&&it.optBoolean("done")};assertTrue(originalRetained);var displayedCount=-1;var actualCount=-1
   D14UiFixture.waitUntil("historical replay cannot overwrite current aggregate"){runBlocking{val current=r.state.value.stamp!!;val session=e.pageSession(current.scope);val response=e.api.call("GET","/api/v2/notifications?scope=unread",session.token);assertEquals(200,response.status);actualCount=response.body.getInt("unreadCount");displayedCount=r.state.value.panel!!.getInt("unreadCount");displayedCount==actualCount&&actualCount>0}}
   C01Fixture.safe("notifications-loss-count-result.json",JSONObject().put("displayedCount",displayedCount).put("actualCount",actualCount).put("originalEnvelopeRetained",originalRetained));D14UiFixture.instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);D14UiFixture.waitUntil("sync details closed"){D14UiFixture.find("pending-changes-list")==null};D14UiFixture.screenshot("notifications-10-original-snapshot-retried")}
 }
 @Test fun listAndBulkNeverReadContent()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");val id=sendNote(r,"只看通知不能算读过纸条 "+UUID.randomUUID());r=login(s,e,"ping");center(r);assertNotNull(notification(r,id));Thread.sleep(800);D14UiFixture.click("notifications-read-all");D14UiFixture.waitUntil("current snapshot acknowledged"){runBlocking{currentCommandDone(r,"/api/v2/notifications/read-all")}};D14UiFixture.screenshot("notifications-11-list-and-bulk-only");D14UiFixture.click("notifications-refresh");D14UiFixture.waitUntil("explicit refresh shows real unread empty and zero"){!r.state.value.busy&&r.state.value.notice.isBlank()&&r.state.value.rows.isEmpty()&&r.state.value.panel?.optInt("unreadCount")==0};assertNotNull(D14UiFixture.find("notifications-empty"));assertTrue(D14UiFixture.visibleText("notifications-unread-count").contains("0"));D14UiFixture.screenshot("notifications-16-real-empty-after-refresh");r=login(s,e,"peng");assertFalse("mark-all has zero content receipt effect",hasReceipt(r,id));assertTrue(receiptRows(r).none{it.optString("contentType") !in listOf("small_note","entry_comment")})}
 }
 @Test fun coveringMenuDoesNotReadFullNote()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);D14UiFixture.launch().use{s->var r=login(s,e,"peng");val id=sendNote(r,"遮挡期间还没有真正看见 "+UUID.randomUUID());r=login(s,e,"ping");center(r);val card=notification(r,id)
   // Capture both actual controls, invoke the menu immediately after target navigation
   // starts, before awaiting any detail GET/READY. The real popup remains focused.
   val menu=D14UiFixture.node("account-menu");val target=D14UiFixture.node("notification-row-${card.getString("id")}")
   assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK));assertTrue(menu.performAction(AccessibilityNodeInfo.ACTION_CLICK));ready(r,Screen.NOTE_EDITOR)
   assertNotNull("real cover exists before the content dwell",D14UiFixture.find("logout"));assertFalse("precondition: no content command before cover",currentCommandDone(r,"/api/v2/read-receipts",id,requireDone=false));Thread.sleep(900)
   assertFalse("focused covering window prevents a frozen content read",currentCommandDone(r,"/api/v2/read-receipts",id,requireDone=false));D14UiFixture.screenshot("notifications-12-covering-window")
   D14UiFixture.instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);D14UiFixture.waitUntil("cover dismissed without leaving note"){D14UiFixture.find("logout")==null&&r.state.value.screen==Screen.NOTE_EDITOR};awaitContent(r,id)
   r=login(s,e,"peng");assertTrue("uncovered actual body subsequently creates legitimate receipt",hasReceipt(r,id))
  }
 }
 @Test fun questionTargetPreservesUnrevealedAnswerAndNoContentReceipt()=runBlocking {
  val fixture=JSONObject(C01Fixture.file("notifications-fixture.json").readText());val date=fixture.getString("questionDate");val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->var r=login(s,e,"ping");center(r);val card=r.state.value.rows.first{it.optString("type") in listOf("question_answered","question_unlocked")&&it.optString("entityId")==date};openCard(r,card,Screen.QUESTION_DAY);D14UiFixture.waitUntil("original question authorized"){r.questions.view.value.phase=="READY"};assertEquals(date,r.questions.view.value.day!!.getString("date"));assertNotNull(D14UiFixture.find("question-peer-locked"));assertFalse("unrevealed peer plaintext absent from downloaded projection",r.questions.view.value.day!!.getJSONObject("answers").has("0"));assertNull(D14UiFixture.find("receipt-question-$date"));D14UiFixture.screenshot("notifications-13-original-question-still-locked");r=login(s,e,"peng");assertTrue("only two legitimate content receipt kinds",receiptRows(r).all{it.optString("contentType") in listOf("small_note","entry_comment")})}
 }

 @Test fun oldAccountListResponseCannotPublish()=runBlocking {
  val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val held=AtomicBoolean(false)
  val e=LabEngine.get(C01Fixture.context)
  try{D14UiFixture.launch().use{s->var r=login(s,e,"peng");ours(r);val old=r
   NotificationsRuntimeProbe.afterListResponse={p->if(p.scope.accountKey=="peng"&&held.compareAndSet(false,true)){entered.complete(Unit);release.await()}}
   D14UiFixture.click("ours-notifications");D14UiFixture.waitUntil("old account response held before publication"){entered.isCompleted};assertTrue(old.state.value.rows.isEmpty())
   r=login(s,e,"ping");center(r);val active=r.state.value.stamp!!;val rows=r.state.value.rows.map{it.toString()};release.complete(Unit);Thread.sleep(650)
   assertFalse("old account page fence invalid",old.current(old.state.value.stamp!!));assertEquals("ping",r.state.value.stamp!!.scope.accountKey);assertEquals(active.nonce,r.state.value.stamp!!.nonce);assertEquals(rows,r.state.value.rows.map{it.toString()});assertTrue("held old response was discarded",old.state.value.rows.isEmpty());D14UiFixture.screenshot("notifications-14-account-late-discarded")
  }}finally{release.complete(Unit);NotificationsRuntimeProbe.afterListResponse=null}
 }

 @Test fun restoredCommentCanBeReadOnLaterVisit()=runBlocking {
  val entry=JSONObject(C01Fixture.file("notifications-fixture.json").readText()).getString("entryId");val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->var r=login(s,e,"peng");openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);val id=addComment(r,"恢复日记后重新看到的留言 "+UUID.randomUUID().toString().take(8));val revision=r.state.value.rows.first{it.optString("id")==id}.getLong("revision")
   r=login(s,e,"ping");openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);D14UiFixture.node("comment-row-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);awaitContent(r,id)
   r=login(s,e,"peng");D14UiFixture.waitUntil("first actual comment receipt"){runBlocking{hasReceipt(r,id)}};C01Fixture.safe("notifications-restore-request.json",JSONObject().put("entryId",entry).put("commentId",id).put("commentRevision",revision));C01Fixture.waitFor("notifications-parent-restored");assertFalse("parent deletion clears current comment reads",hasReceipt(r,id))
   r=login(s,e,"ping");openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);assertEquals(revision,r.state.value.rows.first{it.optString("id")==id}.getLong("revision"));D14UiFixture.node("comment-row-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);awaitContent(r,id)
   r=login(s,e,"peng");D14UiFixture.waitUntil("later actual visit creates current receipt again"){runBlocking{hasReceipt(r,id)}};D14UiFixture.screenshot("notifications-15-restored-comment-reread")
  }
 }

 @Test fun ordinaryContinuousDemo()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val text="想和你一起分享今天的小确幸 "+UUID.randomUUID().toString().take(6)
  D14UiFixture.launch().use{s->var r=login(s,e,"peng");val id=sendNote(r,text);D14UiFixture.screenshot("notifications-demo-01-peng-sent")
   r=login(s,e,"ping");center(r);val card=notification(r,id);D14UiFixture.screenshot("notifications-demo-02-ping-center");openCard(r,card,Screen.NOTE_EDITOR);assertEquals(text,D14UiFixture.visibleText("note-full-text"));awaitContent(r,id);D14UiFixture.screenshot("notifications-demo-03-ping-actual-body")
   r=login(s,e,"peng");notes(r);nav(r,"note-row-$id",Screen.NOTE_EDITOR);D14UiFixture.waitUntil("demo author legitimate receipt displayed"){D14UiFixture.visibleText("receipt-small_note-$id").contains("成员二已阅读")};D14UiFixture.screenshot("notifications-demo-04-peng-legitimate-status")
  }
 }
 @Test fun commentSavedImmediatelyInvalidatesPriorReadBadge()=runBlocking {
  val entry=JSONObject(C01Fixture.file("notifications-fixture.json").readText()).getString("entryId");val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->var r=login(s,e,"peng");openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);val id=addComment(r,"保存前后要区分的留言 "+UUID.randomUUID().toString().take(6))
   r=login(s,e,"ping");openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);D14UiFixture.node("comment-row-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);awaitContent(r,id)
   r=login(s,e,"peng");openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);nav(r,"comment-row-$id",Screen.COMMENT_EDITOR);D14UiFixture.waitUntil("comment original read badge loaded"){D14UiFixture.visibleText("receipt-entry_comment-$id").contains("成员二已阅读")};val revision=r.comments.state.value.revision!!
   D14UiFixture.text("comment-text","这次修改还没有被读过 "+UUID.randomUUID().toString().take(6));hideIme();D14UiFixture.waitUntil("comment edit durable"){!r.comments.state.value.pending};D14UiFixture.click("comment-save");D14UiFixture.waitUntil("comment SAVED on same editor"){r.comments.state.value.phase=="SAVED"};assertEquals(revision+1,r.comments.state.value.revision)
   assertFalse("SAVED must immediately stop calling the prior comment version read",D14UiFixture.visibleText("receipt-entry_comment-$id").contains("成员二已阅读"));D14UiFixture.waitUntil("acknowledged comment edit revalidates actual cleared receipts"){r.notifications.receiptPhase.value=="READY"&&r.notifications.receipts.value.none{it.optString("contentId")==id}};assertEquals(Screen.COMMENT_EDITOR,r.state.value.screen);D14UiFixture.screenshot("notifications-fix1-comment-saved-unread")
  }
 }
 @Test fun paginatedTargetReturnRetainsAuthorizedRowsAndPosition()=runBlocking {
  val fixture=JSONObject(C01Fixture.file("notifications-fixture.json").readText());val id=fixture.getString("paginationTargetId");val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->val r=login(s,e,"ping");center(r);nav(r,"notifications-all",Screen.NOTIFICATIONS);D14UiFixture.waitUntil("all list fetched"){!r.state.value.busy};while(r.state.value.rows.none{it.optString("entityId")==id}){val before=r.state.value.rows.size;D14UiFixture.click("notifications-more");D14UiFixture.waitUntil("another authorized page loaded"){!r.state.value.busy&&r.state.value.rows.size>before}}
   val card=notification(r,id);D14UiFixture.node("notification-row-${card.getString("id")}").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.waitUntil("pagination target position recorded"){r.state.value.scroll>0};Thread.sleep(250);val count=r.state.value.rows.size;val position=r.state.value.scroll;assertTrue(count>20)
   openCard(r,card,Screen.NOTE_EDITOR);awaitContent(r,id);nav(r,"page-back",Screen.NOTIFICATIONS);D14UiFixture.waitUntil("all prior pages revalidated before restored scroll"){!r.state.value.busy&&r.state.value.rows.size>=count&&r.state.value.scroll==position};assertEquals("all",r.state.value.filter);assertNotNull(D14UiFixture.find("notification-row-${card.getString("id")}"));D14UiFixture.screenshot("notifications-fix1-page-two-return")
  }
 }
 @Test fun refreshAndMoreAreDisabledDuringCurrentRead()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val held=AtomicBoolean(false)
  try{D14UiFixture.launch().use{s->val r=login(s,e,"ping");center(r);NotificationsRuntimeProbe.afterListResponse={if(held.compareAndSet(false,true)){entered.complete(Unit);release.await()}};D14UiFixture.click("notifications-refresh");D14UiFixture.waitUntil("refresh response held"){entered.isCompleted};D14UiFixture.waitUntil("busy refresh control disabled"){D14UiFixture.find("notifications-refresh")?.isEnabled==false};assertFalse("more cannot race refresh",D14UiFixture.find("notifications-more")?.isEnabled==true);release.complete(Unit);D14UiFixture.waitUntil("serialized current read completes"){!r.state.value.busy};D14UiFixture.waitUntil("Compose publishes re-enabled ordinary refresh control"){D14UiFixture.find("notifications-refresh")?.isEnabled==true};assertTrue(D14UiFixture.find("notifications-refresh")!!.isEnabled);D14UiFixture.screenshot("notifications-fix1-refresh-serialized")}}finally{release.complete(Unit);NotificationsRuntimeProbe.afterListResponse=null}
 }

 @Test fun notificationListNetworkFailureThenRetry()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use{s->var r=login(s,e,"peng");val id=sendNote(r,"联网恢复后仍能看到这条通知 "+UUID.randomUUID().toString().take(6));r=login(s,e,"ping");center(r);assertNotNull(notification(r,id));Thread.sleep(900)
   val before=r.state.value.rows.map{it.optString("id") to it.optString("preview")};val count=r.state.value.panel!!.getInt("unreadCount")
   C01Fixture.safe("notifications-list-failure-request.json",JSONObject().put("scope",r.state.value.filter).put("rowCount",before.size).put("unreadCount",count));C01Fixture.waitFor("notifications-list-offline")
   D14UiFixture.click("notifications-refresh");D14UiFixture.waitUntil("real failed list refresh surfaced"){!r.state.value.busy&&r.state.value.notice.isNotBlank()};assertEquals("failed refresh retains previously loaded card identity and text",before,r.state.value.rows.map{it.optString("id") to it.optString("preview")});assertNotNull("last confirmed aggregate remains dated data",r.state.value.panel);D14UiFixture.waitUntil("actual retry label rendered after failed read"){D14UiFixture.visibleText("notifications-refresh").contains("重试")};assertTrue(D14UiFixture.visibleText("notifications-refresh").contains("重试"));D14UiFixture.screenshot("notifications-17-list-network-failure")
   C01Fixture.safe("notifications-list-failed.json",JSONObject().put("notice",r.state.value.notice).put("retainedRows",r.state.value.rows.size));C01Fixture.waitFor("notifications-list-online")
   D14UiFixture.click("notifications-refresh");D14UiFixture.waitUntil("ordinary retry reads current authorized notifications"){!r.state.value.busy&&r.state.value.notice.isBlank()&&r.state.value.panel!=null};D14UiFixture.waitUntil("actual refresh label rendered after recovery"){D14UiFixture.visibleText("notifications-refresh").contains("刷新")};assertTrue(D14UiFixture.visibleText("notifications-refresh").contains("刷新"));D14UiFixture.screenshot("notifications-18-list-network-recovered")
  }
 }

 @Test fun pureStickerReceiptWaitsForActualBitmap()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val entry=JSONObject(C01Fixture.file("notifications-fixture.json").readText()).getString("entryId");val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  try{D14UiFixture.launch().use{s->var r=login(s,e,"peng");openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);nav(r,"comment-new",Screen.COMMENT_EDITOR)
   D14UiFixture.waitUntil("actual editor reference catalog loaded"){r.state.value.catalogs!=null};val options=r.state.value.catalogs!!.getJSONArray("stickers");val choice=(0 until options.length()).map{options.getJSONObject(it)}.first{(it.optInt("enabled")==1||it.optBoolean("enabled"))&&it.optString("state")=="ready"};val sticker=choice.getString("id");val asset=choice.optString("assetId").takeUnless{it.isBlank()||it=="null"}?:choice.getString("asset_id")
   D14UiFixture.click("comment-pick-sticker");D14UiFixture.click("comment-sticker-$sticker");D14UiFixture.waitUntil("pure sticker input persisted"){r.comments.state.value.stickerId==sticker&&!r.comments.state.value.pending};assertTrue(r.comments.state.value.text.isBlank());D14UiFixture.click("comment-save");D14UiFixture.waitUntil("ordinary pure sticker actually sent"){r.comments.state.value.phase=="SAVED"};val id=r.comments.state.value.id;D14UiFixture.screenshot("notifications-fix2-pure-sticker-sent")
   val thumbnailEvents=java.util.concurrent.CopyOnWriteArrayList<JSONObject>();val publishAttempts=java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
   ThumbnailRuntimeProbe.observer={_,a,phase,_,_,_->if(thumbnailEvents.size<100)thumbnailEvents.add(JSONObject().put("asset",a).put("phase",phase))}
   r=login(s,e,"ping");ThumbnailRuntimeProbe.beforePublish={p,a->if(publishAttempts.size<100)publishAttempts.add(JSONObject().put("account",p.scope.accountKey).put("asset",a));if(p.scope.accountKey=="ping"&&a==asset){entered.complete(Unit);release.await()}};openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);D14UiFixture.node("comment-row-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   try{D14UiFixture.waitUntil("real decoded sticker held before UI publication"){entered.isCompleted}}catch(t:Throwable){
    runCatching{
     val page=r.state.value;val stamp=page.stamp;val catalogs=page.catalogs?.optJSONArray("stickers");val matches=org.json.JSONArray()
     if(catalogs!=null)for(i in 0 until catalogs.length()){val item=catalogs.getJSONObject(i);val itemAsset=item.optString("assetId").takeUnless{it.isBlank()||it=="null"}?:item.optString("asset_id");if(item.optString("id")==sticker||itemAsset==asset)matches.put(JSONObject().put("id",item.optString("id")).put("asset",itemAsset))}
     C01Fixture.safe("notifications-sticker-probe-failure.json",JSONObject().put("selectedAsset",asset).put("selectedStickerId",sticker).put("commentId",id).put("rowStickerId",page.rows.firstOrNull{it.optString("id")==id}?.opt("stickerId")?:JSONObject.NULL).put("matchingCatalogIdsAssets",matches).put("currentAccount",stamp?.scope?.accountKey?:JSONObject.NULL).put("screen",page.screen.name).put("pagePhase",page.phase).put("pageId",page.id?:JSONObject.NULL).put("pageNonce",stamp?.nonce?:JSONObject.NULL).put("pageCurrent",stamp?.let{r.current(it)}?:false).put("thumbnailEvents",org.json.JSONArray(thumbnailEvents.toList())).put("beforePublishAttempts",org.json.JSONArray(publishAttempts.toList())))
    }
    runCatching{D14UiFixture.screenshot("sticker-probe-failure")};throw t
   };Thread.sleep(900)
   assertNull("decoded but unpublished bitmap is still not actual visible content",D14UiFixture.find("thumbnail-ready-$asset"));assertFalse("loading placeholder never freezes pure-sticker content receipt",currentCommandDone(r,"/api/v2/read-receipts",id,requireDone=false));D14UiFixture.screenshot("notifications-fix2-placeholder-no-receipt")
   release.complete(Unit);D14UiFixture.waitUntil("real sticker image published"){D14UiFixture.find("thumbnail-ready-$asset")!=null};awaitContent(r,id);D14UiFixture.screenshot("notifications-fix2-bitmap-real-receipt")
   r=login(s,e,"peng");D14UiFixture.waitUntil("author legitimately sees pure sticker read"){runBlocking{hasReceipt(r,id)}};openEntry(r,entry);nav(r,"detail-comments",Screen.COMMENTS);D14UiFixture.node("comment-row-$id").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.waitUntil("pure sticker author badge"){D14UiFixture.visibleText("receipt-entry_comment-$id").contains("成员二已阅读")};D14UiFixture.screenshot("notifications-fix2-author-sticker-status")
  }}finally{release.complete(Unit);ThumbnailRuntimeProbe.beforePublish=null;ThumbnailRuntimeProbe.observer=null}
 }

}
