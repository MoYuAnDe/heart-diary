package cn.heartdiary.m1.lab.sync
import org.json.JSONObject
data class ApiReply(val status:Int,val body:JSONObject,val etag:String?=null)
typealias LabApi=cn.heartdiary.m1.lab.HostApi
