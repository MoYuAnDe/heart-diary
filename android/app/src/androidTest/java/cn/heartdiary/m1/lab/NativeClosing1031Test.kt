package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

/** Actual native routes and inputs. No setContent, page injection, direct edits or service calls. */
class NativeClosing1031Test {
 private fun tap(tag:String)=Polish30Ui.tap(tag)
 private fun nav(r:DiaryScreenModel,tag:String,to:Screen){Polish30Ui.nav(r,tag,to);assertEquals("actual $to read completed","READY",r.state.value.phase)}
 private fun shot(tag:String,name:String)=Polish31Ui.modalShot("$tag-dialog",name,listOf("$tag-cancel","$tag-confirm"))
 private fun year(tag:String,y:Int,capture:Boolean=false){
  tap("$tag-pick-year")
  if(capture)Polish31Ui.modalShot("$tag-year-dialog","1031-year-grid",listOf("$tag-year-current","$tag-year-ranges","$tag-year-cancel"))
  tap("$tag-year-ranges");Polish31Ui.point("$tag-century-${(y-1)/100*100+1}");Polish31Ui.point("$tag-decade-${(y-1)/10*10+1}")
  if(capture)Polish31Ui.modalShot("$tag-year-dialog","1031-history-years",listOf("$tag-year-$y","$tag-year-cancel"))
  Polish31Ui.point("$tag-year-$y");D14UiFixture.waitUntil("nested year closes"){Polish30Ui.fresh("$tag-year-dialog")==null}
 }
 private fun calendarDay(tag:String,y:Int,day:Int){
  fun node():AccessibilityNodeInfo? {
   val root=D14UiFixture.instrumentation.uiAutomation.windows.filter{it.root?.packageName?.toString()==C01Fixture.context.packageName}.maxByOrNull{it.layer}?.root
   return Polish27Ui.walk(root){n->val t=listOfNotNull(n.text?.toString(),n.contentDescription?.toString()).joinToString(" ");n.isVisibleToUser&&t.contains(y.toString())&&(Regex("\\b$day\\b").containsMatchIn(t)||t.contains("${day}日"))}.firstOrNull()
  }
  D14UiFixture.waitUntil("actual historical calendar day"){D14UiFixture.instrumentation.uiAutomation.clearCache();node()!=null}
  var n=node();var clicked=false
  while(n!=null&&!clicked){clicked=n.performAction(AccessibilityNodeInfo.ACTION_CLICK);n=n.parent}
  assertTrue("real historical day click",clicked)
 }
 private fun ours(r:DiaryScreenModel){nav(r,"nav-ours",Screen.OURS)}

