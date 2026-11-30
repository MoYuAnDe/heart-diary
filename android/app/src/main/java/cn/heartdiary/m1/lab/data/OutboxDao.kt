package cn.heartdiary.m1.lab.data
import androidx.room.*
@Dao interface OutboxDao {
 @Query("SELECT * FROM outbox WHERE accountKey=:account AND operationId=:id") suspend fun get(account:String,id:String):OutboxRow?
 @Query("SELECT * FROM outbox WHERE accountKey=:account AND draftId=:id AND state='PENDING' LIMIT 1") suspend fun pending(account:String,id:String):OutboxRow?
 @Query("SELECT * FROM outbox WHERE accountKey=:account AND state IN ('PENDING','REVIEW_REQUIRED','CONFLICT','CATALOG_REJECTED','AUTH_REQUIRED','LOCAL_REVIEW','REJECTED') ORDER BY rowid") suspend fun allPending(account:String):List<OutboxRow>
 @Query("SELECT * FROM outbox WHERE accountKey=:account AND draftId=:id AND state IN ('CONFLICT','CATALOG_REJECTED','REVIEW_REQUIRED','REJECTED') ORDER BY rowid DESC LIMIT 1") suspend fun needsReview(account:String,id:String):OutboxRow?
 @Query("SELECT * FROM outbox WHERE accountKey=:account AND draftId=:id AND state IN ('PENDING','CONFLICT','CATALOG_REJECTED','AUTH_REQUIRED','LOCAL_REVIEW','REVIEW_REQUIRED','REJECTED') ORDER BY rowid DESC LIMIT 1") suspend fun unresolved(account:String,id:String):OutboxRow?
 @Query("UPDATE outbox SET state=:state WHERE accountKey=:account AND operationId=:id AND state='PENDING'") suspend fun pause(account:String,id:String,state:String)
 @Query("UPDATE outbox SET state='PENDING' WHERE accountKey=:account AND operationId=:id AND state IN ('AUTH_REQUIRED','LOCAL_REVIEW')") suspend fun explicitRetry(account:String,id:String)
 @Query("UPDATE outbox SET state='RESOLVED' WHERE accountKey=:account AND draftId=:id AND state='CONFLICT'") suspend fun resolveConflict(account:String,id:String)
 @Query("UPDATE outbox SET state='RESOLVED' WHERE accountKey=:account AND operationId=:id AND state='CATALOG_REJECTED'") suspend fun resolveCatalogRejection(account:String,id:String):Int
 @Query("SELECT * FROM outbox WHERE accountKey=:account AND draftId=:id AND contractVersion=1 AND state IN ('PENDING','REVIEW_REQUIRED') LIMIT 1") suspend fun unresolvedLegacy(account:String,id:String):OutboxRow?
 @Query("SELECT * FROM outbox WHERE accountKey=:account AND draftId=:id AND submitRevision=:revision") suspend fun forRevision(account:String,id:String,revision:Long):OutboxRow?
 @Query("SELECT max(submitRevision) FROM outbox WHERE accountKey=:account AND draftId=:id AND state='ACK'") suspend fun ackRevision(account:String,id:String):Long?
 @Insert suspend fun insert(row:OutboxRow)
 @Query("UPDATE outbox SET state='SUPERSEDED' WHERE accountKey=:account AND draftId=:id AND deviceId=:device AND datasetEpoch=:epoch AND contractVersion=2 AND state IN ('PENDING','AUTH_REQUIRED','LOCAL_REVIEW')") suspend fun supersede(account:String,id:String,device:String,epoch:String)
 @Query("UPDATE outbox SET state='REVIEW_REQUIRED' WHERE accountKey=:account AND operationId=:id AND contractVersion=1 AND state='PENDING'") suspend fun reviewLegacy(account:String,id:String)
 @Query("UPDATE outbox SET state='ACK',ackRemoteRevision=:revision WHERE accountKey=:account AND operationId=:id") suspend fun ack(account:String,id:String,revision:Long)
}
