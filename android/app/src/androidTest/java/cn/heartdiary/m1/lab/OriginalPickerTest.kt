package cn.heartdiary.m1.lab
import android.content.ContentProviderClient
import cn.heartdiary.m1.lab.media.OriginalStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import java.io.File
@RunWith(AndroidJUnit4::class)
class OriginalPickerTest {
 @org.junit.Before fun grantAfterInstrumentationStarts(){
  for(id in listOf("png","jpg","slow-jpg","transformed-png")){
   val fd=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("am start -W -n ${BuildConfig.APPLICATION_ID}.test/cn.heartdiary.m1.lab.KnownImageControlActivity --es op grant:$id")
   android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use{it.readBytes()}
  }
 }
 private val png="15be0a698df04bc468d7cf4710f5b63e901d024afb0481e920199be39daa4abc";private val jpg="ead56cd776c3ed940840cab13e42a6a83359de6ebf1d2b817104571952413f6d"
 private fun store(e:LabEngine)=OriginalStore(C01Fixture.context,e.protection){s->e.state.value.stamp?.let{it.accountKey==s.accountKey&&it.scopeNonce==s.scopeNonce&&it.deviceId==s.deviceId&&it.datasetEpoch==s.datasetEpoch&&it.sessionGeneration==s.sessionGeneration}==true}
 @Test fun actualProviderJpegAndPngMatchIndependentSourceAndPrivateRead()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic URI input");val a=checkNotNull(e.db.sessions().account("peng"));val stamp=checkNotNull(e.state.value.stamp);val s=store(e);val rows=org.json.JSONArray()
  for((id,expected,bytes)in listOf(Triple("png",png,65211L),Triple("jpg",jpg,2477260L))){val uri=KnownImageProvider.uri(id);val mime=C01Fixture.context.contentResolver.getType(uri);val local=s.copyPickedOriginal(uri,a,stamp,expected);var hlocal="";s.openVerified(a,local,stamp).use{hlocal=s.hash(it.file);assertEquals(expected,hlocal);assertEquals(bytes,it.file.length())};assertEquals(expected,local.sha256);assertEquals(bytes,local.bytes);assertEquals(KnownImageProvider.AUTHORITY,local.authority);rows.put(JSONObject().put("authority",uri.authority).put("documentId",id).put("mime",mime).put("Huri",local.sha256).put("Hlocal",hlocal).put("bytes",local.bytes).put("sourceVerified",local.sourceVerified))}
  C01Fixture.safe("provider-hash-paths.json",JSONObject().put("images",rows).put("scope","controlled provider grants; native picker UI is a separate required case"))
 }
 @Test fun revokedUriDoesNotRemoveCompletedPrivateOriginal()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic revoked URI");val a=checkNotNull(e.db.sessions().account("peng"));val stamp=checkNotNull(e.state.value.stamp);val s=store(e);val uri=KnownImageProvider.uri("png")
  val control=checkNotNull(C01Fixture.context.contentResolver.acquireContentProviderClient(uri));control.use{it.call("m1-control","grant:png",null);val local=s.copyPickedOriginal(uri,a,stamp,png);it.call("m1-control","revoke:png",null);var revoked=false;try{C01Fixture.context.contentResolver.openInputStream(uri)?.close()}catch(_:SecurityException){revoked=true};assertTrue("actual URI permission loss must be observed",revoked);var read="";s.openVerified(a,local,stamp).use{r->read=s.hash(r.file)};assertEquals(png,read);assertTrue(local.cipherFile.isFile);it.call("m1-control","grant:png",null);C01Fixture.safe("uri-revocation-evidence.json",JSONObject().put("actualProviderUriRevoked",true).put("HlocalAfterRevoke",read).put("bytes",local.bytes).put("uniqueEncryptedOriginalPreserved",true))}
 }
 @Test fun transformedProviderFailsKnownSourceIdentityWithoutChangingH0()=runBlocking {
  val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));e.createDraft("synthetic provider transform");val a=checkNotNull(e.db.sessions().account("peng"));val stamp=checkNotNull(e.state.value.stamp);val s=store(e);val uri=KnownImageProvider.uri("transformed-png")
  val bytes=checkNotNull(C01Fixture.context.contentResolver.openInputStream(uri)).use{it.readBytes()};val actual=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)};assertNotEquals(png,actual)
  val before=C01Fixture.context.noBackupFilesDir.walkTopDown().filter{it.isFile&&it.extension=="enc"}.count();var mismatch=false;try{s.copyPickedOriginal(uri,a,stamp,png)}catch(error:IllegalStateException){mismatch=error.message=="SOURCE_IDENTITY_MISMATCH"};assertTrue("known source transform must be rejected specifically",mismatch);assertEquals(before,C01Fixture.context.noBackupFilesDir.walkTopDown().filter{it.isFile&&it.extension=="enc"}.count());C01Fixture.safe("provider-transform-evidence.json",JSONObject().put("authority",uri.authority).put("Huri",actual).put("bytes",bytes.size).put("knownSourceRejected",true).put("H0Changed",false))
 }
}
