package cn.heartdiary.m1.lab

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import cn.heartdiary.m1.lab.ui.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test

/** Uses the production field renderer with labeled synthetic image slots, without media IO. */
class HistoryPreview1064Test {
 @Test fun equalBodiesStillExposeDateTimeExtraFieldsAndOrderedPhotos(){
  fun snapshot(date:String,first:String,second:String)=JSONObject().put("date",date).put("time","08:35").put("why","合成补充说明").put("memorial",true).put("photos",JSONArray()
   .put(JSONObject().put("assetId",first).put("sortOrder",0)).put(JSONObject().put("assetId",second).put("sortOrder",1)))
  var selected by mutableStateOf(snapshot("2025-06-18","blue","red"))
  D14UiFixture.launch().use{scenario->
   scenario.onActivity{activity->activity.setContent{DiaryTheme{
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).semantics{testTagsAsResourceId=true}){
     Text("相同正文")
     HistorySnapshotFields(historyEntryPreview(selected),"synthetic-history"){asset,_,modifier->Text(asset,modifier)}
    }
   }}}
   D14UiFixture.instrumentation.waitForIdleSync()
   assertTrue(D14UiFixture.visibleText("synthetic-history-date").contains("2025"))
   assertTrue(D14UiFixture.visibleText("synthetic-history-time").contains("08:35"))
   assertTrue(D14UiFixture.visibleText("synthetic-history-why").contains("合成补充说明"))
   assertTrue(D14UiFixture.visibleText("synthetic-history-memorial").contains("值得纪念"))
   assertTrue(D14UiFixture.visibleText("synthetic-history-photos").contains("2"))
   fun left(id:String)=android.graphics.Rect().also{D14UiFixture.node(id).getBoundsInScreen(it)}.left
   assertEquals("blue",D14UiFixture.visibleText("synthetic-history-photo-0"))
   assertEquals("red",D14UiFixture.visibleText("synthetic-history-photo-1"))
   assertTrue(left("synthetic-history-photo-0")<left("synthetic-history-photo-1"))
   scenario.onActivity{selected=snapshot("2026-11-14","red","blue")}
   // Main-thread idleness alone does not wait for the next Compose frame.
   D14UiFixture.waitUntil("selected historical version rendered"){
    D14UiFixture.find("synthetic-history-date")?.text?.contains("2026")==true&&
     D14UiFixture.find("synthetic-history-photo-0")?.text?.toString()=="red"&&
     D14UiFixture.find("synthetic-history-photo-1")?.text?.toString()=="blue"
   }
   assertTrue(D14UiFixture.visibleText("synthetic-history-date").contains("2026"))
   assertEquals("red",D14UiFixture.visibleText("synthetic-history-photo-0"))
   assertEquals("blue",D14UiFixture.visibleText("synthetic-history-photo-1"))
  }
 }
}
