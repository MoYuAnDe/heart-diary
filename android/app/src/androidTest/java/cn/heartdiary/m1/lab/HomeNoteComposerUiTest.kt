package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Rect
import android.view.WindowInsets
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Uses the real inline controls, encrypted local cache, and isolated fixture service. */
class HomeNoteComposerUiTest {
 private val run="1037-note-ui-${UUID.randomUUID()}"
 private var scenario:ActivityScenario<MainActivity>?=null
 private var observed:DiaryScreenModel?=null
 private fun home(r:DiaryScreenModel){
  observed=r
  Home1037Ui.ready(r,Screen.HOME)
  D14UiFixture.waitUntil("home inline form ready",60){val p=r.state.value.stamp;p!=null&&r.notes.ownsHome(p)}
  Home1037Ui.reveal("home-note-composer")
 }
 private fun editable(r:DiaryScreenModel){
  home(r)
  if(r.notes.state.value.phase=="SAVED"){val old=r.notes.state.value.id;click("home-note-another");D14UiFixture.waitUntil("visible new home original",45){r.notes.state.value.id!=old&&r.notes.state.value.phase=="EDIT"&&!r.notes.state.value.pending}}
  val f=r.notes.state.value
  assertEquals("never replace an unrelated pending original","EDIT",f.phase)
  val prior=f.text.trim()
  assertTrue("only blank or explicitly marked 1037 test originals may be edited",prior.isBlank()||prior.startsWith("1037-note-ui-")||listOf("首页直接输入 1037","专属于首页的未发纸条 1037","首页最后一段尚未落盘 1037","首页明确提交并防止重复 1037","首页待确认请求保留完整原稿 1037","第一段").any{prior.startsWith(it)})
  if(Polish30Ui.fresh("home-note-expand")!=null)click("home-note-expand")
  Home1037Ui.reveal("home-note-text")
 }
 private fun hideKeyboard(){Home1037Ui.hideIme(checkNotNull(scenario))}
 private fun viewport():Rect {
  val safe=Rect()
  checkNotNull(scenario).onActivity{activity->
   val metrics=activity.windowManager.currentWindowMetrics;safe.set(metrics.bounds)
   val inset=activity.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
   safe.inset(inset.left,inset.top,inset.right,inset.bottom)
  }
  val bar=Rect();Home1037Ui.fresh("nav-home")?.takeIf{it.isVisibleToUser}?.getBoundsInScreen(bar)
  if(!bar.isEmpty&&bar.top>safe.top)safe.bottom=minOf(safe.bottom,bar.top)
  val page=Home1037Ui.fresh("review-dialog")?:Home1037Ui.fresh("note-editor")?:Home1037Ui.fresh("home-screen")?:Home1037Ui.fresh("notes-screen")
  val content=Rect();page?.getBoundsInScreen(content);if(!content.isEmpty&&!safe.intersect(content))safe.setEmpty()
  return safe
 }
 /** Use the shared real IME/controlled-scroll path and retain note-specific diagnostics. */
 private fun click(id:String){
  var bounds=Rect();var safe=Rect()
  try{
   val hit=Home1037Ui.reveal(id);hit.getBoundsInScreen(bounds);safe=viewport()
   assertTrue("actual visible note control accepts native click: $id",hit.performAction(AccessibilityNodeInfo.ACTION_CLICK))
   D14UiFixture.instrumentation.waitForIdleSync()
   if(id.startsWith("home-note-sticker-"))D14UiFixture.waitUntil("actual home sticker chooser dismissed",30){Home1037Ui.fresh("review-dialog")==null}
  }catch(failure:Throwable){
   bounds=Rect();Home1037Ui.fresh(id)?.getBoundsInScreen(bounds);safe=viewport()
   val name=id.replace(Regex("[^A-Za-z0-9_-]"),"_").take(80)
   val f=observed?.notes?.state?.value
   C01Fixture.safe("1037-note-control-$name.json",JSONObject().put("target",id).put("screen",observed?.state?.value?.screen).put("phase",f?.phase).put("pending",f?.pending).put("leaving",f?.leaving).put("bounds",bounds.toShortString()).put("viewport",safe.toShortString()).put("imeWindow",D14UiFixture.instrumentation.uiAutomation.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD}).put("sharedRevealDiagnostics","1037-reveal-failure-$name.json"))
   D14UiFixture.screenshot("1037-note-control-failure-$name")
   throw failure
  }
 }
 private fun text(value:String){Home1037Ui.reveal("home-note-text");D14UiFixture.text("home-note-text",value)}
 private fun hasPreservationTitle(node:AccessibilityNodeInfo?):Boolean {
  if(node==null)return false
  if(node.text?.toString()=="本机内容已保留")return true
  for(i in 0 until node.childCount)if(hasPreservationTitle(node.getChild(i)))return true
  return false
 }
 private fun preservationModalVisible():Boolean {
  val ui=D14UiFixture.instrumentation.uiAutomation;ui.clearCache()
  return ui.windows.any{val root=it.root;root?.packageName?.toString()==C01Fixture.context.packageName&&hasPreservationTitle(root)}
 }
 private suspend fun pendingStartup(s:ActivityScenario<MainActivity>):DiaryScreenModel {
  try{return Home1037Ui.peng(s)}catch(failure:Throwable){
   var r:DiaryScreenModel?=null;s.onActivity{r=it.navigator}
   val page=r?.state?.value;val p=page?.stamp;val note=r?.notes?.state?.value;val mood=r?.moods?.state?.value
   val windows=JSONArray();var preservationModal=false
   D14UiFixture.instrumentation.uiAutomation.clearCache()
   for(window in D14UiFixture.instrumentation.uiAutomation.windows){
    val root=window.root;val preserved=root?.packageName?.toString()==C01Fixture.context.packageName&&hasPreservationTitle(root)
    preservationModal=preservationModal||preserved
    windows.put(JSONObject().put("id",window.id).put("type",window.type).put("layer",window.layer).put("package",root?.packageName?.toString()).put("preservationModal",preserved))
   }
   C01Fixture.safe("1037-pending-startup-failure.json",JSONObject().put("stage","before pending test creates or seeds its own original").put("failure",failure.javaClass.simpleName).put("message",failure.message).put("preservationModal",preservationModal).put("screen",page?.screen).put("phase",page?.phase).put("pageCurrent",p?.let{r?.current(it)}).put("pageNonce",p?.nonce).put("pageScopeNonce",p?.scope?.scopeNonce).put("engineScopeNonce",r?.engine?.state?.value?.stamp?.scopeNonce).put("notesHomeOwned",p?.let{r?.notes?.ownsHome(it)}).put("notesId",note?.id).put("notesPhase",note?.phase).put("notesPending",note?.pending).put("notesLeaving",note?.leaving).put("notesTextChars",note?.text?.length).put("notesFrozenPresent",note?.frozen!=null).put("moodPhase",mood?.phase).put("moodPending",mood?.pending).put("moodLeaving",mood?.leaving).put("windows",windows).put("dialogDismissedByTest",false))
   D14UiFixture.screenshot("1037-pending-startup-failure")
   throw failure
  }
 }

 // Catches accidental NOTE_EDITOR navigation, discarded collapse input, and selecting another form on recreation.
 @Test fun inlineTypingStickerCollapseAndRecreateRetainOneOriginal()=runBlocking {
  Home1037Ui.prepare()
  D14UiFixture.launch().use{s->scenario=s;var r=Home1037Ui.peng(s);editable(r)
   val id=r.notes.state.value.id;val raw="  $run 首页直接输入\n保留末行和空格  "
   text(raw);click("home-note-pick-sticker")
   D14UiFixture.waitUntil("existing sticker catalog loaded"){r.state.value.catalogs?.optJSONArray("stickers")!=null}
   val choices=r.state.value.catalogs!!.getJSONArray("stickers")
   val sticker=(0 until choices.length()).map{choices.getJSONObject(it)}.first{(it.opt("enabled")==true||it.optInt("enabled",0)==1)&&it.optString("state")=="ready"}.getString("id")
   click("home-note-sticker-$sticker");click("home-note-collapse")
   D14UiFixture.waitUntil("collapse persisted local input"){!r.notes.state.value.pending&&!r.notes.state.value.leaving&&Polish30Ui.fresh("home-note-expand")!=null}
   assertEquals(Screen.HOME,r.state.value.screen);assertEquals(raw,r.notes.state.value.text);assertEquals(sticker,r.notes.state.value.stickerId)
   assertNull(D14UiFixture.find("home-note-text"));click("home-note-expand");assertEquals(id,r.notes.state.value.id)
   s.recreate();Home1037Ui.afterActivity(s);assertFalse("recreation must not present the identity flush preservation modal",preservationModalVisible());r=D14UiFixture.navigator(s);home(r);Home1037Ui.reveal("home-note-expand");click("home-note-expand");Home1037Ui.reveal("home-note-text")
   assertEquals(id,r.notes.state.value.id);assertEquals(raw,r.notes.state.value.text);assertEquals(sticker,r.notes.state.value.stickerId);assertNull(r.notes.state.value.frozen)
   Home1037Ui.shot("note-restored","home-note-composer")
  }
 }

 // Catches first-draft/last-opened-draft heuristics that turn a history draft into the home composer.
 @Test fun historyDraftNeverBecomesHomeComposer()=runBlocking {
  Home1037Ui.prepare()
  D14UiFixture.launch().use{s->scenario=s;val r=Home1037Ui.peng(s);editable(r)
   text("$run 专属于首页的未发纸条");click("home-note-collapse");val inline=r.notes.state.value
   click("home-note-history");D14UiFixture.waitUntil("existing history"){r.state.value.screen==Screen.NOTES&&r.state.value.phase=="READY"};click("note-new")
   D14UiFixture.waitUntil("existing note editor"){r.state.value.screen==Screen.NOTE_EDITOR&&r.state.value.phase=="READY"}
   val other=r.notes.state.value.id;val historical="$run 历史入口的独立原稿";assertNotEquals(inline.id,other);D14UiFixture.text("note-text",historical);hideKeyboard()
   Home1037Ui.nav(r,"page-back",Screen.NOTES);Home1037Ui.nav(r,"page-back",Screen.HOME);home(r)
   assertEquals(inline.id,r.notes.state.value.id);assertEquals(inline.text,r.notes.state.value.text)
   val drafts=r.notes.drafts(r.state.value.stamp!!);assertEquals(historical,drafts.single{it.getString("id")==other}.getString("text"))
  }
 }

 // Catches nonce invalidation before the latest visible home text has reached encrypted storage.
 @Test fun homeNavigationWaitsForLastVisibleInput()=runBlocking {
  Home1037Ui.prepare();val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val first=AtomicBoolean(true)
  D14UiFixture.launch().use{s->scenario=s;val r=Home1037Ui.peng(s);editable(r)
   val id=r.notes.state.value.id;val nonce=r.state.value.stamp!!.nonce
   NoteFormRuntimeProbe.beforePersist={if(first.compareAndSet(true,false)){entered.complete(Unit);release.await()}}
   val expected="  $run 首页最后一段尚未落盘  "
   try{text("$run 第一段");D14UiFixture.waitUntil("paused actual cache persistence"){entered.isCompleted};text(expected);hideKeyboard();click("home-note-history")
    D14UiFixture.waitUntil("home flush blocks navigation"){r.notes.state.value.leaving};assertEquals(nonce,r.state.value.stamp!!.nonce);release.complete(Unit)
    D14UiFixture.waitUntil("today's story after full local flush"){r.state.value.screen==Screen.STORIES&&r.state.value.phase=="READY"};click("nav-home");home(r)
    assertEquals(id,r.notes.state.value.id);assertEquals(expected,r.notes.state.value.text)
    Home1037Ui.reveal("home-note-expand");click("home-note-expand");Home1037Ui.reveal("home-note-text");text("$expected 继续写")
    D14UiFixture.waitUntil("returned home accepts further typing"){r.notes.state.value.text=="$expected 继续写"&&!r.notes.state.value.pending}
   }finally{release.complete(Unit);NoteFormRuntimeProbe.beforePersist=null}
  }
 }

 // Catches a queued second submit becoming a second revision after the first authoritative ACK.
 @Test fun acknowledgedInlineSubmitCannotCreateTwice()=runBlocking {
  Home1037Ui.prepare()
  D14UiFixture.launch().use{s->scenario=s;val r=Home1037Ui.peng(s);val e=r.engine;editable(r)
   text("$run 首页明确提交并防止重复");click("home-note-collapse");click("home-note-expand");click("home-note-save")
   D14UiFixture.waitUntil("inline original acknowledged"){r.notes.state.value.phase=="SAVED"};val saved=r.notes.state.value;val p=r.state.value.stamp!!
   assertEquals(1L,saved.revision);assertEquals(Screen.HOME,r.state.value.screen)
   r.notes.submit(p);assertEquals(saved.id,r.notes.state.value.id);assertEquals(1L,r.notes.state.value.revision)
   val a=e.pageSession(p.scope);val remote=e.api.call("GET",notePath(saved.id),a.token);assertEquals(200,remote.status);assertEquals(1L,remote.body.getLong("revision"))
   val forms=JSONObject(e.readPageCache(p.scope,"notes-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}")?:"{}");assertFalse(forms.has(saved.id))
   Home1037Ui.shot("note-saved","home-note-status")
   C01Fixture.safe("1037-note-duplicate.json",JSONObject().put("id",saved.id).put("revision",remote.body.getLong("revision")).put("uiSubmitClicks",1).put("additionalComponentGuardCall",true).put("secondRevisionCreated",false))
  }
 }

 // Catches discarding a pending home operation, automatic sending, or generating another nonce on retry.
 @Test fun pendingHomeOriginalRestoresAndOnlyExplicitRetrySendsIt()=runBlocking {
  Home1037Ui.prepare()
  D14UiFixture.launch().use{s->scenario=s;var r=pendingStartup(s);val e=r.engine;editable(r)
   text("  $run 首页待确认请求保留完整原稿\n第二行  ");click("home-note-pick-sticker")
   D14UiFixture.waitUntil("pending fixture existing stickers"){r.state.value.catalogs?.optJSONArray("stickers")!=null}
   val options=r.state.value.catalogs!!.getJSONArray("stickers");val sticker=(0 until options.length()).map{options.getJSONObject(it)}.first{(it.opt("enabled")==true||it.optInt("enabled",0)==1)&&it.optString("state")=="ready"}.getString("id")
   click("home-note-sticker-$sticker");click("home-note-collapse");D14UiFixture.waitUntil("pending fixture text and sticker durable"){!r.notes.state.value.pending&&!r.notes.state.value.leaving&&Polish30Ui.fresh("home-note-expand")!=null}
   val f=r.notes.state.value;val p=r.state.value.stamp!!;val operation=UUID.randomUUID().toString()
   val body=JSONObject().put("operationId",operation).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",JSONObject().put("noteId",f.id).put("content",f.text).put("stickerId",sticker).put("businessDate",f.businessDate)).toString()
   // Seed one known synthetic durable pending original through the real encrypted cache;
   // the pre-existing small-note lost-response test owns actual transport-loss coverage.
   val cacheKey="notes-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}";val forms=JSONObject(checkNotNull(e.readPageCache(p.scope,cacheKey)))
   forms.getJSONObject(f.id).put("frozen",body).put("phase","PENDING");assertTrue(e.writePageCache(p.scope,cacheKey,forms.toString(),current={r.current(p)}))
   s.recreate();Home1037Ui.afterActivity(s);r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("pending home original restored",60){val q=r.state.value.stamp;q!=null&&r.notes.ownsHome(q)&&r.notes.state.value.phase=="PENDING"}
   assertFalse("restored pending original must not present the identity flush preservation modal",preservationModalVisible())
   assertEquals(f.id,r.notes.state.value.id);assertEquals(f.text,r.notes.state.value.text);assertEquals(sticker,r.notes.state.value.stickerId);assertEquals(body,r.notes.state.value.frozen);assertNull(D14UiFixture.find("home-note-text"))
   val q=r.state.value.stamp!!;val auth=e.pageSession(q.scope);assertEquals("opening home must never auto-send",404,e.api.call("GET",notePath(f.id),auth.token).status)
   click("home-note-save");D14UiFixture.waitUntil("explicitly retried exact home request acknowledged"){r.notes.state.value.phase=="SAVED"}
   val receipt=e.api.call("GET","/api/v1/operations/$operation",auth.token);assertEquals(200,receipt.status);assertEquals(f.id,receipt.body.getJSONObject("result").getString("id"));assertEquals(1L,r.notes.state.value.revision)
   C01Fixture.safe("1037-note-seeded-pending.json",JSONObject().put("id",f.id).put("operationId",operation).put("seededEncryptedPendingState",true).put("httpFaultInjected",false).put("explicitOriginalRetryAcknowledged",true))
  }
 }
}
