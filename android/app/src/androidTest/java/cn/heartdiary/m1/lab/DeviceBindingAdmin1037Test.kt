package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.sync.allowedLabApiPath
import org.junit.Assert.*
import org.junit.Test

/** The Android client keeps device proof routes after Web takes over management. */
class DeviceBindingAdmin1037Test {
 @Test fun installationManagementRoutesAreUnavailableInTheApp(){
  assertFalse(allowedLabApiPath("GET","/api/v2/account-security/installations"))
  assertFalse(allowedLabApiPath("POST","/api/v2/account-security/installations"))
  for(action in listOf("bind-installation","unbind-installation","revoke-installation","reset-app-lock")){
   assertFalse(allowedLabApiPath("POST","/api/v2/account-security/$action"))
   assertFalse(allowedLabApiPath("GET","/api/v2/account-security/$action"))
  }
 }

 @Test fun deviceRegistrationAndOwnSecurityRoutesAreRetained(){
  assertTrue(allowedLabApiPath("POST","/api/v2/device-auth/challenge"))
  assertTrue(allowedLabApiPath("POST","/api/v2/device-auth/complete"))
  assertFalse(allowedLabApiPath("GET","/api/v2/device-auth/complete"))
  assertTrue(allowedLabApiPath("GET","/api/v2/account-security/devices?role=peng"))
  assertTrue(allowedLabApiPath("POST","/api/v2/account-security/revoke-others"))
 }
}
