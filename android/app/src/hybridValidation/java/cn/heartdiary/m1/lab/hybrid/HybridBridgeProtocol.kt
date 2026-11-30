package cn.heartdiary.m1.lab.hybrid

import android.util.JsonReader
import android.util.JsonToken
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.checkedEntryId
import java.io.StringReader
import java.time.LocalDate
import java.time.YearMonth

/** Read-only capability contract. No URL, HTTP method, role, token or mutation is accepted. */
internal sealed interface HybridReadQuery {
    data object SessionStatus : HybridReadQuery
    data class DiaryList(val from: String, val to: String, val limit: Int, val cursor: String?) : HybridReadQuery
    data class DiaryEntry(val id: String) : HybridReadQuery
    data class CalendarMonth(val month: String) : HybridReadQuery
}

internal enum class HybridBridgeError {
    UNTRUSTED_ORIGIN, SUBFRAME_NOT_ALLOWED, MESSAGE_TOO_LARGE, MALFORMED_MESSAGE,
    UNSUPPORTED_TYPE, INVALID_PAYLOAD, NO_AUTHORIZED_PAGE, STALE_SESSION, STALE_PAGE,
    DUPLICATE_REQUEST, PAGE_REQUEST_LIMIT, DATA_PORT_NOT_CONNECTED, READ_FAILED, RESPONSE_TOO_LARGE
}

internal class HybridBridgeTicket internal constructor(
    val requestId: String,
    val sessionId: String,
    val pageId: String,
    val type: String,
    val query: HybridReadQuery,
    internal val page: PageStamp,
) {
    override fun toString() = "HybridBridgeTicket(protected)"
}

internal sealed interface HybridBridgeAcceptance {
    data class Accepted(val ticket: HybridBridgeTicket) : HybridBridgeAcceptance
    data class Rejected(val code: HybridBridgeError) : HybridBridgeAcceptance
}

private data class Envelope(val requestId: String, val sessionId: String, val pageId: String, val type: String, val query: HybridReadQuery)
private class InvalidMessage(val code: HybridBridgeError) : Exception(code.name)
private data class NumberLiteral(val value: String)
private fun invalid(code: HybridBridgeError = HybridBridgeError.MALFORMED_MESSAGE): Nothing = throw InvalidMessage(code)

private const val MAX_REQUEST_BYTES = 16_384
private const val MAX_PAGE_REQUESTS = 512
private val identifiers = Regex("[A-Za-z0-9_-]{1,80}")
private val requestIds = Regex("[A-Za-z0-9_-]{1,64}")
private val positiveInteger = Regex("(?:0|[1-9][0-9]*)")
private val envelopeFields = setOf("protocolVersion", "requestId", "sessionId", "pageId", "type", "payload")

/** JsonReader is deliberately strict; duplicate keys are rejected explicitly. JSONObject's
 * coercing getters and permissive parser must not decide which capability is authorized. */
private fun decodeMessage(raw: String): Envelope {
    if (raw.length > MAX_REQUEST_BYTES || raw.toByteArray(Charsets.UTF_8).size > MAX_REQUEST_BYTES) {
        invalid(HybridBridgeError.MESSAGE_TOO_LARGE)
    }
    try {
        JsonReader(StringReader(raw)).use { reader ->
            reader.isLenient = false
            if (reader.peek() != JsonToken.BEGIN_OBJECT) invalid()
            reader.beginObject()
            val fields = mutableMapOf<String, Any?>()
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (name !in envelopeFields || fields.containsKey(name)) invalid()
                fields[name] = if (name == "payload") readPayload(reader) else readScalar(reader)
            }
            reader.endObject()
            if (reader.peek() != JsonToken.END_DOCUMENT || fields.keys != envelopeFields) invalid()
            if ((fields["protocolVersion"] as? NumberLiteral)?.value != "1") invalid()
            val request = (fields["requestId"] as? String)?.takeIf(requestIds::matches) ?: invalid()
            val session = (fields["sessionId"] as? String)?.takeIf(identifiers::matches) ?: invalid()
            val page = (fields["pageId"] as? String)?.takeIf(identifiers::matches) ?: invalid()
            val type = fields["type"] as? String ?: invalid()
            @Suppress("UNCHECKED_CAST")
            val payload = fields["payload"] as? Map<String, Any?> ?: invalid()
            return Envelope(request, session, page, type, query(type, payload))
        }
    } catch (failure: InvalidMessage) {
        throw failure
    } catch (_: Exception) {
        invalid()
    }
}

private fun readScalar(reader: JsonReader): Any? = when (reader.peek()) {
    JsonToken.STRING -> reader.nextString().also { if (it.length > 2_048) invalid() }
    JsonToken.NUMBER -> NumberLiteral(reader.nextString())
    JsonToken.NULL -> { reader.nextNull(); null }
    else -> invalid()
}

private fun readPayload(reader: JsonReader): Map<String, Any?> {
    if (reader.peek() != JsonToken.BEGIN_OBJECT) invalid()
    reader.beginObject()
    val fields = mutableMapOf<String, Any?>()
    while (reader.hasNext()) {
        val key = reader.nextName()
        if (fields.size >= 8 || fields.containsKey(key)) invalid()
        fields[key] = readScalar(reader)
    }
    reader.endObject()
    return fields
}

