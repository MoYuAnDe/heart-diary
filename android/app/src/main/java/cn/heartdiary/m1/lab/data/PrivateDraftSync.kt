package cn.heartdiary.m1.lab.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import android.provider.Settings
import androidx.room.withTransaction
import cn.heartdiary.m1.lab.auth.ContentProtection
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.sync.LabApi
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.ScopeFence
import cn.heartdiary.m1.lab.media.LocalOriginal
import cn.heartdiary.m1.lab.media.OriginalStore
import cn.heartdiary.m1.lab.sync.PrivateDraftHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class PrivateDraftEdit(
    val kind: String,
    val draftId: String,
    val targetId: String? = null,
    val content: JSONObject? = null,
    val files: List<LocalOriginal> = emptyList(),
    val operationId: String? = null,
    val legacy: Boolean = false,
    val cleared: Boolean = false,
)

internal class PrivateDraftRemote(
    val kind: String,
    val draftId: String,
    val targetId: String?,
    val content: JSONObject?,
    val files: List<LocalOriginal>,
    val mutationId: String,
    val parentMutationId: String?,
    val editedAt: Long?,
    val state: String,
    val sourceId: String,
    val seq: Long,
    val operationId: String?,
)

class PrivateDraftSubmission internal constructor(val draftId: String, val mutationId: String) {
    init { require(draftId.matches(draftIdPattern) && mutationId.matches(draftIdPattern)) }
    override fun toString() = "PrivateDraftSubmission(protected)"
}

internal enum class PrivateDraftStatus { LOCAL, SYNCING, SYNCED, RETRY, AUTH }

private val draftIdPattern = Regex("[A-Za-z0-9_-]{1,80}")
private val targetIdPattern = Regex("[A-Za-z0-9_:.@-]{1,160}")
private val hashPattern = Regex("[a-f0-9]{64}")
private val kinds = setOf("diary", "notes", "questions", "comments", "album-comments", "wishes", "suggestions", "couple", "events", "moods", "album", "monthly")
private val mimes = setOf("image/png", "image/jpeg", "image/webp")
private const val MAX_MUTATION_BYTES = 1_220_000
private const val MAX_CACHE_BYTES = 1_220_000
private const val CACHE_CHUNK_CHARS = 120_000

private fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else getString(key)
private fun JSONObject.longOrNull(key: String): Long? = if (isNull(key)) null else getLong(key)
private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)
private fun jsonEqual(a: Any?, b: Any?): Boolean = when {
    a is JSONObject && b is JSONObject -> a.length() == b.length() && a.keys().asSequence().all { b.has(it) && jsonEqual(a.opt(it), b.opt(it)) }
    a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { jsonEqual(a.opt(it), b.opt(it)) }
    else -> a == b
}

/** The encrypted queue and the editor data share the same Room transaction on capture.
 * The network lane uses an identity stamp without the transient editor generation. */
