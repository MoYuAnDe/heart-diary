package cn.heartdiary.m1.lab.sync

import org.json.JSONObject

class ApiReply(val status:Int,val body:JSONObject,val etag:String?=null)
