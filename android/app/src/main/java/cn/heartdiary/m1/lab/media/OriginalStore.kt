package cn.heartdiary.m1.lab.media
import android.content.Context
import android.net.Uri
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.ContentProtection
import cn.heartdiary.m1.lab.data.AccountRow
import java.io.File
import java.io.InputStream
import java.io.DataInputStream
import java.io.IOException
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.nio.file.StandardCopyOption
import java.nio.file.LinkOption
import java.nio.file.Files
import android.system.Os
import android.system.OsConstants
import java.util.UUID

internal val stickerImageMimeTypes = listOf("image/png", "image/jpeg", "image/webp")

data class LocalOriginal(val localId:String,val assetId:String,val accountKey:String,val datasetEpoch:String,val sha256:String,val bytes:Long,val mime:String,val cipherSha256:String,val cipherBytes:Long,val cipherFile:File,val sourceVerified:Boolean,val authority:String,val bucket:String="drafts"){override fun toString()="LocalOriginal($localId,$bytes,protected)"}
class OriginalRead(val file:File,private val release:(File)->Unit):AutoCloseable{override fun close(){release(file)}}
class OriginalStore(private val context:Context,private val protection:ContentProtection,private val isCurrent:(RequestStamp)->Boolean){
 companion object{private val publicationGuard=Any()}
 private val root=File(context.noBackupFilesDir,"media");private val handles=java.util.Collections.synchronizedSet(mutableSetOf<File>())
 private val createdHere=java.util.Collections.synchronizedSet(mutableSetOf<String>())
 private fun scope(account:AccountRow,stamp:RequestStamp){check(account.accountKey==stamp.accountKey&&account.datasetEpoch==stamp.datasetEpoch&&stamp.entityId!=null&&stamp.draftRevision!=null&&isCurrent(stamp)){"STALE_ORIGINAL_SCOPE"}}
 private fun role(key:String){require(key in listOf("peng","ping","admin"))}
 private fun directory(file:File):File {check(file.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath+File.separator));var at:File?=file;while(at!=null&&at.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath+File.separator)){check(!Files.isSymbolicLink(at.toPath())){"MEDIA_PATH_LINK"};at=at.parentFile};check(file.isDirectory||file.mkdirs());Os.chmod(file.path,0x1c0);return file}
 private fun digest()=MessageDigest.getInstance("SHA-256")
 private fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it)}
 fun hash(file:File):String {val h=digest();file.inputStream().use{val b=ByteArray(8192);while(true){val n=it.read(b);if(n<0)break;h.update(b,0,n)}};return hex(h.digest())}
 private fun sync(dir:File){check(dir.isDirectory);val fd=Os.open(dir.path,OsConstants.O_RDONLY,0);try{Os.fsync(fd)}finally{Os.close(fd)}}
 // Every target is inside an exclusively created object directory. No other writer
 // may publish that object; a collision fails at directory creation, before writing.
 private fun objectDirectory(parent:File,id:String):File {val dir=File(parent,id);Files.createDirectory(dir.toPath());Os.chmod(dir.path,0x1c0);sync(parent);return dir}
 private fun publish(part:File,final:File)=synchronized(publicationGuard){check(!Files.exists(final.toPath(),LinkOption.NOFOLLOW_LINKS)){"IMMUTABLE_TARGET_EXISTS"};Files.move(part.toPath(),final.toPath(),StandardCopyOption.ATOMIC_MOVE);sync(final.parentFile!!)}
 private fun write(out:FileChannel,bytes:ByteArray?){if(bytes==null||bytes.isEmpty())return;val b=ByteBuffer.wrap(bytes);while(b.hasRemaining())out.write(b)}
 private fun aad(localId:String,epoch:String,mime:String,bucket:String)="$bucket|$localId|$epoch|$mime"
 fun copyOriginal(input:InputStream,mime:String,account:AccountRow,stamp:RequestStamp,expectedHash:String?=null,authority:String="application-stream",bucket:String="drafts",onProgress:(Long)->Unit={}):LocalOriginal=copyProtected(input,mime,account,stamp,expectedHash,authority,bucket,false,onProgress)
 internal fun copyReadCache(input:InputStream,mime:String,account:AccountRow,stamp:RequestStamp,hash:String,sticker:Boolean,onProgress:(Long)->Unit):LocalOriginal =
  copyProtected(input,mime,account,stamp,hash,"authorized-media-read","cache",sticker,onProgress)
 internal fun copyStickerCache(input:InputStream,mime:String,account:AccountRow,stamp:RequestStamp,hash:String,bytes:Long,id:String):LocalOriginal {
  require(stickerCacheObjectId.matches(id));check(bytes in 1..1_048_576)
  return copyProtected(input,mime,account,stamp,hash,"authorized-sticker-cache",STICKER_CACHE_BUCKET,true,{},id,bytes)
 }
 private fun copyProtected(input:InputStream,mime:String,account:AccountRow,stamp:RequestStamp,expectedHash:String?,authority:String,bucket:String,sticker:Boolean,onProgress:(Long)->Unit,stickerId:String?=null,expectedBytes:Long?=null):LocalOriginal=input.use{source->
  scope(account,stamp);role(account.accountKey);require(mime in if(sticker)listOf("image/png","image/jpeg","image/webp")else listOf("image/png","image/jpeg"));require(expectedHash==null||expectedHash.matches(Regex("[a-f0-9]{64}")))
  require(if(stickerId==null)bucket in listOf("drafts","cache") else bucket==STICKER_CACHE_BUCKET&&sticker&&stickerCacheObjectId.matches(stickerId));val localId=stickerId?:UUID.randomUUID().toString();val assetId=if(stickerId==null)UUID.randomUUID().toString() else checkNotNull(stamp.entityId);val dir=objectDirectory(directory(File(root,"$bucket/${account.accountKey}")),localId);val part=File(dir,"content.part");val final=File(dir,"original.enc");val cipher=protection.binaryEncryptor(account.accountKey,account.wrappedKey,aad(localId,stamp.datasetEpoch,mime,bucket));check(cipher.iv.size==12)
  val h=digest();var count=0L;val prefix=java.io.ByteArrayOutputStream(12)
  try{FileChannel.open(part.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE).use{out->write(out,byteArrayOf(1)+cipher.iv);val b=ByteArray(8192)
   while(true){scope(account,stamp);val n=source.read(b);if(n<0)break;if(n==0)continue;count+=n;if(expectedBytes!=null&&count>expectedBytes)throw StickerDescriptorChanged();check(count<=(if(sticker)12582912L else 16777216L)){"ORIGINAL_TOO_LARGE"};h.update(b,0,n);if(prefix.size()<12)prefix.write(b,0,minOf(n,12-prefix.size()));write(out,cipher.update(b,0,n));onProgress(count)}
   check(count>0){"EMPTY_ORIGINAL"};val signature=prefix.toByteArray();val valid=when(mime){"image/png"->signature.size>=8&&signature.copyOfRange(0,8).contentEquals(byteArrayOf(0x89.toByte(),0x50,0x4e,0x47,13,10,26,10));"image/webp"->signature.size==12&&String(signature,0,4,Charsets.US_ASCII)=="RIFF"&&String(signature,8,4,Charsets.US_ASCII)=="WEBP";else->signature.size>=3&&signature[0]==0xff.toByte()&&signature[1]==0xd8.toByte()&&signature[2]==0xff.toByte()};check(valid){"PROVIDER_MIME_MISMATCH"}
   write(out,cipher.doFinal());out.force(true)
  };val contentSha=hex(h.digest());if(stickerId!=null&&(count!=expectedBytes||contentSha!=expectedHash))throw StickerDescriptorChanged();check(expectedHash==null||contentSha==expectedHash){"SOURCE_IDENTITY_MISMATCH"};scope(account,stamp);publish(part,final)
  if(bucket=="drafts")createdHere.add(localId);LocalOriginal(localId,assetId,account.accountKey,stamp.datasetEpoch,contentSha,count,mime,hash(final),final.length(),final,expectedHash!=null,authority,bucket)
  }catch(error:Throwable){part.delete();dir.delete();throw error}
 }
 internal fun commitSticker(local:LocalOriginal,account:AccountRow,stamp:RequestStamp){
  scope(account,stamp);require(local.bucket==STICKER_CACHE_BUCKET&&local.accountKey==account.accountKey&&local.assetId==stamp.entityId)
  val dir=local.cipherFile.parentFile!!;val part=File(dir,"meta.part")
  val bytes=protection.encrypt(account.accountKey,account.wrappedKey,"sticker-index|${local.localId}",encode(local).toString()).toByteArray(Charsets.UTF_8)
  check(bytes.size<=4096){"STICKER_METADATA_LIMIT"}
  try{
   FileChannel.open(part.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE).use{write(it,bytes);it.force(true)}
   scope(account,stamp);publish(part,File(dir,"meta.enc"))
  }finally{Files.deleteIfExists(part.toPath())}
 }
 internal fun readSticker(dir:File,account:AccountRow,stamp:RequestStamp,sha:String,bytes:Long,verifyCipher:Boolean):LocalOriginal {
  scope(account,stamp);val meta=File(dir,"meta.enc");check(meta.length() in 1..4096)
  val body=protection.decrypt(account.accountKey,account.wrappedKey,"sticker-index|${dir.name}",meta.readText())
  return decodeProtected(org.json.JSONObject(body)).also{
   check(it.bucket==STICKER_CACHE_BUCKET&&it.localId==dir.name&&it.accountKey==account.accountKey&&it.datasetEpoch==stamp.datasetEpoch&&it.assetId==stamp.entityId&&it.sha256==sha&&it.bytes==bytes&&it.sourceVerified)
   check(it.cipherFile.length()==it.cipherBytes&&it.cipherBytes==bytes+29L&&(!verifyCipher||hash(it.cipherFile)==it.cipherSha256)){"CIPHER_IDENTITY_MISMATCH"}
  }
 }
 private fun validId(bucket:String,id:String)=when(bucket){
  STICKER_CACHE_BUCKET->stickerCacheObjectId.matches(id)
  "drafts","cache"->id.matches(Regex("[a-f0-9-]{36}"))
  else->false
 }
 fun copyPickedOriginal(uri:Uri,account:AccountRow,stamp:RequestStamp,expectedHash:String?=null,onProgress:(Long)->Unit={},
  originalUri:Uri?=null,onOriginalOpened:()->Unit={}):LocalOriginal {
  scope(account,stamp);require(uri.scheme=="content"&&!uri.authority.isNullOrBlank()){"CONTENT_URI_REQUIRED"}
  val mime=context.contentResolver.getType(uri);require(mime=="image/jpeg"||mime=="image/png"){"UNSUPPORTED_IMAGE_MIME"}
  val source=originalUri?.let{runCatching{context.contentResolver.openInputStream(it)}.getOrNull()}?.also{onOriginalOpened()}
   ?:checkNotNull(context.contentResolver.openInputStream(uri)){"PROVIDER_OPEN_FAILED"}
  return copyOriginal(source,mime,account,stamp,expectedHash,checkNotNull(uri.authority),onProgress=onProgress)
 }
 /** Sticker-only lane: retain original bytes and alpha; ordinary photo formats stay PNG/JPEG. */
 fun copyPickedSticker(uri:Uri,account:AccountRow,stamp:RequestStamp,temporary:Boolean=false):LocalOriginal {
  scope(account,stamp)
  require(account.accountKey=="admin"||temporary&&account.accountKey in setOf("peng","ping"))
  require(uri.scheme=="content"&&!uri.authority.isNullOrBlank())
  val mime=context.contentResolver.getType(uri);require(mime in stickerImageMimeTypes){"UNSUPPORTED_STICKER_MIME"}
  val source=checkNotNull(context.contentResolver.openInputStream(uri))
  return copySticker(source,checkNotNull(mime),account,stamp,checkNotNull(uri.authority),if(temporary)"cache" else "drafts")
 }
 fun copyStickerOriginal(input:InputStream,mime:String,account:AccountRow,stamp:RequestStamp,authority:String="application-stream"):LocalOriginal {
  scope(account,stamp);require(account.accountKey=="admin"&&mime in stickerImageMimeTypes)
  return copySticker(input,mime,account,stamp,authority,"drafts")
 }
 private fun copySticker(input:InputStream,mime:String,account:AccountRow,stamp:RequestStamp,authority:String,bucket:String):LocalOriginal {
  val raw=input.use{source->val out=java.io.ByteArrayOutputStream();val b=ByteArray(8192);while(true){scope(account,stamp);val n=source.read(b);if(n<0)break;check(out.size()+n<=12582912){"STICKER_TOO_LARGE"};out.write(b,0,n)};out.toByteArray()}
  try{StickerImageRules.validate(raw,mime);scope(account,stamp);return copyProtected(raw.inputStream(),mime,account,stamp,null,authority,bucket,true,{})}finally{raw.fill(0)}
 }
 fun openLocalReview(account:AccountRow,local:LocalOriginal,stamp:RequestStamp):OriginalRead {require(local.bucket=="drafts"){"LOCAL_DRAFT_REVIEW_ONLY"};return openObject(account,local,stamp,true)}
 fun openVerified(account:AccountRow,local:LocalOriginal,stamp:RequestStamp):OriginalRead=openObject(account,local,stamp,false)
 private fun openObject(account:AccountRow,local:LocalOriginal,stamp:RequestStamp,review:Boolean):OriginalRead {
  scope(account,stamp);role(account.accountKey);check(local.accountKey==account.accountKey&&(review||local.datasetEpoch==stamp.datasetEpoch)){"ORIGINAL_ACCOUNT_MISMATCH"};require(validId(local.bucket,local.localId))
  val expected=File(root,"${local.bucket}/${account.accountKey}/${local.localId}/original.enc");check(expected.canonicalPath==local.cipherFile.canonicalPath&&!Files.isSymbolicLink(expected.toPath())){"ORIGINAL_PATH_MISMATCH"};check(expected.length()==local.cipherBytes&&expected.length() in 30..16777245&&hash(expected)==local.cipherSha256){"CIPHER_IDENTITY_MISMATCH"}
  val dir=objectDirectory(directory(File(root,"reads/${account.accountKey}/${stamp.scopeNonce}")),UUID.randomUUID().toString());val part=File(dir,"read.part");val final=File(dir,"authenticated.plain");val h=digest();var count=0L
  try{DataInputStream(expected.inputStream()).use{source->val header=ByteArray(13);source.readFully(header);check(header[0]==1.toByte());val cipher=protection.binaryDecryptor(account.accountKey,account.wrappedKey,aad(local.localId,local.datasetEpoch,local.mime,local.bucket),header.copyOfRange(1,13))
   FileChannel.open(part.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE).use{out->fun consume(p:ByteArray?){if(p==null)return;count+=p.size;check(count<=16777216){"PLAINTEXT_LIMIT"};h.update(p);write(out,p)};val b=ByteArray(8192);while(true){scope(account,stamp);val n=source.read(b);if(n<0)break;consume(cipher.update(b,0,n))};consume(cipher.doFinal());check(count==local.bytes&&hex(h.digest())==local.sha256){"ORIGINAL_CONTENT_IDENTITY_MISMATCH"};out.force(true)}
  };return synchronized(publicationGuard){scope(account,stamp);publish(part,final);handles.add(final);OriginalRead(final){f->if(f.exists()&&!f.delete())throw IOException("READ_CLEANUP_FAILED");handles.remove(f);f.parentFile?.delete()}}
  }catch(error:Throwable){part.delete();final.delete();dir.delete();throw error}
 }
 fun clearCache(accountKey:String){role(accountKey);val dir=File(root,"cache/$accountKey");if(!dir.exists())return;check(!Files.isSymbolicLink(dir.toPath()));for(f in dir.walkBottomUp()){check(!Files.isSymbolicLink(f.toPath()));check(f.delete()){"CACHE_CLEANUP_FAILED"}}}
 fun closeReadHandles()=synchronized(publicationGuard){for(f in synchronized(handles){handles.toList()}){if(f.exists()&&!f.delete())throw IOException("READ_CLEANUP_FAILED");handles.remove(f);f.parentFile?.delete()}}
 fun encode(local:LocalOriginal):org.json.JSONObject=org.json.JSONObject().put("localId",local.localId).put("assetId",local.assetId).put("accountKey",local.accountKey).put("datasetEpoch",local.datasetEpoch).put("sha256",local.sha256).put("bytes",local.bytes).put("mime",local.mime).put("cipherSha256",local.cipherSha256).put("cipherBytes",local.cipherBytes).put("sourceVerified",local.sourceVerified).put("authority",local.authority).put("bucket",local.bucket)
 fun decode(j:org.json.JSONObject):LocalOriginal {val local=decodeProtected(j);require(local.bucket in listOf("drafts","cache"));return local}
 private fun decodeProtected(j:org.json.JSONObject):LocalOriginal {val bucket=j.getString("bucket");val key=j.getString("accountKey");val id=j.getString("localId");role(key);require(validId(bucket,id));return LocalOriginal(id,j.getString("assetId"),key,j.getString("datasetEpoch"),j.getString("sha256"),j.getLong("bytes"),j.getString("mime"),j.getString("cipherSha256"),j.getLong("cipherBytes"),File(root,"$bucket/$key/$id/original.enc"),j.getBoolean("sourceVerified"),j.getString("authority"),bucket)}
 fun discardCache(local:LocalOriginal){require(local.bucket=="cache");val f=File(root,"cache/${local.accountKey}/${local.localId}/original.enc");check(f.canonicalPath==local.cipherFile.canonicalPath&&!Files.isSymbolicLink(f.toPath()));if(f.exists())check(f.delete());f.parentFile?.delete()}
 internal fun discardUnpublished(local:LocalOriginal){require(local.bucket=="drafts");check(createdHere.remove(local.localId)){"NEW_COPY_RECEIPT_REQUIRED"};val f=File(root,"drafts/${local.accountKey}/${local.localId}/original.enc");check(f.canonicalPath==local.cipherFile.canonicalPath&&!Files.isSymbolicLink(f.toPath()));check(f.length()==local.cipherBytes&&hash(f)==local.cipherSha256){"NEW_COPY_IDENTITY_CHANGED"};check(f.delete()&&f.parentFile!!.delete()){"NEW_COPY_CLEANUP_FAILED"}}
 fun cleanupAfterProcessStart(){
  val reads=File(root,"reads");if(reads.exists())for(f in reads.walkBottomUp()){check(!Files.isSymbolicLink(f.toPath()));check(f.delete())}
  for(bucket in listOf("drafts","cache")){val dir=File(root,bucket);if(dir.exists())for(f in dir.walkBottomUp()){check(!Files.isSymbolicLink(f.toPath()));if(f.isFile&&f.name=="content.part"){check(f.delete());f.parentFile?.delete()}}}
 }
}
