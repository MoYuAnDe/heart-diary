package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.BuildConfig
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.util.UUID

// Independent self-hosted instances must never share an encrypted draft namespace.
// A server-origin change is a new scope; migrate an instance deliberately, outside the UI.
internal fun albumCommentStorageOrigin(apiOrigin: String): String = apiOrigin

internal data class PrivateFormChange(
    val kind: String,
    val draftId: String,
    val targetId: String,
    val content: JSONObject?,
    val localAttachment: JSONObject? = null,
    val operationId: String? = null,
    val legacy: Boolean = false,
    val cleared: Boolean = false,
)

internal data class PrivateFormApply(val value: String?, val ignored: Boolean = false)

internal class PrivateFormReceipt(
    val kind: String,
    val draftId: String,
    val targetId: String,
    val slot: String,
    val operationId: String,
    val wire: String,
    val method: String?,
    val path: String?,
    val receiptKind: String,
    val receiptId: String?,
    val revision: Long,
    val parentField: String? = null,
    val parentId: String? = null
) {
    override fun toString() = "PrivateFormReceipt($kind)"
}

/** Projects ordinary form input from the existing encrypted module stores. */
internal object PrivateDraftForms {
    private data class FormType(
        val prefix: String,
        val screens: Set<String>,
        val fields: List<String>,
        val flags: List<String> = emptyList(),
        val nullableIds: List<String> = emptyList()
    )

    private val forms = mapOf(
        "notes" to FormType("notes-forms", setOf("HOME", "NOTE_EDITOR"), listOf("id", "text", "stickerId", "businessDate")),
        "comments" to FormType("comments-forms", setOf("HOME", "STORIES", "DETAIL", "COMMENT_EDITOR"), listOf("id", "text", "stickerId", "moodOptionId", "entryId")),
        "album-comments" to FormType("album-comment-forms", setOf("ALBUM", "ALBUM_DETAIL"), listOf("id", "text", "photoId")),
        "questions" to FormType("questions-forms", setOf("QUESTIONS", "QUESTION_DAY"), listOf("assignmentId", "date", "question", "text"), nullableIds = listOf("answerId")),
        "wishes" to FormType("wishes-forms", setOf("WISHES", "WISH_EDITOR"), listOf("id", "text", "entryId", "doneDate"), listOf("done")),
        "suggestions" to FormType("suggestions-forms", setOf("SUGGESTION_EDITOR"), listOf("id", "title", "description", "status", "processingNote"), listOf("statusChanged", "processingNoteChanged")),
        "couple" to FormType("couple-form", setOf("PROFILE"), listOf("target", "name", "date"), nullableIds = listOf("avatar")),
        "events" to FormType("events-forms", setOf("EVENT_EDITOR"), listOf("id", "title", "date", "endDate"), listOf("annual", "meeting")),
        "moods" to FormType("moods-forms", setOf("HOME", "MOODS"), listOf("date", "role", "moodKey"), nullableIds = listOf("id")),
        "album" to FormType("album-forms-v1", setOf("ALBUM_EDITOR", "ALBUM_DETAIL"), listOf("id", "batchId", "date", "precision", "caption", "filename"))
    )
    private val roles = setOf("peng", "ping")
    private val serverId = Regex("[A-Za-z0-9_:.@-]{1,160}")
    private val completed = setOf("SAVED", "DELETED")
    private val removeOnSave = setOf("notes", "comments", "album-comments", "questions", "moods")

    internal fun albumCommentKey(epoch: String, deviceId: String) =
        "album-comment-forms|" + cacheDigest("${albumCommentStorageOrigin(BuildConfig.API_BASE)}|$epoch|$deviceId")

    fun key(accountKey: String, epoch: String, deviceId: String, kind: String, targetId: String?): String? {
        if (accountKey !in roles) return null
        val type = forms[kind] ?: return null
        return when (kind) {
            "album-comments" -> albumCommentKey(epoch, deviceId)
            "couple" -> if (targetId == accountKey) "${type.prefix}|$epoch|$deviceId|$targetId" else null
            else -> "${type.prefix}|$epoch|$deviceId"
        }
    }

