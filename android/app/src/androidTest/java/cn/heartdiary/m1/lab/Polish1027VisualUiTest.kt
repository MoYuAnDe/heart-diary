package cn.heartdiary.m1.lab

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test

/** Uses the retained anonymous natural-photo fixture. It does not upload or alter records. */
class Polish1027VisualUiTest {
 @Test fun completedHomeStoriesOneAndThreePhotos():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val demo=Layout26Ui.demo();val evidence=JSONArray()
   Layout26Ui.home(s,r);D14UiFixture.waitUntil("real today states",25){r.moods.home.value.phase=="READY"}
   val first=r.state.value.panel!!.getJSONArray("entries").getJSONObject(0);assertTrue("fixture home really has a photo",first.getJSONArray("photos").length()>0)
   val homeCard="home-entry-"+first.getString("id")
   Layout26Ui.visible("home-write")
   val profiles=r.state.value.panel!!.getJSONObject("couple").getJSONArray("profiles")
   for(i in 0 until profiles.length()){val asset=profiles.getJSONObject(i).optString("avatarAssetId");if(asset.isNotBlank()&&asset!="null")Polish27Ui.ready("home-screen",asset)}
   D14UiFixture.waitUntil("visible home image slots have settled",35){Polish27Ui.walk(D14UiFixture.find("home-screen")){it.isVisibleToUser&&it.text?.toString()=="照片加载中"}.isEmpty()}
   D14UiFixture.screenshot("polish-final-home-first-screen")
   // At 320dp/1.3 the recent-story image is allowed below the fold; reveal it normally.
   D14UiFixture.node(homeCard).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   Polish27Ui.ready(homeCard,first.getJSONArray("photos").getJSONObject(0).getString("assetId"));D14UiFixture.screenshot("polish-final-home-story-bitmap")
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);if(r.state.value.searchOpen)Security1024Ui.click(s,"story-search-cancel");Core1025Ui.all(s,r);assertFalse(r.state.value.searchOpen)
   val fullCard="entry-row-"+demo.getString("nine");D14UiFixture.node(fullCard).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
   D14UiFixture.waitUntil("ordinary non-search list renders all three preview bitmaps",30){Polish27Ui.walk(D14UiFixture.find(fullCard)){it.isVisibleToUser&&it.viewIdResourceName?.contains("thumbnail-ready-")==true}.size==3}
   D14UiFixture.screenshot("polish-final-nonsearch-story-three-bitmaps")
   for(key in listOf("one","three")){
    Layout26Ui.open(s,r,demo.getString(key));val entry=r.state.value.entry!!;val photos=entry.getJSONArray("photos");assertEquals(if(key=="one")1 else 3,photos.length());Layout26Ui.visible("detail-comments")
    for(i in 0 until photos.length()){
     val asset=photos.getJSONObject(i).getString("assetId");Polish27Ui.photoReady(i,asset)
     D14UiFixture.waitUntil("bitmap intersects actual detail viewport",12){val image=Rect();D14UiFixture.node("thumbnail-ready-$asset").getBoundsInScreen(image);val view=Rect();D14UiFixture.node("entry-detail").getBoundsInScreen(view);image.intersect(view)&&image.width()>24&&image.height()>24}
     evidence.put(JSONObject().put("id",entry.getString("id")).put("index",i).put("assetId",asset).put("attachmentId",photos.getJSONObject(i).getString("attachmentId")).put("actualBitmapVisible",true))
     D14UiFixture.screenshot("polish-final-$key-photo-$i-ready")
    }
    Security1024Ui.nav(s,r,"page-back",Screen.STORIES)
    val card="entry-row-"+entry.getString("id");D14UiFixture.node(card).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    // 1026 intentionally uses one real thumbnail plus photo count in search results.
    val expectedPreview=if(r.state.value.searchOpen)1 else minOf(3,photos.length())
    try{D14UiFixture.waitUntil("all previews required by the actual reading mode are shown",30){Polish27Ui.walk(D14UiFixture.find(card)){it.isVisibleToUser&&it.viewIdResourceName?.contains("thumbnail-ready-")==true}.size==expectedPreview}}
    catch(e:AssertionError){
     val nodes=Polish27Ui.walk(D14UiFixture.find(card)){true};val rows=JSONArray();for(n in nodes){val b=Rect();n.getBoundsInScreen(b);rows.put(JSONObject().put("resource",n.viewIdResourceName).put("class",n.className?.toString()).put("visible",n.isVisibleToUser).put("bounds",b.toShortString()).put("description",n.contentDescription?.toString()))}
     C01Fixture.safe("polish-preview-failure-tree.json",JSONObject().put("id",entry.getString("id")).put("expectedImages",expectedPreview).put("searchOpen",r.state.value.searchOpen).put("nodes",rows));D14UiFixture.screenshot("polish-preview-failure");throw e
    }
    D14UiFixture.screenshot("polish-final-story-$key-bitmaps")
   }
   C01Fixture.safe("polish-final-images-result.json",JSONObject().put("passed",true).put("images",evidence).put("fixturePreparedIn1026",true).put("ordinaryUiUploadsInThisCase",false))
  }
 }

 @Test fun longNinePhotoReadingAndOriginals():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");Layout26Ui.open(s,r,Layout26Ui.demo().getString("nine"));val entry=JSONObject(r.state.value.entry!!.toString());val photos=entry.getJSONArray("photos");assertEquals(9,photos.length())
   Layout26Ui.visible("detail-body");val footer=Layout26Ui.visible("detail-comments");var density=1f;s.onActivity{density=it.resources.displayMetrics.density};assertTrue(footer.height()/density>=48f)
   D14UiFixture.screenshot("polish-final-nine-long-body-and-comments")
   val observed=JSONArray();val originalHashes=JSONArray()
   for(i in 0 until 9){val photo=photos.getJSONObject(i);Polish27Ui.photoReady(i,photo.getString("assetId"));observed.put(JSONObject().put("index",i).put("assetId",photo.getString("assetId")).put("attachmentId",photo.getString("attachmentId")));assertNotNull(D14UiFixture.find("detail-comments"));if(i%2==0)D14UiFixture.screenshot("polish-final-nine-photo-$i-ready")}
   for(index in listOf(0,8)){
    Polish27Ui.photoReady(index,photos.getJSONObject(index).getString("assetId"));Polish27Ui.fast("detail-photo-$index")
    D14UiFixture.waitUntil("correct verified original, not preview",40){r.viewer.value?.state?.value?.let{it.phase=="ORIGINAL"&&it.index==index&&it.count==9&&it.attachmentId==photos.getJSONObject(index).getString("attachmentId")}==true}
    val expectedHash=Layout26Ui.demo().getJSONArray("media").getJSONObject(index).getString("sha256");assertEquals("real original bytes retain the prepared fixture hash",expectedHash,r.viewer.value!!.state.value.originalHash)
    originalHashes.put(JSONObject().put("index",index).put("assetId",photos.getJSONObject(index).getString("assetId")).put("sha256",r.viewer.value!!.state.value.originalHash))
    val viewport=Polish27Ui.originalReady(s,r);assertTrue("original viewport retains useful height",viewport.height()/density>=96)
    D14UiFixture.screenshot("polish-final-original-index-$index-ready")
    assertEquals(entry.getString("id"),r.state.value.id);Security1024Ui.click(s,"viewer-close");D14UiFixture.waitUntil("original closes to same diary",10){r.viewer.value==null&&r.state.value.id==entry.getString("id")}
   }
   assertEquals(photos.toString(),r.state.value.entry!!.getJSONArray("photos").toString())
   C01Fixture.safe("polish-nine-images-result.json",JSONObject().put("passed",true).put("id",entry.getString("id")).put("observed",observed).put("footerHeightDp",footer.height()/density).put("samePhotoOrder",true).put("originalEndpoints",JSONArray(listOf(0,8))).put("originalHashes",originalHashes))
  }
 }

 @Test fun windowReadingAndSemanticSnapshot():Unit=runBlocking {
  D14UiFixture.launch().use{s->val r=Security1024Ui.login(s,"peng");val result=JSONArray();var density=1f;var windowWidth=0;var windowHeight=0;var orientation=0
   s.onActivity{density=it.resources.displayMetrics.density;val bounds=it.windowManager.currentWindowMetrics.bounds;windowWidth=bounds.width();windowHeight=bounds.height();orientation=it.resources.configuration.orientation}
   Layout26Ui.home(s,r)
   fun check(tag:String){val b=Rect();D14UiFixture.node(tag).getBoundsInScreen(b);assertTrue("bounded reading width $tag",b.width()/density<=681);result.put(JSONObject().put("tag",tag).put("bounds",b.toShortString()).put("widthDp",b.width()/density))}
   check("home-screen");D14UiFixture.screenshot("polish-final-window-home")
   Security1024Ui.nav(s,r,"nav-stories",Screen.STORIES);check("stories-list");D14UiFixture.screenshot("polish-final-window-stories")
   Layout26Ui.open(s,r,Layout26Ui.demo().getString("one"));val asset=r.state.value.entry!!.getJSONArray("photos").getJSONObject(0).getString("assetId");Polish27Ui.photoReady(0,asset);check("entry-detail");D14UiFixture.screenshot("polish-final-window-detail")
   val semantics=JSONArray();for(tag in listOf("account-menu","core-pending-inline","detail-favorite","detail-comments")){val n=D14UiFixture.find(tag);if(n!=null)semantics.put(JSONObject().put("tag",tag).put("description",n.contentDescription?.toString()).put("text",n.text?.toString()).put("bounds",Rect().also{n.getBoundsInScreen(it)}.toShortString()))}
   Polish27Ui.fast("detail-photo-0");D14UiFixture.waitUntil("actual original in window",35){r.viewer.value?.state?.value?.phase=="ORIGINAL"};val v=Polish27Ui.originalReady(s,r);D14UiFixture.screenshot("polish-final-window-original");assertTrue("original viewport >=96dp",v.height()/density>=96)
   C01Fixture.safe("polish-window-result.json",JSONObject().put("passed",true).put("windowWidthDp",windowWidth/density).put("windowHeightDp",windowHeight/density).put("orientation",orientation).put("reading",result).put("semanticsInspection",semantics).put("talkBackActualTest",false).put("originalViewportHeightDp",v.height()/density))
  }
 }
}
