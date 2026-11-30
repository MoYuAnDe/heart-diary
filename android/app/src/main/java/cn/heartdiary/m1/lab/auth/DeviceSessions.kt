package cn.heartdiary.m1.lab.auth

import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.sync.LabApi
import org.json.JSONObject

internal interface DeviceSessions {
 val api:LabApi
 val accountKey:String?
 val stamp:RequestStamp?
 suspend fun captureDeviceAuthNonce():String
 suspend fun currentDeviceInstallation(capturedNonce:String):String?
 suspend fun currentDeviceToken(capturedNonce:String,installationId:String):String?
 suspend fun acceptDeviceSession(capturedNonce:String,installationId:String,body:JSONObject):Boolean
 suspend fun renewDeviceSession(expected:RequestStamp,installationId:String,body:JSONObject):Boolean
 suspend fun rejectDeviceSession(expected:RequestStamp):Boolean
 suspend fun lockDeviceSession(capturedNonce:String,installationId:String,includeLegacy:Boolean=false):Boolean
}
