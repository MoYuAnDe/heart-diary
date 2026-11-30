package cn.heartdiary.m1.lab
import org.json.JSONObject
data class RequestStamp(val accountKey:String="peng",val entityId:String?=null,val draftRevision:Long?=null,val requestId:String?=null,val mediaGeneration:String?=null)
data class CapturedResponse(val scope:RequestStamp,val status:Int,val body:JSONObject)
