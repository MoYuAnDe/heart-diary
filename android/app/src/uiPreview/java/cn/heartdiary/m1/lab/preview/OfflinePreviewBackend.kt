package cn.heartdiary.m1.lab.preview

import android.content.Context
import android.util.AtomicFile
import cn.heartdiary.m1.lab.data.SuggestionRules
import java.io.File
import java.io.FileNotFoundException
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.security.MessageDigest

/** Preview-only responder. Unknown operations fail closed; there is no upstream. */
internal class OfflinePreviewBackend(
    private val context: Context,
    private val persistState: (String) -> Unit = { serialized -> writeState(context, serialized) }
) {
    data class Reply(val status: Int, val body: JSONObject)
    private val storedState = readState(context)
    private var state: JSONObject = storedState?.let(::JSONObject) ?: seed()
    private val today get() = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()
    // OfflinePreviewActivity binds this separate application's only session to peng.
    // Payload fields never select an author or grant another person's edit rights.
    private val actor = "peng"
    init {
        var migrated = storedState == null
        fun missing(key: String) = (!state.has(key)).also { if (it) migrated = true }
        if (missing("requestSignatures")) state.put("requestSignatures", JSONObject())
        if (missing("suggestions")) state.put("suggestions", JSONArray())
        if (missing("entryHistory")) state.put("entryHistory", JSONObject())
        if (missing("comments")) state.put("comments", JSONArray().put(JSONObject()
            .put("id", "preview-comment-ping").put("entryId", "preview-entry-1").put("role", "ping")
            .put("content", "【示例留言】我也想把这一天记住。").put("stickerId", JSONObject.NULL).put("moodOptionId", JSONObject.NULL)
            .put("createdAt", Instant.now().toString()).put("updatedAt", Instant.now().toString())
            .put("revision", 1).put("deletedAt", JSONObject.NULL)))
        if (missing("questionHistory")) state.put("questionHistory", JSONArray().put(JSONObject()
            .put("date", LocalDate.parse(today).minusDays(1).toString())
            .put("question", "昨天有什么小事，让你觉得被惦记？（示例）")
            .put("partnerAnswer", "【示例回答】收到一句到家了，就觉得很安心。")))
        if (missing("notifications")) state.put("notifications", seedNotifications())
        if (missing("readReceipts")) state.put("readReceipts", JSONArray())
        // Seed/upgrade once. Recreating a backend must not reset read state or
        // regenerate notification timestamps, snapshots, and existing local edits.
        if (migrated) persistState(state.toString())
    }
    private val options get() = JSONObject(context.assets.open("daily-mood-options.json").bufferedReader().use { it.readText() }).getJSONArray("options")
    private fun objects(array: JSONArray) = (0 until array.length()).map(array::getJSONObject)
    private fun rows(key: String) = objects(state.getJSONArray(key))
    private fun ok(body: JSONObject) = Reply(200, body)
    private fun error(code: String, status: Int = 501) = Reply(status, JSONObject().put("code", code))
    private fun snapshot() = "ui-preview-${state.optLong("generation", 1)}"
    private fun save() {
        state.put("generation", state.optLong("generation", 1) + 1)
        persistState(state.toString())
    }
    private fun canonical(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }
    private fun requestSignature(method: String, route: String, wire: JSONObject) = MessageDigest.getInstance("SHA-256")
        .digest((method + "\n" + route + "\n" + canonical(wire)).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    private fun rememberReceipt(operation: String, signature: String, receipt: JSONObject) {
        if (operation.isNotBlank()) {
            state.getJSONObject("receipts").put(operation, receipt)
            state.getJSONObject("requestSignatures").put(operation, signature)
        }
    }

    private fun notifications() = rows("notifications").filter { it.optString("recipientRole") == actor }
        .sortedWith(compareByDescending<JSONObject> { it.optString("createdAt") }.thenByDescending { it.optString("id") })
    private fun unreadNotifications() = notifications().count { it.isNull("readAt") }
    private fun notificationSnapshot(): String {
        val identities = JSONArray(notifications().map { row -> JSONObject().put("id", row.getString("id"))
            .put("revision", row.getLong("revision")).put("createdAt", row.optString("createdAt"))
            .put("readAt", row.opt("readAt") ?: JSONObject.NULL) })
        val hash = MessageDigest.getInstance("SHA-256").digest((actor + canonical(identities)).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "preview-notifications-$hash"
    }
    private fun readableContent(type: String, id: String): JSONObject? = when (type) {
        "small_note" -> rows("notes").find { it.optString("id") == id && it.isNull("deletedAt") }
        "entry_comment" -> rows("comments").find { it.optString("id") == id && it.isNull("deletedAt") &&
            rows("entries").any { entry -> entry.optString("id") == it.optString("entryId") && !entry.optBoolean("deleted") } }
        else -> null
    }
    private fun notificationTarget(row: JSONObject): JSONObject? {
        val id = row.optString("entityId")
        return when (row.optString("entityType")) {
            "entry" -> rows("entries").find { it.optString("id") == id && !it.optBoolean("deleted") }
                ?.let { JSONObject().put("kind", "entry").put("entryId", id) }
            "entry_comment" -> readableContent("entry_comment", id)?.takeIf { it.optString("entryId") == row.optString("parentEntityId") }
                ?.let { JSONObject().put("kind", "entry").put("entryId", it.getString("entryId")).put("commentId", id) }
            "small_note" -> readableContent("small_note", id)?.let { JSONObject().put("kind", "small_note").put("noteId", id) }
            else -> null
        }
    }
    private fun notificationView(row: JSONObject) = JSONObject(row.toString()).apply {
        if (notificationTarget(row) == null) put("preview", "")
    }
    private fun notificationList(query: Map<String, String>): Reply {
        val scope = query["scope"] ?: "unread"
        if (scope !in setOf("unread", "all")) return error("INVALID_NOTIFICATION_SCOPE", 400)
        val limit = query["limit"]?.toIntOrNull() ?: if (query.containsKey("limit")) return error("INVALID_LIMIT", 400) else 20
        if (limit !in 1..20) return error("INVALID_LIMIT", 400)
        val snapshot = notificationSnapshot()
        val all = notifications().filter { scope == "all" || it.isNull("readAt") }
        var start = 0
        query["cursor"]?.let { cursor ->
            val pieces = cursor.split('.')
            if (pieces.size != 5 || pieces[0] != "pn" || pieces[1] != scope || pieces[2].toIntOrNull() != limit)
                return error("INVALID_NOTIFICATION_CURSOR", 400)
            if (pieces[4] != snapshot) return error("NOTIFICATION_SNAPSHOT_CHANGED", 409)
            start = pieces[3].toIntOrNull() ?: return error("INVALID_NOTIFICATION_CURSOR", 400)
            if (start <= 0 || start >= all.size || start % limit != 0) return error("INVALID_NOTIFICATION_CURSOR", 400)
        }
        val page = all.drop(start).take(limit)
        return ok(JSONObject().put("notifications", JSONArray(page.map(::notificationView))).put("unreadCount", unreadNotifications())
            .put("snapshot", snapshot).put("nextCursor", if (start + page.size < all.size) "pn.$scope.$limit.${start + page.size}.$snapshot" else JSONObject.NULL))
    }

    private fun writeReads(route: String, wire: JSONObject, operation: String, signature: String): Reply {
        if (operation.isBlank() || operation.length > 200 || wire.optString("deviceId").isBlank() ||
            wire.optString("datasetEpoch").isBlank() || !wire.isNull("expectedRevision")) return error("INVALID_READ_COMMAND", 400)
        val payload = wire.optJSONObject("payload") ?: return error("INVALID_READ_COMMAND", 400)
        val readAll = route == "/api/v2/notifications/read-all"
        val visible = route == "/api/v2/read-receipts"
        if (readAll && payload.optString("snapshot") != notificationSnapshot()) return error("NOTIFICATION_SNAPSHOT_CHANGED", 409)
        if (!readAll && (payload.has("notifications") && payload.optJSONArray("notifications") == null ||
                visible && payload.has("items") && payload.optJSONArray("items") == null)) return error("INVALID_READ_COMMAND", 400)
        val items = if (visible) objects(payload.optJSONArray("items") ?: JSONArray()) else emptyList()
        val refs = if (readAll) notifications().filter { it.isNull("readAt") }
            .map { JSONObject().put("id", it.getString("id")).put("revision", it.getLong("revision")) }
            else objects(payload.optJSONArray("notifications") ?: JSONArray())
        if (!readAll && (items.isEmpty() && refs.isEmpty() || items.size > 200 || refs.size > 200)) return error("INVALID_READ_COMMAND", 400)

        // Validate the whole batch before publishing any local read fact.
        for (item in items) {
            val type = item.optString("contentType"); val id = item.optString("contentId")
            if (type !in setOf("small_note", "entry_comment") || id.isBlank() || item.optLong("contentRevision") < 1)
                return error("INVALID_CONTENT_READ", 400)
            val content = readableContent(type, id) ?: return error("CONTENT_UNAVAILABLE", 404)
            if (content.optString("role") !in setOf("peng", "ping") || content.optString("role") == actor) return error("CONTENT_READ_FORBIDDEN", 403)
            if (item.optLong("contentRevision") != content.optLong("revision")) return error("CONTENT_REVISION_CHANGED", 409)
        }
        val targets = mutableListOf<JSONObject>()
        for (ref in refs) {
            val row = notifications().find { it.optString("id") == ref.optString("id") } ?: return error("NOT_FOUND", 404)
            if (ref.optLong("revision") != row.optLong("revision")) return error("NOTIFICATION_REVISION_CHANGED", 409)
            if (!readAll && notificationTarget(row) == null) return error("CONTENT_UNAVAILABLE", 404)
            targets += row
        }
        fun hasContentRead(type: String, id: String): Boolean {
            val content = readableContent(type, id) ?: return false
            val revision = content.getLong("revision")
            return items.any { it.optString("contentType") == type && it.optString("contentId") == id && it.optLong("contentRevision") == revision } ||
                rows("readReceipts").any { it.optString("contentType") == type && it.optString("contentId") == id &&
                    it.optString("readerRole") == actor && it.optLong("contentRevision") == revision }
        }
        val shown = targets.distinctBy { it.getString("id") }.filter { row ->
            !visible || when (row.optString("entityType")) {
                "entry" -> true
                "small_note" -> hasContentRead("small_note", row.getString("entityId"))
                "entry_comment" -> {
                    val group = row.optJSONObject("metadata")?.optJSONArray("commentIds")
                    val ids = if (group == null || group.length() == 0) listOf(row.getString("entityId"))
                        else (0 until group.length()).map(group::getString)
                    ids.all { hasContentRead("entry_comment", it) }
                }
                else -> false
            }
        }
        if (visible && items.isEmpty() && shown.isEmpty()) return error("CONTENT_READ_REQUIRED", 400)
        val now = Instant.now().toString()
        val contentReceipts = items.distinctBy { "${it.getString("contentType")}|${it.getString("contentId")}|${it.getLong("contentRevision")}" }.map { item ->
            val type = item.getString("contentType"); val id = item.getString("contentId"); val revision = item.getLong("contentRevision")
            rows("readReceipts").find { it.optString("contentType") == type && it.optString("contentId") == id &&
                it.optString("readerRole") == actor && it.optLong("contentRevision") == revision }
                ?: JSONObject().put("id", "preview-read-$type-$id-$actor-$revision").put("contentType", type)
                    .put("contentId", id).put("contentRevision", revision).put("readerRole", actor)
                    .put("readAt", now).also { state.getJSONArray("readReceipts").put(it) }
        }
        for (row in shown) if (row.isNull("readAt")) row.put("readAt", now)
        val result = JSONObject().put("kind", if (visible) "visible_reads" else "notification_reads")
            .put("readReceipts", JSONArray(contentReceipts.map { JSONObject(it.toString()) }))
            .put("notificationReads", JSONArray(shown.map(::notificationView))).put("unreadCount", unreadNotifications())
        val receipt = JSONObject().put("status", 200).put("result", result)
        rememberReceipt(operation, signature, receipt); save()
        return ok(JSONObject(receipt.toString()))
    }

    @Synchronized fun request(method: String, path: String, body: String? = null): Reply {
        val route = path.substringBefore('?')
        val query = path.substringAfter('?', "").split('&').filter(String::isNotBlank).associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        if (method == "GET") return read(route, query)
        // No other request can observe the candidate while this synchronized
        // transaction runs. A failed/unsupported write restores every field,
        // including its receipt; only a durable candidate becomes readable.
        val committed = state
        state = JSONObject(committed.toString())
        return try {
            write(method, route, body).also { if (it.status >= 400) state = committed }
        } catch (failure: Throwable) {
            state = committed
            throw failure
        }
    }

    private fun write(method: String, route: String, body: String?): Reply {
        val wire = body?.takeIf(String::isNotBlank)?.let(::JSONObject) ?: JSONObject()
        val operation = wire.optString("operationId")
        val signature = requestSignature(method, route, wire)
        if (operation.isNotBlank()) state.getJSONObject("receipts").optJSONObject(operation)?.let {
            return if (state.getJSONObject("requestSignatures").optString(operation) == signature) ok(JSONObject(it.toString()))
            else error("OPERATION_MISMATCH", 409)
        }
        if (method == "POST" && (route == "/api/v2/read-receipts" || route in setOf("/api/v2/notifications/read", "/api/v2/notifications/read-all"))) {
            return writeReads(route, wire, operation, signature)
        }
        val payload = wire.optJSONObject("payload") ?: return error("UI_PREVIEW_UNSUPPORTED")
        val expected = if (wire.isNull("expectedRevision")) 0L else wire.getLong("expectedRevision")
        val revision = expected + 1
        val deleting = method == "DELETE"
        var kind: String
        var id: String
        val result = JSONObject().put("revision", revision)
        when {
            method in setOf("PUT", "DELETE") && route.matches(Regex("/api/v2/events/[A-Za-z0-9_-]+")) -> {
                id = route.substringAfterLast('/')
                if (payload.optString("eventId") != id) return error("ID_MISMATCH", 400)
                val old = rows("events").find { it.getString("id") == id }
                if (old == null && (deleting || expected != 0L)) return error("NOT_FOUND", 404)
                if (old != null && !old.isNull("deletedAt")) return error("EVENT_DELETED", 409)
                if ((old?.optLong("revision") ?: 0L) != expected) return error("REVISION_CONFLICT", 409)
                val event = old?.let { JSONObject(it.toString()) } ?: JSONObject().put("id", id)
                if (!deleting) {
                    val title = payload.optString("title").trim()
                    val date = payload.optString("date")
                    val end = payload.optString("endDate").trim()
                    val startDate = runCatching { LocalDate.parse(date) }.getOrNull()
                    val endDate = if (end.isBlank()) null else runCatching { LocalDate.parse(end) }.getOrNull()
                    val annual = payload.optBoolean("annual")
                    val meeting = payload.optBoolean("meeting")
                    if (title.length !in 1..60 || startDate == null || payload.opt("annual") !is Boolean || payload.opt("meeting") !is Boolean ||
                        annual && meeting || end.isNotEmpty() && (endDate == null || !meeting || endDate.isBefore(startDate)))
                        return error("INVALID_EVENT", 400)
                    event.put("title", title).put("date", date).put("endDate", end).put("annual", annual).put("meeting", meeting)
                }
                event.put("revision", revision).put("deletedAt", if (deleting) Instant.now().toString() else JSONObject.NULL)
                replace("events", id, event); kind = "event"; result.put("deleted", deleting)
            }
            method in setOf("PUT", "PATCH") && route.matches(Regex("/api/v2/suggestions/[^/]+")) -> {
                id = URLDecoder.decode(route.substringAfterLast('/'), "UTF-8")
                if (id.length !in 1..200 || id.any { it == '/' || it == '\\' || it.isISOControl() } || payload.optString("suggestionId") != id)
                    return error("ID_MISMATCH", 400)
                val creating = method == "PUT"
                val old = rows("suggestions").find { it.getString("id") == id }
                if (!creating && old == null) return error("NOT_FOUND", 404)
                if (creating && !id.startsWith("suggestion:$actor:")) return error("FORBIDDEN", 403)
                if ((old?.optLong("revision") ?: 0L) != expected || creating && old != null) return error("REVISION_CONFLICT", 409)
                val allowed = if (creating) setOf("suggestionId", "title", "description") else setOf("suggestionId", "description", "status", "processingNote")
                if (payload.keys().asSequence().any { it !in allowed }) return error("INVALID_SUGGESTION_FIELDS", 400)
                val now = Instant.now().toString()
                val suggestion = old?.let { JSONObject(it.toString()) } ?: JSONObject().put("id", id).put("authorRole", actor)
                    .put("status", "idea").put("processingNote", "").put("createdAt", now).put("completedAt", JSONObject.NULL)
                if (creating) {
                    val title = payload.optString("title").trim()
                    val description = payload.optString("description")
                    if (!SuggestionRules.valid(title, description)) return error("INVALID_SUGGESTION", 400)
                    suggestion.put("title", title).put("description", description)
                } else {
                    if (payload.has("description")) {
                        if (old!!.getString("authorRole") != actor) return error("FORBIDDEN", 403)
                        val description = payload.optString("description")
                        if (SuggestionRules.count(description) > 5000) return error("INVALID_SUGGESTION", 400)
                        suggestion.put("description", description)
                    }
                    if (payload.has("status") || payload.has("processingNote")) {
                        if (actor != "peng") return error("FORBIDDEN", 403)
                        if (payload.has("status")) {
                            val status = payload.optString("status")
                            if (status !in setOf("idea", "backlog", "doing", "done", "wont_do")) return error("INVALID_STATUS", 400)
                            suggestion.put("status", status).put("completedAt", if (status == "done")
                                old!!.opt("completedAt").takeUnless { it == JSONObject.NULL } ?: now else JSONObject.NULL)
                        }
                        if (payload.has("processingNote")) {
                            val note = payload.optString("processingNote")
                            if (SuggestionRules.count(note) > SuggestionRules.PROCESSING_NOTE_LIMIT) return error("INVALID_SUGGESTION", 400)
                            suggestion.put("processingNote", note)
                        }
                    }
                    if (payload.length() == 1) return error("EMPTY_PATCH", 400)
                }
                suggestion.put("revision", revision).put("updatedAt", now)
                replace("suggestions", id, suggestion); kind = "suggestion"
            }
            method in setOf("PUT", "DELETE") && route.matches(Regex("/api/v2/wishes/[A-Za-z0-9_-]+")) -> {
                id = route.substringAfterLast('/')
                if (payload.optString("wishId") != id) return error("ID_MISMATCH", 400)
                val old = rows("wishes").find { it.getString("id") == id }
                if (old == null && (deleting || expected != 0L)) return error("NOT_FOUND", 404)
                if (old != null && !old.isNull("deletedAt")) return error("WISH_DELETED", 409)
                if ((old?.optLong("revision") ?: 0L) != expected) return error("REVISION_CONFLICT", 409)
                val wish = old?.let { JSONObject(it.toString()) } ?: JSONObject().put("id", id).put("addedBy", 0).put("addedByRole", actor)
                if (!deleting) {
                    val text = payload.optString("text").trim()
                    if (text.length !in 1..100 || payload.opt("done") !is Boolean) return error("INVALID_WISH", 400)
                    val entryId = payload.optString("entryId").takeUnless { it.isBlank() || it == "null" }
                    if (entryId != null && rows("entries").none { it.getString("id") == entryId && !it.optBoolean("deleted") })
                        return error("LINK_UNAVAILABLE", 409)
                    val done = payload.getBoolean("done")
                    val wasDone = old?.opt("done") is String && !old.optString("done").isBlank()
                    wish.put("text", text).put("title", text).put("entry", entryId ?: JSONObject.NULL)
                        .put("done", if (done) if (wasDone) old!!.getString("done") else today else JSONObject.NULL)
                        .put("completedByRole", if (done) old?.opt("completedByRole")?.takeUnless { it == JSONObject.NULL } ?: actor else JSONObject.NULL)
                        .put("completedAt", if (done) old?.opt("completedAt")?.takeUnless { it == JSONObject.NULL } ?: Instant.now().toString() else JSONObject.NULL)
                }
                wish.put("revision", revision).put("deletedAt", if (deleting) Instant.now().toString() else JSONObject.NULL)
                replace("wishes", id, wish); kind = "wish"; result.put("deleted", deleting)
            }
            method == "POST" && route.matches(Regex("/api/v2/entries/[^/]+/comments")) ||
                method in setOf("PUT", "DELETE") && route.matches(Regex("/api/v2/entry-comments/[^/]+")) -> {
                val creating = method == "POST"
                id = if (creating) payload.optString("commentId") else URLDecoder.decode(route.substringAfterLast('/'), "UTF-8")
                if (id.length !in 1..160 || id.any { it == '/' || it == '\\' || it.isISOControl() }) return error("INVALID_COMMENT_ID", 400)
                val old = rows("comments").find { it.getString("id") == id }
                if (!creating && old == null) return error("NOT_FOUND", 404)
                if (old != null && old.optString("role") != actor) return error("FORBIDDEN", 403)
                if (old != null && !old.isNull("deletedAt")) return error("COMMENT_DELETED", 409)
                val entryId = payload.optString("entryId")
                if (creating && URLDecoder.decode(route.split('/')[4], "UTF-8") != entryId || old != null && old.optString("entryId") != entryId)
                    return error("ID_MISMATCH", 400)
                val entry = rows("entries").find { it.getString("id") == entryId } ?: return error("NOT_FOUND", 404)
                if (entry.optBoolean("deleted")) return error("ENTRY_DELETED", 409)
                if ((old?.optLong("revision") ?: 0L) != expected || creating && old != null) return error("REVISION_CONFLICT", 409)
                if (deleting && payload.optString("confirm") != "这个操作无法撤销。") return error("DELETE_CONFIRMATION_REQUIRED", 400)
                val content = payload.optString("content").trim()
                val sticker = payload.optString("stickerId").takeUnless { it.isBlank() || it == "null" }
                if (!deleting && sticker != null) return error("UI_PREVIEW_UNSUPPORTED")
                if (!deleting && (content.isBlank() || content.codePointCount(0, content.length) > 200)) return error("INVALID_COMMENT", 400)
                val mood = payload.optString("moodOptionId").takeUnless { it.isBlank() || it == "null" }
                if (!deleting && mood != null && !mood.matches(Regex("preview-mood-(?:[0-9]|1[0-9]|2[01])"))) return error("INVALID_MOOD", 400)
                val now = Instant.now().toString()
                val comment = old?.let { JSONObject(it.toString()) } ?: JSONObject().put("id", id).put("entryId", entryId)
                    .put("role", actor).put("createdAt", now)
                if (!deleting) comment.put("content", content).put("stickerId", JSONObject.NULL).put("moodOptionId", mood ?: JSONObject.NULL)
                comment.put("revision", revision).put("updatedAt", now).put("deletedAt", if (deleting) now else JSONObject.NULL)
                replace("comments", id, comment); kind = "entry_comment"
                result.put("entryId", entryId).put("deleted", deleting)
            }
            method == "PUT" && route.matches(Regex("/api/v2/entries/[A-Za-z0-9_-]+")) -> {
                id = route.substringAfterLast('/')
                if (payload.optString("entryId") != id) return error("ID_MISMATCH", 400)
                val old = rows("entries").find { it.getString("id") == id }
                if (old != null && old.optString("owner_role") != actor) return error("FORBIDDEN", 403)
                if (old?.optBoolean("deleted") == true) return error("ENTRY_DELETED", 409)
                if ((old?.optLong("revision") ?: 0L) != expected) return error("REVISION_CONFLICT", 409)
                // The first preview supports the complete text editor. Image selection
                // stays local; unsupported upload requests are never reported as saved.
                val entry = JSONObject(payload.toString()).put("id", id).put("owner_role", "peng").put("authorRole", "peng")
                    .put("apiVersion", 2).put("revision", revision).put("orderRevision", payload.optLong("expectedOrderRevision") + 1)
                    .put("photos", payload.optJSONArray("photos") ?: JSONArray()).put("deleted", false)
                replace("entries", id, entry)
                kind = "entry"
                result.put("deleted", false).put("orderRevision", entry.getLong("orderRevision"))
            }
            method == "DELETE" && route.matches(Regex("/api/v1/entries/[A-Za-z0-9_-]+")) -> {
                id = route.substringAfterLast('/')
                if (payload.optString("entryId") != id) return error("ID_MISMATCH", 400)
                val entry = rows("entries").find { it.getString("id") == id } ?: return error("NOT_FOUND", 404)
                if (entry.optString("owner_role") != actor) return error("FORBIDDEN", 403)
                if (entry.optBoolean("deleted")) return error("ENTRY_DELETED", 409)
                if (entry.getLong("revision") != expected) return error("REVISION_CONFLICT", 409)
                val history = state.getJSONObject("entryHistory").optJSONArray(id) ?: JSONArray()
                history.put(JSONObject().put("fromRevision", expected).put("toRevision", revision)
                    .put("snapshot", JSONObject().put("entry", JSONObject(entry.toString())).put("deleted", false)))
                state.getJSONObject("entryHistory").put(id, history)
                entry.put("deleted", true).put("deleted_at", System.currentTimeMillis()).put("revision", revision)
                kind = "entry"; result.put("deleted", true)
            }
            method == "PATCH" && route.matches(Regex("/api/v2/entries/[A-Za-z0-9_-]+/favorite")) -> {
                id = route.split('/')[4]
                val entry = rows("entries").find { it.getString("id") == id } ?: return error("NOT_FOUND", 404)
                if (entry.optBoolean("deleted")) return error("ENTRY_DELETED", 409)
                if (entry.getLong("revision") != expected) return error("REVISION_CONFLICT", 409)
                entry.put("favorite", payload.getBoolean("favorite")).put("revision", revision)
                    .put("orderRevision", entry.getLong("orderRevision") + 1)
                kind = "entry"
                result.put("deleted", false).put("orderRevision", entry.getLong("orderRevision"))
            }
            method in setOf("PUT", "DELETE") && route.startsWith("/api/v2/small-notes/") -> {
                id = URLDecoder.decode(route.substringAfter("/api/v2/small-notes/"), "UTF-8")
                if (payload.optString("noteId") != id) return error("ID_MISMATCH", 400)
                val old = rows("notes").find { it.getString("id") == id }
                if (old != null && old.optString("role") != "peng") return error("PREVIEW_READ_ONLY", 403)
                if ((old?.optLong("revision") ?: 0L) != expected) return error("REVISION_CONFLICT", 409)
                val note = JSONObject().put("id", id).put("role", "peng").put("revision", revision)
                    .put("date", payload.optString("businessDate", old?.optString("date") ?: today))
                    .put("content", payload.optString("content")).put("contentTruncated", false)
                    .put("stickerId", payload.opt("stickerId") ?: JSONObject.NULL)
                    .put("createdAt", old?.optString("createdAt") ?: Instant.now().toString())
                    .put("deletedAt", if (deleting) Instant.now().toString() else JSONObject.NULL)
                    .put("canEdit", !deleting).put("canDelete", !deleting)
                replace("notes", id, note); kind = "small_note"
            }
            method in setOf("PUT", "DELETE") && route == "/api/v2/daily-moods" -> {
                val day = payload.getString("date")
                val old = rows("moods").find { it.getString("role") == "peng" && it.getString("date") == day }
                if ((old?.optLong("revision") ?: 0L) != expected) return error("REVISION_CONFLICT", 409)
                id = old?.getString("id") ?: "preview-mood-peng-${day.replace("-", "")}"
                val choice = objects(options).find { it.getString("moodKey") == payload.optString("moodKey") }
                if (!deleting && choice == null) return error("INVALID_MOOD", 400)
                replace("moods", id, JSONObject().put("id", id).put("role", "peng").put("date", day)
                    .put("revision", revision).put("moodKey", choice?.getString("moodKey") ?: "happy")
                    .put("emoji", choice?.getString("emoji") ?: "😊")
                    .put("deletedAt", if (deleting) Instant.now().toString() else JSONObject.NULL)
                    .put("canEdit", !deleting).put("canDelete", !deleting))
                kind = "daily_mood"
            }
            method == "PUT" && route == "/api/v2/question-answers" -> {
                val day = payload.optString("date", today)
                if (runCatching { LocalDate.parse(day) }.isFailure || day > today || payload.optString("assignmentId") != "day:$day") return error("INVALID_ASSIGNMENT", 400)
                if (day != today && rows("questionHistory").none { it.getString("date") == day } && !state.getJSONObject("answers").has(day)) return error("NOT_FOUND", 404)
                val old = state.getJSONObject("answers").optJSONObject(day)
                if ((old?.optLong("revision") ?: 0L) != expected) return error("REVISION_CONFLICT", 409)
                val text = payload.optString("text").trim()
                if (text.length !in 1..2000) return error("INVALID_ANSWER", 400)
                id = "preview-answer-peng-$day"; kind = "question_answer"
                state.getJSONObject("answers").put(day, JSONObject().put("text", text)
                    .put("revision", revision).put("id", id))
            }
            method == "PUT" && route == "/api/v2/profiles/peng" -> {
                if (state.optLong("profileRevision", 1) != expected) return error("REVISION_CONFLICT", 409)
                if (!payload.isNull("avatarAssetId") && payload.optString("avatarAssetId").isNotBlank()) return error("UI_PREVIEW_UNSUPPORTED")
                val name = payload.optString("name", state.getJSONObject("profiles").getString(actor)).trim()
                if (name.length !in 1..12) return error("INVALID_NAME", 400)
                id = "peng"; kind = "profile"
                state.getJSONObject("profiles").put("peng", name)
                state.put("profileRevision", revision)
            }
            method == "PUT" && route.startsWith("/api/v2/profiles/") -> return error("FORBIDDEN", 403)
            method == "PUT" && route == "/api/v2/start" -> {
                id = "couple-lab"; kind = "relationship"
                state.put("startDate", payload.getString("date")).put("startRevision", revision)
            }
            else -> return error("UI_PREVIEW_UNSUPPORTED")
        }
        result.put("id", id).put("kind", kind)
        val receipt = JSONObject().put("status", 200).put("result", result)
        rememberReceipt(operation, signature, receipt)
        save()
        return ok(JSONObject(receipt.toString()))
    }

    private fun read(route: String, q: Map<String, String>): Reply {
        val day = q["date"] ?: today
        val liveEntries = rows("entries").filter { !it.optBoolean("deleted") }
            .sortedByDescending { it.optString("date") + " " + it.optString("time") }
        return when {
            route == "/api/v2/home" -> ok(JSONObject().put("today", today).put("couple", couple())
                .put("entries", JSONArray(liveEntries)).put("storyCount", liveEntries.size))
            route == "/api/v2/couple" -> ok(couple())
            route == "/api/v2/catalogs" -> ok(JSONObject().put("catalogFormat", 1).put("catalogRevision", 1)
                .put("moods", JSONArray(listOf("开心", "想念", "感动", "安心", "撒娇", "委屈", "生气", "平静", "紧张", "期待", "心疼", "被惦记", "激动", "心花怒放", "幸福", "惊喜", "内疚", "火大", "满足", "向往", "好奇", "疑惑").mapIndexed { i, label ->
                    JSONObject().put("id", "preview-mood-$i").put("label", label).put("enabled", true)
                })).put("stickers", JSONArray()).put("stickerMedia", JSONObject()))
            route == "/api/v2/events" -> ok(JSONObject().put("events", JSONArray(rows("events").filter { it.isNull("deletedAt") })))
            route.startsWith("/api/v2/events/") -> rows("events").find { it.getString("id") == route.substringAfterLast('/') }
                ?.let { ok(JSONObject(it.toString())) } ?: error("NOT_FOUND", 404)
            route == "/api/v2/wishes" -> ok(JSONObject().put("wishes", JSONArray(rows("wishes").filter { it.isNull("deletedAt") }.map(::wishView))))
            route.startsWith("/api/v2/wishes/") -> rows("wishes").find { it.getString("id") == route.substringAfterLast('/') }
                ?.let { ok(wishView(it)) } ?: error("NOT_FOUND", 404)
            route == "/api/v2/wish-entries" -> ok(JSONObject().put("entries", JSONArray(liveEntries.map(::card))))
            route == "/api/v2/suggestions" -> ok(JSONObject().put("suggestions", JSONArray(rows("suggestions").map(::suggestionView))))
            route.startsWith("/api/v2/suggestions/") -> rows("suggestions").find { it.getString("id") == URLDecoder.decode(route.substringAfterLast('/'), "UTF-8") }
                ?.let { ok(suggestionView(it)) } ?: error("NOT_FOUND", 404)
            route == "/api/v2/album" -> ok(JSONObject().put("photos", JSONArray()).put("nextCursor", JSONObject.NULL)
                .put("total", 0).put("dayCounts", JSONObject()))
            route == "/api/v2/notifications" -> notificationList(q)
            route.startsWith("/api/v2/notifications/") -> {
                val target = route.endsWith("/target")
                val id = URLDecoder.decode(route.removePrefix("/api/v2/notifications/").removeSuffix(if (target) "/target" else ""), "UTF-8")
                val row = notifications().find { it.getString("id") == id }
                if (row == null) error("NOT_FOUND", 404)
                else if (target) ok(notificationTarget(row) ?: JSONObject().put("kind", "missing"))
                else ok(notificationView(row))
            }
            route == "/api/v2/read-receipts" -> ok(JSONObject().put("readReceipts", JSONArray(rows("readReceipts").map { JSONObject(it.toString()) })))
            route == "/api/v2/daily-moods" -> ok(moodView(day))
            route == "/api/v2/questions/today" -> ok(question(today, home = true))
            route == "/api/v2/questions" && q.containsKey("view") -> questionHistory(q)
            route == "/api/v2/questions" -> ok(question(day, home = false))
            route == "/api/v2/small-notes" -> {
                val notes = rows("notes").filter { it.isNull("deletedAt") && (!q.containsKey("date") || it.getString("date") == day) }
                    .sortedByDescending { it.optString("createdAt") }
                val start = q["cursor"]?.removePrefix("n")?.toIntOrNull() ?: 0
                ok(JSONObject().put("today", today).put("notes", JSONArray(notes.drop(start).take(20)))
                    .put("nextCursor", if (notes.size > start + 20) "n${start + 20}" else JSONObject.NULL)
                    .also { if (q.containsKey("date")) it.put("date", day) })
            }
            route.startsWith("/api/v2/small-notes/") -> rows("notes").find {
                it.getString("id") == URLDecoder.decode(route.substringAfter("/api/v2/small-notes/"), "UTF-8")
            }?.let { ok(JSONObject(it.toString())) } ?: error("NOT_FOUND", 404)
            route == "/api/v3/entry-days" -> {
                val dates = liveEntries.mapNotNull { it.optString("date").takeIf { value -> value.startsWith(q["month"] ?: "-") } }
                ok(JSONObject().put("snapshot", snapshot()).put("days", JSONArray(dates.groupingBy { it }.eachCount().toSortedMap().map { (d, count) ->
                    JSONObject().put("date", d).put("count", count)
                })).put("undatedCount", liveEntries.count { it.isNull("date") }))
            }
            route == "/api/v3/entries" -> {
                val filtered = liveEntries.filter { e ->
                    (!q.containsKey("date") || e.optString("date") == day) &&
                    (q["undated"] != "1" || e.isNull("date")) &&
                    (q["favorite"] != "1" || e.optBoolean("favorite")) &&
                    (!q.containsKey("author") || e.optString("owner_role") == q["author"]) &&
                    (!q.containsKey("q") || e.optString("text").contains(q.getValue("q"), ignoreCase = true)) &&
                    (!q.containsKey("from") || e.optString("date") >= q.getValue("from")) &&
                    (!q.containsKey("to") || e.optString("date") <= q.getValue("to"))
                }
                val start = q["cursor"]?.substringAfter('.')?.toIntOrNull() ?: 0
                val limit = q["limit"]?.toIntOrNull()?.coerceIn(1, 48) ?: 24
                ok(JSONObject().put("snapshot", snapshot()).put("entries", JSONArray(filtered.drop(start).take(limit).map(::card)))
                    .put("nextCursor", if (filtered.size > start + limit) "preview.${start + limit}" else JSONObject.NULL))
            }
            route.matches(Regex("/api/v3/entries/[^/]+/history")) -> ok(JSONObject().put("snapshot", snapshot()).put("history", JSONArray()).put("nextCursor", JSONObject.NULL))
            route.matches(Regex("/api/v2/entries/[^/]+/comments")) -> {
                val entryId = URLDecoder.decode(route.split('/')[4], "UTF-8")
                val entry = rows("entries").find { it.getString("id") == entryId }
                when {
                    entry == null -> error("NOT_FOUND", 404)
                    entry.optBoolean("deleted") -> error("ENTRY_DELETED", 409)
                    else -> ok(JSONObject().put("entryId", entryId).put("comments", JSONArray(rows("comments")
                        .filter { it.getString("entryId") == entryId && it.isNull("deletedAt") }
                        .sortedBy { it.getString("createdAt") }.map(::commentView))))
                }
            }
            route.startsWith("/api/v2/entry-comments/") -> {
                val row = rows("comments").find { it.getString("id") == URLDecoder.decode(route.substringAfterLast('/'), "UTF-8") }
                when {
                    row == null -> error("NOT_FOUND", 404)
                    liveEntries.none { it.getString("id") == row.getString("entryId") } -> error("ENTRY_DELETED", 409)
                    else -> ok(commentView(row))
                }
            }
            route == "/api/v2/entries" -> ok(JSONObject().put("entries", JSONArray(liveEntries)))
            route.matches(Regex("/api/v2/entries/[^/]+")) -> liveEntries.find { it.getString("id") == route.substringAfterLast('/') }
                ?.let { ok(JSONObject(it.toString())) } ?: error("NOT_FOUND", 404)
            route.startsWith("/api/v1/operations/") -> state.getJSONObject("receipts").optJSONObject(route.substringAfterLast('/'))
                ?.let { ok(JSONObject(it.toString())) } ?: error("NOT_FOUND", 404)
            route.matches(Regex("/api/v1/entries/[^/]+/history")) -> {
                val id = route.split('/')[4]
                if (rows("entries").none { it.getString("id") == id }) error("NOT_FOUND", 404)
                else ok(JSONObject().put("history", state.getJSONObject("entryHistory").optJSONArray(id) ?: JSONArray()))
            }
            route == "/api/v1/trash" -> ok(JSONObject().put("entries", JSONArray(rows("entries").filter { it.optBoolean("deleted") }.map {
                JSONObject().put("id", it.getString("id")).put("owner_role", it.getString("owner_role"))
                    .put("deleted_revision", it.getLong("revision")).put("deleted_at", it.getLong("deleted_at"))
            })))
            else -> error("UI_PREVIEW_UNSUPPORTED")
        }
    }

    private fun replace(key: String, id: String, value: JSONObject) {
        state.put(key, JSONArray(rows(key).filter { it.getString("id") != id } + value))
    }

    private fun wishView(wish: JSONObject): JSONObject = JSONObject(wish.toString()).apply {
        if (!has("entry")) put("entry", JSONObject.NULL)
        if (!has("deletedAt")) put("deletedAt", JSONObject.NULL)
        if (!has("addedBy")) put("addedBy", 0)
        if (!has("addedByRole")) put("addedByRole", actor)
        if (!has("completedByRole")) put("completedByRole", JSONObject.NULL)
        if (!has("completedAt")) put("completedAt", JSONObject.NULL)
        val linked = rows("entries").find { it.getString("id") == optString("entry") && !it.optBoolean("deleted") }
        put("entryAvailable", linked != null)
        put("entrySummary", linked?.optString("text")?.take(120) ?: JSONObject.NULL)
    }

    private fun commentView(comment: JSONObject): JSONObject = JSONObject(comment.toString()).apply {
        val editable = optString("role") == actor && isNull("deletedAt")
        put("canEdit", editable).put("canDelete", editable)
    }

    private fun suggestionView(suggestion: JSONObject): JSONObject = JSONObject(suggestion.toString()).apply {
        put("canEditDescription", optString("authorRole") == actor).put("canChangeStatus", actor == "peng")
    }

    private fun card(e: JSONObject): JSONObject {
        // A conservative character cap also satisfies the wire's 2,048-byte bound.
        val text = e.optString("text")
        val preview = text.take(450)
        return JSONObject(e.toString()).put("authorRole", e.getString("owner_role"))
            .put("textPreview", preview).put("textTruncated", preview.length < text.length)
    }

    private fun couple(): JSONObject = JSONObject().put("profiles", JSONArray(listOf("peng", "ping").map { role ->
        JSONObject().put("role", role).put("name", state.getJSONObject("profiles").getString(role))
            .put("avatarAssetId", JSONObject.NULL).put("revision", if (role == "peng") state.optLong("profileRevision", 1) else 1)
    })).put("start", JSONObject().put("date", state.getString("startDate")).put("revision", state.optLong("startRevision", 1)))
        .put("daysTogether", ChronoUnit.DAYS.between(LocalDate.parse(state.getString("startDate")), LocalDate.parse(today)) + 1)

    private fun moodView(day: String): JSONObject {
        val moods = rows("moods").filter { it.getString("date") == day }
        return JSONObject().put("today", today).put("date", day).put("options", options)
            .put("dailyMoods", JSONArray(moods.filter { it.isNull("deletedAt") }))
            .put("slots", JSONArray(listOf("peng", "ping").map { role ->
                val mood = moods.find { it.getString("role") == role }
                JSONObject().put("role", role).put("date", day).put("id", mood?.get("id") ?: JSONObject.NULL)
                    .put("revision", mood?.get("revision") ?: JSONObject.NULL).put("deletedAt", mood?.get("deletedAt") ?: JSONObject.NULL)
            }))
    }

    private fun question(day: String, home: Boolean): JSONObject {
        val answer = state.getJSONObject("answers").optJSONObject(day)
        val assignment = rows("questionHistory").find { it.getString("date") == day }
        val partner = assignment?.optString("partnerAnswer").orEmpty()
        val value = JSONObject().put("id", "day:$day").put("date", day)
            .put("question", assignment?.getString("question") ?: "今天有什么小事，让你想和对方分享？（示例）")
            .put("answered", JSONArray().put(answer != null).put(partner.isNotBlank()))
        if (!home) value.put("answers", JSONObject().also {
            if (answer != null) {
                it.put("0", answer.getString("text"))
                if (partner.isNotBlank()) it.put("1", partner)
            }
        })
            .put("ownRevision", answer?.get("revision") ?: JSONObject.NULL)
        return JSONObject().put("today", today).put("day", value)
    }

    private fun questionHistory(query: Map<String, String>): Reply {
        if (query["view"] !in setOf("all", "incomplete")) return error("INVALID_VIEW", 400)
        val cursor = query["cursor"]
        if (cursor != null && runCatching { LocalDate.parse(cursor) }.isFailure) return error("INVALID_CURSOR", 400)
        val dates = (rows("questionHistory").map { it.getString("date") } + state.getJSONObject("answers").keys().asSequence().toList())
            .distinct().filter { it < today }.sortedDescending()
        val all = dates.map { question(it, home = false).getJSONObject("day") }
        fun incomplete(row: JSONObject) = row.getJSONArray("answered").let { !it.getBoolean(0) || !it.getBoolean(1) }
        val selected = all.filter { (query["view"] == "all" || incomplete(it)) && (cursor == null || it.getString("date") < cursor) }
        val page = selected.take(20)
        return ok(JSONObject().put("today", today).put("items", JSONArray(page))
            .put("nextCursor", if (selected.size > page.size) page.last().getString("date") else JSONObject.NULL)
            .put("total", all.size).put("incompleteCount", all.count(::incomplete)))
    }

    private fun seedNotifications(): JSONArray {
        val now = Instant.now()
        fun notice(id: String, type: String, entity: String, target: String, minutes: Long, preview: String) = JSONObject()
            .put("id", id).put("revision", 1).put("recipientRole", actor).put("actorRole", "ping")
            .put("type", type).put("entityType", entity).put("entityId", target).put("parentEntityId", JSONObject.NULL)
            .put("createdAt", now.minusSeconds(minutes * 60).toString()).put("readAt", JSONObject.NULL)
            .put("preview", preview).put("metadata", JSONObject())
        return JSONArray()
            .put(notice("preview-notification-entry-comment", "entry_comment_created", "entry_comment", "preview-comment-ping", 1,
                "【示例留言】我也想把这一天记住。").put("parentEntityId", "preview-entry-1")
                .put("metadata", JSONObject().put("count", 1).put("commentIds", JSONArray().put("preview-comment-ping"))))
            .put(notice("preview-notification-note", "small_note_created", "small_note", "note:ping:preview-1", 2,
                "【示例纸条】忙完记得休息，也记得和我说说今天呀。"))
            .put(notice("preview-notification-entry", "entry_created", "entry", "preview-entry-2", 3,
                "【示例日记】看到一片很好看的云，就想发给你。"))
    }

    private fun seed(): JSONObject {
        val day = LocalDate.parse(today)
        fun entry(id: String, role: String, offset: Long, time: String, text: String, why: String) = JSONObject()
            .put("id", id).put("apiVersion", 2).put("owner_role", role).put("authorRole", role).put("revision", 1).put("orderRevision", 1)
            .put("date", day.minusDays(offset).toString()).put("time", time).put("text", text).put("why", why)
            .put("mood", JSONObject.NULL).put("moodOptionId", JSONObject.NULL).put("stickerId", JSONObject.NULL)
            .put("favorite", id == "preview-entry-2").put("memorial", false).put("sample", false).put("photos", JSONArray())
        return JSONObject().put("generation", 1).put("receipts", JSONObject()).put("answers", JSONObject())
            .put("profiles", JSONObject().put("peng", "成员一").put("ping", "成员二"))
            .put("startDate", day.minusDays(100).toString())
            .put("entries", JSONArray()
                .put(entry("preview-entry-1", "peng", 0, "18:30", "【示例日记】一起慢慢散步的一天。\n\n路上聊了好多小事，回到家还记得你笑起来的样子。普通的一天，也有想好好留下的瞬间。", "因为平凡的日子里，也藏着很多心动。"))
                .put(entry("preview-entry-2", "ping", 0, "12:20", "【示例日记】看到一片很好看的云，就想发给你。", "第一时间想与你分享。"))
                .put(entry("preview-entry-3", "peng", 1, "20:10", "【示例日记】下班回家的路上，听到了熟悉的歌。\n这段长一点的文字用于检查中文换行、段间距和滚动阅读体验。", "")))
            .put("notes", JSONArray().put(JSONObject().put("id", "note:ping:preview-1").put("role", "ping").put("date", today)
                .put("content", "【示例纸条】忙完记得休息，也记得和我说说今天呀。")
                .put("revision", 1).put("stickerId", JSONObject.NULL).put("deletedAt", JSONObject.NULL).put("contentTruncated", false)
                .put("createdAt", Instant.now().toString()).put("canEdit", false).put("canDelete", false)))
            .put("moods", JSONArray().put(JSONObject().put("id", "preview-mood-ping").put("role", "ping").put("date", today)
                .put("revision", 1).put("moodKey", "missing").put("emoji", "🥹").put("deletedAt", JSONObject.NULL).put("canEdit", false)))
            .put("events", JSONArray().put(JSONObject().put("id", "preview-meeting").put("title", "下一次见面（示例）")
                .put("date", day.plusDays(10).toString()).put("endDate", "").put("annual", false).put("meeting", true).put("revision", 1)
                .put("deletedAt", JSONObject.NULL)))
            .put("wishes", JSONArray().put(JSONObject().put("id", "preview-wish").put("title", "一起看海（示例）")
                .put("text", "一起看海（示例）").put("done", JSONObject.NULL).put("revision", 1)))
    }

    companion object {
        private fun storage(context: Context) = AtomicFile(File(context.filesDir, "offline-preview-state.json"))
        private fun readState(context: Context): String? {
            val file = storage(context)
            return try { file.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() } }
            catch (missing: FileNotFoundException) { if (file.baseFile.exists()) throw missing else null }
        }
        private fun writeState(context: Context, serialized: String) {
            val file = storage(context).baseFile.toPath()
            val pending = Files.createTempFile(file.parent, "offline-preview-state-", ".tmp")
            try {
                pending.toFile().outputStream().use { output ->
                    output.write(serialized.toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
                // AtomicFile's legacy rename cannot replace the existing file on the Windows host.
                Files.move(pending, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                check(readState(context) == serialized) { "UI_PREVIEW_LOCAL_SAVE_FAILED" }
            } finally {
                Files.deleteIfExists(pending)
            }
        }
    }
}