 @Test fun pointOnlyDatesReadBackAndRealPopups():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish31Ui.peng(s)
   ours(r);nav(r,"ours-album",Screen.ALBUM);tap("album-filter-year");tap("album-filter-value")
   val original=r.state.value.filter;year("album-filter-value",1978,true)
   assertEquals("not applied before outer confirmation",original,r.state.value.filter)
   shot("album-filter-value","1031-year-confirmation");tap("album-filter-value-cancel")
   assertEquals(original,r.state.value.filter)
   tap("album-filter-value");year("album-filter-value",1978);tap("album-filter-value-confirm")
   assertTrue(D14UiFixture.visibleText("album-filter-value").contains("1978"))
   nav(r,"album-filter-apply",Screen.ALBUM);assertEquals("year:1978",r.state.value.filter)
   C01Fixture.safe("1031-year-read.json",JSONObject().put("filter",r.state.value.filter).put("rows",r.state.value.rows.size).put("yearDigitsTyped",false).put("actualRead",true))
   nav(r,"page-back",Screen.OURS);nav(r,"ours-monthly",Screen.MONTHLY_MEMORIES)
   val originalMonth=D14UiFixture.visibleText("monthly-month-input")
   tap("monthly-month-input");year("monthly-month-input",1969);tap("monthly-month-input-month-7")
   shot("monthly-month-input","1031-month-picker");tap("monthly-month-input-cancel")
   assertEquals(originalMonth,D14UiFixture.visibleText("monthly-month-input"))
   tap("monthly-month-input");year("monthly-month-input",1969);tap("monthly-month-input-month-7");tap("monthly-month-input-confirm")
   nav(r,"monthly-open",Screen.MONTHLY_MEMORY);assertEquals("1969-07",r.state.value.id)
   C01Fixture.safe("1031-month-read.json",JSONObject().put("month",r.state.value.id).put("actualRead",true).put("sharedSave",false).put("cancelPreserved",true))
   nav(r,"page-back",Screen.MONTHLY_MEMORIES);nav(r,"page-back",Screen.OURS);nav(r,"ours-events",Screen.EVENTS);nav(r,"event-new",Screen.EVENT_EDITOR)
   val title="1031 历史日期合成 ${UUID.randomUUID().toString().take(8)}"
   D14UiFixture.text("event-title",title);FunctionalUi.hideIme(s);tap("event-type-meeting")
   assertEquals("",r.events.state.value.date);assertEquals("",r.events.state.value.endDate)
   tap("event-date");year("event-date",1978);calendarDay("event-date",1978,15)
   shot("event-date","1031-day-calendar");tap("event-date-cancel");assertEquals("",r.events.state.value.date)
   tap("event-date");year("event-date",1978);calendarDay("event-date",1978,15);tap("event-date-confirm")
   val expected="1978-${YearMonth.now(ZoneId.of("Asia/Shanghai")).monthValue.toString().padStart(2,'0')}-15"
   D14UiFixture.waitUntil("selected historical date durable"){!r.events.state.value.pending&&r.events.state.value.date==expected}
   tap("event-end-date");tap("event-end-date-cancel");assertEquals("",r.events.state.value.endDate)
   val id=r.events.state.value.id;tap("event-save")
   D14UiFixture.waitUntil("actual historical save acknowledged",50){r.events.state.value.phase=="SAVED"&&!r.events.state.value.pending}
   nav(r,"event-done",Screen.EVENTS);nav(r,"event-row-$id",Screen.EVENT_EDITOR)
   assertEquals(expected,r.events.state.value.date);assertEquals(expected,r.events.state.value.remote!!.getString("date"));assertEquals("",r.events.state.value.endDate)
   D14UiFixture.screenshot("1031-historical-readback")
   C01Fixture.safe("1031-day-save.json",JSONObject().put("id",id).put("date",expected).put("remoteDate",r.events.state.value.remote!!.getString("date")).put("endDate","").put("actualSaveAndReentry",true).put("yearDigitsTyped",false))
  }
 }

 @Test fun optionalTimeAndUnknownPhotoRemainUnchanged():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Polish31Ui.peng(s);nav(r,"home-write",Screen.EDITOR)
   val marker="1031 可空时间检查 ${UUID.randomUUID().toString().take(8)}";D14UiFixture.text("editor-text",marker);FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("durable actual local diary"){!r.state.value.formPending&&r.state.value.editor?.fields?.optString("text")==marker}
   val id=r.state.value.id;val before=r.state.value.editor!!.fields.toString();assertTrue(r.state.value.editor!!.fields.isNull("time"))
   tap("metadata-toggle");tap("editor-time");shot("editor-time","1031-optional-time-popup");tap("editor-time-cancel")
   assertEquals(before,r.state.value.editor!!.fields.toString());assertTrue(r.state.value.editor!!.fields.isNull("time"))
   nav(r,"page-back",Screen.HOME);nav(r,"home-continue",Screen.EDITOR);assertEquals(id,r.state.value.id);assertEquals(marker,r.state.value.editor!!.fields.getString("text"));assertTrue(r.state.value.editor!!.fields.isNull("time"))
   nav(r,"page-back",Screen.HOME);ours(r);nav(r,"ours-album",Screen.ALBUM)
   val drafts=r.state.value.panel!!.getJSONArray("drafts");val unknown=(0 until drafts.length()).map{drafts.getJSONObject(it)}.firstOrNull{it.optString("precision")=="unknown"&&it.optString("date").isEmpty()&&it.isNull("frozen")}
   val preparation=if(unknown!=null)"existing synthetic local original via real draft entry" else "one synthetic photo selected through real Android picker; local preparation only"
   if(unknown!=null){tap("album-drafts-summary");nav(r,"album-draft-${unknown.getString("batchId")}",Screen.ALBUM_EDITOR)}
   else{FunctionalUi.select(0,"album-add");D14UiFixture.waitUntil("real picker local synthetic original",60){r.album.state.value.forms.size==1&&!r.album.state.value.busy}}
   val f=r.album.state.value.forms.first{it.precision=="unknown"&&it.frozen==null};val photoId=f.id;val batch=r.album.state.value.batchId
   assertEquals("",f.date);assertNull(Polish30Ui.fresh("album-date-$photoId"));assertNull(f.frozen)
   nav(r,"album-done",Screen.ALBUM);tap("album-drafts-summary");nav(r,"album-draft-$batch",Screen.ALBUM_EDITOR)
   val reopened=r.album.state.value.forms.single{it.id==photoId};assertEquals("unknown",reopened.precision);assertEquals("",reopened.date);assertEquals(f.caption,reopened.caption);assertNull(reopened.frozen)
   C01Fixture.safe("1031-null-and-unknown.json",JSONObject().put("diaryDraft",id).put("time",JSONObject.NULL).put("openCancelAndDraftReturn",true).put("photoId",photoId).put("photoPrecision",reopened.precision).put("photoDate",reopened.date).put("actualLocalReentry",true).put("preparation",preparation).put("sharedSave",false))
  }
 }

 @Test fun remindersAndRenamedRetryKeepOriginalRequest():Unit=runBlocking {
  fun gate(name:String,path:String="",status:Int=0){C01Fixture.safe("1031-$name-ready.json",JSONObject().put("path",path).put("status",status));C01Fixture.waitFor("1031-$name-active")}
  D14UiFixture.launch().use{s->val r=Polish31Ui.peng(s)
   D14UiFixture.waitUntil("existing reminder counts ready",45){D14UiFixture.visibleText("core-pending-inline").let{!it.contains("待读取")}}
   val accessible=D14UiFixture.visibleText("core-pending-inline");D14UiFixture.screenshot("1031-home-light-reminder");tap("core-pending-inline")
   val detail=D14UiFixture.visibleText("pending-changes-list");assertTrue(detail.contains("全部记录"));assertTrue(detail.contains("项"));assertTrue(detail.contains("份"))
   val expectedOps=Regex("(\\d+) 项操作待确认").find(accessible)!!.groupValues[1];val expectedReviews=Regex("(\\d+) 份内容待核对").find(accessible)!!.groupValues[1]
   assertTrue(detail.contains("操作待确认 · $expectedOps 项"));assertTrue(detail.contains("核对事项 · $expectedReviews 份"));
   Polish31Ui.modalShot("pending-changes-list","1031-reminder-details",listOf("pending-review-open"))
   D14UiFixture.instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
   D14UiFixture.waitUntil("reminder dismissed"){Polish30Ui.fresh("pending-changes-list")==null}
   nav(r,"home-note-write",Screen.NOTE_EDITOR);D14UiFixture.text("note-text","1031 合成纸条：只核对重试文案与原请求。 "+UUID.randomUUID().toString().take(8));FunctionalUi.hideIme(s)
   D14UiFixture.waitUntil("actual local note durable"){!r.notes.state.value.pending&&r.notes.state.value.text.contains("1031")}
   assertEquals("草稿已保存，仅本机可见",D14UiFixture.visibleText("note-status").trim())
   val id=r.notes.state.value.id;val path=notePath(id)
   gate("save-pending",path,503);tap("note-save");D14UiFixture.waitUntil("controlled actual PUT uncertain",30){r.notes.state.value.phase=="PENDING"&&!r.notes.state.value.pending}
   val frozen=r.notes.state.value.frozen!!;assertEquals("保存结果待确认",D14UiFixture.visibleText("note-status").trim());assertEquals("重试发送",D14UiFixture.visibleText("note-save").trim())
   D14UiFixture.screenshot("1031-retry-original-send");gate("save-rejected",path,400);tap("note-save")
   D14UiFixture.waitUntil("controlled explicit refusal",30){r.notes.state.value.phase=="REVIEW_REQUIRED"&&!r.notes.state.value.pending}
   assertEquals(frozen,r.notes.state.value.frozen);assertEquals("保存失败",D14UiFixture.visibleText("note-status").trim());assertNotNull(Polish30Ui.fresh("note-rejected-review"));tap("status-reason-open");assertTrue(D14UiFixture.visibleText("status-reason").contains("服务未接受"));D14UiFixture.screenshot("1031-refusal-reason")
   gate("save-end");C01Fixture.safe("1031-retry-result.json",JSONObject().put("noteId",id).put("sameFrozenOriginal",true).put("operationUnits",expectedOps).put("contentUnits",expectedReviews).put("localPendingRefusedDistinct",true).put("pageStateInjected",false))
  }
 }

 @Test fun datePermissionsAndDraftSurviveRoleReturns():Unit=runBlocking {
  D14UiFixture.launch().use{s->var r=Polish31Ui.peng(s);val rows=org.json.JSONArray()
   for(role in listOf("peng","ping","admin")){
    if(r.engine.state.value.accountKey!=role)r=Polish30Ui.login(s,role)
    if(r.state.value.screen!=Screen.OURS)nav(r,"nav-ours",Screen.OURS)
    D14UiFixture.waitUntil("actual ordinary role profile controls"){Polish30Ui.fresh("ours-screen")!=null}
    assertEquals(role=="admin",Polish30Ui.fresh("edit-start")!=null)
    assertNotNull(Polish30Ui.fresh("edit-profile-${if(role=="admin")"peng"else role}"))
    if(role=="admin"){
     nav(r,"edit-start",Screen.START_DATE);val before=r.couple.state.value
     tap("relationship-date");year("relationship-date",1977);tap("relationship-date-cancel")
     assertEquals(before.date,r.couple.state.value.date);assertEquals(before.frozen,r.couple.state.value.frozen)
     nav(r,"page-back",Screen.OURS)
    }
    rows.put(JSONObject().put("role",role).put("adminDateEntry",role=="admin"))
   }
   r=Polish30Ui.login(s,"peng");nav(r,"nav-home",Screen.HOME)
   assertTrue(r.state.value.homeDrafts.any{it.optString("id")=="ce4a49ef-9732-449c-abb2-d8ae2add56e3"&&it.optInt("photos")>0})
   C01Fixture.safe("1031-role-return.json",JSONObject().put("roles",rows).put("protectedOriginalDraftStillListed",true).put("adminDateCancelOnly",true))
  }
 }
}
