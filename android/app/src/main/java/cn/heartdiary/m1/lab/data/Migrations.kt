package cn.heartdiary.m1.lab.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object Migrations {
 @JvmField @Volatile internal var afterTwoToThree:(()->Unit)?=null
 internal const val IMMUTABLE_SNAPSHOT_V3="CREATE TRIGGER IF NOT EXISTS immutable_snapshot BEFORE UPDATE OF operationId,accountKey,draftId,deviceId,datasetEpoch,expectedRevision,submitRevision,snapshotCipher,contractVersion ON outbox BEGIN SELECT RAISE(ABORT,'IMMUTABLE_SNAPSHOT'); END"
 internal const val IMMUTABLE_ATTACHMENT="CREATE TRIGGER IF NOT EXISTS immutable_attachment BEFORE UPDATE OF attachmentId,accountKey,draftId,assetId ON draft_attachments BEGIN SELECT RAISE(ABORT,'IMMUTABLE_ATTACHMENT'); END"
 internal const val IMMUTABLE_SNAPSHOT="CREATE TRIGGER IF NOT EXISTS immutable_snapshot BEFORE UPDATE OF operationId,accountKey,draftId,deviceId,datasetEpoch,expectedRevision,submitRevision,snapshotCipher ON outbox BEGIN SELECT RAISE(ABORT,'IMMUTABLE_SNAPSHOT'); END"
 val ONE_TO_TWO=object:Migration(1,2){override fun migrate(db:SupportSQLiteDatabase){
  db.execSQL("ALTER TABLE drafts ADD COLUMN lastAckRevision INTEGER")
  db.execSQL("ALTER TABLE drafts ADD COLUMN sourceDeviceId TEXT")
  db.execSQL("ALTER TABLE drafts ADD COLUMN sourceEpoch TEXT")
  db.execSQL("UPDATE drafts SET sourceDeviceId=(SELECT deviceId FROM accounts WHERE accounts.accountKey=drafts.accountKey),sourceEpoch=(SELECT datasetEpoch FROM accounts WHERE accounts.accountKey=drafts.accountKey)")
  db.execSQL("UPDATE drafts SET lastAckRevision=(SELECT max(submitRevision) FROM outbox WHERE outbox.accountKey=drafts.accountKey AND outbox.draftId=drafts.draftId AND outbox.state='ACK')")
  db.execSQL(IMMUTABLE_SNAPSHOT)
 }}
 val TWO_TO_THREE=object:Migration(2,3){override fun migrate(db:SupportSQLiteDatabase){
  db.execSQL("ALTER TABLE drafts ADD COLUMN photoSetManaged INTEGER NOT NULL DEFAULT 0")
  db.execSQL("ALTER TABLE drafts ADD COLUMN localOrderRevision INTEGER NOT NULL DEFAULT 0")
  db.execSQL("ALTER TABLE drafts ADD COLUMN remoteOrderRevision INTEGER NOT NULL DEFAULT 0")
  db.execSQL("ALTER TABLE outbox ADD COLUMN contractVersion INTEGER NOT NULL DEFAULT 1")
  db.execSQL("CREATE TABLE IF NOT EXISTS draft_attachments (attachmentId TEXT NOT NULL, accountKey TEXT NOT NULL, draftId TEXT NOT NULL, assetId TEXT NOT NULL, sortOrder INTEGER, metadataCipher TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(attachmentId), FOREIGN KEY(accountKey,draftId) REFERENCES drafts(accountKey,draftId) ON UPDATE NO ACTION ON DELETE RESTRICT)")
  db.execSQL("CREATE INDEX IF NOT EXISTS index_draft_attachments_accountKey_draftId ON draft_attachments(accountKey,draftId)")
  db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_draft_attachments_accountKey_draftId_sortOrder ON draft_attachments(accountKey,draftId,sortOrder)")
  db.execSQL("DROP TRIGGER IF EXISTS immutable_snapshot");db.execSQL(IMMUTABLE_SNAPSHOT_V3);db.execSQL(IMMUTABLE_ATTACHMENT)
  afterTwoToThree?.invoke()
 }}
}
