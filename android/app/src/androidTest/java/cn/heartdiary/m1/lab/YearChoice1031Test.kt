package cn.heartdiary.m1.lab

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import cn.heartdiary.m1.lab.ui.ChoiceDateField
import cn.heartdiary.m1.lab.ui.DiaryTheme
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class YearChoice1031Test {
 private fun click(tag:String)=Polish31Ui.point(tag)
 private fun render(s:ActivityScenario<MainActivity>, value:AtomicReference<String>, calls:AtomicInteger, tag:String, precision:String){
  s.onActivity{it.setContent{
   val state=remember{mutableStateOf(value.get())}
   DiaryTheme{Surface{Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp).semantics{testTagsAsResourceId=true}){
    ChoiceDateField(state.value,{v->state.value=v;value.set(v);calls.incrementAndGet()},"测试日期",tag,precision=precision)
   }}}
  }}
  D14UiFixture.waitUntil("date rendered"){D14UiFixture.find(tag)!=null}
 }
 @Test fun historicYearRequiresOuterConfirmation(){
  D14UiFixture.launch().use{s->
   val value=AtomicReference("2026-05");val calls=AtomicInteger();val tag="historic"
   render(s,value,calls,tag,"month");click(tag);click("$tag-pick-year")
   assertNotNull(D14UiFixture.node("$tag-year-dialog"));click("$tag-year-ranges")
   click("$tag-century-1901");click("$tag-decade-1971");click("$tag-year-1978")
   assertEquals(0,calls.get());click("$tag-confirm")
   assertEquals("1978-05",value.get());assertEquals(1,calls.get())
  }
 }
 @Test fun nestedAndOuterCancelKeepValue(){
  D14UiFixture.launch().use{s->
   val value=AtomicReference("1978");val calls=AtomicInteger();val tag="cancel-year"
   render(s,value,calls,tag,"year");click(tag);click("$tag-pick-year");click("$tag-year-ranges");click("$tag-century-1901");click("$tag-year-cancel")
   assertNotNull(D14UiFixture.node("$tag-dialog"));assertEquals("1978",value.get());assertEquals(0,calls.get())
   click("$tag-pick-year");click("$tag-year-current")
   assertEquals(0,calls.get());click("$tag-cancel")
   assertEquals("1978",value.get());assertEquals(0,calls.get())
  }
 }
}
