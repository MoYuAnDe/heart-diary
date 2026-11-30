package cn.heartdiary.m1.lab.data

import android.content.Context
import androidx.room.*
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName="accounts")
data class AccountRow(@PrimaryKey val accountKey:String,val wrappedKey:String,val deviceId:String,val credentialCipher:String,val tokenCipher:String,val sessionGeneration:Long,val datasetEpoch:String,val authGeneration:String,val authorized:Boolean)
@Entity(tableName="active_scope")
data class ScopeRow(@PrimaryKey val singleton:Int=1,val accountKey:String?,val nonce:String)
@Entity(tableName="drafts",primaryKeys=["accountKey","draftId"])
data class DraftRow(val accountKey:String,val draftId:String,val contentCipher:String,val localRevision:Long,val remoteRevision:Long?,val createdAt:Long,val lastAckRevision:Long?=null,val sourceDeviceId:String?=null,val sourceEpoch:String?=null,@ColumnInfo(defaultValue="0") val photoSetManaged:Boolean=false,@ColumnInfo(defaultValue="0") val localOrderRevision:Long=0,@ColumnInfo(defaultValue="0") val remoteOrderRevision:Long=0)
@Entity(tableName="outbox",indices=[Index(value=["accountKey","draftId"]),Index(value=["accountKey","draftId","submitRevision"],unique=true)])
data class OutboxRow(@PrimaryKey val operationId:String,val accountKey:String,val draftId:String,val deviceId:String,val datasetEpoch:String,val expectedRevision:Long?,val submitRevision:Long,val snapshotCipher:String,val state:String="PENDING",val ackRemoteRevision:Long?=null,@ColumnInfo(defaultValue="1") val contractVersion:Int=1)
@Entity(tableName="draft_attachments",foreignKeys=[ForeignKey(entity=DraftRow::class,parentColumns=["accountKey","draftId"],childColumns=["accountKey","draftId"],onDelete=ForeignKey.RESTRICT)],indices=[Index(value=["accountKey","draftId"]),Index(value=["accountKey","draftId","sortOrder"],unique=true)])
data class DraftAttachmentRow(@PrimaryKey val attachmentId:String,val accountKey:String,val draftId:String,val assetId:String,val sortOrder:Int?,val metadataCipher:String,val createdAt:Long)
@Entity(tableName="remote_cache",primaryKeys=["accountKey","entryId"])
data class CacheRow(val accountKey:String,val entryId:String,val revision:Long,val contentCipher:String)

@Dao interface SessionDao {
 @Query("SELECT * FROM accounts WHERE accountKey=:key") suspend fun account(key:String):AccountRow?
 @Upsert suspend fun put(row:AccountRow)
 @Query("UPDATE accounts SET authorized=0 WHERE accountKey=:key") suspend fun lock(key:String)
 @Query("SELECT * FROM active_scope WHERE singleton=1") suspend fun scope():ScopeRow?
 @Upsert suspend fun scope(row:ScopeRow)
}
@Database(entities=[AccountRow::class,ScopeRow::class,DraftRow::class,OutboxRow::class,CacheRow::class,DraftAttachmentRow::class],version=3,exportSchema=true)
abstract class LabDatabase:RoomDatabase(){
 abstract fun sessions():SessionDao
 abstract fun drafts():DraftDao
 abstract fun outbox():OutboxDao
 abstract fun attachments():DraftAttachmentDao
 companion object {
  fun open(context:Context,name:String="heart-diary-lab.db"):LabDatabase {
   require(name.matches(Regex("[a-zA-Z0-9-]+\\.db")))
   return Room.databaseBuilder(context.applicationContext,LabDatabase::class.java,name)
   .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
   .addMigrations(Migrations.ONE_TO_TWO,Migrations.TWO_TO_THREE)
   .addCallback(object:Callback(){override fun onCreate(db:SupportSQLiteDatabase){
    db.execSQL(Migrations.IMMUTABLE_SNAPSHOT_V3);db.execSQL(Migrations.IMMUTABLE_ATTACHMENT)
   }}).build()
  }
 }
}
