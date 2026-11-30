package cn.heartdiary.m1.lab

import org.json.JSONObject

internal object BuildConfig { const val DEBUG=true; const val API_BASE="http://127.0.0.1:47831" }
data class RequestStamp(val accountKey:String="peng",val deviceId:String="test-device",val datasetEpoch:String="test-epoch",val scopeNonce:String="test-scope")
internal data class CapturedResponse(val stamp:RequestStamp,val status:Int,val body:JSONObject)