private fun query(type: String, payload: Map<String, Any?>): HybridReadQuery {
    fun bad(): Nothing = invalid(HybridBridgeError.INVALID_PAYLOAD)
    fun string(key: String): String = payload[key] as? String ?: bad()
    fun date(key: String): LocalDate {
        val value = string(key)
        if (!value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) bad()
        return runCatching { LocalDate.parse(value).takeIf { it.year in 1..9999 } }.getOrNull() ?: bad()
    }
    return when (type) {
        "session.status" -> {
            if (payload.isNotEmpty()) bad()
            HybridReadQuery.SessionStatus
        }
        "diary.read" -> {
            if (payload.keys != setOf("id")) bad()
            val id = runCatching { checkedEntryId(string("id")) }.getOrElse { bad() }
            HybridReadQuery.DiaryEntry(id)
        }
        "diary.list" -> {
            if (!payload.keys.containsAll(setOf("from", "to")) || payload.keys.any { it !in setOf("from", "to", "limit", "cursor") }) bad()
            val from = date("from")
            val to = date("to")
            if (from > to) bad()
            val limit = if (!payload.containsKey("limit")) 24 else {
                val raw = (payload["limit"] as? NumberLiteral)?.value ?: bad()
                if (!positiveInteger.matches(raw)) bad()
                raw.toIntOrNull()?.takeIf { it in 1..48 } ?: bad()
            }
            val cursor = payload["cursor"]?.let {
                (it as? String)?.takeIf { value -> value.length <= 2_048 && value.matches(Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")) } ?: bad()
            }
            HybridReadQuery.DiaryList(from.toString(), to.toString(), limit, cursor)
        }
        "calendar.read" -> {
            if (payload.keys != setOf("month")) bad()
            val month = string("month")
            if (!month.matches(Regex("[0-9]{4}-[0-9]{2}")) || runCatching { YearMonth.parse(month).year in 1..9999 }.getOrDefault(false).not()) bad()
            HybridReadQuery.CalendarMonth(month)
        }
        else -> invalid(HybridBridgeError.UNSUPPORTED_TYPE)
    }
}

private data class PageOwner(
    val account: String, val device: String, val epoch: String, val generation: Long,
    val session: String, val page: String,
)
private fun PageStamp.owner() = PageOwner(scope.accountKey, scope.deviceId, scope.datasetEpoch, scope.sessionGeneration, scope.scopeNonce, nonce)

/** The future transport must supply origin/main-frame from the native WebView callback, never
 * from JS fields. activePage/current/visible must come from the existing native identity,
 * PageNavigation and AppLock gates. Constructing a JS envelope cannot establish a session. */
internal class HybridBridgeGate(
    private val activePage: () -> PageStamp?,
    private val current: (PageStamp) -> Boolean,
    private val visible: () -> Boolean,
) {
    private var owner: PageOwner? = null
    private val consumed = mutableSetOf<String>()
    private val pending = mutableMapOf<String, HybridBridgeTicket>()

    @Synchronized
    fun begin(sourceOrigin: String, isMainFrame: Boolean, raw: String): HybridBridgeAcceptance {
        fun reject(code: HybridBridgeError) = HybridBridgeAcceptance.Rejected(code)
        if (sourceOrigin != "https://appassets.androidplatform.net") return reject(HybridBridgeError.UNTRUSTED_ORIGIN)
        if (!isMainFrame) return reject(HybridBridgeError.SUBFRAME_NOT_ALLOWED)
        val message = try { decodeMessage(raw) } catch (failure: InvalidMessage) { return reject(failure.code) }
        val page = activePage()?.takeIf { visible() && current(it) } ?: return reject(HybridBridgeError.NO_AUTHORIZED_PAGE)
        if (message.sessionId != page.scope.scopeNonce) return reject(HybridBridgeError.STALE_SESSION)
        if (message.pageId != page.nonce) return reject(HybridBridgeError.STALE_PAGE)
        val nextOwner = page.owner()
        if (owner != nextOwner) {
            owner = nextOwner
            pending.clear()
            consumed.clear()
        }
        if (message.requestId in consumed) return reject(HybridBridgeError.DUPLICATE_REQUEST)
        if (consumed.size >= MAX_PAGE_REQUESTS) return reject(HybridBridgeError.PAGE_REQUEST_LIMIT)
        val ticket = HybridBridgeTicket(message.requestId, message.sessionId, message.pageId, message.type, message.query, page)
        consumed.add(message.requestId)
        pending[message.requestId] = ticket
        return HybridBridgeAcceptance.Accepted(ticket)
    }

    /** Consume once, immediately before delivering on the native host thread. Late native reads
     * are discarded, including a dataset/device change that accidentally retained UI nonce text. */
    @Synchronized
    fun complete(ticket: HybridBridgeTicket): Boolean {
        if (pending[ticket.requestId] !== ticket) return false
        pending.remove(ticket.requestId)
        val page = activePage() ?: return false
        return visible() && current(ticket.page) && current(page) && page.owner() == ticket.page.owner() && owner == page.owner()
    }
}
