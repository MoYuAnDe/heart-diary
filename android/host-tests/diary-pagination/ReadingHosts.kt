package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.HostApi
import cn.heartdiary.m1.lab.data.PageRequests
import cn.heartdiary.m1.lab.data.DisposableReadCache
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.RequestScope
import org.json.JSONObject

internal object BuildConfig { const val API_BASE="http://127.0.0.1:47831" }
internal data class CapturedResponse(val stamp:RequestScope,val status:Int,val body:JSONObject)
internal class ReadingEngine(override val api:HostApi):PageRequests,DisposableReadCache{
    private val disk=mutableMapOf<String,String>()
    override suspend fun pageSession(scope:RequestScope)=Session("synthetic-token")
    data class Session(val token:String)
    override suspend fun readDisposableCache(scope:RequestScope,key:String)=disk[scope.accountKey+"|"+key]
    override suspend fun writeDisposableCache(scope:RequestScope,key:String,value:String,keep:Int,active:()->Boolean):List<String>{
        check(active());disk[scope.accountKey+"|"+key]=value;return emptyList()
    }
    override suspend fun removeDisposableCache(scope:RequestScope,key:String,active:()->Boolean):String?=
        if(active())disk.remove(scope.accountKey+"|"+key)else null
    override suspend fun dropAlbumCacheFamily(scope:RequestScope,prefix:String,active:()->Boolean){}
    override suspend fun applyUnauthorized(response:CapturedResponse,notice:String?,current:()->Boolean)=false
}
