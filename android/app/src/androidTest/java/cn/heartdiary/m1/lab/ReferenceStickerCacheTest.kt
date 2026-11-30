package cn.heartdiary.m1.lab

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.auth.ContentProtection
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.data.AccountRow
import cn.heartdiary.m1.lab.media.MediaFiles
import cn.heartdiary.m1.lab.media.StickerDescriptorChanged
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Loopback response counts and actual Android Keystore/filesystem; uses only generated pixels. */
class ReferenceStickerCacheTest {
 private fun png(color:Int)=ByteArrayOutputStream().use{out->
  Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).let{bitmap->
   try{bitmap.eraseColor(color);check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))}finally{bitmap.recycle()}
  };out.toByteArray()
 }
 private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}

 @Test fun encryptedWarmReuseAndChangedVariant()=runBlocking {
  check(BuildConfig.DEBUG&&BuildConfig.API_BASE=="http://127.0.0.1:47831")
  val target=InstrumentationRegistry.getInstrumentation().targetContext
  val root=File(target.cacheDir,"sticker-check-${UUID.randomUUID()}").apply{check(mkdir())}
  val context=object:ContextWrapper(target){override fun getNoBackupFilesDir()=root}
  val protection=ContentProtection()
  val stamp=RequestStamp("peng",UUID.randomUUID().toString(),1,UUID.randomUUID().toString(),UUID.randomUUID().toString(),entityId="fixture-sticker",draftRevision=0)
  val credentials=MediaSession(AccountRow(stamp.accountKey,protection.create(stamp.accountKey),stamp.deviceId,"","",1,stamp.datasetEpoch,"",true),"a".repeat(64))
  val first=png(0xff146a35.toInt());val next=png(0xffaf49a1.toInt())
  val response=AtomicReference(first to sha(first));val hits=AtomicInteger()
  val server=ServerSocket(47831,8,InetAddress.getByName("127.0.0.1"))
  val result=CompletableFuture<Unit>()
  val responder=thread(isDaemon=true){
   try{
    while(!server.isClosed)server.accept().use{socket->
     socket.soTimeout=5000
     val requests=socket.getInputStream().bufferedReader(Charsets.US_ASCII)
     check(requests.readLine()=="GET /api/v1/media/fixture-sticker/thumb HTTP/1.1")
     val headers=generateSequence{requests.readLine()?.takeIf(String::isNotEmpty)}.toList()
     check(headers.any{it.equals("Authorization: Bearer ${credentials.token}",ignoreCase=true)})
     val (data,tag)=response.get();hits.incrementAndGet()
     socket.getOutputStream().apply{
      write("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${data.size}\r\nETag: \"$tag\"\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII));write(data);flush()
     }
    }
   }catch(e:Exception){if(!server.isClosed)result.completeExceptionally(e)}finally{result.complete(Unit)}
  }
  try{
   suspend fun read(media:MediaFiles,expected:ByteArray){
    media.stickerAssets.draw(stamp,credentials,"thumb",sha(expected),expected.size.toLong(),8,8,{true},{true}){f->assertArrayEquals(expected,f.readBytes())}
   }
   val media=MediaFiles(context,protection)
   read(media,first);assertEquals(1,hits.get())
   read(media,first);read(MediaFiles(context,protection),first);assertEquals(1,hits.get())
   val cipher=File(root,"media/sticker-cache").walkTopDown().filter{it.name=="original.enc"}.single()
   assertFalse(first.contentEquals(cipher.readBytes()))
   assertTrue(File(cipher.parentFile,"meta.enc").isFile)
   // Headers announce the correct digest but the bytes are still the older asset.
   response.set(first to sha(next))
   try{read(media,next);fail("Mismatching content must not publish")}
   catch(expected:Exception){assertTrue(expected is StickerDescriptorChanged)}
   assertEquals(2,hits.get())
   assertEquals(1,File(root,"media/sticker-cache").walkTopDown().count{it.name=="meta.enc"})
   response.set(next to sha(next));read(media,next);read(media,next);assertEquals(3,hits.get())
   assertFalse(File(root,"media/reads").walkTopDown().any{it.isFile})
  }finally{server.close();responder.join(5000);result.get();root.deleteRecursively()}
 }
}
