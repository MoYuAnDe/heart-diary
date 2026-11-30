package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real existing synthetic service and native UI; no page state injection. */
internal object Polish30Ui {
 fun fresh(tag:String):AccessibilityNodeInfo? {D14UiFixture.instrumentation.uiAutomation.clearCache();return D14UiFixture.find(tag)}
 fun tap(tag:String){
  val appear=System.nanoTime()+2_000_000_000L;while(fresh(tag)==null&&System.nanoTime()<appear)Thread.sleep(80)
  if(tag in listOf("nav-home","nav-stories","nav-ours")){
   fresh("hide-keyboard")?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   D14UiFixture.waitUntil("rendered navigation destination without opening another menu: $tag",35){fresh(tag)!=null}
  }
  D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  var before:Rect?=null;var stable=0;var hit:AccessibilityNodeInfo?=null
  D14UiFixture.waitUntil("native target settled: $tag",20){val n=fresh(tag);val b=Rect();n?.getBoundsInScreen(b);stable=if(n?.isVisibleToUser==true&&b.height()>0&&b==before)stable+1 else 0;before=Rect(b);hit=n;stable>=4}
  assertTrue("actual UI click $tag",hit!!.performAction(AccessibilityNodeInfo.ACTION_CLICK));D14UiFixture.instrumentation.waitForIdleSync()
 }
 fun nav(r:DiaryScreenModel,tag:String,to:Screen){val old=r.state.value.stamp?.nonce;tap(tag);D14UiFixture.waitUntil("actual route $to",35){r.state.value.stamp?.nonce!=old&&r.state.value.screen==to&&r.state.value.phase!="LOADING"};val root=when(to){Screen.HOME->"home-screen";Screen.STORIES->"stories-list";Screen.EDITOR->"metadata-toggle";Screen.DETAIL->"entry-detail";Screen.OURS->"ours-screen";else->null};if(root!=null)D14UiFixture.waitUntil("actual $to UI rendered",30){fresh(root)!=null}}
 suspend fun login(s:ActivityScenario<MainActivity>,role:String):DiaryScreenModel {
  val e=LabEngine.get(C01Fixture.context)
  if(e.state.value.accountKey!=null){
   val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("restored route resolved before role switch",90){e.state.value.accountKey==null||(r.state.value.phase!="LOADING"&&r.state.value.stamp?.let(r::current)==true)};if(e.state.value.accountKey==null)return Security1024Ui.login(s,role);FunctionalUi.hideIme(s)
   var steps=0
   while(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){check(steps++<8);val old=r.state.value.stamp?.nonce;tap("page-back");D14UiFixture.waitUntil("real parent before role switch",90){r.state.value.stamp?.nonce!=old&&r.state.value.phase!="LOADING"}}
   if(r.state.value.screen!=Screen.OURS)nav(r,"nav-ours",Screen.OURS)
   D14UiFixture.waitUntil("rendered Our page before scrolling to logout",30){fresh("ours-screen")!=null};tap("logout");D14UiFixture.waitUntil("protected role logout",30){e.state.value.accountKey==null}
  }
  return Security1024Ui.login(s,role)
 }
 suspend fun peng(s:ActivityScenario<MainActivity>):DiaryScreenModel {
  val e=LabEngine.get(C01Fixture.context)
  var r=if(e.state.value.accountKey=="peng")D14UiFixture.navigator(s)else login(s,"peng")
  D14UiFixture.waitUntil("restored route resolved before deriving navigation",90){e.state.value.accountKey==null||(r.state.value.phase!="LOADING"&&r.state.value.stamp?.let(r::current)==true)}
  if(e.state.value.accountKey==null)r=login(s,"peng")
  C01Fixture.safe("1030-preparation.json",JSONObject().put("screen",r.state.value.screen).put("phase",r.state.value.phase).put("current",r.state.value.stamp?.let(r::current)))
  var backSteps=0
  while(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS)){check(backSteps++<8){"PREPARATION_STACK_TOO_DEEP"};val before=r.state.value.stamp?.nonce;tap("page-back");D14UiFixture.waitUntil("ordinary back reaches parent",90){r.state.value.stamp?.nonce!=before&&r.state.value.phase!="LOADING"}}
  FunctionalUi.hideIme(s)
  if(r.state.value.screen!=Screen.HOME)nav(r,"nav-home",Screen.HOME)
  D14UiFixture.waitUntil("Home content and layout ready",45){r.state.value.phase=="READY"&&fresh("home-write")!=null}
  return r
 }
 fun editor(r:DiaryScreenModel){nav(r,if(fresh("home-continue")!=null)"home-continue"else"home-write",Screen.EDITOR)}
 fun record(name:String,r:DiaryScreenModel){C01Fixture.safe(name,JSONObject().put("screen",r.state.value.screen).put("phase",r.state.value.phase).put("id",r.state.value.id).put("account",r.state.value.stamp?.scope?.accountKey))}
}

