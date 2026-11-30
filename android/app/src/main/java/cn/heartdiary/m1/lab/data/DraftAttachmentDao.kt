package cn.heartdiary.m1.lab.data
import androidx.room.*
@Dao interface DraftAttachmentDao {
 @Query("SELECT * FROM draft_attachments WHERE accountKey=:account AND draftId=:draft AND sortOrder IS NOT NULL ORDER BY sortOrder") suspend fun ordered(account:String,draft:String):List<DraftAttachmentRow>
 @Query("SELECT * FROM draft_attachments WHERE accountKey=:account AND draftId=:draft AND attachmentId=:id") suspend fun get(account:String,draft:String,id:String):DraftAttachmentRow?
 @Insert suspend fun insert(row:DraftAttachmentRow)
 @Upsert suspend fun upsertFromPrivateSync(row:DraftAttachmentRow)
 @Query("UPDATE draft_attachments SET metadataCipher=:cipher WHERE accountKey=:account AND draftId=:draft AND attachmentId=:id AND assetId=:asset") suspend fun metadata(account:String,draft:String,id:String,asset:String,cipher:String):Int
 @Query("UPDATE draft_attachments SET sortOrder=NULL WHERE accountKey=:account AND draftId=:draft") suspend fun unposition(account:String,draft:String)
 @Query("UPDATE draft_attachments SET sortOrder=:position WHERE accountKey=:account AND draftId=:draft AND attachmentId=:id") suspend fun position(account:String,draft:String,id:String,position:Int):Int
}
