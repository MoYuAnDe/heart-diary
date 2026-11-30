package cn.heartdiary.m1.lab

import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class FunctionalIsolationTest {
 @Test fun nineOriginalsAndNewerDraftSurviveAccountAtoBtoAWithoutOldCallbacks()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.registerDevice("peng",C01Fixture.password("peng")))
  val id=D13Fixture.copyNine(e,"synthetic frozen account A nine");val media=e.media
  for(row in D13Fixture.rows(e))media.uploadAttachment(e.state.value.stamp!!,row.attachmentId)
  val identities=D13Fixture.identities(e);val localA=e.originals.decode(D13Fixture.meta(e,D13Fixture.rows(e).first()).getJSONObject("local"))
  val oldStamp=e.state.value.stamp!!;val op=e.enqueueSnapshot(id,e.state.value.localRevision);val old=e.db.outbox().get("peng",op)!!
  val ack=e.sendSnapshot(op);val get=e.fetchEntry(id);assertEquals(200,ack.status);assertEquals(200,get.status)
  assertTrue(e.persistEntryFields(e.state.value.stamp!!,D13Fixture.fields("synthetic newer A remains unconfirmed")))
  val newRevision=e.state.value.localRevision
  assertTrue(e.registerDevice("ping",C01Fixture.password("ping")));val b=e.createEntryDraft(D13Fixture.fields("synthetic account B local only"));val before=e.db.drafts().get("ping",b)!!
  assertNull(e.db.drafts().get("ping",id));assertTrue(e.db.attachments().ordered("ping",id).isEmpty())
  var denied=false;try{e.originals.openVerified(e.db.sessions().account("ping")!!,localA,e.state.value.stamp!!).use{}}catch(_:Exception){denied=true};assertTrue("B must not open A's private original",denied)
  for(response in listOf(ack,get,CapturedResponse(oldStamp,401,JSONObject()))){assertFalse(if(response===ack)e.applyAck(response)else if(response===get)e.applyGet(response)else e.applyUnauthorized(response))}
  assertFalse(e.persistDraftStamped(oldStamp,"synthetic stale A edit",newRevision+1));assertEquals(before,e.db.drafts().get("ping",b));assertEquals("ping",e.state.value.accountKey)
  assertTrue(e.login("peng",C01Fixture.password("peng")));assertFalse(e.applyAck(ack));assertFalse(e.applyGet(get));assertFalse(e.applyUnauthorized(CapturedResponse(oldStamp,401,JSONObject())))
  assertTrue(e.selectDraftStamped(e.state.value.stamp!!,id));assertEquals("synthetic newer A remains unconfirmed",e.loadDraft(id).text);assertEquals(newRevision,e.loadDraft(id).localRevision)
  assertEquals(old.snapshotCipher,e.db.outbox().get("peng",op)!!.snapshotCipher);assertNull(e.db.outbox().forRevision("peng",id,newRevision))
  assertEquals(identities.toString(),D13Fixture.identities(e).toString());assertEquals(localA.cipherSha256,e.originals.hash(localA.cipherFile));assertEquals(before,e.db.drafts().get("ping",b))
  val a=e.db.sessions().account("peng")!!;val remote=e.api.call("GET","/api/v2/entries/$id",e.sessions.token(a));assertEquals(200,remote.status);assertEquals("synthetic frozen account A nine",remote.body.getString("text"));assertEquals(9,remote.body.getJSONArray("photos").length())
  C01Fixture.safe("functional-account-isolation.json",JSONObject().put("entryId",id).put("operationId",op).put("accountABA",true).put("oldGetAck401Rejected",true).put("bUnchanged",true).put("privateOriginalAccessDeniedForB",true).put("newerTextNotAutoSubmitted",true).put("sameNineIdentities",identities))
 }
}
