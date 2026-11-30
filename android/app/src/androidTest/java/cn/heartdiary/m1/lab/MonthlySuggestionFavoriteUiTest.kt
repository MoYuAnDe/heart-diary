package cn.heartdiary.m1.lab

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.data.MonthlyMemoryRules
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * The host prepares a synthetic peng-owned entry (favorite=false, no local draft),
 * a month with no unfinished local form, and a valid stored pending suggestion.
 * Its single event must reference that entry and must not already exist in the month.
 * C01Fixture.file("monthly-suggestion-favorite-fixture-private.json") contains
 * month, entryId, suggestionId, resolution (accept/dismiss), optional eventId and
 * verifyPartner (default true). This test never seeds data or calls a write API.
 *
 * The reused 1020 native UI exposes favorite only in the editor. Each save changes
 * that checkbox alone; read-only assertions check all other entry fields and the
 * semantic monthly source snapshot. A pending suggestion has no source-open button,
 * so the ordinary stories card opens its exact referenced entry.
 */
class MonthlySuggestionFavoriteUiTest {
 private data class Fixture(val month:String,val entryId:String,val suggestionId:String,val resolution:String,val eventId:String?,val verifyPartner:Boolean)

 private fun fixture():Fixture {
  val j=JSONObject(C01Fixture.file("monthly-suggestion-favorite-fixture-private.json").readText())
  val f=Fixture(j.getString("month"),j.getString("entryId"),j.getString("suggestionId"),j.getString("resolution"),j.optString("eventId").takeIf{it.isNotBlank()},j.optBoolean("verifyPartner",true))
  require(MonthlyMemoryRules.month(f.month))
  require(f.entryId.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")))
  require(f.suggestionId.isNotBlank()&&f.suggestionId.length<=200)
  require(f.resolution in listOf("accept","dismiss"))
  return f
 }

 private fun rows(a:JSONArray)=(0 until a.length()).map{a.getJSONObject(it)}
 private fun canonical(value:Any?):String=when(value){
  null,JSONObject.NULL->"null"
  is JSONObject->value.keys().asSequence().toList().sorted().joinToString(",","{","}"){JSONObject.quote(it)+":"+canonical(value.get(it))}
  is JSONArray->(0 until value.length()).joinToString(",","[","]"){canonical(value.get(it))}
  is String->JSONObject.quote(value)
  else->value.toString()
 }
 private fun fields(j:JSONObject,keys:List<String>)=canonical(JSONObject().also{out->for(k in keys)out.put(k,j.opt(k)?:JSONObject.NULL)})
 private fun unchangedEntryFields(j:JSONObject)=fields(j,listOf("id","apiVersion","date","time","text","why","mood","moodOptionId","stickerId","memorial","owner_role","authorRole","author","photos","legacyOrder","legacyMetadata"))

 private fun click(s:ActivityScenario<MainActivity>,tag:String){
  FunctionalUi.hideIme(s)
  D14UiFixture.click(tag)
  D14UiFixture.instrumentation.waitForIdleSync()
 }
 private fun nav(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String,target:Screen){
  val nonce=r.state.value.stamp?.nonce
  click(s,tag)
  D14UiFixture.waitUntil("fresh ordinary favorite regression navigation: $tag",40){
   val p=r.state.value
   p.stamp?.let{it.nonce!=nonce&&r.current(it)}==true&&p.screen==target&&p.phase=="READY"&&!p.busy
  }
 }
 private suspend fun login(s:ActivityScenario<MainActivity>,role:String):DiaryScreenModel {
  val e=LabEngine.get(C01Fixture.context)
  if(e.state.value.accountKey!=null){
   val r=D14UiFixture.navigator(s)
   D14UiFixture.waitUntil("restored page or expired account resolved before ordinary login",40){e.state.value.accountKey==null||(r.state.value.phase!="LOADING"&&r.state.value.stamp?.let(r::current)==true)}
   if(e.state.value.accountKey!=null){
   for(step in 0 until 16){
    if(r.state.value.screen in listOf(Screen.HOME,Screen.STORIES,Screen.OURS))break
    val nonce=r.state.value.stamp?.nonce
    click(s,"page-back")
    D14UiFixture.waitUntil("leave restored page without submitting its original",40){r.state.value.stamp?.nonce!=nonce&&r.state.value.phase!="LOADING"&&r.state.value.stamp?.let(r::current)==true}
   }
   assertTrue("ordinary root page required before switching account",r.state.value.screen in listOf(Screen.HOME,Screen.STORIES,Screen.OURS))
   }
  }
  FunctionalUi.login(s,e,role,reconfirm=false)
  return D14UiFixture.navigator(s)
 }
 private fun openMonth(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,f:Fixture){
  nav(s,r,"nav-ours",Screen.OURS)
  nav(s,r,"ours-monthly",Screen.MONTHLY_MEMORIES)
  MonthlyMemoryUiInput.text(s,r,"monthly-month-input",f.month)
  nav(s,r,"monthly-open",Screen.MONTHLY_MEMORY)
  assertEquals(f.month,r.state.value.id)
  assertTrue("fixture month must not have an unfinished local form",r.state.value.panel!!.isNull("localDraft"))
 }
 private fun openEntry(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,f:Fixture){
  nav(s,r,"nav-stories",Screen.STORIES)
  click(s,"stories-month");click(s,"month-all")
  D14UiFixture.waitUntil("all dates selected before exact diary card"){
   val v=r.state.value.reading
   !v.calendar&&v.month==null&&v.day==null&&!v.unknownOnly
  }
  if(r.state.value.reading.favoritesOnly){
   click(s,"stories-favorites")
   D14UiFixture.waitUntil("favorite filter disabled before opening nonfavorite entry"){!r.state.value.reading.favoritesOnly}
  }
  if(r.state.value.filter.isNotBlank()){
   D14UiFixture.storyFilter("")
   D14UiFixture.waitUntil("ordinary story search cleared durably"){r.state.value.filter.isBlank()}
   FunctionalUi.hideIme(s)
  }
  // The retained fixture has many newer stories. Use the ordinary search control
  // rather than expecting its older row to be composed in the initial viewport.
  D14UiFixture.node("story-filter")
  D14PhysicalInput.type(s,"story-filter","1021")
  D14UiFixture.waitUntil("unique fixture diary shown by ordinary story search",40){r.state.value.filter=="1021"&&r.state.value.phase=="READY"&&!r.state.value.busy&&r.state.value.rows.any{it.optString("id")==f.entryId}}
  FunctionalUi.hideIme(s)
  assertTrue("fixture entry must appear in the real stories response",r.state.value.rows.any{it.optString("id")==f.entryId})
  nav(s,r,"entry-row-${f.entryId}",Screen.DETAIL)
  assertEquals(f.entryId,r.state.value.id)
  assertEquals(f.entryId,r.state.value.entry!!.getString("id"))
 }
 private suspend fun get(r:DiaryScreenModel,path:String):JSONObject {
  val e=r.engine
  val account=checkNotNull(e.db.sessions().account(checkNotNull(e.state.value.accountKey)))
  val reply=e.api.call("GET",path,e.sessions.token(account))
  assertEquals("read-only assertion must succeed: $path",200,reply.status)
  return reply.body
 }
 private suspend fun detail(r:DiaryScreenModel,f:Fixture)=get(r,"/api/v2/monthly-memories?month=${f.month}")
 private suspend fun entry(r:DiaryScreenModel,f:Fixture)=get(r,"/api/v2/entries/${f.entryId}")
 private suspend fun source(r:DiaryScreenModel,f:Fixture)=rows(get(r,"/api/v2/monthly-memories/sources?month=${f.month}").getJSONArray("items")).single{it.optString("kind")=="entry"&&it.optString("id")==f.entryId}

 private suspend fun assertPartnerEntryAndActivities(r:DiaryScreenModel,f:Fixture,authorEntry:JSONObject,partnerEntry:JSONObject):JSONArray {
  assertEquals("partner assertion must use ping's real session","ping",r.engine.state.value.accountKey)
  // Every shared field, including any future extension, must have the same key and value.
  // activityNotifications is the API's recipient-specific unread reference projection;
  // validate it independently against the recipient's actual notification list below.
  val sharedKeys=authorEntry.keys().asSequence().filter{it!="activityNotifications"}.toSet()
  assertEquals("partner diary must expose the complete shared field set",sharedKeys,partnerEntry.keys().asSequence().filter{it!="activityNotifications"}.toSet())
  for(key in sharedKeys.sorted())assertEquals("partner shared diary field must be identical: $key",canonical(authorEntry.get(key)),canonical(partnerEntry.get(key)))
  assertEquals(f.entryId,partnerEntry.getString("id"))
  assertEquals("partner must read the final favorite state",authorEntry.getBoolean("favorite"),partnerEntry.getBoolean("favorite"))
  assertFalse("final shared diary must remain unfavorited",partnerEntry.getBoolean("favorite"))
  assertEquals("partner must read the exact final entity revision",authorEntry.getLong("revision"),partnerEntry.getLong("revision"))
  assertEquals("partner must read the exact final order revision",authorEntry.getLong("orderRevision"),partnerEntry.getLong("orderRevision"))
  assertEquals("author must not receive their own entry-created activity",0,authorEntry.getJSONArray("activityNotifications").length())

  val refs=rows(partnerEntry.getJSONArray("activityNotifications"))
  assertTrue("new peng-owned fixture entry must carry ping's unread creation activity",refs.isNotEmpty())
  val wanted=refs.map{ref->
   assertEquals("activity reference must carry its exact ID and revision",setOf("id","revision"),ref.keys().asSequence().toSet())
   assertTrue(ref.getString("id").isNotBlank())
   assertTrue(ref.getLong("revision")>0)
   ref.getString("id")
  }.toSet()
  assertEquals("partner activity references must not contain duplicate IDs",refs.size,wanted.size)
  val found=mutableMapOf<String,JSONObject>()
  val cursors=mutableSetOf<String>()
  var cursor:String?=null
  // The notification API returns at most 20 rows. Follow real cursors only until
  // every advertised reference is found; a missing ID or repeated cursor fails.
  for(page in 0 until 50){
   val path="/api/v2/notifications?scope=all"+(cursor?.let{"&cursor="+java.net.URLEncoder.encode(it,"UTF-8")}?:"")
   val result=get(r,path)
   val notifications=rows(result.getJSONArray("notifications"))
   assertTrue("notification list must respect its page size",notifications.size<=20)
   for(notification in notifications){
    assertEquals("list must belong to the authenticated partner","ping",notification.getString("recipientRole"))
    val id=notification.getString("id")
    if(id in wanted){
     assertNull("notification cursor must not repeat a referenced ID",found.put(id,notification))
    }
   }
   if(found.keys==wanted)break
   val next=result.optString("nextCursor").takeUnless{it.isBlank()||it=="null"}?:break
   assertTrue("notification cursors must make bounded forward progress",cursors.add(next))
   cursor=next
  }
  assertEquals("every partner diary activity ID must exist in ping's real notification list",wanted,found.keys)
  return JSONArray(refs.map{ref->
   val notification=checkNotNull(found[ref.getString("id")])
   assertEquals("partner activity must reference the listed notification revision",ref.getLong("revision"),notification.getLong("revision"))
   assertEquals("entry_created",notification.getString("type"))
   assertEquals("entry",notification.getString("entityType"))
   assertEquals("activity must target this exact diary",f.entryId,notification.getString("entityId"))
   assertEquals("ping",notification.getString("recipientRole"))
   assertEquals("peng",notification.getString("actorRole"))
   assertEquals("entry_created:${f.entryId}:peng",notification.getString("eventKey"))
   assertTrue("entry-created activity must not target a different parent",notification.isNull("parentEntityId"))
   assertTrue("advertised unread activity must still be unread",notification.isNull("readAt"))
   assertEquals("creation activity metadata must match the shared diary date",partnerEntry.getString("date"),notification.getJSONObject("metadata").getString("date"))
   JSONObject().put("id",ref.getString("id")).put("revision",ref.getLong("revision"))
    .put("recipientRole",notification.getString("recipientRole")).put("actorRole",notification.getString("actorRole"))
    .put("type",notification.getString("type")).put("entityType",notification.getString("entityType")).put("entityId",notification.getString("entityId"))
  })
 }

 private fun assertPending(r:DiaryScreenModel,f:Fixture,before:JSONObject,observed:JSONObject){
  assertEquals("favorite alone must preserve the complete monthly projection",canonical(before),canonical(observed))
  assertEquals("fresh UI month must match the read-only service projection",canonical(observed),canonical(r.state.value.entry))
  assertTrue(rows(observed.getJSONArray("pendingSuggestions")).any{it.getString("id")==f.suggestionId})
  assertNotNull(D14UiFixture.node("monthly-suggestion-${f.suggestionId}"))
  val accept=D14UiFixture.node("monthly-accept-${f.suggestionId}")
  accept.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
  D14UiFixture.instrumentation.waitForIdleSync()
  assertTrue("preserved pending suggestion must remain adoptable",D14UiFixture.node("monthly-accept-${f.suggestionId}").isEnabled)
  assertTrue("preserved pending suggestion must remain dismissible",D14UiFixture.node("monthly-dismiss-${f.suggestionId}").isEnabled)
 }
 private suspend fun toggleFavorite(s:ActivityScenario<MainActivity>,r:DiaryScreenModel,f:Fixture,wanted:Boolean,before:JSONObject):JSONObject {
  openEntry(s,r,f)
  assertEquals(canonical(before),canonical(r.state.value.entry))
  assertEquals(!wanted,before.getBoolean("favorite"))
  nav(s,r,"detail-edit",Screen.EDITOR)
  D14UiFixture.waitUntil("editable current fixture draft has finished its initial read",40){
   val p=r.state.value;val d=p.editor
   d!=null&&d.sourceCurrent&&!d.pendingSelection&&!p.busy&&!p.formPending&&p.entry?.getLong("revision")==before.getLong("revision")
  }
  val draft=checkNotNull(r.state.value.editor)
  val previousOperation=draft.operation
  assertTrue("this test must not submit a previous pending operation",previousOperation==null||previousOperation.state=="ACK"&&draft.row.lastAckRevision==draft.row.localRevision)
  assertEquals(unchangedEntryFields(before),unchangedEntryFields(JSONObject(draft.fields.toString()).apply{
   // Draft fields contain editable metadata; identity and photos remain in their own rows.
   for(k in listOf("id","apiVersion","owner_role","authorRole","author","photos","legacyOrder","legacyMetadata"))put(k,before.opt(k)?:JSONObject.NULL)
  }))
  val nonce=r.state.value.stamp?.nonce
  val oldOperation=previousOperation?.operationId
  FunctionalUi.hideIme(s)
  D14PhysicalInput.tap(s,"editor-favorite")
  D14UiFixture.waitUntil("single ordinary favorite checkbox change is durably retained",40){
   assertEquals("favorite edit must stay on the same editor page",nonce,r.state.value.stamp?.nonce)
   !r.state.value.formPending&&r.state.value.editor?.fields?.getBoolean("favorite")==wanted
  }
  assertEquals(wanted,D14UiFixture.node("editor-favorite").isChecked)
  val changedRevision=checkNotNull(r.state.value.editor).row.localRevision
  D14PhysicalInput.tap(s,"submit")
  D14UiFixture.waitUntil("new explicit favorite-only editor save is acknowledged",60){
   val p=r.state.value;val d=p.editor;val op=d?.operation
   d!=null&&op!=null&&p.stamp?.nonce==nonce&&!p.busy&&!p.formPending&&op.state=="ACK"&&op.operationId!=oldOperation&&op.submitRevision==changedRevision&&d.row.lastAckRevision==changedRevision
  }
  val after=entry(r,f)
  assertEquals(wanted,after.getBoolean("favorite"))
  assertEquals("only one explicit diary revision is saved",before.getLong("revision")+1,after.getLong("revision"))
  assertEquals("favorite toggle must preserve all other diary fields and photos",unchangedEntryFields(before),unchangedEntryFields(after))
  nav(s,r,"page-back",Screen.DETAIL)
  assertEquals(wanted,r.state.value.entry!!.getBoolean("favorite"))
  nav(s,r,"page-back",Screen.STORIES)
  return after
 }
 private fun assertResolved(r:DiaryScreenModel,f:Fixture,before:JSONObject,proposal:JSONObject,event:JSONObject,observed:JSONObject){
  assertEquals(before.getLong("revision")+1,observed.getLong("revision"))
  assertFalse("explicitly handled suggestion must stay absent",rows(observed.getJSONArray("pendingSuggestions")).any{it.getString("id")==f.suggestionId})
  assertEquals(canonical(observed),canonical(r.state.value.entry))
  assertNull(D14UiFixture.find("monthly-accept-${f.suggestionId}"))
  assertNull(D14UiFixture.find("monthly-dismiss-${f.suggestionId}"))
  val events=rows(observed.getJSONArray("events"))
  if(f.resolution=="accept"){
   val saved=events.single{it.getString("id")==event.getString("id")}
   val normalized=JSONObject(event.toString()).put("title",event.getString("title").trim()).put("body",event.getString("body").trim())
   val keys=listOf("id","dateStart","dateEnd","datePrecision","title","body","sourceRefs")
   assertEquals("adoption must save the displayed proposal with its original source reference",fields(normalized,keys),fields(saved,keys))
   assertEquals("active",saved.getString("status"))
   assertEquals("generated",saved.getString("origin"))
   assertNotNull(D14UiFixture.node("monthly-event-${event.getString("id")}"))
   assertEquals(if(proposal.has("summary"))proposal.getString("summary")else before.getString("summary"),observed.getString("summary"))
  }else{
   assertEquals("ignoring must preserve existing cards",canonical(before.getJSONArray("events")),canonical(observed.getJSONArray("events")))
   assertEquals(before.getString("summary"),observed.getString("summary"))
   assertFalse(events.any{it.getString("id")==event.getString("id")})
  }
 }

 @Test fun ordinaryFavoriteTogglesKeepPendingSuggestionAndResolutionSurvivesReentry()=runBlocking {
  val f=fixture()
  D14UiFixture.launch().use{s->
   var r=login(s,"peng")
   assertNull("host must use a new synthetic entry without an old local draft",r.engine.db.drafts().get("peng",f.entryId))
   openMonth(s,r,f)
   val before=detail(r,f)
   val proposal=rows(before.getJSONArray("pendingSuggestions")).single{it.getString("id")==f.suggestionId}
   assertEquals("host must prepare a currently adoptable pending proposal",before.getLong("revision"),proposal.getLong("baseRevision"))
   assertEquals("fixture proposal needs one event for this exact diary",1,proposal.getJSONArray("events").length())
   val proposedEvent=proposal.getJSONArray("events").getJSONObject(0)
   f.eventId?.let{assertEquals(it,proposedEvent.getString("id"))}
   assertTrue("proposal must actually reference the opened diary",rows(proposedEvent.getJSONArray("sourceRefs")).any{it.optString("kind")=="entry"&&it.optString("id")==f.entryId})
   assertFalse("fixture proposal must introduce its own new event",rows(before.getJSONArray("events")).any{it.getString("id")==proposedEvent.getString("id")})
   val initialEntry=entry(r,f)
   assertEquals("peng",initialEntry.optString("owner_role",initialEntry.optString("authorRole")))
   assertFalse(initialEntry.getBoolean("favorite"))
   val initialSource=source(r,f)
   assertEquals("stored proposal must reference the current semantic diary revision",initialSource.getString("revision"),rows(proposedEvent.getJSONArray("sourceRefs")).single{it.optString("kind")=="entry"&&it.optString("id")==f.entryId}.getString("revision"))
   assertPending(r,f,before,before)
   D14UiFixture.screenshot("monthly-favorite-01-pending")

   val favorited=toggleFavorite(s,r,f,true,initialEntry)
   openMonth(s,r,f)
   nav(s,r,"monthly-detail-refresh",Screen.MONTHLY_MEMORY)
   assertPending(r,f,before,detail(r,f))
   assertEquals("favorite must keep the semantic source snapshot",canonical(initialSource),canonical(source(r,f)))
   D14UiFixture.screenshot("monthly-favorite-02-still-pending")

   val unfavorited=toggleFavorite(s,r,f,false,favorited)
   openMonth(s,r,f)
   nav(s,r,"monthly-detail-refresh",Screen.MONTHLY_MEMORY)
   assertPending(r,f,before,detail(r,f))
   assertEquals("removing favorite must keep the semantic source snapshot",canonical(initialSource),canonical(source(r,f)))
   D14UiFixture.screenshot("monthly-favorite-03-unfavorite-still-pending")

   FunctionalUi.hideIme(s)
   D14PhysicalInput.tap(s,"monthly-${f.resolution}-${f.suggestionId}")
   assertNotNull(D14UiFixture.node("monthly-danger-confirm"))
   // Only the normal visible confirmation commits the chosen monthly action.
   nav(s,r,"monthly-danger-confirm",Screen.MONTHLY_MEMORY)
   val resolved=detail(r,f)
   assertResolved(r,f,before,proposal,proposedEvent,resolved)
   nav(s,r,"monthly-back-list",Screen.MONTHLY_MEMORIES)
   nav(s,r,"monthly-row-${f.month}",Screen.MONTHLY_MEMORY)
   val reentered=detail(r,f)
   assertEquals("ordinary month reentry must retain the confirmed result",canonical(resolved),canonical(reentered))
   assertResolved(r,f,before,proposal,proposedEvent,reentered)
   assertEquals(canonical(unfavorited),canonical(entry(r,f)))
   D14UiFixture.screenshot("monthly-favorite-04-resolved-reentered")

   var partnerActivities=JSONArray()
   if(f.verifyPartner){
    r=login(s,"ping")
    openMonth(s,r,f)
    nav(s,r,"monthly-detail-refresh",Screen.MONTHLY_MEMORY)
    val shared=detail(r,f)
    assertEquals("partner must read the same shared result",canonical(resolved),canonical(shared))
    assertResolved(r,f,before,proposal,proposedEvent,shared)
    partnerActivities=assertPartnerEntryAndActivities(r,f,unfavorited,entry(r,f))
    D14UiFixture.screenshot("monthly-favorite-05-ping-shared")
   }
   C01Fixture.safe("monthly-suggestion-favorite-result.json",JSONObject()
    .put("month",f.month).put("entryId",f.entryId).put("suggestionId",f.suggestionId).put("eventId",proposedEvent.getString("id"))
    .put("resolution",f.resolution).put("initialMonthlyRevision",before.getLong("revision")).put("resolvedMonthlyRevision",resolved.getLong("revision"))
    .put("entryRevisionBefore",initialEntry.getLong("revision")).put("entryRevisionFavorited",favorited.getLong("revision")).put("entryRevisionUnfavorited",unfavorited.getLong("revision"))
    .put("pendingAfterFavorite",true).put("pendingAfterUnfavorite",true).put("sourceSnapshotUnchanged",true).put("otherEntryFieldsUnchanged",true)
    .put("explicitConfirmation",true).put("monthReentryConfirmed",true).put("partnerRead",f.verifyPartner).put("partnerActivityNotifications",partnerActivities)
    .put("favoriteControl","editor-favorite").put("favoriteSaveControl","submit").put("ordinaryUi",true).put("readOnlyApiAssertions",true).put("productStateInjected",false))
  }
 }
}
