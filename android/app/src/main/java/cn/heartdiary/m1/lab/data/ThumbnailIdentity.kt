package cn.heartdiary.m1.lab.data

data class ThumbnailIdentity(val account:String,val epoch:String,val device:String,val page:String,val entryId:String,val revision:Long,val attachmentId:String,val assetId:String,val sortOrder:Int)
internal fun canPublishThumbnail(captured:ThumbnailIdentity,current:ThumbnailIdentity?,attempt:Int,currentAttempt:Int):Boolean = captured==current&&attempt==currentAttempt
