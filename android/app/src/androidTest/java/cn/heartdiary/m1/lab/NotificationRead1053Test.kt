package cn.heartdiary.m1.lab

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.NotificationsRuntimeProbe
import cn.heartdiary.m1.lab.data.notePath
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class NotificationRead1053Test {
    @Test fun listAndPaginationPreserveUnreadUntilOneTargetDisplays() = runBlocking {
        assumeTrue("Requires the dedicated notification fixture", BuildConfig.LEGACY_FIXTURE_LOGIN &&
            InstrumentationRegistry.getArguments().getString("notificationFixture") == "true")
        val engine = LabEngine.get(C01Fixture.context)
        val waitMs = InstrumentationRegistry.getArguments().getString("homeWaitMs", "60000").toLong()
        val expectedUnread = InstrumentationRegistry.getArguments().getString("expectedUnread", "25").toInt()
        val evidence = JSONArray()
        D14UiFixture.launch().use { scenario ->
            assertTrue(engine.login("ping", C01Fixture.password("ping")))
            D14UiFixture.waitUntil("the newly authenticated test scope owns the current page") {
                var current = false
                scenario.onActivity { activity ->
                    val repo = activity.navigator
                    val page = repo?.state?.value
                    val stamp = page?.stamp
                    current = page?.phase == "READY" && stamp != null &&
                        stamp.scope.accountKey == "ping" && repo?.current(stamp) == true
                }
                current
            }
            val repo = D14UiFixture.navigator(scenario)
            if (repo.state.value.screen != Screen.HOME) {
                D14UiFixture.click("nav-home")
            }
            awaitPage(repo, Screen.HOME)
            suspend fun snapshot(stage: String): Set<String> {
                val stamp = checkNotNull(repo.state.value.stamp)
                val auth = engine.pageSession(stamp.scope)
                val unread = mutableSetOf<String>()
                var suffix = ""
                var total = -1
                do {
                    val reply = engine.api.call("GET", "/api/v2/notifications?scope=all" + suffix, auth.token)
                    assertEquals(200, reply.status)
                    total = reply.body.getInt("unreadCount")
                    val rows = reply.body.getJSONArray("notifications")
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        if (row.isNull("readAt")) unread.add(row.getString("id"))
                    }
                    suffix = (reply.body.opt("nextCursor") as? String)?.let { "&cursor=$it" }.orEmpty()
                } while (suffix.isNotEmpty())
                val key = "notifications-ledger|${stamp.scope.datasetEpoch}|${stamp.scope.deviceId}"
                val ledger = engine.readPageCache(stamp.scope, key)?.let(::JSONObject) ?: JSONObject()
                val requests = JSONArray(ledger.keys().asSequence().map { key ->
                    val record = ledger.getJSONObject(key)
                    val wire = JSONObject(record.getString("envelope"))
                    JSONObject().put("path", record.getString("path")).put("done", record.optBoolean("done"))
                        .put("operationId", wire.getString("operationId")).put("payload", wire.getJSONObject("payload"))
                }.toList())
                evidence.put(JSONObject().put("stage", stage).put("role", stamp.scope.accountKey)
                    .put("unread", total).put("unreadIds", JSONArray(unread.toList())).put("ledger", requests))
                C01Fixture.safe("1053-notification-data.json", JSONObject().put("stages", evidence))
                assertEquals("API count must match unread rows on all pages", unread.size, total)
                return unread
            }

            val initial = snapshot("home-entered")
            assertEquals(expectedUnread, initial.size)
            SystemClock.sleep(waitMs)
            assertEquals(initial, snapshot("home-idle"))
            D14UiFixture.click("top-notifications")
            awaitPage(repo, Screen.NOTIFICATIONS)
            val first = repo.state.value.rows.first { it.optString("type") == "small_note_created" }
            val id = first.getString("id")
            SystemClock.sleep(1800)
            val afterList = snapshot("list-idle")
            D14UiFixture.click("notifications-more")
            D14UiFixture.waitUntil("second notifications page") { repo.state.value.rows.size == initial.size && !repo.state.value.busy }
            D14UiFixture.node("notification-row-${repo.state.value.rows.last().getString("id")}")
            SystemClock.sleep(1800)
            val afterMore = snapshot("second-page-scrolled")
            assertEquals("list rows alone must not write read acknowledgements", initial, afterList)
            assertEquals("pagination and scrolling must not write read acknowledgements", initial, afterMore)
            D14UiFixture.click("notifications-refresh")
            awaitPage(repo, Screen.NOTIFICATIONS)
            assertEquals(initial, snapshot("refreshed"))

            val otherNotes = repo.state.value.rows.filter { it.getString("id") != id && it.optString("type") == "small_note_created" }
            val other = otherNotes.first()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            try {
                NotificationsRuntimeProbe.afterTargetResponse = { entered.complete(Unit); release.await() }
                D14UiFixture.click("notification-row-${other.getString("id")}")
                D14UiFixture.waitUntil("target response held before entering the page") { entered.isCompleted }
                D14UiFixture.click("page-back")
                awaitPage(repo, Screen.HOME)
                release.complete(Unit)
                assertEquals(initial, snapshot("target-cancelled-before-display"))
            } finally {
                release.complete(Unit)
                NotificationsRuntimeProbe.afterTargetResponse = null
            }
            D14UiFixture.click("top-notifications")
            awaitPage(repo, Screen.NOTIFICATIONS)
            D14UiFixture.click("notification-row-$id")
            awaitPage(repo, Screen.NOTE_EDITOR)
            D14UiFixture.node("note-full-text")
            val expected = initial - id
            D14UiFixture.waitUntil("explicitly opened note acknowledged") {
                runBlocking { snapshot("target-visible") == expected }
            }
            D14UiFixture.click("page-back")
            awaitPage(repo, Screen.NOTIFICATIONS)
            assertEquals(expected, snapshot("returned"))
            D14UiFixture.click("notifications-all")
            awaitPage(repo, Screen.NOTIFICATIONS)
            D14UiFixture.click("notification-row-$id")
            awaitPage(repo, Screen.NOTE_EDITOR)
            assertEquals(expected, snapshot("reopened"))
            D14UiFixture.click("page-back")
            awaitPage(repo, Screen.NOTIFICATIONS)
            D14UiFixture.screenshot("1053-notifications-after-one-target")

            val page = checkNotNull(repo.state.value.stamp)
            val key = "notifications-ledger|${page.scope.datasetEpoch}|${page.scope.deviceId}"
            val ledger = JSONObject(checkNotNull(engine.readPageCache(page.scope, key)))
            fun queue(path: String, payload: JSONObject): String {
                val operation = UUID.randomUUID().toString()
                val wire = JSONObject().put("operationId", operation).put("deviceId", page.scope.deviceId)
                    .put("datasetEpoch", page.scope.datasetEpoch).put("expectedRevision", JSONObject.NULL).put("payload", payload)
                ledger.put(operation, JSONObject().put("path", path).put("envelope", wire.toString()).put("done", false))
                return operation
            }
            val wrong = queue("/api/v2/notifications/read", JSONObject().put("notifications", JSONArray().put(
                JSONObject().put("id", other.getString("id")).put("revision", other.getLong("revision")))))
            val legitimate = queue("/api/v2/read-receipts", JSONObject().put("notifications", JSONArray()).put("items", JSONArray().put(
                JSONObject().put("contentType", "small_note").put("contentId", otherNotes[1].getString("entityId")).put("contentRevision", 1))))
            assertTrue(engine.writePageCache(page.scope, key, ledger.toString(), current = { repo.current(page) }))
            withContext(Dispatchers.Main) { repo.notifications.retry(page, automatic = true) }
            val automatic = JSONObject(checkNotNull(engine.readPageCache(page.scope, key)))
            assertTrue(automatic.getJSONObject(legitimate).getBoolean("done"))
            assertFalse(automatic.getJSONObject(wrong).getBoolean("done"))
            withContext(Dispatchers.Main) { repo.notifications.retry(page) }
            val reconciled = JSONObject(checkNotNull(engine.readPageCache(page.scope, key)))
            assertTrue(reconciled.getJSONObject(wrong).getBoolean("isolated"))
            assertEquals(ledger.getJSONObject(wrong).getString("envelope"), reconciled.getJSONObject(wrong).getString("envelope"))
            assertEquals(expected, snapshot("legacy-queue-reconciled"))

            if (InstrumentationRegistry.getArguments().getString("offlineFixture") == "true") {
                val body = repo.privateReads.get(page, notePath(other.getString("entityId")))
                assertEquals(200, body.status)
                assertFalse(body.body.optString("content").isBlank())
                C01Fixture.file("1053-offline-ready").writeText("ready")
                C01Fixture.waitFor("1053-offline-active")
                D14UiFixture.click("notifications-refresh")
                awaitPage(repo, Screen.NOTIFICATIONS)
                assertEquals(reconciled.toString(), engine.readPageCache(page.scope, key))
                val otherId = other.getString("id")
                D14UiFixture.click("notification-row-$otherId")
                awaitPage(repo, Screen.NOTE_EDITOR)
                D14UiFixture.node("note-full-text")
                fun findPending(j: JSONObject): JSONObject? = j.keys().asSequence()
                    .map(j::getJSONObject).firstOrNull { !it.optBoolean("done") && !it.optBoolean("isolated") }
                val offlinePage = checkNotNull(repo.state.value.stamp)
                var frozen: JSONObject? = null
                D14UiFixture.waitUntil("a cached visible note persists exactly one offline request") {
                    runBlocking {
                        frozen = findPending(JSONObject(checkNotNull(engine.readPageCache(offlinePage.scope, key))))
                        frozen != null
                    }
                }
                val operation = JSONObject(checkNotNull(frozen).getString("envelope")).getString("operationId")
                C01Fixture.safe("1053-offline-pending.json", JSONObject().put("operationId", operation).put("notificationId", otherId))
                C01Fixture.waitFor("1053-offline-restored")
                D14UiFixture.click("sync-details")
                D14UiFixture.click("notification-retry")
                val afterOffline = expected - otherId
                D14UiFixture.waitUntil("original offline operation is acknowledged once") {
                    runBlocking { snapshot("offline-target-retried") == afterOffline }
                }
            }
        }
    }

    private fun awaitPage(repo: DiaryScreenModel, screen: Screen) {
        D14UiFixture.waitUntil("current ready page $screen", 35) {
            val page = repo.state.value
            page.screen == screen && page.phase == "READY" && !page.busy &&
                page.stamp?.let(repo::current) == true &&
                (screen != Screen.NOTIFICATIONS || page.panel != null)
        }
    }
}
