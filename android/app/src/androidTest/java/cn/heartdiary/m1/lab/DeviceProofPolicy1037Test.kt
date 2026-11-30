package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.auth.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeviceProofPolicy1037Test {
 private fun binding()=JSONObject().put("installationId","isolated-installation").put("publicKeySha256","a".repeat(64)).put("registrationNumber","HD-123456-789ABC").put("state","bound").put("role","peng").put("deviceId","isolated-device").put("bindingGeneration",4).put("lockResetGeneration",2)
 @Test fun ordinaryResetGenerationCannotAuthorizeAppLockRecovery(){
  val known=binding();val normal=binding().put("lockResetGeneration",3)
  assertFalse(authorizedLockResetGrant(known,normal,1));assertFalse(authorizedLockResetGrant(known,JSONObject(normal.toString()).put("lockResetAuthorized","true"),1))
  val authorized=JSONObject(normal.toString()).put("lockResetAuthorized",true);assertTrue(authorizedLockResetGrant(known,authorized,1));assertFalse(authorizedLockResetGrant(known,authorized,3))
  for((field,value)in listOf("role" to "ping","installationId" to "another-installation","deviceId" to "another-device","state" to "revoked","bindingGeneration" to 5))assertFalse(authorizedLockResetGrant(known,JSONObject(authorized.toString()).put(field,value),1))
 }
 @Test fun invalidProofNeverFallsBackAsUnsupportedLegacyService(){
  assertTrue(unsupportedRegistrationChallenge(401,"UNAUTHENTICATED"));assertTrue(unsupportedRegistrationChallenge(404,"NOT_FOUND"));assertTrue(unsupportedRegistrationChallenge(426,"SCHEMA_UPGRADE_REQUIRED"))
  assertFalse(unsupportedRegistrationChallenge(401,"INVALID_DEVICE_PROOF"));assertFalse(unsupportedRegistrationChallenge(409,"INSTALLATION_KEY_MISMATCH"));assertFalse(unsupportedRegistrationChallenge(403,"FORBIDDEN"));assertFalse(unsupportedRegistrationChallenge(503,"UNAVAILABLE"))
 }
}
