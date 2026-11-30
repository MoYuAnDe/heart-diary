package cn.heartdiary.m1.lab.data

import org.json.JSONObject

// Only synthetic storage/crypto IO is replaced. Both repositories are production sources.
data class AccountRow(val accountKey:String="peng",val wrappedKey:String="synthetic",val deviceId:String="device1",val datasetEpoch:String="epoch1")
data class DraftRow(val accountKey:String,val draftId:String,val contentCipher:String,val localRevision:Long=1,val remoteRevision:Long?=null,val photoSetManaged:Boolean=true,val localOrderRevision:Long=0,val remoteOrderRevision:Long=0,val createdAt:Long=0)
data class DraftAttachmentRow(val attachmentId:String,val accountKey:String,val draftId:String,val assetId:String,val sortOrder:Int?,val metadataCipher:String,val createdAt:Long)
class LabDatabase {
 val draftIo=DraftIo();val photoIo=PhotoIo()
 fun drafts()=draftIo
 fun attachments()=photoIo
 fun outbox()=OutboxIo()
}
class DraftIo {
 var row:DraftRow?=null
 suspend fun get(account:String,id:String)=row?.takeIf{it.accountKey==account&&it.draftId==id}
 suspend fun persist(account:String,id:String,cipher:String,revision:Long):Int {
  val old=get(account,id)?:return 0
  if(old.localRevision>=revision)return 0
  row=old.copy(contentCipher=cipher,localRevision=revision);return 1
 }
 suspend fun managePhotos(account:String,id:String,order:Long):Int {row=checkNotNull(get(account,id)).copy(photoSetManaged=true,localOrderRevision=order);return 1}
}
class PhotoIo {
 val rows=mutableListOf<DraftAttachmentRow>()
 var beforeOrdered:(suspend()->Unit)?=null
 suspend fun ordered(account:String,id:String):List<DraftAttachmentRow>{beforeOrdered?.invoke();return rows.filter{it.accountKey==account&&it.draftId==id&&it.sortOrder!=null}.sortedBy{it.sortOrder}}
 suspend fun insert(row:DraftAttachmentRow){rows.add(row)}
 suspend fun unposition(account:String,id:String){error("unused test IO")}
 suspend fun position(account:String,id:String,attachment:String,position:Int):Int=error("unused test IO")
}
class OutboxIo {suspend fun supersede(account:String,id:String,device:String,epoch:String){error("unused test IO")}}
