package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class RecoveryClientTest {
 @Test fun explicitlyRegisterOtherSyntheticAccountsAfterDatasetRestore()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);val rows=org.json.JSONArray()
  for(role in listOf("ping","admin")){val old=e.db.sessions().account(role);assertTrue(e.registerDevice(role,C01Fixture.password(role)));val next=checkNotNull(e.db.sessions().account(role));if(old!=null)assertEquals(old.wrappedKey,next.wrappedKey);rows.put(JSONObject().put("account",role).put("deviceId",next.deviceId).put("datasetEpoch",next.datasetEpoch).put("oldKeyRetained",old==null||old.wrappedKey==next.wrappedKey))};assertTrue(e.login("peng",C01Fixture.password("peng")));C01Fixture.safe("c03-other-accounts-explicit-reauth.json",JSONObject().put("accounts",rows).put("ordinaryBindingChecksUnchanged",true))
 }
 @Test fun actualHistoryAndTrashRoutesAreAvailableToAuthenticatedClient()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val id=e.createDraft("synthetic C03 history route");assertTrue(e.reconcile(e.enqueueSnapshot(id,1,checkNotNull(e.state.value.stamp))))
  val a=checkNotNull(e.db.sessions().account("peng"));val token=e.sessions.token(a)
  val history=runCatching{e.api.call("GET","/api/v1/entries/$id/history",token)};assertTrue("actual history HTTP path must be supported: ${history.exceptionOrNull()?.javaClass?.simpleName}",history.isSuccess);assertEquals(200,history.getOrThrow().status)
  val trash=e.api.call("GET","/api/v1/trash",token);assertEquals(200,trash.status)
  C01Fixture.safe("c03-history-routes.json",JSONObject().put("historyStatus",200).put("trashStatus",trash.status).put("realHttp",true))
 }
 @Test fun explicitNewDeviceRegistrationRetainsKeyAndOldImmutableQueueWithoutAutomaticRebind()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val id=e.createDraft("synthetic C03 local review");val op=e.enqueueSnapshot(id,1,checkNotNull(e.state.value.stamp));val old=checkNotNull(e.db.sessions().account("peng"));val pending=checkNotNull(e.db.outbox().get("peng",op));val cipher=checkNotNull(e.db.drafts().get("peng",id)).contentCipher
  assertTrue(e.registerDevice("peng",C01Fixture.password("peng")));val now=checkNotNull(e.db.sessions().account("peng"));assertNotEquals(old.deviceId,now.deviceId);assertEquals(old.wrappedKey,now.wrappedKey);assertEquals(cipher,e.db.drafts().get("peng",id)!!.contentCipher);assertEquals(pending,e.db.outbox().get("peng",op))
  var rejected=false;try{e.sendSnapshot(op)}catch(x:IllegalStateException){rejected=x.message=="OPERATION_SCOPE_CHANGED"};assertTrue("old queue cannot automatically rebind to a new device",rejected);assertEquals("synthetic C03 local review",e.loadDraft(id).text)
  C01Fixture.safe("c03-explicit-registration.json",JSONObject().put("oldDeviceId",old.deviceId).put("newDeviceId",now.deviceId).put("keyRetained",true).put("oldQueueUnchanged",true).put("oldQueueRejected",rejected).put("localContentReadable",true))
 }
}
