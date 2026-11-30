package cn.heartdiary.m1.lab.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

internal class MissingInstallationKey:IllegalStateException("INSTALLATION_KEY_LOST")

/** The installation number identifies a key; it is never itself a credential. */
class InstallationIdentity(context:Context) {
 val installationId:String
 val publicKeyBase64:String
 val publicKeySha256:String
 private val privateKey:PrivateKey
 init {synchronized(creationLock){
  val alias="heartdiary-installation-v1-${context.packageName}"
  val file=AtomicFile(File(context.noBackupFilesDir,"device-installation-v1.json"))
  val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  val stored=try{file.openRead().use{input->val bytes=input.readBytes();check(bytes.size<=2048){"INSTALLATION_RECORD_INVALID"};JSONObject(bytes.toString(Charsets.UTF_8))}}catch(_:java.io.FileNotFoundException){null}
  if(stored==null){
   // A key without its matching installation record is loss, not first install.
   check(!store.containsAlias(alias)){"INSTALLATION_RECORD_LOST"}
   val pair=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply{
    initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build())
   }.generateKeyPair()
   val id=UUID.randomUUID().toString();val hash=sha256(pair.public.encoded)
   val output=file.startWrite()
   try{output.write(JSONObject().put("version",1).put("installationId",id).put("publicKeySha256",hash).toString().toByteArray(Charsets.UTF_8));file.finishWrite(output)}catch(e:Exception){file.failWrite(output);throw e}
   installationId=id
  }else{
   check(stored.length()==3&&stored.getInt("version")==1&&uuid(stored.getString("installationId"))){"INSTALLATION_RECORD_INVALID"}
   if(!store.containsAlias(alias))throw MissingInstallationKey()
   installationId=stored.getString("installationId")
  }
  val publicKey=checkNotNull(store.getCertificate(alias)?.publicKey){"INSTALLATION_KEY_LOST"}
  check(publicKey.algorithm=="EC"&&(publicKey as? java.security.interfaces.ECPublicKey)?.params?.curve?.field?.fieldSize==256){"INSTALLATION_KEY_INVALID"}
  publicKeySha256=sha256(publicKey.encoded)
  if(stored!=null)check(stored.getString("publicKeySha256")==publicKeySha256){"INSTALLATION_KEY_MISMATCH"}
  publicKeyBase64=Base64.encodeToString(publicKey.encoded,Base64.NO_WRAP)
  privateKey=store.getKey(alias,null) as? PrivateKey?:error("INSTALLATION_KEY_LOST")
 }}

 /** Sign the exact decoded wire bytes after checking every locally bound field. */
 fun signChallenge(reply:JSONObject,purpose:String,expectedBindingGeneration:Long?=null,expectedDatasetEpoch:String?=null,expectedAuthGeneration:String?=null,now:Long=System.currentTimeMillis()):String {
  check(purpose in listOf("register","session","lock-reset")&&reply.length()==3){"INVALID_DEVICE_CHALLENGE"}
  val bytes=canonicalBase64(reply.getString("payload"),4096)
  val decoded=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
  val j=JSONObject(decoded)
  check(j.keys().asSequence().toSet()==setOf("domain","challengeId","purpose","installationId","publicKeySha256","nonce","datasetEpoch","authGeneration","bindingGeneration","expiresAt")){"INVALID_DEVICE_CHALLENGE"}
  check(listOf(j.get("expiresAt"),j.get("bindingGeneration"),reply.get("expiresAt")).all{it is Int||it is Long}){"INVALID_DEVICE_CHALLENGE"}
  val expiry=j.getLong("expiresAt");val binding=j.getLong("bindingGeneration")
  check(j.getString("domain")=="heartdiary-device-v1"&&j.getString("purpose")==purpose&&j.getString("installationId")==installationId&&j.getString("publicKeySha256")==publicKeySha256){"DEVICE_CHALLENGE_BINDING_MISMATCH"}
  check(id(j.getString("challengeId"))&&j.getString("challengeId")==reply.getString("challengeId")&&j.getString("nonce").matches(Regex("[a-f0-9]{64}"))){"INVALID_DEVICE_CHALLENGE"}
  check(expiry==reply.getLong("expiresAt")&&expiry>now&&expiry-now<=90000&&binding in 0..9007199254740991L){"DEVICE_CHALLENGE_EXPIRED"}
  check(id(j.getString("datasetEpoch"))&&id(j.getString("authGeneration"))){"INVALID_DEVICE_CHALLENGE"}
  check(expectedBindingGeneration==null||binding==expectedBindingGeneration){"DEVICE_BINDING_CHANGED"}
  check(expectedDatasetEpoch==null||j.getString("datasetEpoch")==expectedDatasetEpoch){"DEVICE_DATASET_CHANGED"}
  check(expectedAuthGeneration==null||j.getString("authGeneration")==expectedAuthGeneration){"DEVICE_AUTH_CHANGED"}
  val signer=Signature.getInstance("SHA256withECDSA").apply{initSign(privateKey);update(bytes)}
  val signature=signer.sign()
  // Detect an invalidated/replaced private key even if its certificate survived.
  val publicKey=java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(Base64.decode(publicKeyBase64,Base64.NO_WRAP)))
  check(Signature.getInstance("SHA256withECDSA").run{initVerify(publicKey);update(bytes);verify(signature)}){"INSTALLATION_KEY_MISMATCH"}
  return Base64.encodeToString(signature,Base64.NO_WRAP)
 }
 companion object {
  private val creationLock=Any()
  /** Only a genuinely absent key can be replaced here. Old identity metadata
   * is retained for administrator reconciliation; neither content nor lock is touched. */
  internal fun archiveMissingKey(context:Context)=synchronized(creationLock){
   val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
   check(!store.containsAlias("heartdiary-installation-v1-${context.packageName}")){"INSTALLATION_KEY_STILL_PRESENT"}
   val directory=context.noBackupFilesDir
   val identity=AtomicFile(File(directory,"device-installation-v1.json"))
   val stored=identity.openRead().use{input->val bytes=input.readBytes();check(bytes.size<=2048);JSONObject(bytes.toString(Charsets.UTF_8))}
   check(stored.getInt("version")==1&&uuid(stored.getString("installationId"))){"INSTALLATION_RECORD_INVALID"}
   val archive=File(directory,"device-binding-archive/${UUID.randomUUID()}")
   check(archive.mkdirs()){"DEVICE_ARCHIVE_FAILED"}
   // Move the binding record before the installation record. An interruption
   // before the last rename leaves the missing-key recovery action available.
   for(name in listOf("device-binding-v1.json.bak","device-binding-v1.json.new","device-binding-v1.json","device-installation-v1.json.new","device-installation-v1.json")){
    val file=File(directory,name)
    if(file.exists())check(file.renameTo(File(archive,name))){"DEVICE_ARCHIVE_FAILED"}
   }
  }
  internal fun sha256(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
  internal fun id(value:String)=value.matches(Regex("[A-Za-z0-9_-]{1,80}"))
  internal fun uuid(value:String)=runCatching{UUID.fromString(value).toString()==value}.getOrDefault(false)
  internal fun canonicalBase64(value:String,limit:Int):ByteArray {
   check(value.length in 1..limit&&value.matches(Regex("[A-Za-z0-9+/]+={0,2}"))){"INVALID_DEVICE_CHALLENGE"}
   val bytes=Base64.decode(value,Base64.NO_WRAP);check(Base64.encodeToString(bytes,Base64.NO_WRAP)==value){"INVALID_DEVICE_CHALLENGE"};return bytes
  }
 }
}
