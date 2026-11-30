package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.ReadingEngine

internal interface PageRequests {
 val api:HostApi
 suspend fun pageSession(scope:RequestScope):ReadingEngine.Session
 suspend fun applyUnauthorized(response:CapturedResponse,notice:String?=null,current:()->Boolean={true}):Boolean
}

internal interface DisposableReadCache {
 suspend fun readDisposableCache(scope:RequestScope,key:String):String?
 suspend fun writeDisposableCache(scope:RequestScope,key:String,value:String,keep:Int,active:()->Boolean):List<String>
 suspend fun removeDisposableCache(scope:RequestScope,key:String,active:()->Boolean):String?
 suspend fun dropAlbumCacheFamily(scope:RequestScope,prefix:String,active:()->Boolean)
}
