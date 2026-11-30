package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class D14ConfirmationTest {
 private suspend fun read(e:LabEngine,id:String):JSONObject{val a=e.db.sessions().account("peng")!!;val r=e.api.call("GET","/api/v2/entries/$id",e.sessions.token(a));assertEquals(200,r.status);return r.body}
 private suspend fun update(e:LabEngine,id:String,text:String){val old=read(e,id);val a=e.db.sessions().account("peng")!!;val body=D13Fixture.fields(text).put("entryId",id).put("photos",old.getJSONArray("photos")).put("expectedOrderRevision",old.getLong("orderRevision"));val wire=JSONObject().put("apiVersion",2).put("operationId",UUID.randomUUID()).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",old.getLong("revision")).put("payload",body);assertEquals(200,e.api.call("PUT","/api/v2/entries/$id",e.sessions.token(a),wire.toString()).status)}
 @Test fun frozenDialogConflictKeepsOriginalOperationAndRequiresNewDisplayedConfirmation()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val id=D14UiFixture.remote(e,"synthetic dialog source")
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.DETAIL,id);val p=r.state.value.stamp!!;val c=r.prepareChange(p,delete=true,displayed=r.shownChange(r.state.value));val wire=c.envelope;update(e,id,"synthetic edit after dialog shown");var rejected=false;try{r.executeChange(p,c)}catch(_:IllegalStateException){rejected=true};assertTrue(rejected);assertEquals("CHANGED",r.state.value.phase);assertEquals(wire,c.envelope);assertEquals("synthetic edit after dialog shown",read(e,id).getString("text"));r.go(p,Screen.DETAIL,id);val fresh=r.state.value.stamp!!;val next=r.prepareChange(fresh,delete=true,displayed=r.shownChange(r.state.value));assertNotEquals(JSONObject(wire).getString("operationId"),JSONObject(next.envelope).getString("operationId"));assertTrue(r.executeChange(fresh,next));assertTrue(r.executeChange(fresh,next));C01Fixture.safe("d14-dialog-cas-conflict.json",JSONObject().put("serverCasConflict",true).put("oldEnvelopeUnchanged",true).put("explicitFreshConfirmation",true))}
 }
 @Test fun staleDeleteIsRejectedFreshConfirmationAndOriginalOperationRetryWork()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val id=D14UiFixture.remote(e,"synthetic displayed delete r1")
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.DETAIL,id);val p=r.state.value.stamp!!;val shown=r.shownChange(r.state.value)
   update(e,id,"synthetic unseen edit r2");var rejected=false;try{r.prepareChange(p,delete=true,displayed=shown)}catch(_:IllegalStateException){rejected=true};assertTrue(rejected);assertEquals("CHANGED",r.state.value.phase);assertEquals("synthetic unseen edit r2",read(e,id).getString("text"))
   r.go(p,Screen.DETAIL,id);val fresh=r.state.value.stamp!!;val c=r.prepareChange(fresh,delete=true,displayed=r.shownChange(r.state.value));val frozen=c.envelope;assertEquals(2L,JSONObject(frozen).getLong("expectedRevision"));assertTrue(r.executeChange(fresh,c));assertTrue(r.executeChange(fresh,c));assertEquals(frozen,c.envelope)
   C01Fixture.safe("d14-delete-confirmation.json",JSONObject().put("unseenRevisionRejected",true).put("freshConfirmationAccepted",true).put("sameOperationRetry",true))}
 }
 @Test fun historicalConfirmationCannotOverwriteAnUnseenEditOrUnrelatedEntry()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val a=D14UiFixture.remote(e,"synthetic historical A original");val b=D14UiFixture.remote(e,"synthetic unrelated B");val before=read(e,b).toString();update(e,a,"synthetic historical A displayed")
  D14UiFixture.launch().use{s->val r=D14UiFixture.navigator(s);D14UiFixture.waitUntil("ready"){r.state.value.phase=="READY"};r.go(r.state.value.stamp!!,Screen.HISTORY,a);val h=r.state.value.history.first{!it.getJSONObject("snapshot").getBoolean("deleted")}.getString("historyId");val p=r.state.value.stamp!!;val shown=r.shownChange(r.state.value,h);update(e,a,"synthetic historical A unseen")
   var rejected=false;try{r.prepareChange(p,historyId=h,displayed=shown)}catch(_:IllegalStateException){rejected=true};assertTrue(rejected);assertEquals("CHANGED",r.state.value.phase);assertEquals("synthetic historical A unseen",read(e,a).getString("text"));assertEquals(before,read(e,b).toString())
   r.go(p,Screen.HISTORY,a);val fresh=r.state.value.stamp!!;val c=r.prepareChange(fresh,historyId=h,displayed=r.shownChange(r.state.value,h));assertTrue(r.executeChange(fresh,c));assertTrue(r.executeChange(fresh,c));assertEquals("synthetic historical A original",read(e,a).getString("text"));assertEquals(before,read(e,b).toString())
   C01Fixture.safe("d14-history-confirmation.json",JSONObject().put("staleRestoreRefused",true).put("newConfirmationAndRetryAccepted",true).put("unrelatedBUnchanged",true))}
 }
}
