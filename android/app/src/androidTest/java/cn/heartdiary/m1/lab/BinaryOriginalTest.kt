package cn.heartdiary.m1.lab
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
@RunWith(AndroidJUnit4::class)
class BinaryOriginalTest {
 @Test fun logoutCleanupCannotLoseRaceWithAuthenticatedPlaintextPublication()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic publish cleanup race");val a=checkNotNull(e.db.sessions().account("peng"));val stamp=checkNotNull(e.state.value.stamp);val active=java.util.concurrent.atomic.AtomicBoolean(true);val armed=java.util.concurrent.atomic.AtomicBoolean(false);val once=java.util.concurrent.atomic.AtomicBoolean(false);val ready=java.util.concurrent.CountDownLatch(1);val release=java.util.concurrent.CountDownLatch(1)
  val root=File(C01Fixture.context.noBackupFilesDir,"media/reads");val s=OriginalStore(C01Fixture.context,e.protection){val authorized=active.get();if(armed.get()&&root.exists()&&root.walkTopDown().any{it.isFile&&it.name=="read.part"&&it.length()==65211L}&&once.compareAndSet(false,true)){ready.countDown();check(release.await(5,java.util.concurrent.TimeUnit.SECONDS))};authorized}
  val local=s.copyOriginal(File(C01Fixture.context.filesDir,"fixture-known-grid.png").inputStream(),"image/png",a,stamp);armed.set(true);var handle:cn.heartdiary.m1.lab.media.OriginalRead?=null;var failure:Throwable?=null;val reader=Thread{try{handle=s.openVerified(a,local,stamp)}catch(t:Throwable){failure=t}};reader.start();assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS));val started=java.util.concurrent.CountDownLatch(1);val cleanup=Thread{active.set(false);started.countDown();s.closeReadHandles()};cleanup.start();assertTrue(started.await(5,java.util.concurrent.TimeUnit.SECONDS));Thread.sleep(100);release.countDown();reader.join(5000);cleanup.join(5000);assertFalse(reader.isAlive);assertFalse(cleanup.isAlive)
  val leaked=handle?.file?.exists()==true;handle?.close();assertFalse("scope cleanup must not miss a concurrently published authenticated plaintext file",leaked);assertTrue(failure==null||failure is IllegalStateException);assertTrue(local.cipherFile.isFile);C01Fixture.safe("plaintext-cleanup-race.json",JSONObject().put("oldScopePlaintextRemains",leaked).put("uniqueEncryptedDraftPreserved",local.cipherFile.isFile))
 }
 private val cases=listOf(Triple("png",65211L,"15be0a698df04bc468d7cf4710f5b63e901d024afb0481e920199be39daa4abc"),Triple("jpg",2477260L,"ead56cd776c3ed940840cab13e42a6a83359de6ebf1d2b817104571952413f6d"))
 private fun hash(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it)}
 private fun store(e:LabEngine)=OriginalStore(C01Fixture.context,e.protection){s->e.state.value.stamp?.let{it.accountKey==s.accountKey&&it.scopeNonce==s.scopeNonce&&it.deviceId==s.deviceId&&it.datasetEpoch==s.datasetEpoch&&it.sessionGeneration==s.sessionGeneration}==true}
 @Test fun rejectedScopeClosesTheAlreadyAcquiredSourceHandle()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic closed source");val a=checkNotNull(e.db.sessions().account("peng"));val s=store(e);val input=File(C01Fixture.context.filesDir,"fixture-known-grid.png").inputStream();var rejected=false
  try{s.copyOriginal(input,"image/png",a,checkNotNull(e.state.value.stamp).copy(scopeNonce=java.util.UUID.randomUUID().toString()))}catch(_:IllegalStateException){rejected=true}
  assertTrue(rejected);val stillReadable=try{input.read();true}catch(_:IOException){false};input.close();assertFalse("scope rejection must close an already acquired URI source",stillReadable)
 }
 @Test fun jpegAndPngHaveIndependentContentAndCipherIdentityAndAuthenticatedRead()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic binary original");val a=checkNotNull(e.db.sessions().account("peng"));val stamp=checkNotNull(e.state.value.stamp);val s=store(e);val rows=org.json.JSONArray()
  for((ext,bytes,h0)in cases){val source=File(C01Fixture.context.filesDir,"fixture-known-grid.$ext");assertEquals(bytes,source.length());assertEquals(h0,hash(source.readBytes()));val local=s.copyOriginal(source.inputStream(),if(ext=="png")"image/png" else "image/jpeg",a,stamp,h0)
   assertEquals(h0,local.sha256);assertEquals(bytes,local.bytes);assertTrue(local.sourceVerified);assertEquals(bytes+29,local.cipherBytes);assertEquals(local.cipherSha256,hash(local.cipherFile.readBytes()));assertNotEquals(h0,local.cipherSha256)
   var measuredReadHash="";s.openVerified(a,local,stamp).use{assertEquals(bytes,it.file.length());measuredReadHash=hash(it.file.readBytes());assertEquals(h0,measuredReadHash);assertTrue(it.file.canonicalPath.startsWith(C01Fixture.context.noBackupFilesDir.canonicalPath+File.separator))}
   s.clearCache("peng");assertTrue("cache cleanup cannot remove unique draft original",local.cipherFile.isFile)
   rows.put(JSONObject().put("mime",local.mime).put("contentSha256",local.sha256).put("plaintextReadSha256",measuredReadHash).put("bytes",local.bytes).put("cipherSha256",local.cipherSha256).put("cipherBytes",local.cipherBytes).put("uniqueDraftSurvivesCacheCleanup",true))
  };C01Fixture.safe("binary-original-evidence.json",JSONObject().put("images",rows))
 }
 @Test fun partialCopyAndWrongSourceHashNeverPublishCompletedOriginal()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic copy interruption");val a=checkNotNull(e.db.sessions().account("peng"));val stamp=checkNotNull(e.state.value.stamp);val s=store(e);val root=C01Fixture.context.noBackupFilesDir
  val before=root.walkTopDown().filter{it.isFile&&it.extension=="enc"}.map{it.canonicalPath}.toSet();var interrupted=false
  try{s.copyOriginal(File(C01Fixture.context.filesDir,"fixture-known-grid.jpg").inputStream(),"image/jpeg",a,stamp,cases[1].third){throw IOException("SYNTHETIC_COPY_INTERRUPTED")}}catch(_:IOException){interrupted=true};assertTrue(interrupted)
  assertEquals(before,root.walkTopDown().filter{it.isFile&&it.extension=="enc"}.map{it.canonicalPath}.toSet());assertFalse(root.walkTopDown().any{it.isFile&&it.extension=="part"})
  var mismatch=false;try{s.copyOriginal(File(C01Fixture.context.filesDir,"fixture-known-grid.png").inputStream(),"image/png",a,stamp,"0".repeat(64))}catch(_:Exception){mismatch=true};assertTrue(mismatch);assertEquals(before,root.walkTopDown().filter{it.isFile&&it.extension=="enc"}.map{it.canonicalPath}.toSet())
 }
 @Test fun tamperWrongWrappedKeyAndStaleAccountFailBeforeDecoderReceivesPlaintext()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("ping",C01Fixture.password("ping")));val b=checkNotNull(e.db.sessions().account("ping"));assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic authentication rejection");val a=checkNotNull(e.db.sessions().account("peng"));val stamp=checkNotNull(e.state.value.stamp);val s=store(e)
  val local=s.copyOriginal(File(C01Fixture.context.filesDir,"fixture-known-grid.png").inputStream(),"image/png",a,stamp,cases[0].third);var wrong=false;try{s.openVerified(a.copy(wrappedKey=b.wrappedKey),local,stamp).close()}catch(_:Exception){wrong=true};assertTrue(wrong)
  val bytes=local.cipherFile.readBytes();bytes[bytes.lastIndex]=(bytes.last().toInt() xor 1).toByte();local.cipherFile.writeBytes(bytes);val tampered=local.copy(cipherSha256=hash(bytes));var authenticated=false
  try{s.openVerified(a,tampered,stamp).close();authenticated=true}catch(_:Exception){};assertFalse("matching cipher digest cannot bypass AEAD tag",authenticated)
  assertTrue(e.login("ping",C01Fixture.password("ping")));var stale=false;try{s.openVerified(a,local,stamp).close()}catch(_:Exception){stale=true};assertTrue(stale);assertFalse(C01Fixture.context.noBackupFilesDir.walkTopDown().any{it.isFile&&it.extension=="plain"})
 }
}
