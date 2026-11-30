package cn.heartdiary.m1.lab.hybrid

import cn.heartdiary.m1.lab.data.PageStamp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** No implementation is installed in the cloud-preflight launcher. A later adapter must use
 * the existing native repositories under the captured PageStamp, never a generic URL proxy. */
internal fun interface HybridReadDataPort {
    suspend fun read(page: PageStamp, query: HybridReadQuery): JSONObject
}

internal sealed interface HybridBridgeDelivery {
    class Reply(val json: String) : HybridBridgeDelivery {
        override fun toString() = "HybridBridgeReply(protected)"
    }
    data class Rejected(val code: HybridBridgeError) : HybridBridgeDelivery
    data object Dropped : HybridBridgeDelivery
}

/** Protocol preparation only: there is intentionally no WebView registration or synthetic
 * success. An absent native adapter is an explicit error, even for session.status. */
internal class HybridBridgeEndpoint(
    private val gate: HybridBridgeGate,
    private val dataPort: HybridReadDataPort? = null,
) {
    suspend fun receive(sourceOrigin: String, isMainFrame: Boolean, raw: String): HybridBridgeDelivery {
        val ticket = when (val accepted = gate.begin(sourceOrigin, isMainFrame, raw)) {
            is HybridBridgeAcceptance.Rejected -> return HybridBridgeDelivery.Rejected(accepted.code)
            is HybridBridgeAcceptance.Accepted -> accepted.ticket
        }
        val encoded = if (dataPort == null) failure(ticket, HybridBridgeError.DATA_PORT_NOT_CONNECTED) else try {
            val data = dataPort.read(ticket.page, ticket.query)
            val message = envelope(ticket).put("ok", true).put("data", data).toString()
            if (message.toByteArray(Charsets.UTF_8).size > 1_220_000) failure(ticket, HybridBridgeError.RESPONSE_TOO_LARGE) else message
        } catch (cancelled: CancellationException) {
            gate.complete(ticket)
            throw cancelled
        } catch (_: Exception) {
            // Native exceptions can contain URLs, credentials or private text. Never forward them.
            failure(ticket, HybridBridgeError.READ_FAILED)
        }
        return if (gate.complete(ticket)) HybridBridgeDelivery.Reply(encoded) else HybridBridgeDelivery.Dropped
    }

    private fun envelope(ticket: HybridBridgeTicket) = JSONObject()
        .put("protocolVersion", 1).put("requestId", ticket.requestId)
        .put("sessionId", ticket.sessionId).put("pageId", ticket.pageId).put("type", ticket.type)

    private fun failure(ticket: HybridBridgeTicket, error: HybridBridgeError): String =
        envelope(ticket).put("ok", false).put("error", error.name).toString()
}
