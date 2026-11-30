package cn.heartdiary.m1.lab.hybrid

import android.app.Application
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageStamp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HybridBridgeProtocolTest {
    private val trustedOrigin = "https://appassets.androidplatform.net"
    private var page = PageStamp(RequestStamp("peng", "device-one", 1, "session-one", "epoch-one"), "page-one")
    private var current = true
    private var visible = true
    private fun gate() = HybridBridgeGate({ page }, { current && it == page }, { visible })
    private fun message(id: String = "request-1", type: String = "diary.read", payload: String = "{\"id\":\"entry-one\"}", session: String = "session-one", pageId: String = "page-one") =
        """{"protocolVersion":1,"requestId":"$id","sessionId":"$session","pageId":"$pageId","type":"$type","payload":$payload}"""

    private fun rejected(gate: HybridBridgeGate, json: String, code: HybridBridgeError, origin: String = trustedOrigin, mainFrame: Boolean = true) {
        val result = gate.begin(origin, mainFrame, json)
        assertTrue(result is HybridBridgeAcceptance.Rejected)
        assertEquals(code, (result as HybridBridgeAcceptance.Rejected).code)
    }

    @Test fun onlyNativeReportedTrustedMainFrameMaySubmitMessages() {
        for (origin in listOf("null", "", "http://appassets.androidplatform.net", "https://appassets.androidplatform.net.evil.invalid", "https://appassets.androidplatform.net:443", "https://appassets.androidplatform.net/path")) {
            rejected(gate(), message(), HybridBridgeError.UNTRUSTED_ORIGIN, origin)
        }
        rejected(gate(), message(), HybridBridgeError.SUBFRAME_NOT_ALLOWED, mainFrame = false)
        val accepted = gate().begin(trustedOrigin, true, message()) as HybridBridgeAcceptance.Accepted
        assertEquals(HybridReadQuery.DiaryEntry("entry-one"), accepted.ticket.query)
    }

    @Test fun protocolRejectsAmbiguousJsonCoercionsAndExtraFields() {
        val valid = message()
        for (body in listOf(
            valid.replace("\"protocolVersion\":1", "\"protocolVersion\":\"1\""),
            valid.replace("\"protocolVersion\":1", "\"protocolVersion\":1.0"),
            valid.replace("\"protocolVersion\":1", "\"protocolVersion\":1e0"),
            valid.replace("\"requestId\":\"request-1\"", "\"requestId\":\"request-1\",\"requestId\":\"other\""),
            valid.dropLast(1) + ",\"url\":\"https://outside.invalid\"}",
            valid + "{}",
            valid.replace("\"payload\":{\"id\":\"entry-one\"}", "\"payload\":[]"),
            valid.replace("\"requestId\":\"request-1\"", "\"requestId\":true")
        )) rejected(gate(), body, HybridBridgeError.MALFORMED_MESSAGE)
    }

    @Test fun requestByteLimitAppliesBeforeParsingIncludingMultibyteInput() {
        rejected(gate(), " ".repeat(16_385), HybridBridgeError.MESSAGE_TOO_LARGE)
        rejected(gate(), "字".repeat(6_000), HybridBridgeError.MESSAGE_TOO_LARGE)
    }

    @Test fun typedQueriesCannotBecomeArbitraryRequestsOrWrites() {
        val list = gate().begin(trustedOrigin, true, message(type = "diary.list", payload = """{"from":"2026-11-01","to":"2026-11-30","limit":24,"cursor":"abc.def"}""")) as HybridBridgeAcceptance.Accepted
        assertEquals(HybridReadQuery.DiaryList("2026-11-01", "2026-11-30", 24, "abc.def"), list.ticket.query)
        val calendar = gate().begin(trustedOrigin, true, message(type = "calendar.read", payload = """{"month":"2026-11"}""")) as HybridBridgeAcceptance.Accepted
        assertEquals(HybridReadQuery.CalendarMonth("2026-11"), calendar.ticket.query)
        for (type in listOf("fetch", "draft.submit", "notifications.markAll", "device.bind", "../diary.read")) {
            rejected(gate(), message(type = type), HybridBridgeError.UNSUPPORTED_TYPE)
        }
        for (payload in listOf("{}", """{"id":"../secret"}""", """{"id":"entry-one","role":"ping"}""", """{"id":"entry-one","id":"entry-two"}""")) {
            val result = gate().begin(trustedOrigin, true, message(payload = payload))
            assertTrue("Invalid entry payload must never authorize a call", result is HybridBridgeAcceptance.Rejected)
        }
        for (payload in listOf(
            """{"from":"2026-11-31","to":"2026-12-01"}""",
            """{"from":"2026-11-30","to":"2026-11-01"}""",
            """{"from":"2026-11-01","to":"2026-11-30","limit":49}""",
            """{"from":"2026-11-01","to":"2026-11-30","limit":"24"}""",
            """{"from":"2026-11-01","to":"2026-11-30","cursor":"../"}"""
        )) rejected(gate(), message(type = "diary.list", payload = payload), HybridBridgeError.INVALID_PAYLOAD)
        rejected(gate(), message(type = "calendar.read", payload = """{"month":"0000-01"}"""), HybridBridgeError.INVALID_PAYLOAD)
        rejected(gate(), message(type = "session.status", payload = """{"role":"ping"}"""), HybridBridgeError.INVALID_PAYLOAD)
    }

    @Test fun entryIdBoundariesMatchTheExistingNativeRepositoryContract() {
        for (id in listOf("0", "entry_with-hyphens", "a".repeat(80))) {
            val payload = JSONObject().put("id", id).toString()
            val accepted = gate().begin(trustedOrigin, true, message(payload = payload)) as HybridBridgeAcceptance.Accepted
            assertEquals(HybridReadQuery.DiaryEntry(id), accepted.ticket.query)
        }
        for (id in listOf("_entry", "-entry", "a".repeat(81))) {
            rejected(gate(), message(payload = JSONObject().put("id", id).toString()), HybridBridgeError.INVALID_PAYLOAD)
        }
    }

    @Test fun nativePrivacyAndExistingPageScopeFenceEveryRequest() {
        val owner = gate()
        rejected(owner, message(session = "old-session"), HybridBridgeError.STALE_SESSION)
        rejected(owner, message(pageId = "old-page"), HybridBridgeError.STALE_PAGE)
        visible = false
        rejected(owner, message(), HybridBridgeError.NO_AUTHORIZED_PAGE)
        visible = true
        current = false
        rejected(owner, message(), HybridBridgeError.NO_AUTHORIZED_PAGE)
    }

    @Test fun acceptedRequestIdsRemainConsumedAfterCompletionAndLedgerIsBounded() {
        val owner = gate()
        val first = owner.begin(trustedOrigin, true, message()) as HybridBridgeAcceptance.Accepted
        assertTrue(owner.complete(first.ticket))
        assertFalse(owner.complete(first.ticket))
        rejected(owner, message(), HybridBridgeError.DUPLICATE_REQUEST)
        for (index in 2..512) {
            val result = owner.begin(trustedOrigin, true, message(id = "request-$index")) as HybridBridgeAcceptance.Accepted
            assertTrue(owner.complete(result.ticket))
        }
        rejected(owner, message(id = "request-513"), HybridBridgeError.PAGE_REQUEST_LIMIT)
        page = page.copy(nonce = "page-two")
        assertTrue(owner.begin(trustedOrigin, true, message(pageId = "page-two")) is HybridBridgeAcceptance.Accepted)
    }

    @Test fun noConnectedDataPortReturnsExplicitFailureAndNeverExampleData() = runBlocking {
        val endpoint = HybridBridgeEndpoint(gate())
        val result = endpoint.receive(trustedOrigin, true, message()) as HybridBridgeDelivery.Reply
        val reply = JSONObject(result.json)
        assertFalse(reply.getBoolean("ok"))
        assertEquals("DATA_PORT_NOT_CONNECTED", reply.getString("error"))
        assertFalse(reply.has("data"))
        assertEquals("request-1", reply.getString("requestId"))
    }

    @Test fun lateNativeResultCannotCrossDatasetOrPageChange() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val endpoint = HybridBridgeEndpoint(gate(), HybridReadDataPort { captured, query ->
            assertEquals(page, captured)
            assertEquals(HybridReadQuery.DiaryEntry("entry-one"), query)
            entered.complete(Unit)
            release.await()
            JSONObject().put("text", "private result must not reach a new owner")
        })
        val result = async { endpoint.receive(trustedOrigin, true, message()) }
        entered.await()
        // Even if a caller accidentally keeps nonce strings, the native owner changed.
        page = page.copy(scope = page.scope.copy(datasetEpoch = "epoch-two"))
        release.complete(Unit)
        assertEquals(HybridBridgeDelivery.Dropped, result.await())
    }

    @Test fun dataPortErrorsDoNotExposePrivateExceptionText() = runBlocking {
        val endpoint = HybridBridgeEndpoint(gate(), HybridReadDataPort { _, _ -> error("secret token or diary text") })
        val result = endpoint.receive(trustedOrigin, true, message()) as HybridBridgeDelivery.Reply
        val reply = JSONObject(result.json)
        assertFalse(reply.getBoolean("ok"))
        assertEquals("READ_FAILED", reply.getString("error"))
        assertFalse(result.json.contains("secret"))
        assertFalse(reply.has("data"))
    }

    @Test fun aReadCompletedAfterLockingCannotBeDelivered() {
        val owner = gate()
        val accepted = owner.begin(trustedOrigin, true, message()) as HybridBridgeAcceptance.Accepted
        visible = false
        assertFalse(owner.complete(accepted.ticket))
    }

    @Test fun oversizedNativeReplyIsReplacedWithAnErrorWithoutPrivateData() = runBlocking {
        val endpoint = HybridBridgeEndpoint(gate(), HybridReadDataPort { _, _ -> JSONObject().put("text", "x".repeat(1_220_000)) })
        val result = endpoint.receive(trustedOrigin, true, message()) as HybridBridgeDelivery.Reply
        val reply = JSONObject(result.json)
        assertFalse(reply.getBoolean("ok"))
        assertEquals("RESPONSE_TOO_LARGE", reply.getString("error"))
        assertFalse(reply.has("data"))
    }
}