internal class PrivateDraftSync(
    private val context: Context,
    private val db: LabDatabase,
    private val protection: ContentProtection,
    private val originals: OriginalStore,
    private val api: LabApi,
    private val isCurrentOperation: (RequestStamp) -> Boolean,
    private val pageSession: suspend (RequestStamp) -> MediaSession,
) {
    private val fence = ScopeFence(db)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val runner = Mutex()
    private val writes = ConcurrentHashMap<String, Any>()
    private val statusLock = Any()
    private var localGeneration = 0L
    private val mutableStatus = MutableStateFlow(PrivateDraftStatus.LOCAL)
    val status: StateFlow<PrivateDraftStatus> = mutableStatus
    private val mutableApplied = MutableStateFlow(0L)
    val applied: StateFlow<Long> = mutableApplied

    @Volatile var applyRemote: (suspend (RequestStamp, PrivateDraftRemote, () -> Boolean) -> Boolean)? = null
    @Volatile var migrateLocal: (suspend (RequestStamp, () -> Boolean) -> Unit)? = null
    @Volatile var reconcileLocalOperations: (suspend (RequestStamp, () -> Boolean) -> Unit)? = null

    fun changed() { wake.trySend(Unit) }
    fun localReconciled() { mutableApplied.value++; changed() }

    private fun supported(stamp: RequestStamp) = stamp.accountKey in setOf("peng", "ping")
    private fun namespace(stamp: RequestStamp) = "private-drafts|${stamp.datasetEpoch}|"
    private fun prefix(stamp: RequestStamp) = namespace(stamp) + "draft|"
    private fun draftKey(stamp: RequestStamp, kind: String, draftId: String): String {
        require(kind in kinds && draftId.matches(draftIdPattern))
        return "${prefix(stamp)}$kind|$draftId"
    }
    private fun fileKey(stamp: RequestStamp, hash: String): String {
        require(hash.matches(hashPattern))
        return namespace(stamp) + "file|$hash"
    }

    private fun decode(account: AccountRow, row: CacheRow) = JSONObject(
        protection.decrypt(account.accountKey, account.wrappedKey, row.entryId, row.contentCipher)
    )
    private suspend fun read(account: AccountRow, key: String): JSONObject? = db.drafts().cached(account.accountKey, key)?.let { decode(account, it) }
    private suspend fun save(account: AccountRow, key: String, value: JSONObject) {
        val cipher = protection.encrypt(account.accountKey, account.wrappedKey, key, value.toString())
        db.drafts().cache(CacheRow(account.accountKey, key, 1, cipher))
    }
    private fun chunks(key: String) = "private-draft-chunk|$key|"

    private suspend fun ledger(account: AccountRow, key: String): DraftLedger {
        val stored = read(account, key) ?: return DraftLedger()
        val count = stored.optInt("chunks", 0)
        if (count == 0) return DraftLedger(stored)
        check(count in 1..100)
        val text = buildString {
            repeat(count) { append(checkNotNull(read(account, chunks(key) + it)).getString("data")) }
        }
        return DraftLedger(JSONObject(text))
    }

    private suspend fun saveLedger(account: AccountRow, key: String, ledger: DraftLedger) {
        val text = ledger.value.toString()
        db.drafts().dropCacheFamily(account.accountKey, chunks(key))
        if (text.toByteArray(Charsets.UTF_8).size <= MAX_CACHE_BYTES) {
            save(account, key, ledger.value)
            return
        }
        // Keep each encrypted Room row small enough for an Android cursor window.
        var start = 0
        var count = 0
        while (start < text.length) {
            var end = minOf(text.length, start + CACHE_CHUNK_CHARS)
            if (end < text.length && text[end - 1].isHighSurrogate()) end--
            save(account, chunks(key) + count++, JSONObject().put("data", text.substring(start, end)))
            start = end
        }
        save(account, key, JSONObject().put("chunks", count))
    }

    private fun localWrite(stamp: RequestStamp, key: String) {
        synchronized(statusLock) {
            writes["${stamp.accountKey}|$key"] = Any()
            localGeneration++
            mutableStatus.value = PrivateDraftStatus.LOCAL
        }
        changed()
    }
    private fun bootCount() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    private fun identity(stamp: RequestStamp) = stamp.copy(entityId = null, draftRevision = null, submitRevision = null, mediaGeneration = null)

    private suspend fun <T> transaction(stamp: RequestStamp, current: () -> Boolean = { true }, action: suspend (AccountRow) -> T): T = db.withTransaction {
        check(current() && isCurrentOperation(stamp) && fence.current(stamp)) { "STALE_PRIVATE_DRAFT_SCOPE" }
        val account = checkNotNull(db.sessions().account(stamp.accountKey))
        val result = action(account)
        check(current() && isCurrentOperation(stamp) && fence.current(stamp)) { "STALE_PRIVATE_DRAFT_SCOPE" }
        result
    }

    suspend fun record(stamp: RequestStamp, draft: PrivateDraftEdit) {
        if (!supported(stamp)) return
        transaction(stamp) { record(stamp, it, draft) }
    }

    /** Call from the business write transaction. The database fence also guards migration. */
    suspend fun record(stamp: RequestStamp, account: AccountRow, draft: PrivateDraftEdit) {
        if (!supported(stamp)) return
        check(account.accountKey == stamp.accountKey && account.datasetEpoch == stamp.datasetEpoch && fence.current(stamp))
        val key = draftKey(stamp, draft.kind, draft.draftId)
        require(draft.targetId == null || draft.targetId.matches(targetIdPattern))
        require(draft.files.size <= 64 && draft.files.all {
            it.accountKey == stamp.accountKey && it.datasetEpoch == stamp.datasetEpoch && it.bucket == "drafts" &&
                it.sha256.matches(hashPattern) && it.mime in mimes && it.assetId.matches(draftIdPattern)
        })
        require(if (draft.content == null) {
            draft.files.isEmpty() && (if (draft.cleared) draft.operationId == null else draft.operationId?.matches(draftIdPattern) == true)
        } else !draft.cleared && draft.operationId == null)
        val ledger = ledger(account, key)
        val parent = (ledger.sending ?: ledger.localHead)?.getString("mutationId") ?: ledger.applied
        if (draft.cleared && (parent == null || ledger.sending == null &&
                ledger.remote?.getString("mutationId")?.let { it != parent } == true)) {
            // Drop unsent input and leave an independent remote edit available.
            if (ledger.next != null || ledger.blocked) {
                ledger.next = null
                ledger.blocked = false
                saveLedger(account, key, ledger)
                localWrite(stamp, key)
            }
            return
        }
        if (draft.legacy && ledger.value.length() != 0) return
        val wireContent = draft.content?.let {
            JSONObject().put("body", it).put("fileMimes", JSONArray(draft.files.map { file -> file.mime }))
                .put("fileAssets", JSONArray(draft.files.map { file -> file.assetId }))
        }
        val hashes = JSONArray(draft.files.map { it.sha256 })
        val state = when {
            draft.cleared -> "deleted"
            wireContent == null -> "complete"
            else -> "active"
        }
        val existing = ledger.next ?: ledger.sending ?: ledger.localHead ?: ledger.remote?.takeIf { it.stringOrNull("mutationId") == ledger.applied }
        if (existing != null && existing.getString("state") == state && existing.stringOrNull("targetId") == draft.targetId &&
            existing.stringOrNull("operationId") == draft.operationId && jsonEqual(existing.opt("content"), wireContent ?: JSONObject.NULL) &&
            jsonEqual(existing.opt("attachments"), hashes)) {
            if (ledger.blocked) {
                ledger.blocked = false
                saveLedger(account, key, ledger)
                localWrite(stamp, key)
            }
            return
        }

        val editedAt = if (draft.legacy) null else read(account, namespace(stamp) + "clock")?.let {
            PrivateDraftClock(it.getLong("serverTime"), it.getInt("boot"), it.getLong("elapsed")).editedAt(bootCount(), SystemClock.elapsedRealtime())
        }
        val mutation = JSONObject().put("mutationId", UUID.randomUUID().toString())
            .put("parentMutationId", parent ?: JSONObject.NULL).put("editedAt", editedAt ?: JSONObject.NULL)
            .put("targetId", draft.targetId ?: JSONObject.NULL).put("state", state)
            .put("content", wireContent ?: JSONObject.NULL).put("attachments", hashes)
            .also { if (draft.operationId != null) it.put("operationId", draft.operationId) }
        ledger.blocked = mutation.toString().toByteArray(Charsets.UTF_8).size > MAX_MUTATION_BYTES
        ledger.next = mutation.takeUnless { ledger.blocked }
        ledger.clearHidden()
        if (!ledger.blocked) for (file in draft.files) save(account, fileKey(stamp, file.sha256), originals.encode(file))
        saveLedger(account, key, ledger)
        localWrite(stamp, key)
    }

    suspend fun hide(stamp: RequestStamp, kind: String, draftId: String) {
        if (!supported(stamp)) return
        transaction(stamp) { hide(stamp, it, kind, draftId) }
    }

    suspend fun hide(stamp: RequestStamp, account: AccountRow, kind: String, draftId: String) {
        if (!supported(stamp)) return
        check(account.accountKey == stamp.accountKey && account.datasetEpoch == stamp.datasetEpoch && fence.current(stamp))
        val key = draftKey(stamp, kind, draftId)
        val ledger = ledger(account, key)
        ledger.hide()
        saveLedger(account, key, ledger)
        localWrite(stamp, key)
    }

    suspend fun matchingSubmissionLocked(stamp: RequestStamp, account: AccountRow, kind: String, draftId: String, content: JSONObject, files: List<LocalOriginal> = emptyList()): PrivateDraftSubmission? {
        if (!supported(stamp) || account.accountKey != stamp.accountKey || account.datasetEpoch != stamp.datasetEpoch || !fence.current(stamp)) return null
        val ledger = ledger(account, draftKey(stamp, kind, draftId))
        val remote = ledger.remote ?: return null
        if (ledger.blocked || ledger.next != null || ledger.sending != null || !sameActiveContent(remote, content, files)) return null
        return PrivateDraftSubmission(draftId, remote.getString("mutationId"))
    }

    suspend fun confirmedLocalMutationLocked(stamp: RequestStamp, account: AccountRow, kind: String, draftId: String, content: JSONObject, files: List<LocalOriginal> = emptyList()): String? {
        if (!supported(stamp) || account.accountKey != stamp.accountKey || account.datasetEpoch != stamp.datasetEpoch || !fence.current(stamp)) return null
        return ledger(account, draftKey(stamp, kind, draftId)).localHead
            ?.takeIf { sameActiveContent(it, content, files) }?.getString("mutationId")
    }

    private fun sameActiveContent(mutation: JSONObject, content: JSONObject, files: List<LocalOriginal>): Boolean {
        if (mutation.getString("state") != "active") return false
        val wireContent = mutation.getJSONObject("content")
        return jsonEqual(wireContent.getJSONObject("body"), content) &&
            mutation.getJSONArray("attachments").strings() == files.map { it.sha256 } &&
            wireContent.getJSONArray("fileMimes").strings() == files.map { it.mime } &&
            wireContent.getJSONArray("fileAssets").strings() == files.map { it.assetId }
    }

    suspend fun prepareSubmission(stamp: RequestStamp, kind: String, draftId: String, content: JSONObject, files: List<LocalOriginal> = emptyList()): PrivateDraftSubmission? {
        if (!supported(stamp)) return null
        return transaction(stamp) { matchingSubmissionLocked(stamp, it, kind, draftId, content, files) }
    }

    suspend fun markAppliedLocked(stamp: RequestStamp, account: AccountRow, remote: PrivateDraftRemote) {
        check(account.accountKey == stamp.accountKey && account.datasetEpoch == stamp.datasetEpoch && fence.current(stamp))
        val key = draftKey(stamp, remote.kind, remote.draftId)
        val ledger = ledger(account, key)
        if (ledger.remote?.getString("mutationId") != remote.mutationId || ledger.applied == remote.mutationId) return
        ledger.markApplied(remote.mutationId)
        saveLedger(account, key, ledger)
    }

    /** One foreground lane; a connectivity event accelerates the next real service request. */
    suspend fun foreground(scope: RequestStamp, visible: () -> Boolean) {
        val stamp = identity(scope)
        if (!supported(stamp)) return
        fun current() = visible() && isCurrentOperation(stamp)
        runner.withLock {
            if (!current()) return@withLock
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) { changed() } }
            val watching = runCatching { connectivity.registerDefaultNetworkCallback(network) }.isSuccess
            var migrated = false
            var retry = 5_000L
            try {
                while (current()) {
                    val generation = synchronized(statusLock) {
                        mutableStatus.value = PrivateDraftStatus.SYNCING
                        localGeneration
                    }
                    val result = try {
                        if (!migrated) {
                            migrateLocal?.invoke(stamp, ::current)
                            migrated = true
                        }
                        sync(stamp, ::current)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: PrivateDraftHttpException) {
                        if (e.status in setOf(401, 403)) PrivateDraftStatus.AUTH else PrivateDraftStatus.RETRY
                    } catch (_: Exception) {
                        PrivateDraftStatus.RETRY
                    }
                    if (!current()) break
                    val outcome = synchronized(statusLock) {
                        val state = if (result == PrivateDraftStatus.SYNCED && generation != localGeneration) PrivateDraftStatus.LOCAL else result
                        mutableStatus.value = state
                        state
                    }
                    if (outcome == PrivateDraftStatus.AUTH) return@withLock
                    val wait = when (outcome) {
                        PrivateDraftStatus.RETRY -> retry.also { retry = (retry * 2).coerceAtMost(120_000L) }
                        PrivateDraftStatus.LOCAL -> 4_000L.also { retry = 5_000L }
                        else -> 30_000L.also { retry = 5_000L }
                    }
                    if (withTimeoutOrNull(wait) { wake.receive() } != null) {
                        while (current() && withTimeoutOrNull(900L) { wake.receive() } != null) { /* coalesce durable edits */ }
                    }
                }
            } finally {
                if (watching) runCatching { connectivity.unregisterNetworkCallback(network) }
                if (mutableStatus.value == PrivateDraftStatus.SYNCING) mutableStatus.value = PrivateDraftStatus.LOCAL
            }
        }
    }

    private suspend fun sync(stamp: RequestStamp, current: () -> Boolean): PrivateDraftStatus {
        val pullError = try {
            pull(stamp, current)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!current() || e is PrivateDraftHttpException && e.status in setOf(401, 403)) throw e
            e
        }
        var failed = try {
            reconcileLocalOperations?.invoke(stamp, current)
            false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            true
        }
        if (pullError != null) throw pullError
        val keys = transaction(stamp, current) { account -> db.drafts().cacheKeys(account.accountKey, prefix(stamp)) }
        var waiting = false
        for (key in keys) {
            try {
                send(stamp, key, current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is PrivateDraftHttpException && e.status in setOf(401, 403)) throw e
                failed = true
            }
            try {
                if (!apply(stamp, key, current)) waiting = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is PrivateDraftHttpException && e.status in setOf(401, 403)) throw e
                failed = true
            }
        }
        return when { failed -> PrivateDraftStatus.RETRY; waiting -> PrivateDraftStatus.LOCAL; else -> PrivateDraftStatus.SYNCED }
    }

    private suspend fun reply(stamp: RequestStamp, method: String, path: String, current: () -> Boolean, body: JSONObject? = null): Pair<JSONObject, PrivateDraftClock?> {
        check(current())
        val session = pageSession(stamp)
        check(current())
        val before = SystemClock.elapsedRealtime()
        val reply = api.call(method, path, session.token, body?.toString())
        val after = SystemClock.elapsedRealtime()
        check(current())
        if (reply.status != 200) throw PrivateDraftHttpException(reply.status)
        return reply.body to PrivateDraftClock.sample(reply.body.getLong("serverTime"), bootCount(), before, after)
    }

    private suspend fun storeClock(stamp: RequestStamp, account: AccountRow, clock: PrivateDraftClock?) {
        if (clock != null) save(account, namespace(stamp) + "clock", JSONObject().put("serverTime", clock.serverTime).put("boot", clock.boot).put("elapsed", clock.elapsed))
    }

    private suspend fun pull(stamp: RequestStamp, current: () -> Boolean) {
        val cursorKey = namespace(stamp) + "cursor"
        var cursor = transaction(stamp, current) { read(it, cursorKey)?.getLong("seq") ?: 0L }
        for (page in 0 until 16) {
            val (body, clock) = reply(stamp, "GET", "/api/v2/private-drafts?after=$cursor", current)
            val rows = body.getJSONArray("rows")
            val nextCursor = body.getLong("cursor")
            val more = body.getBoolean("more")
            check(nextCursor >= cursor && (!more || nextCursor > cursor))
            transaction(stamp, current) { account ->
                storeClock(stamp, account, clock)
                var previous = cursor
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    val sequence = row.getLong("seq")
                    check(sequence > previous && sequence <= nextCursor)
                    previous = sequence
                    val key = draftKey(stamp, row.getString("kind"), row.getString("draftId"))
                    val ledger = ledger(account, key)
                    ledger.observe(row)
                    saveLedger(account, key, ledger)
                }
                save(account, cursorKey, JSONObject().put("seq", nextCursor))
            }
            cursor = nextCursor
            if (!more) return
        }
        changed()
    }

    private suspend fun send(stamp: RequestStamp, key: String, current: () -> Boolean) {
        val kind = key.substringBeforeLast('|').substringAfterLast('|')
        val mutation = transaction(stamp, current) { account ->
            val ledger = ledger(account, key)
            val discarded = ledger.discardInvalidPending { row ->
                row.optString("state") == "active" && runCatching {
                    val body = row.getJSONObject("content").getJSONObject("body")
                    val hasFiles = row.getJSONArray("attachments").length() > 0
                    if (kind == "diary") {
                        body.isNull("sharedRevision") && !hasDiaryDraftContent(body.getJSONObject("fields"),
                            body.getLong("createdAt"), hasFiles, body.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME))
                    } else !hasFormDraftContent(kind, body, hasFiles)
                }.getOrDefault(false)
            }
            val promote = ledger.sending == null && ledger.next != null
            check(!ledger.blocked || ledger.sending != null) { "PRIVATE_DRAFT_SIZE_LIMIT" }
            ledger.promote().also { if (discarded || promote) saveLedger(account, key, ledger) }
        } ?: return
        val id = key.substringAfterLast('|')
        val sentId = mutation.getString("mutationId")
        suspend fun stillSending() = transaction(stamp, current) { account -> ledger(account, key).sending?.getString("mutationId") == sentId }
        for (hash in mutation.getJSONArray("attachments").strings().distinct()) {
            if (!stillSending()) return
            val session = pageSession(stamp)
            if (api.hasPrivateDraftFile(hash, session.token, current)) continue
            val local = checkNotNull(localFile(stamp, hash, current)) { "PRIVATE_DRAFT_ORIGINAL_UNAVAILABLE" }
            val fileStamp = stamp.copy(entityId = id, draftRevision = 0)
            val store = originalStore(fileStamp, current)
            withContext(Dispatchers.IO) {
                store.openVerified(session.account, local, fileStamp).use { original ->
                    api.putPrivateDraftFile(hash, session.token, original.file, current)
                }
            }
        }
        if (!stillSending()) return
        val (body, clock) = reply(stamp, "PUT", "/api/v2/private-drafts/$kind/$id", current, mutation)
        val winner = body.getJSONObject("current")
        check(winner.getString("kind") == kind && winner.getString("draftId") == id)
        transaction(stamp, current) { account ->
            val ledger = ledger(account, key)
            ledger.acknowledge(sentId, winner)
            saveLedger(account, key, ledger)
            storeClock(stamp, account, clock)
            if (ledger.next != null) changed()
        }
    }

    private suspend fun apply(stamp: RequestStamp, key: String, current: () -> Boolean): Boolean {
        val writeKey = "${stamp.accountKey}|$key"
        val version = writes[writeKey]
        fun unchanged() = current() && writes[writeKey] === version
        val (pending, candidate) = transaction(stamp, current) { account ->
            val ledger = ledger(account, key)
            (ledger.blocked || ledger.sending != null || ledger.next != null) to ledger.remote?.takeUnless { it.getString("mutationId") in listOf(ledger.applied, ledger.hidden) }
        }
        if (pending) return false
        val row = candidate ?: return true
        if (!unchanged()) return false
        val adapter = applyRemote ?: return false
        val content = row.optJSONObject("content")
        val files = if (content == null) emptyList() else remoteFiles(stamp, row, content, current)
        val remote = PrivateDraftRemote(
            row.getString("kind"), row.getString("draftId"), row.stringOrNull("targetId"), content?.getJSONObject("body"), files,
            row.getString("mutationId"), row.stringOrNull("parentMutationId"), row.longOrNull("editedAt"), row.getString("state"),
            row.getString("sourceId"), row.getLong("seq"), row.stringOrNull("operationId"),
        )
        if (!unchanged() || !adapter(stamp, remote, ::unchanged)) return false
        transaction(stamp, current) { markAppliedLocked(stamp, it, remote) }
        mutableApplied.value++
        return true
    }

    private suspend fun localFile(stamp: RequestStamp, hash: String, current: () -> Boolean): LocalOriginal? {
        val file = transaction(stamp, current) { account ->
            read(account, fileKey(stamp, hash))?.let(originals::decode)?.takeIf {
                it.sha256 == hash && it.accountKey == stamp.accountKey && it.datasetEpoch == stamp.datasetEpoch && it.bucket == "drafts"
            }
        } ?: return null
        return withContext(Dispatchers.IO) {
            check(current())
            file.takeIf { it.cipherFile.length() == it.cipherBytes && originals.hash(it.cipherFile) == it.cipherSha256 }
        }
    }

    private fun originalStore(stamp: RequestStamp, current: () -> Boolean) = OriginalStore(context, protection) {
        it == stamp && current() && isCurrentOperation(it)
    }

    private suspend fun remoteFiles(stamp: RequestStamp, row: JSONObject, content: JSONObject, current: () -> Boolean): List<LocalOriginal> {
        val hashes = row.getJSONArray("attachments").strings()
        val fileMimes = content.getJSONArray("fileMimes").strings()
        val assets = content.getJSONArray("fileAssets").strings()
        check(hashes.size <= 64 && hashes.size == fileMimes.size && hashes.size == assets.size)
        check(assets.all(draftIdPattern::matches) && fileMimes.all { it in mimes })
        val fileStamp = stamp.copy(entityId = row.getString("draftId"), draftRevision = 0)
        return hashes.mapIndexed { index, hash ->
            val mime = fileMimes[index]
            val local = localFile(stamp, hash, current)?.takeIf { it.mime == mime } ?: run {
                val session = pageSession(stamp)
                val store = originalStore(fileStamp, current)
                val received = api.readPrivateDraftFile(hash, session.token, current) { input ->
                    if (mime == "image/webp") store.copyStickerOriginal(input, mime, session.account, fileStamp, "private-draft-sync")
                    else store.copyOriginal(input, mime, session.account, fileStamp, hash, "private-draft-sync")
                }
                if (received.sha256 != hash) {
                    store.discardUnpublished(received)
                    error("PRIVATE_DRAFT_FILE_HASH")
                }
                transaction(stamp, current) { account -> save(account, fileKey(stamp, hash), originals.encode(received)) }
                received
            }
            local.copy(assetId = assets[index])
        }
    }
}
