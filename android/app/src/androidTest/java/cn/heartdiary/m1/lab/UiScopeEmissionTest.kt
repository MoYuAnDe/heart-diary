package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
@RunWith(AndroidJUnit4::class)
class UiScopeEmissionTest {
 @Test fun everyActiveUiEmissionCarriesItsScopeStamp()=runBlocking {
  val engine=LabEngine.get(C01Fixture.context);val missing=AtomicInteger();val wrong=AtomicInteger();val observed=AtomicInteger()
  val collector=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined).launch(start=CoroutineStart.UNDISPATCHED){engine.state.collect{ui->
   if(ui.accountKey!=null){observed.incrementAndGet();if(ui.stamp==null)missing.incrementAndGet() else if(ui.accountKey!=ui.stamp.accountKey)wrong.incrementAndGet()}
  }}
  try{
   assertTrue(engine.login("peng",C01Fixture.password("peng")));val draft=engine.createDraft("synthetic coherent UI1")
   for(revision in 2L..12L)engine.persistDraft(draft,"synthetic coherent UI$revision",revision)
   C01Fixture.safe("ui-scope-emission-evidence.json",JSONObject().put("observed",observed.get()).put("missingStamp",missing.get()).put("wrongAccount",wrong.get()))
   assertTrue(observed.get()>0);assertEquals("active UI states must never lose their scope stamp",0,missing.get());assertEquals(0,wrong.get())
  }finally{collector.cancel()}
 }
}
