package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.media.LocalOriginal
import cn.heartdiary.m1.lab.media.OriginalStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Adapts the existing diary tables. Local encryption paths and shared write envelopes stay local. */
internal class PrivateDiaryDraft(
    private val db: LabDatabase,
    private val drafts: DraftRepository,
    private val entries: EntryRepository,
    private val originals: OriginalStore,
) {
    private val identifier = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")

    fun lane(account: AccountRow, id: String, sharedRevision: Long?): String =
        if (sharedRevision == null) id
        else UUID.nameUUIDFromBytes("diary|${account.accountKey}|$id|$sharedRevision".toByteArray()).toString()

    suspend fun snapshot(account: AccountRow, row: DraftRow, legacy: Boolean): PrivateDraftEdit {
        val files = mutableListOf<LocalOriginal>()
        val photos = JSONArray()
        for (attachment in entries.active(account, row.draftId)) {
            val info = entries.metadata(account, attachment)
            val local = originals.decode(info.getJSONObject("local"))
            require(local.accountKey == account.accountKey && local.datasetEpoch == account.datasetEpoch)
            files += local
            val photo = JSONObject().put("id", info.optString("serverAttachmentId", attachment.attachmentId))
                .put("sha256", local.sha256).put("mime", local.mime)
            if (info.optBoolean("serverLinked")) photo.put("sharedAssetId", attachment.assetId)
            photos.put(photo)
        }
        val localContent = drafts.content(account, row)
        val document = JSONObject()
            .put("fields", entries.fields(localContent))
            .put("sharedRevision", row.remoteRevision ?: JSONObject.NULL)
            .put("sharedOrderRevision", row.remoteOrderRevision)
            .put("createdAt", row.createdAt)
            .put("photos", photos)
        localContent.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME)?.let { document.put(DIARY_DRAFT_INITIAL_DATE_TIME, it) }
        return PrivateDraftEdit("diary", lane(account, row.draftId, row.remoteRevision), row.draftId, document, files, legacy = legacy)
    }

    /** Each imported file has already been authenticated and re-encrypted using this phone's account key. */
    suspend fun install(account: AccountRow, id: String, current: DraftRow?, remote: PrivateDraftRemote): Long {
        val content = requireNotNull(remote.content)
        val sharedRevision = if (content.isNull("sharedRevision")) null else content.getLong("sharedRevision")
        require(id.matches(identifier) && remote.draftId == lane(account, id, sharedRevision))
        require(sharedRevision == null || sharedRevision > 0)
        val fields = entries.fields(content.getJSONObject("fields").also { require(it.has("date")) })
        content.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME)?.let { fields.put(DIARY_DRAFT_INITIAL_DATE_TIME, it) }
        val photos = content.getJSONArray("photos")
        require(photos.length() == remote.files.size && photos.length() <= 9)
        val photoIds = mutableSetOf<String>()
        val sharedAssets = mutableSetOf<String>()
        val resolved = remote.files.mapIndexed { position, file ->
            val photo = photos.getJSONObject(position)
            val wireId = photo.getString("id")
            require(wireId.matches(identifier) && photoIds.add(wireId))
            require(file.sha256 == photo.getString("sha256") && file.mime == photo.getString("mime"))
            require(file.accountKey == account.accountKey && file.datasetEpoch == account.datasetEpoch && file.bucket == "drafts")
            val asset = photo.optString("sharedAssetId").takeIf { it.isNotBlank() }
            if (asset != null) require(sharedRevision != null && asset.matches(identifier) && wireId != asset && sharedAssets.add(asset))
            Triple(wireId, file.copy(assetId = asset ?: file.assetId), asset != null)
        }
        val order = content.getLong("sharedOrderRevision")
        require(order >= 0)
        val revision = maxOf(current?.localRevision ?: 0L, if (sharedRevision == null) 0L else 1L) + 1
        val row = DraftRow(account.accountKey, id, drafts.seal(account, id, revision, fields), revision,
            sharedRevision, current?.createdAt ?: content.getLong("createdAt"),
            lastAckRevision = if (sharedRevision == null) null else revision - 1,
            sourceDeviceId = account.deviceId, sourceEpoch = account.datasetEpoch,
            photoSetManaged = true, localOrderRevision = (current?.localOrderRevision ?: 0) + 1,
            remoteOrderRevision = order)
        if (current == null) db.drafts().insert(row) else check(db.drafts().updateFromPrivateSync(row) == 1)
        db.attachments().unposition(account.accountKey, id)
        for ((position, resolvedPhoto) in resolved.withIndex()) {
            val (wireId, file, linked) = resolvedPhoto
            val localId = UUID.nameUUIDFromBytes("${account.accountKey}|$id|$wireId".toByteArray()).toString()
            val attachment = DraftAttachmentRow(localId, account.accountKey, id, file.assetId, position, "", row.createdAt)
            val meta = JSONObject().put("local", originals.encode(file)).put("verified", linked)
                .put("serverLinked", linked).put("serverAttachmentId", wireId)
            db.attachments().upsertFromPrivateSync(attachment.copy(metadataCipher = entries.metadataCipher(account, attachment, meta)))
        }
        return revision
    }
}