    fun keys(accountKey: String, epoch: String, deviceId: String): List<String> =
        forms.keys.mapNotNull { key(accountKey, epoch, deviceId, it, accountKey) }

    fun kind(accountKey: String, epoch: String, deviceId: String, key: String): String? =
        forms.keys.firstOrNull { this.key(accountKey, epoch, deviceId, it, accountKey) == key }

    fun blockedOn(kind: String, screenName: String): Boolean = screenName in forms[kind]?.screens.orEmpty()

    private fun wireId(role: String, kind: String, id: String) =
        UUID.nameUUIDFromBytes("private-form-v1|$role|$kind|$id".toByteArray(Charsets.UTF_8)).toString()

    internal fun albumCommentSlot(photoId: String, commentId: String) = "$photoId|$commentId"

    internal fun albumCommentPhoto(slot: String) = slot.substringBeforeLast('|', slot)

    private fun date(value: String) =
        value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) && runCatching { LocalDate.parse(value).toString() == value }.getOrDefault(false)

    private fun isFrozen(row: JSONObject) = !row.isNull("frozen")

    private fun index(kind: String, accountKey: String, value: JSONObject): Map<String, JSONObject> =
        if (kind == "couple") mapOf(accountKey to value)
        else value.keys().asSequence().mapNotNull { slot ->
            value.optJSONObject(slot)?.let { row ->
                val canonical = if (kind == "album-comments") albumCommentSlot(albumCommentPhoto(slot), row.optString("id")) else slot
                canonical to row
            }
        }.toMap()

    private fun slot(kind: String, body: JSONObject): String = when (kind) {
        "questions" -> body.getString("assignmentId") + "_" + body.getString("date")
        "moods" -> body.getString("date") + "_" + body.getString("role")
        "couple" -> body.getString("target")
        "album-comments" -> albumCommentSlot(body.getString("photoId"), body.getString("id"))
        else -> body.getString("id")
    }

    private fun target(kind: String, slot: String, body: JSONObject): String = when (kind) {
        "questions" -> body.getString("assignmentId")
        "moods" -> slot
        else -> slot.substringAfterLast('|')
    }

    private fun clean(kind: String, accountKey: String, row: JSONObject, storageSlot: String): JSONObject {
        val type = forms.getValue(kind)
        val body = JSONObject()
        for (name in type.fields) {
            val value = if (name == "photoId" && kind == "album-comments") albumCommentPhoto(storageSlot)
                else row.opt(name).let { if (row.isNull(name)) "" else it as String }
            body.put(name, value)
        }
        for (name in type.flags) body.put(name, if (row.isNull(name)) false else row.opt(name) as Boolean)
        for (name in type.nullableIds) {
            val value = if (row.isNull(name)) null else row.opt(name) as String
            require(value == null || serverId.matches(value))
            body.put(name, value ?: JSONObject.NULL)
        }
        val revision = if (row.isNull("revision")) null else (row.opt("revision") as Number).toLong().also { require(it > 0) }
        body.put("revision", revision ?: JSONObject.NULL)
        if (kind == "album") {
            require(row.optInt("version") == 1 && serverId.matches(body.getString("batchId")))
            val order = row.optInt("batchOrder")
            require(order >= 0)
            body.put("version", 1).put("batchOrder", order)
        }
        if (kind in setOf("questions", "moods")) require(date(body.getString("date")))
        if (kind == "moods") require(body.getString("role") == accountKey)
        if (kind == "couple") require(body.getString("target") == accountKey)
        if (kind == "comments") require(serverId.matches(body.getString("entryId")))
        if (kind == "album-comments") require(serverId.matches(body.getString("photoId")))
        require(storageSlot == slot(kind, body) && serverId.matches(target(kind, storageSlot, body)))
        return body
    }

    private fun unchangedAlbum(row: JSONObject): Boolean {
        val remote = row.optJSONObject("remote") ?: return false
        return row.optLong("revision", -1) == remote.optLong("revision", -2) &&
            row.optString("id") == remote.optString("id") &&
            row.optString("date") == (if (remote.isNull("photoDate")) "" else remote.optString("photoDate")) &&
            row.optString("precision") == remote.optString("datePrecision", "unknown") &&
            row.optString("caption") == (if (remote.isNull("caption")) "" else remote.optString("caption"))
    }

    private fun projection(
        accountKey: String, epoch: String, kind: String, slot: String, row: JSONObject
    ): PrivateFormChange {
        val body = clean(kind, accountKey, row, slot)
        val local = if (kind in setOf("album", "couple")) row.optJSONObject("local") else null
        if (local != null) {
            require(local.getString("accountKey") == accountKey && local.getString("datasetEpoch") == epoch &&
                local.getString("bucket") == "drafts" && serverId.matches(local.getString("assetId")))
            // Stable original ID is part of the form. Filesystem and encryption metadata stay local.
            body.put("originalAssetId", local.getString("assetId"))
        }
        if (kind == "album" && body.isNull("revision")) require(local != null)
        return PrivateFormChange(kind, wireId(accountKey, kind, slot), target(kind, slot, body), body, local)
    }

    fun capture(
        accountKey: String, epoch: String, deviceId: String, key: String, old: String?, next: String, legacy: Boolean = false
    ): List<PrivateFormChange> {
        val kind = kind(accountKey, epoch, deviceId, key) ?: return emptyList()
        val after = runCatching { index(kind, accountKey, JSONObject(next)) }.getOrNull() ?: return emptyList()
        val before = if (old == null) emptyMap() else
            runCatching { index(kind, accountKey, JSONObject(old)) }.getOrNull() ?: return emptyList()
        return buildList {
            val nextAlbumOrder = mutableMapOf<String, Int>()
            for ((slot, row) in after) {
                val albumOrder = if (kind == "album") {
                    val batch = row.optString("batchId")
                    nextAlbumOrder.getOrDefault(batch, 0).also { nextAlbumOrder[batch] = it + 1 }
                } else 0
                val phase = row.optString("phase", if (kind == "album-comments") "EDIT" else "")
                if (isFrozen(row) || phase !in setOf("EDIT", "DAY_CHANGED") ||
                    kind == "album" && unchangedAlbum(row) || kind == "album-comments" && row.optBoolean("unchanged")) continue
                val edit = runCatching { projection(accountKey, epoch, kind, slot, row) }.getOrNull() ?: continue
                val priorRow = before[slot]
                if (!hasFormDraftContent(kind, row)) {
                    if (!legacy && priorRow != null && !isFrozen(priorRow) && priorRow.optString("phase") !in completed &&
                        hasFormDraftContent(kind, priorRow)) {
                        add(edit.copy(content = null, localAttachment = null, cleared = true))
                    }
                    continue
                }
                val prior = priorRow?.let { runCatching { projection(accountKey, epoch, kind, slot, it) }.getOrNull() }
                if (prior?.content?.toString() != edit.content.toString()) {
                    if (legacy && kind == "album" && row.isNull("batchOrder")) edit.content!!.put("batchOrder", albumOrder)
                    add(edit.copy(legacy = legacy))
                }
            }
            if (legacy) return@buildList
            for ((slot, row) in before) {
                if (!isFrozen(row)) continue
                val current = after[slot]
                if (current != null && (isFrozen(current) || current.optString("phase") !in completed)) continue
                if (current == null && kind !in removeOnSave) continue
                val edit = runCatching { projection(accountKey, epoch, kind, slot, row) }.getOrNull() ?: continue
                val original = runCatching { JSONObject(row.getString("frozen")) }.getOrNull() ?: continue
                if (original.optString("deviceId") != deviceId || original.optString("datasetEpoch") != epoch) continue
                val operationId = original.optString("operationId").takeIf(serverId::matches) ?: continue
                add(edit.copy(content = null, localAttachment = null, operationId = operationId))
            }
        }
    }

    fun submission(accountKey: String, epoch: String, deviceId: String, key: String, raw: String, slot: String): PrivateFormChange? =
        runCatching {
            val kind = kind(accountKey, epoch, deviceId, key) ?: return null
            val row = index(kind, accountKey, JSONObject(raw))[slot] ?: return null
            if (!isFrozen(row) || row.optString("method") == "DELETE") return null
            val wire = JSONObject(row.getString("frozen"))
            if (wire.getString("deviceId") != deviceId || wire.getString("datasetEpoch") != epoch) return null
            projection(accountKey, epoch, kind, slot, row)
        }.getOrNull()

    private fun pathId(id: String) = URLEncoder.encode(id, "UTF-8").replace("+", "%20")

    private fun pendingReceipt(
        accountKey: String, epoch: String, deviceId: String, kind: String, slot: String, row: JSONObject
    ): PrivateFormReceipt? = runCatching {
        if (!isFrozen(row) || row.optString("method") == "DELETE") return null
        val wire = row.getString("frozen")
        val envelope = JSONObject(wire)
        val operationId = envelope.getString("operationId")
        if (!operationId.matches(Regex("[A-Za-z0-9_-]{1,80}")) ||
            envelope.getString("deviceId") != deviceId || envelope.getString("datasetEpoch") != epoch) return null
        val draft = projection(accountKey, epoch, kind, slot, row)
        val body = requireNotNull(draft.content)
        val revision = if (body.isNull("revision")) null else body.getLong("revision")
        if (!envelope.has("expectedRevision") ||
            if (revision == null) !envelope.isNull("expectedRevision") else envelope.getLong("expectedRevision") != revision) return null
        val payload = envelope.getJSONObject("payload")
        val id = draft.targetId
        val commandMethod = if (kind == "album-comments" || kind == "comments") {
            if (revision == null) "POST" else if (kind == "album-comments") "PATCH" else "PUT"
        } else if (kind == "album" && revision != null || kind == "suggestions" && revision != null) "PATCH" else "PUT"
        if (!row.isNull("method") && row.optString("method") != commandMethod) return null
        val commandPath = when (kind) {
            "notes" -> "/api/v2/small-notes/${pathId(id)}".also { require(payload.getString("noteId") == id) }
            "comments" -> {
                val entryId = body.getString("entryId")
                require(payload.getString("entryId") == entryId)
                if (revision == null) {
                    require(payload.getString("commentId") == id)
                    "/api/v2/entries/$entryId/comments"
                } else "/api/v2/entry-comments/${pathId(id)}"
            }
            "album-comments" -> {
                val base = "/api/v2/album/${pathId(body.getString("photoId"))}/comments"
                if (revision == null) base.also { require(payload.getString("commentId") == id) }
                else "$base/${pathId(id)}"
            }
            "questions" -> "/api/v2/question-answers".also {
                require(payload.getString("assignmentId") == id && payload.getString("date") == body.getString("date") && !payload.has("role"))
            }
            "wishes" -> "/api/v2/wishes/$id".also { require(payload.getString("wishId") == id) }
            "suggestions" -> "/api/v2/suggestions/${pathId(id)}".also { require(payload.getString("suggestionId") == id) }
            "couple" -> "/api/v2/profiles/$id".also { require(id == accountKey) }
            "events" -> "/api/v2/events/$id".also { require(payload.getString("eventId") == id) }
            "moods" -> "/api/v2/daily-moods".also { require(payload.getString("date") == body.getString("date") && !payload.has("role")) }
            "album" -> "/api/v2/album/${pathId(id)}".also { require(payload.getString("albumId") == id) }
            else -> return null
        }
        val receiptKind = when (kind) {
            "notes" -> "small_note"
            "comments" -> "entry_comment"
            "album-comments" -> "album_comment"
            "questions" -> "question_answer"
            "wishes" -> "wish"
            "suggestions" -> "suggestion"
            "couple" -> "profile"
            "events" -> "event"
            "moods" -> "daily_mood"
            else -> "album-photo"
        }
        val receiptId = when (kind) {
            "questions" -> body.opt("answerId").takeUnless { body.isNull("answerId") } as? String
            "moods" -> body.opt("id").takeUnless { body.isNull("id") } as? String
            else -> id
        }
        val parentField = when (kind) {
            "comments" -> "entryId"
            "album-comments" -> "photoId"
            else -> null
        }
        val nicknameDoesNotUseLocalAvatar = kind == "couple" && row.optString("savePart") == "name" &&
            payload.has("avatarAssetId") && row.has("publishedAvatar") &&
            payload.opt("avatarAssetId") == row.opt("publishedAvatar") &&
            payload.opt("avatarAssetId") != draft.localAttachment?.opt("assetId") &&
            payload.optString("name") == row.optString("name").trim()
        val retry = row.optString("phase", "PENDING") in setOf("PENDING", "SENDING", "AUTH_REQUIRED") &&
            row.isNull("problem") && (draft.localAttachment == null || row.optBoolean("verified") || nicknameDoesNotUseLocalAvatar)
        PrivateFormReceipt(kind, draft.draftId, id, slot, operationId, wire, commandMethod.takeIf { retry },
            commandPath.takeIf { retry }, receiptKind, receiptId, (revision ?: 0) + 1,
            parentField, parentField?.let(body::getString))
    }.getOrNull()

    fun pendingReceipts(accountKey: String, epoch: String, deviceId: String, key: String, raw: String): List<PrivateFormReceipt> {
        val kind = kind(accountKey, epoch, deviceId, key) ?: return emptyList()
        val rows = runCatching { index(kind, accountKey, JSONObject(raw)) }.getOrNull() ?: return emptyList()
        return rows.mapNotNull { (slot, row) -> pendingReceipt(accountKey, epoch, deviceId, kind, slot, row) }
    }

    fun acceptReceipt(
        accountKey: String, epoch: String, deviceId: String, key: String, raw: String,
        request: PrivateFormReceipt, status: Int, receipt: JSONObject
    ): PrivateFormApply? = runCatching {
        if (status != 200 || receipt.optInt("status") != 200) return null
        val result = receipt.optJSONObject("result") ?: return null
        val id = result.optString("id")
        if (!serverId.matches(id) || request.receiptId?.let { it != id } == true ||
            result.optString("kind") != request.receiptKind || result.optLong("revision", -1) != request.revision ||
            request.parentField?.let { result.optString(it) != request.parentId } == true) return null
        if (kind(accountKey, epoch, deviceId, key) != request.kind) return null
        val value = JSONObject(raw)
        val row = index(request.kind, accountKey, value)[request.slot] ?: return null
        val active = pendingReceipt(accountKey, epoch, deviceId, request.kind, request.slot, row) ?: return null
        if (active.wire != request.wire || active.draftId != request.draftId) return null
        if (request.kind in removeOnSave)
            remove(value, request.kind, request.slot)
        else if(request.kind == "couple" && row.optString("savePart") in setOf("name", "avatar")) {
            // The selected field was published; another visible field may still be a private draft.
            val sent = JSONObject(request.wire).getJSONObject("payload")
            val name = sent.getString("name")
            val avatar = sent.opt("avatarAssetId") ?: JSONObject.NULL
            val privateChanges = row.optString("name").trim() != name ||
                (row.opt("avatar") ?: JSONObject.NULL) != avatar
            row.put("frozen", JSONObject.NULL).put("revision", request.revision)
                .put("publishedName", name).put("publishedAvatar", avatar).put("savePart", "all")
                .put("phase", if(privateChanges) "EDIT" else "SAVED")
        } else row.put("frozen", JSONObject.NULL).put("revision", request.revision).put("phase", "SAVED")
        PrivateFormApply(value.toString())
    }.getOrNull()

    fun wireIdAt(accountKey: String, epoch: String, deviceId: String, key: String, old: String, slot: String): Pair<String, String>? =
        runCatching {
            val kind = kind(accountKey, epoch, deviceId, key) ?: return null
            val value = JSONObject(old)
            val row = if (kind == "couple") value else value.getJSONObject(slot)
            val canonical = if (kind == "album-comments") albumCommentSlot(albumCommentPhoto(slot), row.getString("id")) else slot
            val form = projection(accountKey, epoch, kind, canonical, row)
            kind to form.draftId
        }.getOrNull()

    fun localVersion(accountKey: String, epoch: String, deviceId: String, key: String, raw: String, draftId: String): PrivateFormChange? =
        runCatching {
            val kind = kind(accountKey, epoch, deviceId, key) ?: return null
            val form = index(kind, accountKey, JSONObject(raw)).entries.firstOrNull {
                wireId(accountKey, kind, it.key) == draftId
            } ?: return null
            if (isFrozen(form.value) || form.value.optString("phase") in completed ||
                !hasFormDraftContent(kind, form.value)) return null
            projection(accountKey, epoch, kind, form.key, form.value)
        }.getOrNull()

    fun apply(
        accountKey: String, epoch: String, deviceId: String, key: String, old: String?, kind: String, draftId: String,
        targetId: String?, content: JSONObject?, localAttachment: JSONObject?
    ): PrivateFormApply? = runCatching {
        if (this.key(accountKey, epoch, deviceId, kind, targetId) != key) return null
        val value = if (old == null) JSONObject() else JSONObject(old)
        val rows = index(kind, accountKey, value)
        val existingSlot = rows.keys.firstOrNull { wireId(accountKey, kind, it) == draftId }
        val existingFrozen = existingSlot?.let { isFrozen(rows.getValue(it)) } == true
        if (content == null) {
            if (existingFrozen) return null
            if (existingSlot == null) return PrivateFormApply(old)
            if (kind == "couple") return PrivateFormApply(null)
            remove(value, kind, existingSlot)
            return PrivateFormApply(value.toString())
        }
        val slot = slot(kind, content)
        if (wireId(accountKey, kind, slot) != draftId) return null
        val sanitized = clean(kind, accountKey, content, slot)
        if (target(kind, slot, sanitized) != targetId) return null
        if (kind == "album-comments" && sanitized.getString("photoId") != content.getString("photoId")) return null
        val original = content.opt("originalAssetId")?.let { it as String }
        if (original != localAttachment?.optString("assetId")) return null
        if (kind == "album" && sanitized.isNull("revision") && original == null) return null
        if (localAttachment != null) {
            if (kind !in setOf("album", "couple") || localAttachment.getString("accountKey") != accountKey ||
                localAttachment.getString("datasetEpoch") != epoch || localAttachment.getString("bucket") != "drafts") return null
            sanitized.put("local", localAttachment)
        }
        if (!hasFormDraftContent(kind, sanitized, localAttachment != null)) return PrivateFormApply(old, ignored = true)
        if (existingFrozen) return null
        if (kind == "suggestions" && sanitized.isNull("revision")) sanitized.put("canEditDescription", true)
        if (kind == "album-comments") sanitized.remove("photoId")
        sanitized.put("phase", "EDIT")
        if (kind == "couple") return PrivateFormApply(sanitized.toString())
        remove(value, kind, slot)
        val storageSlot = if (kind == "album-comments" && !value.has(albumCommentPhoto(slot))) albumCommentPhoto(slot) else slot
        value.put(storageSlot, sanitized)
        PrivateFormApply(value.toString())
    }.getOrNull()

    private fun remove(value: JSONObject, kind: String, slot: String) {
        value.remove(slot)
        if (kind == "album-comments") {
            val photo = albumCommentPhoto(slot)
            if (value.optJSONObject(photo)?.optString("id") == slot.substringAfterLast('|')) value.remove(photo)
        }
    }
}
