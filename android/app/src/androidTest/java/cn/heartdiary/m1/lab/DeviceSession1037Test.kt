package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.auth.*
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class DeviceSession1037Test {
 private fun envelope(role:String="peng")=JSONObject().put("state","bound").put("role",role).put("installationId",UUID.randomUUID().toString()).put("bindingGeneration",1).put("deviceId",UUID.randomUUID().toString()).put("sessionId",UUID.randomUUID().toString()).put("sessionGeneration",1).put("datasetEpoch","isolated-epoch").put("authGeneration","isolated-auth").put("token","a".repeat(64))
 @Test fun proofSessionReusesRoleContentKeyAndPreservesUnsentOriginal()=runBlocking {
  val name="proof-session-${UUID.randomUUID()}.db";val db=LabDatabase.open(C01Fixture.context,name)
  try{val protection=ContentProtection();val wrapped=protection.create("peng");val old=AccountRow("peng",wrapped,"legacy-device",protection.encrypt("peng",wrapped,"credential|legacy-device","b".repeat(64)),"",2,"old-epoch","old-auth",false)
   db.sessions().put(old);val cipher=protection.encrypt("peng",wrapped,"isolated-original","unsent original must survive binding");db.drafts().cache(CacheRow("peng","isolated-original",1,cipher))
   val store=SessionStore(db,protection);val row=store.acceptDevice(envelope());assertEquals(wrapped,row.wrappedKey);assertEquals("peng",row.accountKey);assertEquals("a".repeat(64),store.token(row));assertEquals("unsent original must survive binding",protection.decrypt("peng",row.wrappedKey,"isolated-original",db.drafts().cached("peng","isolated-original")!!.contentCipher))
   assertTrue(protection.decrypt("peng",wrapped,"credential|${row.deviceId}",row.credentialCipher).startsWith("device-proof-only|"))
  }finally{db.close();C01Fixture.context.deleteDatabase(name)}
 }
 @Test fun adminUnboundAndReplayedSessionEnvelopesAreRejected()=runBlocking {
  val name="proof-validation-${UUID.randomUUID()}.db";val db=LabDatabase.open(C01Fixture.context,name)
  try{val store=SessionStore(db,ContentProtection())
   for(body in listOf(envelope("admin"),envelope().put("state","pending"),envelope().put("token","not-a-token"))){var rejected=false;try{store.acceptDevice(body)}catch(_:Exception){rejected=true};assertTrue("unverified session envelope rejected",rejected)}
   val body=envelope();db.sessions().put(store.acceptDevice(body));var rejected=false;try{store.acceptDevice(body)}catch(_:Exception){rejected=true};assertTrue("same device session cannot be replayed",rejected)
  }finally{db.close();C01Fixture.context.deleteDatabase(name)}
 }
}
