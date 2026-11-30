package cn.heartdiary.m1.lab
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.media.*
import cn.heartdiary.m1.lab.data.*
import org.json.*
import org.junit.Assert.*
import java.io.File
import java.security.MessageDigest

internal object D13Fixture {
 val manifest get()=JSONObject(File(C01Fixture.context.filesDir,"b1-nine-manifest.json").readText()).getJSONArray("images")
 fun fields(text:String)=JSONObject().put("date","2026-10-23").put("time","12:34").put("text",text).put("why","synthetic reason").put("mood","synthetic mood").put("moodOptionId",JSONObject.NULL).put("stickerId",JSONObject.NULL).put("favorite",true).put("memorial",true)
 fun document(i:Int)=if(i==8)"m2-8-jpg" else "m2-$i"
 fun control(op:String){val command="am start -W -n ${BuildConfig.APPLICATION_ID}.test/cn.heartdiary.m1.lab.KnownImageControlActivity --es op $op";ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)).use{it.readBytes()}}
 suspend fun meta(e:LabEngine,reference:DraftAttachmentRow):JSONObject {val r=checkNotNull(e.db.attachments().get(reference.accountKey,reference.draftId,reference.attachmentId));val a=e.db.sessions().account(r.accountKey)!!;return JSONObject(e.protection.decrypt(a.accountKey,a.wrappedKey,"attachment|${r.attachmentId}|${r.draftId}|${r.assetId}",r.metadataCipher))}
 suspend fun rows(e:LabEngine)=e.db.attachments().ordered(checkNotNull(e.state.value.accountKey),checkNotNull(e.state.value.draftId))
 suspend fun frozen(e:LabEngine,id:String):JSONObject {val a=e.db.sessions().account(checkNotNull(e.state.value.accountKey))!!;val r=e.db.outbox().get(a.accountKey,id)!!;return JSONObject(e.protection.decrypt(a.accountKey,a.wrappedKey,"snapshot|$id|${r.submitRevision}",r.snapshotCipher))}
 suspend fun serverIdentity(e:LabEngine,local:LocalOriginal):JSONObject {val a=e.db.sessions().account(e.state.value.accountKey!!)!!;return MediaHttp().get(local.assetId,"original",e.sessions.token(a)){mime,etag,bytes,input->val h=MessageDigest.getInstance("SHA-256");val chunk=ByteArray(8192);var count=0L;while(true){val n=input.read(chunk);if(n<0)break;h.update(chunk,0,n);count+=n};val actual=h.digest().joinToString(""){"%02x".format(it)};assertEquals(local.mime,mime);assertEquals(local.sha256,etag);assertEquals(etag,actual);assertEquals(local.bytes,bytes);assertEquals(bytes,count);JSONObject().put("Hserver",etag).put("Hdownload",actual).put("serverBytes",bytes).put("actualResponseBytes",count)}}
 suspend fun copyNine(e:LabEngine,text:String):String {val id=e.createEntryDraft(fields(text));val m=e.media;val uri=JSONObject();for(i in 0 until 9){control("grant:"+document(i));val f=manifest.getJSONObject(i);val bytes=checkNotNull(C01Fixture.context.contentResolver.openInputStream(KnownImageProvider.uri(document(i)))).use{it.readBytes()};val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)};assertEquals(f.getString("H0"),hash);assertEquals(f.getLong("bytes"),bytes.size.toLong());assertTrue(m.pick(KnownImageProvider.uri(document(i)),e.state.value.stamp!!,f.getString("H0")));uri.put(rows(e).last().attachmentId,JSONObject().put("H0",f.getString("H0")).put("Huri",hash).put("uriBytes",bytes.size))};C01Fixture.file("d13-uri-$id.json").writeText(uri.toString());assertEquals(9,rows(e).size);return id}
 suspend fun identities(e:LabEngine):JSONArray {val a=e.db.sessions().account(e.state.value.accountKey!!)!!;val out=JSONArray();val stamp=e.state.value.stamp!!;val uri=JSONObject(C01Fixture.file("d13-uri-${stamp.entityId}.json").readText());for((i,r)in rows(e).withIndex()){val metadata=meta(e,r);val local=e.originals.decode(metadata.getJSONObject("local"));val input=uri.getJSONObject(r.attachmentId);assertEquals(input.getString("H0"),local.sha256);e.originals.openVerified(a,local,stamp).use{plain->assertEquals(local.sha256,e.originals.hash(plain.file));assertEquals(local.bytes,plain.file.length())};out.put(JSONObject(input.toString()).put("attachmentId",r.attachmentId).put("assetId",r.assetId).put("sortOrder",i).put("localId",local.localId).put("Hlocal",local.sha256).put("bytes",local.bytes).put("cipherSha256",local.cipherSha256).put("uploadId",metadata.optString("uploadId")).put("verified",metadata.getBoolean("verified")))};return out}
}
