package cn.heartdiary.m1.lab.sync

import cn.heartdiary.m1.lab.data.PrivateDraftSubmission
import org.json.JSONObject

internal class ApiReply(val status:Int,val body:JSONObject,val etag:String?=null)
internal data class HostRequest(val method:String,val path:String,val body:String?)
internal class HostApi {
 val calls=mutableListOf<HostRequest>()
 var handler:suspend(HostRequest)->ApiReply={ApiReply(404,JSONObject().put("code","NOT_FOUND"))}
 suspend fun call(method:String,path:String,token:String,body:String?=null,ifNoneMatch:String?=null,draftSubmission:PrivateDraftSubmission?=null,current:(()->Boolean)?=null):ApiReply {
  check(current?.invoke()!=false)
  val request=HostRequest(method,path,body);calls+=request;return handler(request)
 }
}
