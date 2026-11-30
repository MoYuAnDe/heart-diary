package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class FunctionalOwnAckTest {
 private suspend fun scenario(foreign:Boolean){
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  val id=e.createEntryDraft(D13Fixture.fields("synthetic own receipt held before UI reads"));val op=e.enqueueSnapshot(id,1);val receipt=e.sendSnapshot(op);assertEquals(200,receipt.status)
  if(foreign){val a=e.db.sessions().account("peng")!!;val old=e.api.call("GET","/api/v2/entries/$id",e.sessions.token(a)).body;val payload=D13Fixture.fields("synthetic foreign later revision").put("entryId",id).put("photos",old.getJSONArray("photos")).put("expectedOrderRevision",old.getLong("orderRevision"));val wire=JSONObject().put("apiVersion",2).put("operationId",UUID.randomUUID()).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",old.getLong("revision")).put("payload",payload);assertEquals(200,e.api.call("PUT","/api/v2/entries/$id",e.sessions.token(a),wire.toString()).status)}
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("page ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.EDITOR,id)
   D14UiFixture.waitUntil("observed remote before held own ACK"){r.state.value.editor?.sourceCurrent==false}
   assertTrue(e.applyAck(receipt))
   if(foreign){Thread.sleep(700);assertFalse("old ACK must not approve a later foreign revision",r.state.value.editor!!.sourceCurrent)}
   else{D14UiFixture.waitUntil("OWN_ACK_MUST_UNLOCK_ITS_OBSERVED_REVISION",10){r.state.value.editor?.sourceCurrent==true};D14UiFixture.node("save-state");assertEquals("ACK",r.state.value.editor!!.operation!!.state)}
   assertEquals("synthetic own receipt held before UI reads",e.loadDraft(id).text);assertEquals(op,e.db.outbox().forRevision("peng",id,1)!!.operationId)
   C01Fixture.safe("functional-own-ack-"+foreign+".json",JSONObject().put("entryId",id).put("operationId",op).put("foreignRevision",foreign).put("heldOwnAckApplied",true).put("editable",r.state.value.editor!!.sourceCurrent))
  }
 }
 @Test fun ownReceiptAfterPageReadUnlocksTheUnchangedLocalDraft()=runBlocking{scenario(false)}
 @Test fun oldOwnReceiptCannotApproveALaterForeignRevision()=runBlocking{scenario(true)}
}
