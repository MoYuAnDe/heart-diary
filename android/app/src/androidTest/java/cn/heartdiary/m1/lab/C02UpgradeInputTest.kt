package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
@RunWith(AndroidJUnit4::class) class C02UpgradeInputTest {
 @Test fun freezeRealOriginalDraftAndPendingImmutableOperation()=runBlocking {
  OriginalPickerTest().grantAfterInstrumentationStarts();val e=LabEngine.get(C01Fixture.context);assertTrue(e.login("peng",C01Fixture.password("peng")));val draft=e.createDraft("synthetic C02 future upgrade input");val m=e.media;assertTrue(m.pick(KnownImageProvider.uri("png"),checkNotNull(e.state.value.stamp)));val stamp=checkNotNull(e.state.value.stamp);val photo=m.upload(stamp);val operation=e.enqueueSnapshot(draft,e.state.value.localRevision,checkNotNull(e.state.value.stamp));assertEquals("PENDING",e.outbox(operation).state);assertEquals(0L,e.state.value.ackRevision);val a=checkNotNull(e.db.sessions().account("peng"));var hash="";e.originals.openVerified(a,photo.local,stamp).use{hash=e.originals.hash(it.file)};assertEquals("15be0a698df04bc468d7cf4710f5b63e901d024afb0481e920199be39daa4abc",hash)
  val version=C01Fixture.context.packageManager.getPackageInfo(C01Fixture.context.packageName,0);assertEquals(1001L,version.longVersionCode);val schema=e.db.openHelper.readableDatabase.query("PRAGMA user_version").use{assertTrue(it.moveToFirst());it.getInt(0)};assertEquals(1,schema)
  C01Fixture.safe("c02-upgrade-input.json",JSONObject().put("packageName",C01Fixture.context.packageName).put("versionCode",version.longVersionCode).put("versionName",version.versionName).put("roomSchema",schema).put("draftId",draft).put("localId",photo.local.localId).put("assetId",photo.local.assetId).put("operationId",operation).put("operationState",e.outbox(operation).state).put("textHash",C01Fixture.hash(e.state.value.text)).put("Hlocal",hash).put("bytes",photo.local.bytes).put("cipherSha256",photo.local.cipherSha256).put("c03NotExecuted",true))
 }
}
