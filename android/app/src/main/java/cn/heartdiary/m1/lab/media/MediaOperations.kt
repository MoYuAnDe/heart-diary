package cn.heartdiary.m1.lab.media

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.data.AccountRow

internal class AttachmentSession(val account:AccountRow,val token:String,val photo:PhotoDraft) {
 override fun toString()="AttachmentSession(protected)"
}

internal interface MediaOperations {
 val originals:OriginalStore
 fun isCurrentMedia(stamp:RequestStamp):Boolean
 fun isCurrentOperation(stamp:RequestStamp):Boolean
 fun operationOriginalStore(stamp:RequestStamp):OriginalStore
 suspend fun applyUnauthorized(response:CapturedResponse):Boolean
 suspend fun mediaSession(stamp:RequestStamp,assetId:String?=null):MediaSession
 suspend fun photo(stamp:RequestStamp):PhotoDraft?
 suspend fun firstAttachment(stamp:RequestStamp):String?
 suspend fun acceptPhoto(stamp:RequestStamp,local:LocalOriginal,selectionId:String?=null):Boolean
 suspend fun attachmentSession(stamp:RequestStamp,id:String,expected:LocalOriginal?=null):AttachmentSession
 suspend fun updateAttachmentUpload(stamp:RequestStamp,id:String,asset:String,uploadId:String,verified:Boolean):Boolean
 suspend fun updatePhoto(stamp:RequestStamp,assetId:String,uploadId:String,verified:Boolean):Boolean
 suspend fun cachedMedia(stamp:RequestStamp,assetId:String,variant:String,expectedHash:String?):LocalOriginal?
 suspend fun publishMedia(stamp:RequestStamp,local:LocalOriginal,variant:String):Boolean
 suspend fun mediaPublished(stamp:RequestStamp,local:LocalOriginal,variant:String):Boolean
}
