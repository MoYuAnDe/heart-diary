package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CoreUi1025UiTest {
 @Test fun baselineLoginReadAndCapture():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val r=Security1024Ui.login(s,"peng")
   Security1024Ui.nav(s,r,"nav-home",Screen.HOME);delay(700);D14UiFixture.screenshot("core-before-home-1024")
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES)
   Security1024Ui.click(s,"stories-month");Security1024Ui.click(s,"month-all")
   if(r.state.value.reading.favoritesOnly)Security1024Ui.click(s,"stories-favorites")
   if(r.state.value.filter.isNotBlank()){if(D14UiFixture.find("story-filter")==null)Security1024Ui.click(s,"story-search");MonthlyMemoryUiInput.text(s,r,"story-filter","");FunctionalUi.hideIme(s)}
   val row=r.state.value.rows.firstOrNull{(it.optJSONArray("photos")?.length()?:0)>=3}?:r.state.value.rows.first{(it.optJSONArray("photos")?.length()?:0)>0}
   val id=row.getString("id");Status1023Ui.entry(s,r,id);val e=checkNotNull(r.state.value.entry);val photos=e.getJSONArray("photos");val asset=photos.getJSONObject(0).getString("assetId")
   D14UiFixture.node("detail-photo-0");D14UiFixture.waitUntil("actual baseline photo bitmap",30){D14UiFixture.find("thumbnail-ready-$asset")!=null};delay(500);D14UiFixture.screenshot("core-before-detail-1024")
   Security1024Ui.click(s,"detail-photo-0");D14UiFixture.waitUntil("1024 original remains readable",35){r.viewer.value?.state?.value?.phase=="ORIGINAL"};D14UiFixture.screenshot("core-before-original-1024");Security1024Ui.click(s,"viewer-close")
   Security1024Ui.nav(s,r,"page-back",Screen.STORIES);delay(500);D14UiFixture.screenshot("core-before-stories-1024")
   C01Fixture.safe("core-baseline-result.json",JSONObject().put("passed",true).put("entryId",id).put("photoCount",photos.length()).put("originalLoaded",true).put("businessWrites",false))
   Security1024Ui.nav(s,r,"nav-home",Screen.HOME)
  }
 }
 @Test fun ordinaryCoreJourneyAndSavedEntry():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val r=Security1024Ui.login(s,"peng");val e=r.engine;val binding=e.db.sessions().account("peng")!!
   Security1024Ui.nav(s,r,"nav-home",Screen.HOME);delay(600);D14UiFixture.screenshot("core-after-home-1025")
   val base=JSONObject(java.io.File(C01Fixture.context.filesDir,"f02500-core-baseline-result.json").readText())
   Status1023Ui.entry(s,r,base.getString("entryId"));D14UiFixture.screenshot("core-after-detail-top-1025")
   val photos=r.state.value.entry!!.getJSONArray("photos");assertTrue("existing multi-photo diary retained",photos.length()>=3)
   Security1024Ui.click(s,"detail-photo-0");D14UiFixture.waitUntil("first actual original",35){r.viewer.value?.state?.value?.phase=="ORIGINAL"};Security1024Ui.click(s,"viewer-photo-2");D14UiFixture.waitUntil("ordered third original",35){r.viewer.value?.state?.value?.let{it.index==2&&it.phase=="ORIGINAL"}==true};D14UiFixture.screenshot("core-after-third-original-1025");Security1024Ui.click(s,"viewer-close")
   val asset=photos.getJSONObject(0).getString("assetId");D14UiFixture.node("detail-photo-0");D14UiFixture.waitUntil("fitted actual bitmap exists",25){D14UiFixture.find("thumbnail-ready-$asset")!=null};D14UiFixture.screenshot("core-after-detail-photos-1025")
   Security1024Ui.nav(s,r,"page-back",Screen.STORIES);delay(400);D14UiFixture.screenshot("core-after-stories-1025")
   Core1025Ui.all(s,r);Core1025Ui.filter(s,r,"C1025-no-match-"+java.util.UUID.randomUUID());D14UiFixture.waitUntil("honest empty search",15){D14UiFixture.find("reading-empty")!=null};D14UiFixture.screenshot("core-after-search-empty-1025");Security1024Ui.click(s,"story-search-clear");D14UiFixture.waitUntil("clear keeps search usable",15){r.state.value.filter.isEmpty()&&D14UiFixture.find("story-filter")!=null}
   Security1024Ui.nav(s,r,"new-draft",Screen.EDITOR);val keyword="C1025-"+java.util.UUID.randomUUID().toString().take(8);val text=keyword+" · 本地界面合成示例\n"+("今天的小事，也想认真记下来。文字、表情和照片都属于这一页，长一点也慢慢读。\n".repeat(7))+"这些内容仅供本地候选界面验证。"
   Status1023Ui.text(s,r,"editor-text",text);Security1024Ui.pickJpeg(s);D14UiFixture.waitUntil("selected original copied to own draft",30){r.state.value.editor?.photos?.size==1&&!r.state.value.editor!!.pendingSelection};Security1024Ui.click(s,"submit");D14UiFixture.waitUntil("new diary acknowledged",50){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};Security1024Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);val id=r.state.value.id!!;assertEquals(text,r.state.value.entry!!.getString("text"));D14UiFixture.screenshot("core-after-new-long-diary-1025")
   Security1024Ui.click(s,"detail-photo-0");D14UiFixture.waitUntil("new original readable",35){r.viewer.value?.state?.value?.phase=="ORIGINAL"};Security1024Ui.click(s,"viewer-close")
   Security1024Ui.nav(s,r,"detail-edit",Screen.EDITOR);D14UiFixture.node("editor-favorite");if(!D14UiFixture.node("editor-favorite").isChecked)Security1024Ui.click(s,"editor-favorite");Security1024Ui.click(s,"submit");D14UiFixture.waitUntil("favorite edit acknowledged",50){r.state.value.editor?.operation?.state=="ACK"&&!r.state.value.busy};Security1024Ui.nav(s,r,"saved-entry-open",Screen.DETAIL);assertTrue(r.state.value.entry!!.getBoolean("favorite"))
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Core1025Ui.all(s,r);Core1025Ui.filter(s,r,keyword);Security1024Ui.click(s,"stories-favorites");val before=r.state.value.reading;Security1024Ui.nav(s,r,"entry-row-$id",Screen.DETAIL);Security1024Ui.nav(s,r,"page-back",Screen.STORIES);assertEquals(keyword,r.state.value.filter);assertEquals(before,r.state.value.reading);D14UiFixture.screenshot("core-after-filter-return-1025")
   val after=e.db.sessions().account("peng")!!;assertTrue("business key binding and epoch kept",binding.wrappedKey==after.wrappedKey&&binding.deviceId==after.deviceId&&binding.datasetEpoch==after.datasetEpoch)
   val result=JSONObject().put("passed",true).put("entryId",id).put("keyword",keyword).put("baselineEntryId",base.getString("entryId")).put("multiPhotoCount",photos.length()).put("ordinaryDiaryWriteAndFavorite",true).put("filterAndReturnKept",true).put("originalAndOrderedPhotoRead",true).put("identityAndKeyKept",true)
   C01Fixture.safe("core-main-result.json",result);java.io.File(C01Fixture.context.filesDir,"core-1025-last-ui.json").writeText(result.toString())
   Core1025Ui.all(s,r);Security1024Ui.nav(s,r,"nav-home",Screen.HOME)
  }
 }
 @Test fun largeFontNarrowReadingAndCatalogSticker():Unit=runBlocking {
  D14UiFixture.launch().use{s->
   val r=Security1024Ui.login(s,"peng");val last=Core1025Ui.last()
   Security1024Ui.nav(s,r,"nav-home",Screen.HOME);delay(500);D14UiFixture.screenshot("core-narrow-home-1025")
   Status1023Ui.entry(s,r,last.getString("entryId"));D14UiFixture.screenshot("core-narrow-detail-long-1025");Security1024Ui.click(s,"detail-photo-0");D14UiFixture.waitUntil("narrow original readable",35){r.viewer.value?.state?.value?.phase=="ORIGINAL"};Security1024Ui.click(s,"viewer-close");Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Core1025Ui.all(s,r)
   Core1025Ui.filter(s,r,last.getString("keyword"),hide=false);delay(1000);D14UiFixture.screenshot("core-narrow-search-keyboard-1025");D14PhysicalInput.tap(s,"story-search-clear");D14UiFixture.waitUntil("clear search without leaving page",15){r.state.value.filter.isEmpty()};FunctionalUi.hideIme(s);D14UiFixture.screenshot("core-narrow-stories-1025")
   val pure=r.state.value.rows.firstOrNull{it.optString("text").isBlank()&&it.optString("stickerId").let{v->v.isNotBlank()&&v!="null"}}
   if(pure!=null){Status1023Ui.entry(s,r,pure.getString("id"));D14UiFixture.node("detail-sticker");delay(500);D14UiFixture.screenshot("core-narrow-pure-sticker-detail-1025")}
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);Core1025Ui.all(s,r);Security1024Ui.click(s,"stories-calendar-mode");delay(400);D14UiFixture.screenshot("core-narrow-calendar-1025")
   C01Fixture.safe("core-narrow-result.json",JSONObject().put("passed",true).put("pureStickerDetailChecked",pure!=null).put("fontAndDisplayFromHostBinding",true).put("actualKeyboardTouch",true).put("businessWrites",false));Security1024Ui.nav(s,r,"nav-home",Screen.HOME)
  }
 }

}