class UiPolish1030Test {
 @Test fun protectedRepresentativeSnapshot():Unit=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val a=e.db.sessions().account("peng")!!
  val id="ce4a49ef-9732-449c-abb2-d8ae2add56e3";val row=e.db.drafts().get("peng",id)!!
  val local=DraftRepository(e.db,e.protection).content(a,row)
  val entries=EntryRepository(e.db,e.protection);val refs=entries.active(a,id)
  fun hash(v:String)=java.security.MessageDigest.getInstance("SHA-256").digest(v.toByteArray()).joinToString(""){"%02x".format(it)}
  assertTrue("retained encrypted text/photo fixture",refs.isNotEmpty())
  C01Fixture.safe("1030-upgrade-protected.json",JSONObject().put("account",a.accountKey).put("deviceId",a.deviceId).put("epoch",a.datasetEpoch).put("wrappedKeySha256",hash(a.wrappedKey)).put("draftId",id).put("draftRevision",row.localRevision).put("contentSha256",hash(local.toString())).put("photos",org.json.JSONArray(refs.map{entries.metadata(a,it).getJSONObject("local").getString("sha256")})).put("preparation","read-only decrypted retained local fixture; no UI flow claimed"))
 }
 @Test fun homeUsesCompactOverviewAndIconNavigation():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);D14UiFixture.screenshot("1030-home-before-or-after")
   assertNotNull("Home must expose compact real overview",Polish30Ui.fresh("home-overview"))
   assertNull("home omits decorative daily quotes",Polish30Ui.fresh("home-daily-quote"))
   for((tag,label)in listOf("nav-home" to "首页","nav-stories" to "故事","nav-ours" to "我们的")){
    val node=Polish30Ui.fresh(tag)!!;C01Fixture.safe("1030-nav-$tag.json",JSONObject().put("tag",tag).put("node",node.toString()).put("tree",org.json.JSONArray(Polish27Ui.walk(node){true}.map{it.toString()})));assertTrue("icon destination retains accessible name",node.contentDescription?.contains(label)==true)
    assertTrue("no visible bottom label",Polish27Ui.walk(node){it.text?.toString()==label}.isEmpty())
   }
   Polish30Ui.record("1030-home-result.json",r)
  }
 }
 @Test fun diaryDateOpensSelectorInsteadOfTextKeyboard():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);Polish30Ui.editor(r)
   Polish30Ui.tap("metadata-toggle");Polish30Ui.tap("editor-date");D14UiFixture.screenshot("1030-diary-date-before-or-after")
   assertNotNull("date field opens a real selector",Polish30Ui.fresh("editor-date-dialog"))
   Polish30Ui.tap("editor-date-cancel");assertFalse("calendar selection does not demand text IME",Layout26Ui.ime(s))
   Polish30Ui.record("1030-date-result.json",r)
  }
 }
 @Test fun writingPhotosAndSaveRoundTrip():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);Polish30Ui.nav(r,"home-write",Screen.EDITOR)
   val text="1030 合成日记：傍晚一起散步，把今天的光和照片留下。";D14UiFixture.text("editor-text",text)
   D14UiFixture.waitUntil("text persisted and real keyboard",25){r.state.value.editor?.fields?.optString("text")==text&&!r.state.value.formPending&&Layout26Ui.ime(s)}
   assertNotNull(Polish30Ui.fresh("submit"));D14UiFixture.screenshot("1030-writing-keyboard");FunctionalUi.hideIme(s)
   assertTrue(D14UiFixture.visibleText("save-state").contains("仅本机可见"));val date=r.state.value.editor!!.fields.getString("date")
   Polish30Ui.tap("metadata-toggle");Polish30Ui.tap("editor-date");D14UiFixture.screenshot("1030-writing-date-selector");Polish30Ui.tap("editor-date-cancel")
   assertEquals(date,r.state.value.editor!!.fields.getString("date"));Polish30Ui.tap("editor-date");Polish30Ui.tap("editor-date-confirm")
   Polish30Ui.tap("editor-time");D14UiFixture.screenshot("1030-writing-time-selector");Polish30Ui.tap("editor-time-cancel")
   assertTrue("blank time remains nullable",r.state.value.editor!!.fields.isNull("time"))
   D14UiFixture.text("editor-why","留住这一天");D14UiFixture.text("editor-mood","轻松");FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("supplement fields persisted",20){!r.state.value.formPending&&r.state.value.editor!!.fields.optString("mood")=="轻松"}
   Polish30Ui.tap("metadata-toggle");assertNull(Polish30Ui.fresh("extra-toggle"));assertEquals(text,r.state.value.editor!!.fields.getString("text"))
   for(i in 0..2){FunctionalUi.select(i);D14UiFixture.waitUntil("photo $i read through system picker",35){r.state.value.editor?.photos?.size==i+1&&!r.state.value.busy&&!r.state.value.formPending}}
   val original=r.state.value.editor!!.photos.map{it.attachmentId};Polish30Ui.tap("photo-order-toggle");Polish30Ui.tap("photo-down-${original[0]}")
   D14UiFixture.waitUntil("actual reordered draft",20){r.state.value.editor!!.photos.map{it.attachmentId}==listOf(original[1],original[0],original[2])}
   Polish30Ui.tap("photo-remove-${original[2]}");D14UiFixture.waitUntil("actual removal without extra confirmation",20){r.state.value.editor!!.photos.size==2}
   val expected=listOf(original[1],original[0]);D14UiFixture.screenshot("1030-photo-management");Polish30Ui.tap("photo-order-toggle")
   D14UiFixture.screenshot("1030-writing-local-draft");val id=r.state.value.id!!;Polish30Ui.tap("submit")
   D14UiFixture.waitUntil("actual service acknowledgment",60){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy}
   assertEquals("已保存",D14UiFixture.visibleText("save-state").trim());D14UiFixture.screenshot("1030-writing-saved")
   Polish30Ui.nav(r,"saved-entry-open",Screen.DETAIL);val entry=r.state.value.entry!!
   assertEquals(text,entry.getString("text"));assertEquals(date,entry.getString("date"));assertTrue(entry.isNull("time"));val photos=entry.getJSONArray("photos")
   assertEquals(expected,(0 until photos.length()).map{photos.getJSONObject(it).getString("attachmentId")})
   Polish27Ui.photoReady(0,photos.getJSONObject(0).getString("assetId"));D14UiFixture.screenshot("1030-saved-detail")
   val position=r.state.value.scroll;Polish30Ui.tap("detail-photo-0");D14UiFixture.waitUntil("viewer current entry",30){r.viewer.value?.entryId==id}
   Polish30Ui.tap("viewer-close");assertEquals(id,r.state.value.id);assertEquals(position,r.state.value.scroll)
   Polish30Ui.nav(r,"detail-edit",Screen.EDITOR);Polish30Ui.tap("metadata-toggle");assertEquals("轻松",r.state.value.editor!!.fields.optString("mood"));assertTrue(r.state.value.editor!!.fields.isNull("time"));Polish30Ui.tap("editor-date");Polish30Ui.tap("editor-date-cancel");Polish30Ui.tap("metadata-toggle")
   D14UiFixture.text("editor-text",text+"\n回来继续写一句。");D14UiFixture.waitUntil("existing edit persisted with actual keyboard",20){!r.state.value.formPending&&r.state.value.editor!!.fields.optString("text").contains("继续写")&&Layout26Ui.ime(s)}
   val saveBounds=Rect();Polish30Ui.fresh("submit")!!.getBoundsInScreen(saveBounds);var imeTop=0;s.onActivity{imeTop=it.windowManager.currentWindowMetrics.bounds.bottom-it.window.decorView.rootWindowInsets.getInsets(android.view.WindowInsets.Type.ime()).bottom};assertTrue("actual save action remains above keyboard",saveBounds.bottom<imeTop);D14UiFixture.screenshot("1030-edit-keyboard-save");Polish30Ui.tap("submit")
   D14UiFixture.waitUntil("existing edit acknowledged",60){r.state.value.editor?.operation?.state=="ACK"&&r.state.value.editor?.row?.lastAckRevision==r.state.value.editor?.row?.localRevision&&!r.state.value.busy}
   FunctionalUi.hideIme(s);Polish30Ui.nav(r,"page-back",Screen.DETAIL);assertTrue(r.state.value.entry!!.getString("text").contains("继续写"))
   C01Fixture.safe("1030-writing-result.json",JSONObject().put("passed",true).put("entryId",id).put("date",date).put("time",JSONObject.NULL).put("photoOrder",org.json.JSONArray(expected)).put("systemPicker",true).put("realKeyboard",true).put("createAndEditAcknowledged",true).put("viewerSameEntryAndPosition",true))
  }
 }
 @Test fun ourRoleDestinationsAndLogoutPreserveDraft():Unit=runBlocking {
  val results=org.json.JSONArray()
  D14UiFixture.launch().use{s->var r=Polish30Ui.peng(s)
   for(role in listOf("peng","ping","admin")){
    if(r.engine.state.value.accountKey!=role)r=Security1024Ui.login(s,role)
    if(r.state.value.screen !in listOf(Screen.HOME,Screen.STORIES,Screen.OURS))Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES)
    if(r.state.value.screen!=Screen.OURS)Polish30Ui.nav(r,"nav-ours",Screen.OURS)
    for(tag in listOf("ours-monthly","ours-album","ours-events","ours-wishes","ours-moods","ours-questions","ours-notes","ours-comment-drafts","ours-suggestions","ours-drafts","ours-conflicts","ours-trash","logout"))assertNotNull(D14UiFixture.node(tag))
    D14UiFixture.node("logout").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);Thread.sleep(500)
    assertEquals(role!="admin",Polish30Ui.fresh("ours-notifications")!=null)
    if(role=="admin")assertNotNull(D14UiFixture.node("ours-account-admin"))
    else assertNull(Polish30Ui.fresh("ours-account-admin"))
    assertNull(Polish30Ui.fresh("ours-account-security"))
    D14UiFixture.node("ours-screen").performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);Thread.sleep(500);D14UiFixture.screenshot("1030-$role-ours-top")
    D14UiFixture.node("logout").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);Thread.sleep(400);D14UiFixture.screenshot("1030-$role-ours-account")
    results.put(JSONObject().put("role",role).put("existingDestinations",true).put("adminEntries",role=="admin"));Polish30Ui.tap("logout");D14UiFixture.waitUntil("actual protected logout",30){r.engine.state.value.accountKey==null}
   }
   r=Security1024Ui.login(s,"peng");Polish30Ui.nav(r,"nav-home",Screen.HOME);val draft=r.state.value.homeDrafts.first{it.optString("id")=="ce4a49ef-9732-449c-abb2-d8ae2add56e3"};assertTrue(draft.optInt("photos")>0)
   C01Fixture.safe("1030-role-result.json",JSONObject().put("passed",true).put("roles",results).put("existingPhotoTextDraftRetained",draft.getString("id")))
  }
 }
 @Test fun saveStatesAndCatalogRetryUseActualRequests():Unit=runBlocking {
  fun gate(name:String,path:String,status:Int){C01Fixture.safe("1030-$name-ready.json",JSONObject().put("path",path).put("status",status));C01Fixture.waitFor("1030-$name-active")}
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);Polish30Ui.nav(r,"home-note-write",Screen.NOTE_EDITOR)
   D14UiFixture.text("note-text","1030 合成纸条：区分本机草稿、未确认与明确失败。");FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("note local draft durable",20){!r.notes.state.value.pending&&r.notes.state.value.text.contains("1030")}
   val sticker=r.state.value.catalogs!!.getJSONArray("stickers").let{a->(0 until a.length()).map{a.getJSONObject(it)}.first{it.optString("state")=="ready"&&(it.optBoolean("enabled")||it.optInt("enabled")==1)}}.getString("id")
   Polish30Ui.tap("note-pick-sticker");Polish30Ui.tap("note-sticker-$sticker");D14UiFixture.waitUntil("selected sticker persisted",20){!r.notes.state.value.pending&&r.notes.state.value.stickerId==sticker}
   val id=r.notes.state.value.id;Polish30Ui.nav(r,"note-editor-sheet-close",Screen.NOTES);Polish30Ui.tap("notes-drafts-summary")
   gate("catalog-fail",CATALOG_MANIFEST,503);Polish30Ui.nav(r,"note-draft-$id",Screen.NOTE_EDITOR)
   D14UiFixture.waitUntil("warm catalog restored on reentry",20){r.state.value.catalogPhase=="READY"}
   val warm=r.state.value.catalogs
   assertNotNull(warm)
   withContext(Dispatchers.Main.immediate){r.retryCatalogs(checkNotNull(r.state.value.stamp))}
   D14UiFixture.waitUntil("actual catalog GET failed",20){r.state.value.catalogPhase=="NETWORK_ERROR"}
   assertSame(warm,r.state.value.catalogs)
   assertEquals(sticker,r.notes.state.value.stickerId);assertNotNull(D14UiFixture.node("note-catalog-retry"));D14UiFixture.screenshot("1030-catalog-failed-selected-retained")
   gate("catalog-online","",0);Polish30Ui.tap("note-catalog-retry");D14UiFixture.waitUntil("retry GET recovered",25){r.state.value.catalogPhase=="READY"};assertEquals(sticker,r.notes.state.value.stickerId);assertNull(Polish30Ui.fresh("note-catalog-retry"));D14UiFixture.screenshot("1030-catalog-recovered")
   gate("save-pending",notePath(id),503);Polish30Ui.tap("note-save");D14UiFixture.waitUntil("actual HTTP save remains uncertain",30){r.notes.state.value.phase=="PENDING"&&!r.notes.state.value.pending}
   val frozen=r.notes.state.value.frozen;assertNotNull(frozen);assertTrue(D14UiFixture.visibleText("note-status").contains("保存结果待确认"));D14UiFixture.screenshot("1030-save-result-pending")
   gate("save-rejected",notePath(id),400);Polish30Ui.tap("note-save");D14UiFixture.waitUntil("actual HTTP rejection classified",30){r.notes.state.value.phase=="REVIEW_REQUIRED"&&!r.notes.state.value.pending}
   assertEquals(frozen,r.notes.state.value.frozen);assertTrue(D14UiFixture.visibleText("note-status").contains("保存失败"));assertNotNull(D14UiFixture.node("note-rejected-review"));D14UiFixture.screenshot("1030-save-definite-failure")
   gate("save-end","",0);C01Fixture.safe("1030-save-states-result.json",JSONObject().put("passed",true).put("noteId",id).put("stickerId",sticker).put("pendingAndRejectionSameOriginal",true).put("catalogSelectionRetained",true).put("faultsAtActualHttpGateway",true).put("pageStateInjected",false))
  }
 }
 @Test fun readingNavigationRetainsCurrentContexts():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);val item=r.state.value.panel!!.getJSONArray("entries").getJSONObject(0);val id=item.getString("id");val tag="home-entry-$id"
  D14UiFixture.node(tag).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);Thread.sleep(700)
   val before=Rect();Polish30Ui.fresh(tag)!!.getBoundsInScreen(before);val offset=r.state.value.scroll
   Polish30Ui.nav(r,tag,Screen.DETAIL);Polish30Ui.nav(r,"page-back",Screen.HOME)
   D14UiFixture.waitUntil("Home layout restores without revealing target",20){val b=Rect();Polish30Ui.fresh(tag)?.getBoundsInScreen(b);b.top==before.top&&r.state.value.scroll==offset}
   Polish30Ui.nav(r,"nav-stories",Screen.STORIES)
   if(r.state.value.searchOpen)Polish30Ui.tap("story-search-cancel")
   Polish30Ui.tap("stories-filters");Polish30Ui.tap("stories-clear-filters")
   D14UiFixture.waitUntil("ordinary list controls ready",20){!r.state.value.searchOpen&&r.state.value.reading==StoryReading()&&Polish30Ui.fresh("stories-filters-close")==null}
   D14UiFixture.screenshot("1030-stories");Polish30Ui.tap("story-search");val query=item.getString("text").take(12);D14UiFixture.text("story-filter",query);FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("actual matching search result",20){r.state.value.filter==query&&Polish30Ui.fresh("entry-row-$id")!=null}
   val reading=r.state.value.reading;Polish30Ui.nav(r,"entry-row-$id",Screen.DETAIL);Polish30Ui.nav(r,"page-back",Screen.STORIES)
   assertTrue(r.state.value.searchOpen);assertEquals(query,r.state.value.filter);assertEquals(reading,r.state.value.reading)
   Polish30Ui.tap("story-search-clear");assertTrue(r.state.value.searchOpen);assertNotNull(Polish30Ui.fresh("story-filter"));Polish30Ui.tap("story-search-cancel");assertFalse(r.state.value.searchOpen)
   Polish30Ui.nav(r,"nav-home",Screen.HOME);D14UiFixture.waitUntil("Home live meeting read completed",25){Polish30Ui.fresh("home-meeting-value")!=null&&!D14UiFixture.visibleText("home-meeting-value").contains("读取中")}
   D14UiFixture.waitUntil("known global counts loaded",45){!D14UiFixture.visibleText("core-pending-inline").contains("待读取")}
   D14UiFixture.screenshot("1030-home-loaded")
   C01Fixture.safe("1030-navigation-result.json",JSONObject().put("passed",true).put("entryId",id).put("homeOffset",offset).put("homeRenderedY",before.top).put("homeRenderedReturn",true).put("normalSearchDetailReturn",true).put("clearRetainsInput",true).put("searchFailure专项","not rerun"))
  }
 }
 @Test fun saveExistingWithKeyboardVisible():Unit=runBlocking {
  val prior=JSONObject(java.io.File(C01Fixture.context.filesDir,"f03026-1030-writing-result.json").readText());val id=prior.getString("entryId")
  D14UiFixture.launch().use{s->val r=Polish30Ui.peng(s);Polish30Ui.nav(r,"nav-stories",Screen.STORIES)
   if(r.state.value.searchOpen)Polish30Ui.tap("story-search-cancel")
   Polish30Ui.tap("story-search");D14UiFixture.text("story-filter","1030 合成日记");FunctionalUi.hideIme(s)
   Polish30Ui.nav(r,"entry-row-$id",Screen.DETAIL);val before=JSONObject(r.state.value.entry!!.toString());Polish30Ui.nav(r,"detail-edit",Screen.EDITOR)
   val text=before.getString("text")+"\n1030 键盘下保存。";D14UiFixture.text("editor-text",text)
   D14UiFixture.waitUntil("actual IME and persisted current revision",25){Layout26Ui.ime(s)&&!r.state.value.formPending&&r.state.value.editor!!.fields.optString("text")==text}
   val b=Rect();Polish30Ui.fresh("submit")!!.getBoundsInScreen(b);var imeTop=0;s.onActivity{imeTop=it.windowManager.currentWindowMetrics.bounds.bottom-it.window.decorView.rootWindowInsets.getInsets(android.view.WindowInsets.Type.ime()).bottom}
   assertTrue("save hit target above actual keyboard",b.bottom<imeTop);D14UiFixture.screenshot("1030-edit-keyboard-save")
   Polish30Ui.tap("submit");D14UiFixture.waitUntil("service acknowledges this exact edit",60){!r.state.value.busy&&r.state.value.editor?.operation?.state=="ACK"&&r.state.value.editor?.row?.localRevision==r.state.value.editor?.row?.lastAckRevision}
   FunctionalUi.hideIme(s);Polish30Ui.nav(r,"page-back",Screen.DETAIL);val after=r.state.value.entry!!;assertEquals(text,after.getString("text"));assertEquals(before.getJSONArray("photos").toString(),after.getJSONArray("photos").toString());assertEquals(before.getString("date"),after.getString("date"));assertTrue(after.isNull("time"));D14UiFixture.screenshot("1030-keyboard-save-readback")
   C01Fixture.safe("1030-keyboard-save-result.json",JSONObject().put("passed",true).put("entryId",id).put("actualImeDuringSave",true).put("saveBounds",b.toShortString()).put("imeTop",imeTop).put("photosAndNullableTimeKept",true))
  }
 }
}
