package cn.heartdiary.m1.lab

import android.graphics.Bitmap
import android.graphics.Color
import cn.heartdiary.m1.lab.auth.AppLockMethod
import cn.heartdiary.m1.lab.auth.AppLockPhase
import cn.heartdiary.m1.lab.auth.AppLockStore
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Host installs the original 1048 and the final 1049 APK with -r between these methods. */
class Upgrade1049UiTest {
 private val context get()=C01Fixture.context
 private val text="1049 覆盖升级合成草稿"
 private fun pin()=charArrayOf('6','2','8','1','0','4') // disposable emulator only
 private fun version()=context.packageManager.getPackageInfo(context.packageName,0).longVersionCode
 @Test fun seed1048()=runBlocking {
  assertEquals(1048L,version())
  val identity=InstallationIdentity(context)
  val engine=LabEngine.get(context,false)
  val generation=(engine.db.sessions().account("peng")?.sessionGeneration?:0)+1
  val session=JSONObject().put("role","peng").put("state","bound").put("installationId",identity.installationId)
   .put("bindingGeneration",1).put("deviceId","upgrade1049").put("sessionId","upgrade-session1049")
   .put("datasetEpoch","upgrade-epoch1049").put("authGeneration","upgrade-auth1049").put("sessionGeneration",generation)
   .put("token","e".repeat(64))
  assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(),identity.installationId,session))
  val draft=engine.createDraft(text)
  val stamp=checkNotNull(engine.state.value.stamp)
  val account=checkNotNull(engine.db.sessions().account("peng"))
  val png=ByteArrayOutputStream().use{out->
   val bitmap=Bitmap.createBitmap(48,24,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.MAGENTA)
   assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));bitmap.recycle();out.toByteArray()
  }
  val local=engine.originals.copyOriginal(png.inputStream(),"image/png",account,stamp)
  assertTrue(engine.acceptPhoto(stamp,local))
  val lock=AppLockStore(context);lock.refresh()
  when(lock.state.value.phase){
   AppLockPhase.FIRST_SETUP->assertTrue(lock.configure(AppLockMethod.PIN,pin()))
   AppLockPhase.LOCKED->assertTrue(lock.unlock(pin())) // reruns on the owned AVD reuse the known fixture lock
   else->error("Unexpected fixture lock state: ${lock.state.value.phase}")
  }
  lock.lock()
  assertEquals(AppLockPhase.LOCKED,lock.state.value.phase)
  C01Fixture.safe("1049-upgrade-seed.json",JSONObject().put("draftId",draft).put("installation",identity.installationId)
   .put("publicKey",identity.publicKeySha256).put("photoSha",local.sha256))
 }
 @Test fun verify1049()=runBlocking {
  assertEquals(1049L,version())
  val saved=JSONObject(C01Fixture.file("1049-upgrade-seed.json").readText())
  val identity=InstallationIdentity(context)
  assertEquals(saved.getString("installation"),identity.installationId)
  assertEquals(saved.getString("publicKey"),identity.publicKeySha256)
  val lock=AppLockStore(context);lock.refresh()
  assertEquals(AppLockPhase.LOCKED,lock.state.value.phase)
  assertTrue(lock.unlock(pin()))
  val engine=LabEngine.get(context,false)
  val id=saved.getString("draftId")
  assertEquals("peng",engine.state.value.accountKey)
  assertEquals(text,engine.loadDraft(id).text)
  val page=engine.pageBoundary(checkNotNull(engine.state.value.stamp))
  assertTrue(engine.selectDraftStamped(page,id))
  val stamp=checkNotNull(engine.state.value.stamp)
  val local=engine.draftPresentation(stamp,id).photos.single().local
  val account=checkNotNull(engine.db.sessions().account("peng"))
  engine.originals.openVerified(account,local,stamp).use{assertEquals(saved.getString("photoSha"),engine.originals.hash(it.file))}
  C01Fixture.safe("1049-upgrade-ok.json",JSONObject().put("draftAndPhotoReadable",true).put("installationAndKeyKept",true).put("appLockVerified",true))
 }
}
