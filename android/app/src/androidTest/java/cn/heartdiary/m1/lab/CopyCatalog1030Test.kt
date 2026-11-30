package cn.heartdiary.m1.lab

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.ui.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real composables, in-memory projections only; actions are captured without HTTP or cache writes. */
class CopyCatalog1030Test {
 private val stamp=PageStamp(RequestStamp("peng","copy-test-device",1,"copy-test-scope","copy-test-epoch"))
 private fun catalog()=JSONObject().put("moods",JSONArray()
  .put(JSONObject().put("id","enabled-mood").put("label","轻松").put("enabled",true))
  .put(JSONObject().put("id","historical-mood").put("label","旧心情").put("enabled",false)))
  .put("stickers",JSONArray())

 private fun render(content:@Composable (DiaryScreenModel)->Unit,check:(DiaryScreenModel)->Unit)=runBlocking {
  val repo=DiaryScreenModel(LabEngine.get(C01Fixture.context))
  repo.state.value=DiaryPage(stamp=stamp,phase="READY",catalogs=catalog(),catalogPhase="READY")
  D14UiFixture.launch().use{scenario->
   scenario.onActivity{activity->activity.setContent{DiaryTheme{
    Column(Modifier.fillMaxSize().safeDrawingPadding().semantics{testTagsAsResourceId=true}){content(repo)}
   }}}
   D14UiFixture.instrumentation.waitForIdleSync()
   try{check(repo)}finally{repo.close()}
  }
 }

 @Test fun readyCatalogOffersOptionsWithoutPermanentRefresh() {
  var chosen="";var actions=0
  render({repo->CatalogChoices(repo,stamp,"moods","historical-mood",true,"copy-mood",{chosen=it},{actions++})}){
   D14UiFixture.node("copy-mood-enabled-mood")
   assertTrue(D14UiFixture.visibleText("copy-mood-selected").contains("旧心情"))
   assertNull("disabled historical choice stays selected but is not offered again",D14UiFixture.find("copy-mood-historical-mood"))
   assertNull("ready options require no permanent refresh action",D14UiFixture.find("copy-mood-refresh"))
   assertNull(D14UiFixture.find("copy-mood-retry"))
   D14UiFixture.click("copy-mood-enabled-mood")
   assertEquals("enabled-mood",chosen);assertEquals(0,actions)
  }
 }

 @Test fun failedCatalogReadKeepsCachedOptionsAndHistoricalSelection() {
  var chosen="";var actions=0
  render({repo->CatalogChoices(repo,stamp,"moods","historical-mood",true,"copy-mood",{chosen=it},{actions++})}){repo->
   D14UiFixture.node("copy-mood-enabled-mood")
   val cached=repo.state.value.catalogs
   repo.state.value=repo.state.value.copy(catalogPhase="NETWORK_ERROR")
   D14UiFixture.waitUntil("failed catalog refresh offers a retry"){D14UiFixture.find("copy-mood-retry")!=null}
   assertTrue(D14UiFixture.visibleText("copy-mood-retry").contains("加载失败 · 重试"))
   assertSame(cached,repo.state.value.catalogs)
   assertTrue(D14UiFixture.visibleText("copy-mood-selected").contains("旧心情"))
   assertNull(D14UiFixture.find("copy-mood-historical-mood"))
   D14UiFixture.click("copy-mood-enabled-mood");assertEquals("enabled-mood",chosen)
   D14UiFixture.click("copy-mood-retry");assertEquals(1,actions)
  }
 }

 @Test fun pickerAndReferenceRetryOnlyAfterReadFailure() {
  var actions=0
  render({repo->
   val page by repo.state.collectAsState()
   CatalogPickerStatus(repo,stamp,"moods"){actions++}
   ReferenceCatalogStatus(repo,stamp,page,{actions++},"copy-reference-retry",true)
  }){repo->
   D14UiFixture.instrumentation.waitForIdleSync()
   assertNull("ready picker has no permanent refresh",D14UiFixture.find("catalog-picker-refresh"))
   assertNull(D14UiFixture.find("copy-reference-retry"))
   repo.state.value=repo.state.value.copy(catalogPhase="NETWORK_ERROR")
   D14UiFixture.waitUntil("both failed read surfaces expose retry"){D14UiFixture.find("catalog-picker-refresh")!=null&&D14UiFixture.find("copy-reference-retry")!=null}
   assertTrue(D14UiFixture.visibleText("catalog-picker-refresh").contains("加载失败 · 重试"))
   assertTrue(D14UiFixture.visibleText("copy-reference-retry").contains("加载失败 · 重试"))
   D14UiFixture.click("catalog-picker-refresh");assertEquals(1,actions)
  }
 }

 @Test fun acknowledgedSaveLocalDraftAndPendingRequestStayDistinct() {
  render({repo->SuggestionEditor(repo,stamp){}}){repo->
   val form=SuggestionForm(id="copy-suggestion",title="想一起做的事",canEditDescription=true,phase="EDIT",message="已暂存本机，尚未同步")
   repo.suggestions.state.value=form
   D14UiFixture.waitUntil("local persisted draft is visible"){D14UiFixture.find("suggestion-status")!=null}
   assertTrue(D14UiFixture.visibleText("suggestion-status").contains("草稿已保存，仅本机可见"))
   assertEquals("保存",D14UiFixture.visibleText("suggestion-save").trim())
   val frozen="retained-original-operation"
   repo.suggestions.state.value=form.copy(phase="PENDING",frozen=frozen,message="同步未确认；本机与原请求保留，可重试")
   D14UiFixture.waitUntil("pending result remains explicitly uncertain"){D14UiFixture.visibleText("suggestion-status").contains("保存结果待确认")}
   assertTrue(D14UiFixture.visibleText("suggestion-save").contains("重试保存"))
   assertEquals(frozen,repo.suggestions.state.value.frozen)
   repo.suggestions.state.value=form.copy(phase="SENDING",frozen=frozen,message="正在同步…")
   D14UiFixture.waitUntil("sending remains in progress"){D14UiFixture.visibleText("suggestion-status").contains("保存中…")}
   assertFalse(D14UiFixture.node("suggestion-save").isEnabled)
   repo.suggestions.state.value=form.copy(phase="REVIEW_REQUIRED",frozen=frozen,message="服务未接受原请求；请核对后继续修改")
   D14UiFixture.waitUntil("definite rejection retains the required next action"){D14UiFixture.visibleText("suggestion-status").contains("保存失败")}
   assertEquals("保存失败", D14UiFixture.visibleText("suggestion-status").trim())
   assertFalse(D14UiFixture.node("suggestion-save").isEnabled)
   assertEquals(frozen,repo.suggestions.state.value.frozen)
   repo.suggestions.state.value=form.copy(phase="SAVED",revision=1,message="建议已同步")
   D14UiFixture.waitUntil("acknowledged receipt may say saved"){D14UiFixture.visibleText("suggestion-status").trim()=="已保存"}
   assertNull(repo.suggestions.state.value.frozen)
   repo.suggestions.state.value=form.copy(message="暂时无法读取共享原文；本机内容保留")
   D14UiFixture.waitUntil("read failure is not reclassified as a saved draft"){D14UiFixture.visibleText("suggestion-status").contains("暂时无法读取共享原文")}
  }
 }
}
