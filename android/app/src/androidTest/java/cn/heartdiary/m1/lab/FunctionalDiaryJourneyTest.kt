package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class FunctionalDiaryJourneyTest {
 @Test fun ordinaryLoginNinePhotosEditHistoryDeleteAndRestore()=runBlocking {
  val e=LabEngine.get(C01Fixture.context)
  D14UiFixture.launch().use { scenario ->
   FunctionalUi.login(scenario,e);val r=D14UiFixture.navigator(scenario);D14UiFixture.screenshot("ordinary-stories")
   D14UiFixture.click("new-draft");try{D14UiFixture.waitUntil("ordinary new editor"){r.state.value.editor!=null&&r.state.value.phase=="READY"}}catch(error:AssertionError){D14UiFixture.screenshot("new-editor-failure");C01Fixture.safe("new-editor-failure.json",JSONObject().put("screen",r.state.value.screen).put("phase",r.state.value.phase).put("engineDraft",e.state.value.stamp?.entityId).put("pageDraft",r.state.value.id).put("current",r.state.value.stamp?.let{r.current(it)}).put("feedback",D14UiFixture.find("page-feedback")?.text));throw error}
   for((field,value)in listOf("text" to "【示例】咖啡喝完以后，又沿着海边走了很久。没有什么特别的事，和你一起就很好。","date" to "2026-10-27","time" to "20:15","why" to "【示例】一起慢下来的普通周末。","mood" to "平静")){
    FunctionalUi.hideIme(scenario);D14UiFixture.text("editor-$field",value);D14UiFixture.waitUntil("visible field persisted: $field"){r.state.value.editor?.fields?.optString(field)==value&&!r.state.value.formPending}
   }
   FunctionalUi.hideIme(scenario);D14UiFixture.click("editor-favorite");D14UiFixture.waitUntil("favorite persisted"){r.state.value.editor?.fields?.optBoolean("favorite")==true&&!r.state.value.formPending};D14UiFixture.click("editor-memorial");D14UiFixture.waitUntil("memorial persisted"){r.state.value.editor?.fields?.optBoolean("memorial")==true&&!r.state.value.formPending};val id=r.state.value.id!!;assertNull(e.db.outbox().pending("peng",id))
   val chains=JSONArray()
   for(i in 0 until 9){FunctionalUi.select(i);D14UiFixture.waitUntil("private original $i",30){r.state.value.editor?.photos?.size==i+1&&!r.state.value.editor!!.pendingSelection};val p=r.state.value.editor!!.photos.last();val frozen=D13Fixture.manifest.getJSONObject(i);assertEquals(frozen.getString("H0"),p.local.sha256);assertEquals(frozen.getLong("bytes"),p.local.bytes);val uri=checkNotNull(C01Fixture.context.contentResolver.openInputStream(KnownImageProvider.uri(D13Fixture.document(i)))).use{it.readBytes()};val h=java.security.MessageDigest.getInstance("SHA-256").digest(uri).joinToString(""){"%02x".format(it)};assertEquals(p.local.sha256,h);chains.put(JSONObject().put("attachmentId",p.attachmentId).put("assetId",p.assetId).put("H0",h).put("Huri",h).put("Hlocal",p.local.sha256).put("bytes",p.local.bytes).put("cipherSha256",p.local.cipherSha256))}
   val before=r.state.value.editor!!.photos.map{it.attachmentId};D14UiFixture.click("photo-down-"+before.first());D14UiFixture.waitUntil("UI order persists"){r.state.value.editor!!.photos.map{it.attachmentId}==listOf(before[1],before[0])+before.drop(2)}
   val order=r.state.value.editor!!.photos.map{it.attachmentId};D14UiFixture.click("photo-order-toggle");if(D14UiFixture.node("metadata-toggle").stateDescription?.toString()=="已展开")D14UiFixture.click("metadata-toggle")
   D14UiFixture.node("save-state").performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id);D14UiFixture.screenshot("nine-editor-ordered")
   D14PhysicalInput.tap(scenario,"editor-text");D14UiFixture.waitUntil("actual nine-photo editor IME"){var shown=false;scenario.onActivity{shown=it.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true};shown};D14UiFixture.screenshot("nine-editor-ime");FunctionalUi.hideIme(scenario);D14UiFixture.click("submit")
   D14UiFixture.waitUntil("nine confirmed",90){r.state.value.editor?.operation?.state=="ACK"}
   val op=r.state.value.editor!!.operation!!.operationId;val snapshot=e.db.outbox().get("peng",op)!!.snapshotCipher
   val account=e.db.sessions().account("peng")!!;val token=e.sessions.token(account);fun photoIds(j:JSONObject)=(0 until j.getJSONArray("photos").length()).map{j.getJSONArray("photos").getJSONObject(it).getString("attachmentId")}
   val server=e.api.call("GET","/api/v2/entries/$id",token);assertEquals(200,server.status);assertEquals(order,photoIds(server.body));assertEquals("20:15",server.body.getString("time"))
   for(i in 0 until 9){val local=r.state.value.editor!!.photos.single{it.attachmentId==chains.getJSONObject(i).getString("attachmentId")}.local;val identity=D13Fixture.serverIdentity(e,local);chains.getJSONObject(i).put("Hserver",identity.getString("Hserver")).put("Hdownload",identity.getString("Hdownload")).put("actualDownloadBytes",identity.getLong("actualResponseBytes"))}
   D14UiFixture.click("nav-stories");D14UiFixture.waitUntil("list after submit"){r.state.value.screen==Screen.STORIES&&r.state.value.phase=="READY"};D14UiFixture.node("thumbnail-ready-$id");D14UiFixture.screenshot("list-real-thumbnail")
   D14PhysicalInput.tap(scenario,"entry-row-$id");D14UiFixture.waitUntil("detail from list"){r.state.value.id==id&&r.state.value.screen==Screen.DETAIL&&r.state.value.phase=="READY"};D14UiFixture.screenshot("ordinary-detail")
   D14PhysicalInput.tap(scenario,"detail-photo-0");D14UiFixture.waitUntil("original first"){r.viewer.value?.state?.value?.phase=="ORIGINAL"};FunctionalUi.textButton("下一张");D14UiFixture.waitUntil("same entry next original"){r.viewer.value?.state?.value?.index==1&&r.viewer.value?.state?.value?.phase=="ORIGINAL"};FunctionalUi.zoomDisplayedOriginal(scenario,r);D14UiFixture.waitUntil("actual touch zoom"){r.viewer.value?.state?.value?.phase=="DETAIL"};D14UiFixture.screenshot("ordinary-original-detail");assertEquals("original",r.viewer.value!!.view!!.lastDrawnVariant);D14PhysicalInput.tap(scenario,"viewer-close")
   D14UiFixture.click("detail-edit");D14UiFixture.waitUntil("editing same story"){r.state.value.screen==Screen.EDITOR&&r.state.value.editor!=null};D14UiFixture.text("editor-text","【示例】想把这个普通的下午，好好记下来。九张照片都保留着。");D14UiFixture.waitUntil("edit persisted"){r.state.value.editor?.fields?.optString("text")=="【示例】想把这个普通的下午，好好记下来。九张照片都保留着。"&&!r.state.value.formPending};D14PhysicalInput.back();D14UiFixture.click("submit");D14UiFixture.waitUntil("edited story confirmed",90){r.state.value.editor?.operation?.let{it.operationId!=op&&it.state=="ACK"}==true}
   assertEquals(snapshot,e.db.outbox().get("peng",op)!!.snapshotCipher)
   FunctionalUi.textButton("修改记录");D14UiFixture.waitUntil("history"){r.state.value.screen==Screen.HISTORY&&r.state.value.phase=="READY"};D14UiFixture.screenshot("ordinary-history");FunctionalUi.textButton("核对恢复此版本");FunctionalUi.textButton("确认 / 重试");D14UiFixture.waitUntil("history restored"){r.state.value.screen==Screen.DETAIL&&r.state.value.phase=="READY"}
   assertEquals("【示例】咖啡喝完以后，又沿着海边走了很久。没有什么特别的事，和你一起就很好。",r.state.value.entry!!.getString("text"));assertEquals(order,photoIds(r.state.value.entry!!))
   FunctionalUi.textButton("移入回收站");FunctionalUi.textButton("确认 / 重试");D14UiFixture.waitUntil("trash"){r.state.value.screen==Screen.TRASH&&r.state.value.phase=="READY"};D14UiFixture.screenshot("ordinary-trash");D14PhysicalInput.tap(scenario,"entry-row-$id");D14UiFixture.node("restore-entry");D14UiFixture.click("restore-entry");FunctionalUi.textButton("确认 / 重试");D14UiFixture.waitUntil("restored detail"){r.state.value.screen==Screen.DETAIL&&r.state.value.id==id&&r.state.value.phase=="READY"};assertEquals(order,photoIds(r.state.value.entry!!));D14UiFixture.screenshot("ordinary-restored-detail")
   C01Fixture.safe("functional-ui-journey.json",JSONObject().put("entryId",id).put("operationId",op).put("ordinaryFormLogin",true).put("allCreationActionsThroughUi",true).put("actualSystemPicker",true).put("orderedAttachments",JSONArray(order)).put("chains",chains).put("realThumbnail",true).put("currentEntryOriginalAndTouchZoom",true).put("editHistoryTrashRestore",true))
  }
 }
}
