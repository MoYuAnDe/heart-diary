package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.sync.HostApi
import org.json.JSONObject
import org.json.JSONArray
import java.time.LocalDate

data class PageStamp(val scope:RequestStamp=RequestStamp(),val nonce:String="test-page")
internal enum class Screen { HOME,STORIES,OURS,COMMENTS,COMMENT_EDITOR,DETAIL }
internal data class HostPage(val screen:Screen=Screen.STORIES,val id:String?=null,val phase:String="READY",val entry:JSONObject?=null,val rows:List<JSONObject> = emptyList(),val panel:JSONObject?=null,val notice:String="",val busy:Boolean=false,val catalogs:JSONObject?=null,val catalogPhase:String="IDLE",val refreshFailed:Boolean=false)
internal class PageAccess(val current:(PageStamp)->Boolean,private val read:()->HostPage,private val write:(HostPage)->Unit) {
 var value:HostPage get()=read();set(value)=write(value)
 fun localDraftRemoved(p:PageStamp,id:String){}
}
internal object ReferenceReadRuntimeProbe { suspend fun reply(p:PageStamp,path:String,status:Int){} }
internal class PrivateDraftSubmission
internal data class HostSession(val token:String="test-token")
internal interface PageRequests {
 val api:HostApi
 suspend fun pageSession(stamp:RequestStamp):HostSession
 suspend fun applyUnauthorized(response:CapturedResponse,notice:String?=null,current:()->Boolean={true}):Boolean
}
internal interface PageDraftStorage {
 suspend fun readPageCache(stamp:RequestStamp,key:String):String?
 suspend fun writePageCache(stamp:RequestStamp,key:String,value:String,immutable:Boolean=false,current:()->Boolean={true},accept:(()->Boolean)?=null):Boolean
 suspend fun pageDraftDeletion(stamp:RequestStamp,key:String,id:String,current:()->Boolean):LocalDraftDeletion
 suspend fun deletePageDraft(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean):Boolean
 suspend fun preparePrivateFormSubmission(stamp:RequestStamp,key:String,id:String):PrivateDraftSubmission?
}
internal interface PageData:PageRequests,PageDraftStorage
internal interface FavoriteData:PageData {
 fun favoriteBodyHash(fields:JSONObject,photos:JSONArray):String
 suspend fun acknowledgeFavorite(stamp:RequestStamp,id:String,expected:Long,expectedOrder:Long,bodyHash:String?,favorite:Boolean,revision:Long,order:Long)
}
class PageCommand internal constructor(val stamp:PageStamp,val id:String,val method:String,val path:String,val envelope:String,val confirmation:String?=null)
internal class DiaryReadRepository {
 val invalidated=mutableListOf<String>()
 suspend fun changed(p:PageStamp,id:String,date:LocalDate?,previousDate:LocalDate?=null,removed:Boolean=false,favorite:Boolean?=null,revision:Long?=null,orderRevision:Long?=null){invalidated+=id}
}
internal fun checkedEntryId(id:String)=id.also{require(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")))}
internal fun entryBinding(j:JSONObject)=JSONObject().put("id",j.getString("id")).put("revision",j.getLong("revision")).put("photos",j.optJSONArray("photos")?:JSONArray()).toString()
internal interface DisposableReadCache {
 suspend fun readDisposableCache(stamp:RequestStamp,key:String):String?
 suspend fun writeDisposableCache(stamp:RequestStamp,key:String,value:String,keep:Int,current:()->Boolean):List<String>
 suspend fun removeDisposableCache(stamp:RequestStamp,key:String,current:()->Boolean):String?
 suspend fun dropAlbumCacheFamily(stamp:RequestStamp,prefix:String,current:()->Boolean)
}
internal class HostData(override val api:HostApi=HostApi()):FavoriteData,DisposableReadCache {
 val drafts=mutableMapOf<String,String>()
 private val snapshots=mutableMapOf<String,String>()
 var writeGate:(suspend()->Unit)?=null
 var writeFails=false
 val favoriteAcks=mutableListOf<String>()
 override fun favoriteBodyHash(fields:JSONObject,photos:JSONArray):String{check(fields.has("text")&&fields.has("why"));return cacheDigest(fields.toString())}
 override suspend fun acknowledgeFavorite(stamp:RequestStamp,id:String,expected:Long,expectedOrder:Long,bodyHash:String?,favorite:Boolean,revision:Long,order:Long){check(bodyHash?.length==64);favoriteAcks+=id}
 private fun key(p:RequestStamp,k:String)="${p.accountKey}|${p.datasetEpoch}|${p.deviceId}|$k"
 override suspend fun pageSession(stamp:RequestStamp)=HostSession()
 override suspend fun applyUnauthorized(response:CapturedResponse,notice:String?,current:()->Boolean)=false
 override suspend fun readPageCache(stamp:RequestStamp,key:String)=drafts[key(stamp,key)]
 override suspend fun writePageCache(stamp:RequestStamp,key:String,value:String,immutable:Boolean,current:()->Boolean,accept:(()->Boolean)?):Boolean {
  writeGate?.invoke();check(!writeFails){"Synthetic local write failure"};if(!current()||accept?.invoke()==false)return false
  drafts[key(stamp,key)]=value;return true
 }
 override suspend fun pageDraftDeletion(stamp:RequestStamp,key:String,id:String,current:()->Boolean)=localFormDeletion(readPageCache(stamp,key)?.let(::JSONObject)?.optJSONObject(id))
 override suspend fun deletePageDraft(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean):Boolean {
  val forms=readPageCache(stamp,key)?.let(::JSONObject)?:return false
  if(!current()||localFormDeletion(forms.optJSONObject(id)).status!="DELETABLE")return false
  forms.remove(id)
  drafts[key(stamp,key)]=forms.toString()
  return true
 }
 override suspend fun preparePrivateFormSubmission(stamp:RequestStamp,key:String,id:String)=PrivateDraftSubmission()
 override suspend fun readDisposableCache(stamp:RequestStamp,key:String)=snapshots[key(stamp,key)]
 override suspend fun writeDisposableCache(stamp:RequestStamp,key:String,value:String,keep:Int,current:()->Boolean):List<String> {if(current())snapshots[key(stamp,key)]=value;return emptyList()}
 override suspend fun removeDisposableCache(stamp:RequestStamp,key:String,current:()->Boolean)=if(current())snapshots.remove(key(stamp,key))else null
 override suspend fun dropAlbumCacheFamily(stamp:RequestStamp,prefix:String,current:()->Boolean){}
}
