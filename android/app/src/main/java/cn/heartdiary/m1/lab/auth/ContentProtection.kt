package cn.heartdiary.m1.lab.auth
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Random per-account content keys; only their authenticated Keystore-wrapped forms persist. */
class ContentProtection {
 private fun wrapper(account:String,create:Boolean):SecretKey {
  require(account in listOf("peng","ping","admin"));val alias="m1-lab-account-wrap-$account"
  val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  if(!store.containsAlias(alias)){
   check(create){"CONTENT_KEY_UNAVAILABLE"}
   KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
    init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());generateKey()
   }
  }
  return store.getKey(alias,null) as SecretKey
 }
 private fun seal(key:SecretKey,plain:ByteArray,aad:String):String {
  val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key);c.updateAAD(aad.toByteArray(Charsets.UTF_8));return Base64.encodeToString(byteArrayOf(1)+c.iv+c.doFinal(plain),Base64.NO_WRAP)
 }
 private fun open(key:SecretKey,encoded:String,aad:String):ByteArray {
  val bytes=Base64.decode(encoded,Base64.NO_WRAP);check(bytes.size>=29&&bytes[0]==1.toByte()){ "CONTENT_AUTHENTICATION_FAILED" }
  val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes.copyOfRange(1,13)));c.updateAAD(aad.toByteArray(Charsets.UTF_8));return c.doFinal(bytes.copyOfRange(13,bytes.size))
 }
 fun create(account:String):String {val bytes=ByteArray(32).also{SecureRandom().nextBytes(it)};return try{seal(wrapper(account,true),bytes,"m1|$account|content-key")}finally{bytes.fill(0)}}
 private fun contentKey(account:String,wrapped:String)=SecretKeySpec(open(wrapper(account,false),wrapped,"m1|$account|content-key"),"AES")
 fun encrypt(account:String,wrapped:String,aad:String,text:String)=seal(contentKey(account,wrapped),text.toByteArray(Charsets.UTF_8),"m1|$account|$aad")
 fun decrypt(account:String,wrapped:String,aad:String,cipher:String)=open(contentKey(account,wrapped),cipher,"m1|$account|$aad").toString(Charsets.UTF_8)
 fun binaryEncryptor(account:String,wrapped:String,aad:String):Cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,contentKey(account,wrapped));updateAAD("m1|$account|binary|$aad".toByteArray(Charsets.UTF_8))}
 fun binaryDecryptor(account:String,wrapped:String,aad:String,iv:ByteArray):Cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{require(iv.size==12);init(Cipher.DECRYPT_MODE,contentKey(account,wrapped),GCMParameterSpec(128,iv));updateAAD("m1|$account|binary|$aad".toByteArray(Charsets.UTF_8))}
}
