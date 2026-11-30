package cn.heartdiary.m1.lab.data
import androidx.room.*
@Dao interface DraftDao {
 @Query("SELECT * FROM drafts WHERE accountKey=:account AND draftId=:id") suspend fun get(account:String,id:String):DraftRow?
 @Query("SELECT * FROM drafts WHERE accountKey=:account ORDER BY createdAt DESC,rowid DESC LIMIT 1") suspend fun latest(account:String):DraftRow?
 @Query("SELECT draftId FROM drafts WHERE accountKey=:account ORDER BY createdAt ASC,rowid ASC") suspend fun ids(account:String):List<String>
 @Insert suspend fun insert(row:DraftRow)
 @Update suspend fun updateFromPrivateSync(row:DraftRow):Int
 @Query("SELECT * FROM outbox WHERE accountKey=:account AND draftId=:id") suspend fun operations(account:String,id:String):List<OutboxRow>
 @Query("UPDATE outbox SET state='SUPERSEDED' WHERE accountKey=:account AND draftId=:id AND state NOT IN ('ACK','RESOLVED','SUPERSEDED')") suspend fun cancelLocalOperations(account:String,id:String)
 @Query("DELETE FROM draft_attachments WHERE accountKey=:account AND draftId=:id") suspend fun deleteLocalAttachments(account:String,id:String)
 @Query("DELETE FROM drafts WHERE accountKey=:account AND draftId=:id") suspend fun deleteLocal(account:String,id:String):Int
 @Query("UPDATE drafts SET contentCipher=:cipher,localRevision=:revision WHERE accountKey=:account AND draftId=:id AND localRevision<:revision") suspend fun persist(account:String,id:String,cipher:String,revision:Long):Int
 @Query("UPDATE drafts SET remoteRevision=max(coalesce(remoteRevision,0),:revision) WHERE accountKey=:account AND draftId=:id") suspend fun remoteRevision(account:String,id:String,revision:Long)
 @Query("UPDATE drafts SET lastAckRevision=max(coalesce(lastAckRevision,0),:revision) WHERE accountKey=:account AND draftId=:id") suspend fun acknowledge(account:String,id:String,revision:Long)
 @Query("UPDATE drafts SET lastAckRevision=0 WHERE accountKey=:account") suspend fun invalidateSavedClaims(account:String)
 @Query("UPDATE drafts SET remoteRevision=:revision,lastAckRevision=0 WHERE accountKey=:account AND draftId=:id AND coalesce(remoteRevision,0)<:revision") suspend fun remoteChange(account:String,id:String,revision:Long)
 @Upsert suspend fun cache(row:CacheRow)
 @Query("UPDATE drafts SET contentCipher=:cipher WHERE accountKey=:account AND draftId=:id AND localRevision=:revision") suspend fun metadata(account:String,id:String,cipher:String,revision:Long):Int
 @Query("UPDATE drafts SET photoSetManaged=1,localOrderRevision=:order WHERE accountKey=:account AND draftId=:id") suspend fun managePhotos(account:String,id:String,order:Long):Int
 @Query("UPDATE drafts SET remoteOrderRevision=max(remoteOrderRevision,:order) WHERE accountKey=:account AND draftId=:id") suspend fun remoteOrder(account:String,id:String,order:Long)
 @Query("SELECT * FROM remote_cache WHERE accountKey=:account AND entryId=:id") suspend fun cached(account:String,id:String):CacheRow?
 @Query("SELECT * FROM remote_cache WHERE accountKey=:account AND substr(entryId,1,length(:prefix))=:prefix") suspend fun mediaCaches(account:String,prefix:String):List<CacheRow>
 @Query("SELECT entryId FROM remote_cache WHERE accountKey=:account AND substr(entryId,1,length(:prefix))=:prefix") suspend fun cacheKeys(account:String,prefix:String):List<String>
 @Query("UPDATE remote_cache SET revision=:revision WHERE accountKey=:account AND entryId=:id") suspend fun touchCache(account:String,id:String,revision:Long)
 @Query("SELECT * FROM remote_cache WHERE accountKey=:account AND substr(entryId,1,length(:prefix))=:prefix ORDER BY revision DESC, entryId DESC LIMIT -1 OFFSET :keep") suspend fun expiredCaches(account:String,prefix:String,keep:Int):List<CacheRow>
 @Query("DELETE FROM remote_cache WHERE accountKey=:account AND substr(entryId,1,length(:prefix))=:prefix") suspend fun dropCacheFamily(account:String,prefix:String)
 @Query("DELETE FROM remote_cache WHERE accountKey=:account AND entryId=:id") suspend fun removeCache(account:String,id:String)
}
