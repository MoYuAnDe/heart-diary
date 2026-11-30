package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.OutboxView
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.sync.LabApi
import org.json.JSONArray
import org.json.JSONObject

internal interface PageRequests {
 val api:LabApi
 suspend fun pageSession(stamp:RequestStamp):MediaSession
 suspend fun applyUnauthorized(response:CapturedResponse,notice:String?=null,current:()->Boolean={true}):Boolean
}

internal interface PageDraftStorage {
 suspend fun readPageCache(stamp:RequestStamp,key:String):String?
 suspend fun writePageCache(stamp:RequestStamp,key:String,value:String,immutable:Boolean=false,current:()->Boolean={true},accept:(()->Boolean)?=null):Boolean
 suspend fun pageDraftDeletion(stamp:RequestStamp,key:String,id:String,shape:String="MAP",current:()->Boolean):LocalDraftDeletion
 suspend fun deletePageDraft(stamp:RequestStamp,key:String,id:String,shape:String="MAP",current:()->Boolean):Boolean
 suspend fun preparePrivateFormSubmission(stamp:RequestStamp,key:String,slot:String):PrivateDraftSubmission?
}

internal interface PageData:PageRequests,PageDraftStorage

internal interface DisposableReadCache {
 suspend fun readDisposableCache(stamp:RequestStamp,key:String):String?
 suspend fun writeDisposableCache(stamp:RequestStamp,key:String,value:String,keep:Int,current:()->Boolean):List<String>
 suspend fun removeDisposableCache(stamp:RequestStamp,key:String,current:()->Boolean):String?
 suspend fun dropAlbumCacheFamily(stamp:RequestStamp,prefix:String,current:()->Boolean)
}

/** Catalog snapshots do not share the business read cache's row quota. */
internal interface ReferenceCatalogStorage {
 suspend fun readCatalogSnapshot(stamp:RequestStamp,key:String):String?
 suspend fun writeCatalogSnapshot(stamp:RequestStamp,key:String,value:String?)
}

internal interface DraftBoxData:PageDraftStorage {
 suspend fun pageContinueDrafts(stamp:RequestStamp):List<JSONObject>
 suspend fun pageDrafts(stamp:RequestStamp):List<JSONObject>
 suspend fun pageOperations(stamp:RequestStamp):List<OutboxView>
}

internal interface FavoriteData:PageData {
 fun favoriteBodyHash(fields:JSONObject,photos:JSONArray):String
 suspend fun acknowledgeFavorite(stamp:RequestStamp,id:String,expected:Long,expectedOrder:Long,bodyHash:String?,favorite:Boolean,revision:Long,order:Long)
}

internal interface SecurityData:PageRequests {
 suspend fun currentDeviceInstallation(capturedNonce:String):String?
 suspend fun noteSecurityRequest(stamp:RequestStamp,targetRole:String,password:Boolean)
 suspend fun resolveSecurityRequest(stamp:RequestStamp)
}