internal object Core1025Ui {
 fun last()=JSONObject(java.io.File(C01Fixture.context.filesDir,"core-1025-last-ui.json").readText())
 fun all(s:androidx.test.core.app.ActivityScenario<MainActivity>,r:DiaryScreenModel){
  Security1024Ui.click(s,"stories-month");reading(s,r,"month-all");Security1024Ui.click(s,"stories-filters-close");D14UiFixture.waitUntil("filter modal dismissed",15){D14UiFixture.find("stories-filters-close")==null};if(r.state.value.reading.favoritesOnly)reading(s,r,"stories-favorites");if(r.state.value.reading.calendar)reading(s,r,"stories-list-mode")
  if(r.state.value.filter.isNotBlank()){Security1024Ui.click(s,"story-search-clear");D14UiFixture.waitUntil("visible clear control removes query without navigation",15){r.state.value.filter.isEmpty()&&D14UiFixture.find("story-filter")!=null}}
 }
 fun reading(s:androidx.test.core.app.ActivityScenario<MainActivity>,r:DiaryScreenModel,tag:String){Security1024Ui.click(s,tag);D14UiFixture.waitUntil("actual reading selection is applied",25){r.state.value.screen==Screen.STORIES&&r.state.value.phase=="READY"&&when(tag){"month-all"->r.state.value.reading.month==null&&!r.state.value.reading.calendar;"stories-favorites"->!r.state.value.reading.favoritesOnly;"stories-list-mode"->!r.state.value.reading.calendar;else->false}}}
 fun filter(s:androidx.test.core.app.ActivityScenario<MainActivity>,r:DiaryScreenModel,text:String,hide:Boolean=true){
  if(D14UiFixture.find("story-filter")==null)Security1024Ui.click(s,"story-search")
  val nonce=r.state.value.stamp!!.nonce
  D14PhysicalInput.tap(s,"story-filter")
  D14UiFixture.waitUntil("story field has visible focus and real keyboard",15){var ime=false;s.onActivity{ime=it.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true};val n=D14UiFixture.find("story-filter");ime&&n?.isFocused==true&&n.isEditable}
  val args=android.os.Bundle().apply{putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)}
  assertTrue("focused story input accepts text",D14UiFixture.node("story-filter").performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,args))
  D14UiFixture.waitUntil("actual story query retained on same page",15){assertEquals(nonce,r.state.value.stamp?.nonce);val field=D14UiFixture.find("story-filter");r.state.value.filter==text&&field!=null&&field.text?.toString().orEmpty()==text}
  if(hide)FunctionalUi.hideIme(s)
 }
 fun signal(name:String,data:JSONObject=JSONObject()){C01Fixture.safe("core-$name-ready.json",data);C01Fixture.waitFor("core-$name-active")}
}
