package cn.heartdiary.m1.lab

import android.content.Context
import android.content.ContextWrapper
import android.util.Base64
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.UUID

class InstallationIdentity1037Test {
 private fun isolated():Context=object:ContextWrapper(C01Fixture.context){
  private val suffix=UUID.randomUUID().toString().replace("-","")
  override fun getPackageName()=super.getPackageName()+".proof"+suffix
  override fun getNoBackupFilesDir()=File(super.getCacheDir(),"installation-proof-$suffix").apply{mkdirs()}
 }
 private fun challenge(i:InstallationIdentity,purpose:String="register",now:Long=System.currentTimeMillis()):JSONObject {
  val id=UUID.randomUUID().toString();val expiry=now+60000
  val j=JSONObject().put("domain","heartdiary-device-v1").put("challengeId",id).put("purpose",purpose).put("installationId",i.installationId).put("publicKeySha256",i.publicKeySha256).put("nonce","a".repeat(64)).put("datasetEpoch","fixture-epoch").put("authGeneration","fixture-auth").put("bindingGeneration",0).put("expiresAt",expiry)
  return JSONObject().put("challengeId",id).put("payload",Base64.encodeToString(j.toString().toByteArray(Charsets.UTF_8),Base64.NO_WRAP)).put("expiresAt",expiry)
 }
 private fun refused(action:()->Unit){try{action();fail("mismatched or expired device proof must fail closed")}catch(_:IllegalStateException){}catch(_:IllegalArgumentException){}}
 @Test fun persistedInstallationSignsExactChallengeWithItsKeystoreKey(){
  val context=isolated();val i=InstallationIdentity(context);val again=InstallationIdentity(context)
  assertEquals(i.installationId,again.installationId);assertEquals(i.publicKeyBase64,again.publicKeyBase64)
  val reply=challenge(i);val signature=i.signChallenge(reply,"register");val verifier=Signature.getInstance("SHA256withECDSA")
  verifier.initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(i.publicKeyBase64,Base64.NO_WRAP))));verifier.update(Base64.decode(reply.getString("payload"),Base64.NO_WRAP));assertTrue(verifier.verify(Base64.decode(signature,Base64.NO_WRAP)))
 }
 @Test fun foreignPurposeInstallationKeyHashAndExpiryCannotBeSigned(){
  val i=InstallationIdentity(isolated());val now=System.currentTimeMillis()
  for((field,value)in listOf("domain" to "another-app","installationId" to UUID.randomUUID().toString(),"publicKeySha256" to "b".repeat(64),"purpose" to "session","nonce" to "invalid")){
   val reply=challenge(i,now=now);val body=JSONObject(String(Base64.decode(reply.getString("payload"),Base64.NO_WRAP),Charsets.UTF_8)).put(field,value)
   reply.put("payload",Base64.encodeToString(body.toString().toByteArray(Charsets.UTF_8),Base64.NO_WRAP));refused{i.signChallenge(reply,"register",now=now)}
  }
  refused{i.signChallenge(challenge(i,now=now-61000),"register",now=now)}
  refused{i.signChallenge(challenge(i,"session",now),"session",expectedBindingGeneration=3,now=now)}
 }
 @Test fun missingOrChangedInstallationFileNeverSilentlyRekeys(){
  val context=isolated();InstallationIdentity(context);val file=File(context.noBackupFilesDir,"device-installation-v1.json")
  val original=file.readText();file.writeText(JSONObject(original).put("publicKeySha256","0".repeat(64)).toString());refused{InstallationIdentity(context)}
  file.delete();refused{InstallationIdentity(context)}
 }
 @Test fun explicitReplacementAfterKeystoreLossPreservesOldIdentityAndOtherLocalFiles(){
  val context=isolated();val original=InstallationIdentity(context)
  refused{InstallationIdentity.archiveMissingKey(context)}
  val binding=File(context.noBackupFilesDir,"device-binding-v1.json").apply{writeText("synthetic previous binding")}
  val other=File(context.noBackupFilesDir,"local-content-fixture").apply{writeText("protected content marker")}
  val key=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  key.deleteEntry("heartdiary-installation-v1-${context.packageName}")
  refused{InstallationIdentity(context)}
  InstallationIdentity.archiveMissingKey(context)
  val replacement=InstallationIdentity(context)
  assertNotEquals(original.installationId,replacement.installationId)
  assertNotEquals(original.publicKeySha256,replacement.publicKeySha256)
  assertEquals("protected content marker",other.readText());assertFalse(binding.exists())
  val archive=File(context.noBackupFilesDir,"device-binding-archive").listFiles()!!.single()
  assertEquals("synthetic previous binding",File(archive,binding.name).readText())
  assertEquals(original.installationId,JSONObject(File(archive,"device-installation-v1.json").readText()).getString("installationId"))
 }
}
