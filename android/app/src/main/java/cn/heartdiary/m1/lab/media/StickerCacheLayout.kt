package cn.heartdiary.m1.lab.media

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal const val STICKER_CACHE_BUCKET="sticker-cache"
internal val stickerCacheObjectId=Regex("[a-f0-9]{64}-[a-f0-9]{64}")
private val digest=Regex("[a-f0-9]{64}")
private val accountKeys=setOf("peng","ping","admin")

/** Operates on a dedicated disposable tree. Caller serializes filesystem mutations. */
internal class StickerCacheLayout(
 private val root:File,
 private val scopeBytes:Long=64L*1024*1024,
 private val rootBytes:Long=128L*1024*1024,
 private val scopeCount:Int=512,
){
 fun objectDir(account:String,owner:String,key:String):File{
  require(account in accountKeys&&digest.matches(owner)&&digest.matches(key))
  return File(File(root,account),"$owner-$key").also(::validate)
 }
 private fun validate(dir:File){
  require(dir.parentFile?.parentFile==root&&dir.parentFile?.name in accountKeys&&stickerCacheObjectId.matches(dir.name))
  for(path in listOf(root,dir.parentFile!!,dir))check(!Files.isSymbolicLink(path.toPath())){"STICKER_CACHE_PATH_LINK"}
 }
 private fun childDirs(parent:File,predicate:(String)->Boolean):List<File>{
  check(!Files.isSymbolicLink(parent.toPath())){"STICKER_CACHE_PATH_LINK"}
  if(!parent.exists())return emptyList()
  return checkNotNull(parent.listFiles()).filter{Files.exists(it.toPath(),NOFOLLOW_LINKS)}.onEach{
   check(predicate(it.name)&&Files.isDirectory(it.toPath(),NOFOLLOW_LINKS)){"UNEXPECTED_STICKER_CACHE_PATH"}
  }
 }
 private fun objects()=childDirs(root){it in accountKeys}.flatMap{childDirs(it,stickerCacheObjectId::matches)}
 private fun files(dir:File):List<File>{
  validate(dir)
  if(!dir.exists())return emptyList()
  return checkNotNull(dir.listFiles()).toList().onEach{
   check(it.name in setOf("meta.enc","meta.part","original.enc","content.part")&&Files.isRegularFile(it.toPath(),NOFOLLOW_LINKS)){"UNEXPECTED_STICKER_CACHE_FILE"}
  }
 }
 fun remove(dir:File){
  files(dir).forEach{Files.delete(it.toPath())};Files.deleteIfExists(dir.toPath())
 }
 fun complete(dir:File):Boolean {
  val names=files(dir).map{it.name}.toSet()
  return names==setOf("meta.enc","original.enc")
 }
 fun reconcile(account:String,owner:String,protected:Set<File>,reserved:Map<File,Long> = emptyMap()){
  require(account in accountKeys&&digest.matches(owner))
  for(dir in objects())if(dir !in protected&&(!complete(dir)||dir.parentFile?.name==account&&dir.name.substringBefore('-')!=owner))remove(dir)
  makeRoom(null,0,reserved,protected)
 }
 fun startup(){
  objects().filterNot(::complete).forEach(::remove)
  makeRoom(null,0,emptyMap(),emptySet())
 }
 fun removeOwner(account:String,owner:String,protected:Set<File>){
  require(account in accountKeys&&digest.matches(owner))
  objects().filter{it.parentFile?.name==account&&it.name.substringBefore('-')==owner&&it !in protected}.forEach(::remove)
 }
 fun makeRoom(target:File?,bytes:Long,reserved:Map<File,Long>,protected:Set<File>){
  val sizes=objects().filterNot(reserved::containsKey).associateWith{dir->files(dir).sumOf(File::length)}.toMutableMap()
  sizes.putAll(reserved)
  if(target!=null){validate(target);sizes[target]=maxOf(sizes[target]?:0,bytes)}
  val pinned=protected+reserved.keys+listOfNotNull(target)
  fun scope(dir:File)=(dir.parentFile!!.name to dir.name.substringBefore('-'))
  fun evict(eligible:(File)->Boolean){
   val victim=sizes.keys.filter{it !in pinned&&eligible(it)}.minWithOrNull(compareBy<File>{it.lastModified()}.thenBy{it.name})
    ?:throw IOException("STICKER_CACHE_BUDGET_IN_USE")
   remove(victim);sizes.remove(victim)
  }
  for(owner in sizes.keys.map(::scope).toSet()){
   while(true){
    val members=sizes.filterKeys{scope(it)==owner}
    if(members.size<=scopeCount&&members.values.sum()<=scopeBytes)break
    evict{scope(it)==owner}
   }
  }
  while(sizes.values.sum()>rootBytes)evict{true}
 }
}
