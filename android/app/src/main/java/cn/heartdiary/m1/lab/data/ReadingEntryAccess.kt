package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal data class ReadingEntryVersion(val id:String,val revision:Long,val orderRevision:Long,val owner:String)
internal fun readingEntryVersion(row:JSONObject)=ReadingEntryVersion(
 row.getString("id"),row.getLong("revision"),row.getLong("orderRevision"),
 row.optString("owner_role").takeIf{it.isNotBlank()&&it!="null"}?:row.optString("authorRole")
).also{check(it.id.isNotBlank()&&it.revision>0&&it.orderRevision>=0&&it.owner in listOf("peng","ping","admin")){"READING_ENTRY_VERSION_REQUIRED"}}
internal fun sameReadingEntry(shown:JSONObject,current:JSONObject)=runCatching{readingEntryVersion(shown)==readingEntryVersion(current)}.getOrDefault(false)
internal fun readingEntryAuthor(role:String,row:JSONObject)=role in listOf("peng","ping")&&runCatching{readingEntryVersion(row).owner==role}.getOrDefault(false)
internal data class ReadingPhoto(val attachmentId:String,val assetId:String)
internal data class ReadingPhotoSet(val photos:List<ReadingPhoto>,val selectedIndex:Int)
internal fun readingPhotoSet(full:JSONObject,attachmentId:String):ReadingPhotoSet {
 check(full.optInt("apiVersion")==2&&full.has("text")&&full.has("why")){"FULL_READING_ENTRY_REQUIRED"}
 readingEntryVersion(full)
 val items=checkNotNull(full.optJSONArray("photos")){"FULL_READING_PHOTOS_REQUIRED"}
 check(items.length() in 1..9){"READING_PHOTO_COUNT_INVALID"}
 val photos=(0 until items.length()).map{index->val item=items.getJSONObject(index)
  check(item.getInt("sortOrder")==index){"READING_PHOTO_ORDER_CHANGED"}
  ReadingPhoto(checkedEntryId(item.getString("attachmentId")),checkedEntryId(item.getString("assetId"))).also{check(it.attachmentId!=it.assetId)}
 }
 check(photos.map{it.attachmentId}.distinct().size==photos.size&&photos.map{it.assetId}.distinct().size==photos.size){"READING_PHOTO_IDENTITY_INVALID"}
 val selected=photos.indexOfFirst{it.attachmentId==attachmentId};check(selected>=0){"READING_PHOTO_NOT_IN_ENTRY"}
 return ReadingPhotoSet(photos,selected)
}
internal fun readingPhotoRows(count:Int):List<IntRange> {
 require(count in 0..9)
 if(count==0)return emptyList()
 val columns=if(count<3)count else 3
 return (0 until count step columns).map{it until minOf(it+columns,count)}
}

/** A list preview is never a mutation body. Re-read its exact full version first. */
internal class ReadingEntryAccess(
 private val page:PageAccess,private val visible:(PageStamp,String)->JSONObject?,
 private val request:suspend(PageStamp,String)->ApiReply,private val validate:(JSONObject,String)->Unit,
) {
 private val fullBodies=linkedMapOf<Pair<PageStamp,ReadingEntryVersion>,JSONObject>()
 private val displayReads=Mutex()
 val denied=MutableStateFlow<Set<Pair<PageStamp,String>>>(emptySet())
 fun clear(){fullBodies.clear();denied.value=emptySet()}
 fun unavailable(p:PageStamp,shown:JSONObject)=(p to shown.optString("id")) in denied.value
 fun current(p:PageStamp,shown:JSONObject):Boolean=page.current(p)&&page.value.screen in listOf(Screen.HOME,Screen.STORIES)&&
  page.value.phase=="READY"&&visible(p,shown.optString("id"))?.let{sameReadingEntry(shown,it)}==true
 suspend fun display(p:PageStamp,shown:JSONObject,refresh:Boolean=false):JSONObject=displayReads.withLock {
  check(current(p,shown)){"STALE_READING_ENTRY"}
  val key=p to readingEntryVersion(shown)
  if(!refresh&&!unavailable(p,shown))fullBodies.remove(key)?.let{fullBodies[key]=it;return@withLock JSONObject(it.toString())}
  read(p,shown)
 }
 suspend fun read(p:PageStamp,shown:JSONObject,authorOnly:Boolean=false):JSONObject {
  check(current(p,shown)){"STALE_READING_ENTRY"}
  val version=readingEntryVersion(shown)
  check(!authorOnly||readingEntryAuthor(p.scope.accountKey,shown)){"ENTRY_AUTHOR_REQUIRED"}
  val reply=request(p,"/api/v2/entries/${checkedEntryId(version.id)}")
  check(current(p,shown)){"STALE_READING_ENTRY"}
  if(reply.status in missingPrivateRead){fullBodies.remove(p to version);denied.value=denied.value+(p to version.id)}
  check(reply.status==200){"READING_ENTRY_UNCONFIRMED_${reply.status}"}
  val full=JSONObject(reply.body.toString())
  validate(full,version.id)
  check(full.optInt("apiVersion")==2&&full.has("text")&&full.has("why")&&full.optJSONArray("photos")!=null){"FULL_READING_ENTRY_REQUIRED"}
  check(sameReadingEntry(shown,full)){"READING_ENTRY_CHANGED"}
  check(!authorOnly||readingEntryAuthor(p.scope.accountKey,full)){"ENTRY_AUTHOR_REQUIRED"}
  denied.value=denied.value-(p to version.id)
  val key=p to version;fullBodies.remove(key);fullBodies[key]=JSONObject(full.toString())
  while(fullBodies.size>24)fullBodies.remove(fullBodies.keys.first())
  return full
 }
 suspend fun validatePhotos(p:PageStamp,shown:JSONObject,binding:String):Boolean {
  if(!current(p,shown)||unavailable(p,shown))return false
  return try{entryBinding(read(p,shown))==binding}
  catch(cancelled:CancellationException){throw cancelled}
  catch(error:IllegalStateException){
   if(error.message in listOf("STALE_READING_ENTRY","READING_ENTRY_CHANGED")||missingPrivateRead.any{error.message=="READING_ENTRY_UNCONFIRMED_$it"})false else throw error
  }
 }
}
