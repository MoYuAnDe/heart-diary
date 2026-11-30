package cn.heartdiary.m1.lab.data
import cn.heartdiary.m1.lab.*
import org.json.JSONObject

internal val missingPrivateRead=setOf(401,403,404,409,410,412,426)
data class PageStamp(val scope:RequestStamp=RequestStamp())
class PageAccess(var active:Boolean=true){fun current(page:PageStamp)=active}
data class Session(val token:String="synthetic-token",val account:String="synthetic-account")
data class Reply(val status:Int,val body:JSONObject=JSONObject())
class Api(var read:suspend(String)->Reply){suspend fun call(method:String,path:String,token:String):Reply {check(method=="GET");return read(path)}}
class PageRequests(val api:Api){suspend fun pageSession(stamp:RequestStamp)=Session();suspend fun applyUnauthorized(response:CapturedResponse){}}
class PrivateReads(var read:suspend(String)->Reply){suspend fun get(page:PageStamp,path:String,current:()->Boolean):Reply{check(current());return read(path)};suspend fun snapshot(page:PageStamp,path:String):JSONObject?=null}
fun albumString(value:JSONObject,key:String)=(value.opt(key) as? String)?.takeIf{it.isNotBlank()}
fun albumPath(id:String)="/api/v2/album/$id"
