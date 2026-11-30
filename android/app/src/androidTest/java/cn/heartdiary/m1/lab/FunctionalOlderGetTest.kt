package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FunctionalOlderGetTest {
 @Test fun olderRealGetCannotLockARevisionAlreadyConfirmedByOwnAck()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  val id=e.createEntryDraft(D13Fixture.fields("synthetic first confirmed revision"));assertTrue(e.reconcile(e.enqueueSnapshot(id,1)))
  val read=CompletableDeferred<Long>();val release=CompletableDeferred<Unit>()
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("initial page"){r.state.value.phase=="READY"}
   EditorReadRuntimeProbe.afterRead={entry,revision->if(entry==id){read.complete(revision);release.await()}}
   var load:Job?=null
   try{val p=r.state.value.stamp!!;load=launch(Dispatchers.Default){r.go(p,Screen.EDITOR,id)};assertEquals(1L,withTimeout(20000){read.await()})
    assertTrue(e.persistEntryFields(e.state.value.stamp!!,D13Fixture.fields("synthetic second confirmed revision")))
    val op=e.enqueueSnapshot(id,2);val reply=e.sendSnapshot(op);assertEquals(200,reply.status);assertTrue(e.applyAck(reply));assertEquals(2L,e.loadDraft(id).remoteRevision)
    release.complete(Unit);load.join();D14UiFixture.waitUntil("page ready"){r.state.value.phase=="READY"}
    assertTrue("OLDER_GET_CANNOT_LOCK_NEWER_CONFIRMED_ROW",r.state.value.editor!!.sourceCurrent);assertEquals("synthetic second confirmed revision",r.state.value.editor!!.fields.getString("text"));assertEquals(2L,r.state.value.editor!!.row.remoteRevision)
    C01Fixture.safe("functional-older-get.json",JSONObject().put("entryId",id).put("operationId",op).put("actualGetRevision",1).put("actualAckRevisionBeforeConsumerResumed",2).put("olderReadNotAdopted",true).put("localFieldsUnchanged",true))
   }finally{EditorReadRuntimeProbe.afterRead=null;release.complete(Unit);load?.cancelAndJoin()}
  }
 }
}
