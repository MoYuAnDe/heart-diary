package cn.heartdiary.m1.lab
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class) class D14ReadinessTest {
 @Test fun ordinaryStoriesNavigationIsActuallyRendered()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  ActivityScenario.launch<MainActivity>(Intent(C01Fixture.context,MainActivity::class.java)).use{
   val u=InstrumentationRegistry.getInstrumentation().uiAutomation;var found=false
   repeat(30){InstrumentationRegistry.getInstrumentation().waitForIdleSync();val root=u.rootInActiveWindow;if(root!=null&&find(root,"stories-list"))found=true;if(!found)Thread.sleep(100)}
   assertTrue("D14_READINESS_STORIES: ordinary stories page must render from real API",found)
  }
 }
 @Test fun managedNineReviewOffersTheCompleteOrderedSet()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));D13Fixture.copyNine(e,"synthetic D14 complete review readiness")
  val before=D13Fixture.rows(e);val review=try{e.reviewOldDraft(e.state.value.stamp!!)}catch(_:IllegalStateException){fail("D14_READINESS_REVIEW: managed review must expose all nine, not remain single-photo refusal");throw AssertionError()}
  val getter=review.javaClass.methods.singleOrNull{it.name=="getOriginals"};assertNotNull("D14_READINESS_REVIEW: complete original set required",getter);val originals=getter!!.invoke(review) as List<*>;assertEquals(9,originals.size);assertNull(e.confirmOldDraft(review,false));assertEquals(before,D13Fixture.rows(e))
 }
 private fun find(n:AccessibilityNodeInfo,id:String):Boolean {if(n.viewIdResourceName==id||n.viewIdResourceName?.endsWith("/$id")==true)return true;for(i in 0 until n.childCount){val child=n.getChild(i)?:continue;if(find(child,id))return true};return false}
}
