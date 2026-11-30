package cn.heartdiary.m1.lab

import android.graphics.Bitmap
import android.graphics.Color
import cn.heartdiary.m1.lab.auth.InstallationIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Exercises the Android encrypted database, actual HTTP client and automatic worker.
 * The service fixture is deliberately separate from the production A/B/C permission tests. */
class PrivateDraftSync1050Test {
    @Test fun migratesOnlyTheAuthenticatedRoleAfterCoverUpgrade() = runBlocking {
        assertEquals("http://127.0.0.1:47831", BuildConfig.API_BASE)
        val context = C01Fixture.context
        val version=context.packageManager.getPackageInfo(context.packageName,0).longVersionCode
        assertTrue("private-draft migration requires 1050 or later",version>=1050L)
        assertEquals(BuildConfig.VERSION_CODE.toLong(),version)
        val seed = JSONObject(C01Fixture.file("1050-migration-seed.json").readText())
        val engine = LabEngine.get(context, false)
        val epoch = seed.getString("epoch")
        val device = "new-peng-$epoch"
        val installation = InstallationIdentity(context).installationId
        val session = JSONObject().put("role", "peng").put("state", "bound").put("installationId", installation)
            .put("bindingGeneration", 2).put("deviceId", device).put("sessionId", "new-peng")
            .put("datasetEpoch", epoch).put("authGeneration", "new-auth").put("sessionGeneration", System.currentTimeMillis())
            .put("token", "a".repeat(64))
        assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(), installation, session))
        val ids = setOf(seed.getString("first"), seed.getString("second"))
        val other = seed.getString("other")
        val stamp = checkNotNull(engine.state.value.stamp)
        val previousGate = engine.privateDraftEditorAllows
        engine.privateDraftEditorAllows = { _, _, _ -> true }
        try {
            Fixture(device).use { fixture ->
                fixture.online = true
                suspend fun syncAfterStart(assertions: suspend () -> Unit) {
                    val worker = launch(Dispatchers.Default) { engine.privateDraftSync.foreground(stamp) { true } }
                    try { assertions() } finally { worker.cancelAndJoin() }
                }
                syncAfterStart {
                    eventually { fixture.rows.keys.containsAll(ids) }
                    eventually { ids.all { engine.db.drafts().get("peng", it)?.sourceDeviceId == device } }
                    assertEquals(ids, fixture.rows.keys.toSet())
                    assertFalse(fixture.rows.containsKey(other))
                    for (id in ids) {
                        assertTrue(fixture.rows.getValue(id).isNull("editedAt"))
                        assertEquals("2025-04-05", fixture.rows.getValue(id).getJSONObject("content")
                            .getJSONObject("body").getJSONObject("fields").getString("date"))
                    }
                }
                val reads = fixture.reads.get()
                syncAfterStart {
                    eventually { fixture.reads.get() > reads }
                    eventually { engine.privateDraftSync.status.value.name == "SYNCED" }
                    for (id in ids) assertEquals(1, fixture.puts.getValue(id).get())
                }
                assertNotNull(engine.db.drafts().get("ping", other))
                C01Fixture.safe("1050-migration-results.json", JSONObject().put("sameOwnerMigrated", ids.size)
                    .put("otherOwnerIsolated", 1).put("duplicateUploads", 0).put("preservedBusinessDates", true)
                    .put("inventedEditTimes", 0).put("previousVersion", 1049))
            }
        } finally { engine.privateDraftEditorAllows = previousGate }
    }

    @Test fun persistsOfflineAndAppliesASecondDeviceRevisionAfterEditingEnds() = runBlocking {
        assertEquals("http://127.0.0.1:47831", BuildConfig.API_BASE)
        val context = C01Fixture.context
        val engine = LabEngine.get(context, false)
        val installation = InstallationIdentity(context).installationId
        val unique = UUID.randomUUID().toString().take(12)
        val a = "draft-a-$unique"
        val session = JSONObject().put("role", "peng").put("state", "bound").put("installationId", installation)
            .put("bindingGeneration", 1).put("deviceId", a).put("sessionId", "session-$unique")
            .put("datasetEpoch", "drafts-$unique").put("authGeneration", "auth-$unique")
            .put("sessionGeneration", 1).put("token", "a".repeat(64))
        assertTrue(engine.acceptDeviceSession(engine.captureDeviceAuthNonce(), installation, session))
        val first = engine.createEntryDraft(JSONObject().put("text", "本机离线草稿").put("date", "2025-02-01"))
        val account = checkNotNull(engine.db.sessions().account("peng"))
        val firstStamp = checkNotNull(engine.state.value.stamp)
        val firstMedia = png(Color.BLUE)
        val original = engine.originals.copyOriginal(firstMedia.inputStream(), "image/png", account, firstStamp)
        assertTrue(engine.acceptPhoto(firstStamp, original))
        val second = checkNotNull(engine.createDraftStamped("同一天的另一份草稿", checkNotNull(engine.state.value.stamp), "2025-02-01"))
        assertNotEquals(first, second)
        val untouched = checkNotNull(engine.createDraftStamped("", checkNotNull(engine.state.value.stamp), "2025-02-01"))
        val whitespace = engine.createDraft("")
        assertTrue(engine.persistEntryFields(checkNotNull(engine.state.value.stamp), JSONObject().put("text", " \t\n\u3000\uFEFF")))
        val cleared = engine.createDraft("离线输入后清空")
        assertTrue(engine.persistEntryFields(checkNotNull(engine.state.value.stamp), JSONObject().put("text", "")))
        val photoOnly = engine.createDraft("")
        val photoStamp = checkNotNull(engine.state.value.stamp)
        val selection = engine.beginPhotoSelection(photoStamp)
        assertNull(engine.db.drafts().get("peng", photoOnly))
        val onlyPhoto = engine.originals.copyOriginal(png(Color.CYAN).inputStream(), "image/png", account, photoStamp)
        assertTrue(engine.acceptPhoto(photoStamp, onlyPhoto, selection))
        assertFalse(engine.draftPresentation(checkNotNull(engine.state.value.stamp), photoOnly).photos.single().verified)
        val dateOnly = checkNotNull(engine.createDraftStamped("", checkNotNull(engine.state.value.stamp), "2025-02-01"))
        assertTrue(engine.persistEntryFields(checkNotNull(engine.state.value.stamp), JSONObject().put("date", "2025-02-02")))
        val emptyWorkingIds = setOf(untouched, whitespace, cleared)
        val retainedIds = setOf(first, second, photoOnly, dateOnly)
        for (id in emptyWorkingIds) assertNull(engine.db.drafts().get("peng", id))
        for (id in retainedIds) assertNotNull(engine.db.drafts().get("peng", id))
        val activePage = checkNotNull(engine.state.value.stamp)
        assertEquals(retainedIds, engine.pageContinueDrafts(activePage).map { it.getString("id") }.toSet())
        assertTrue(engine.pageDrafts(activePage).none { it.getString("id") in emptyWorkingIds })
        assertEquals("本机离线草稿", engine.loadDraft(first).text)
        val stamp = checkNotNull(engine.state.value.stamp)
        val previousGate = engine.privateDraftEditorAllows
        val gate = java.util.concurrent.atomic.AtomicReference<String?>(first)
        engine.privateDraftEditorAllows = { _, _, id -> id != gate.get() }
        try {
            Fixture(a).use { fixture ->
                val worker = launch(Dispatchers.Default) { engine.privateDraftSync.foreground(stamp) { true } }
                try {
                    eventually { fixture.reads.get() > 0 }
                    assertTrue(fixture.rows.isEmpty())
                    assertEquals("同一天的另一份草稿", engine.loadDraft(second).text)
                    fixture.online = true
                    engine.privateDraftSync.changed()
                    eventually { fixture.rows.keys.containsAll(retainedIds) && engine.privateDraftSync.status.value.name == "LOCAL" }
                    assertTrue(fixture.rows.keys.none { it in emptyWorkingIds })
                    assertEquals(listOf(original.sha256), fixture.rows.getValue(first).getJSONArray("attachments").let { listOf(it.getString(0)) })
                    assertArrayEquals(firstMedia, fixture.files.getValue(original.sha256))
                    val firstRemote = fixture.rows.getValue(first)
                    val edited = JSONObject(firstRemote.toString())
                    edited.getJSONObject("content").getJSONObject("body").getJSONObject("fields").put("text", "另一台设备继续写")
                    fixture.secondClient(first, edited)
                    val reads = fixture.reads.get()
                    engine.privateDraftSync.changed()
                    eventually { fixture.reads.get() > reads && engine.privateDraftSync.status.value.name == "LOCAL" }
                    assertEquals("本机离线草稿", engine.loadDraft(first).text)
                    gate.set(null)
                    engine.privateDraftSync.changed()
                    eventually { engine.loadDraft(first).text == "另一台设备继续写" }

                    val newId = UUID.randomUUID().toString()
                    val media = png(Color.MAGENTA)
                    val digest = fixture.saveFile(media)
                    val copied = JSONObject(firstRemote.toString()).put("targetId", newId)
                        .put("attachments", JSONArray(listOf(digest)))
                    val wrapper = copied.getJSONObject("content")
                    wrapper.put("fileAssets", JSONArray(listOf(UUID.randomUUID().toString())))
                    val body = wrapper.getJSONObject("body")
                    body.getJSONObject("fields").put("text", "来自同角色设备的照片草稿").put("moodOptionId", "happy").put("stickerId", "spark")
                    body.getJSONArray("photos").getJSONObject(0).put("sha256", digest)
                    fixture.secondClient(newId, copied)
                    engine.privateDraftSync.changed()
                    eventually { runCatching { engine.loadDraft(newId).text == "来自同角色设备的照片草稿" }.getOrDefault(false) }
                    assertTrue(engine.selectDraftStamped(stamp, newId))
                    val current = checkNotNull(engine.state.value.stamp)
                    val imported = engine.draftPresentation(current, newId)
                    assertEquals("happy", imported.fields.getString("moodOptionId"))
                    assertEquals("spark", imported.fields.getString("stickerId"))
                    val photo = imported.photos.single().local
                    assertEquals(digest, photo.sha256)
                    engine.originals.openVerified(account, photo, current).use { assertArrayEquals(media, it.file.readBytes()) }
                    assertEquals(1, fixture.fileGets.get())
                    assertTrue(engine.deleteLocalDraft(current, newId))
                    assertTrue(fixture.rows.containsKey(newId))
                    assertFalse(engine.state.value.draftIds.contains(newId))
                    val after = fixture.reads.get()
                    engine.privateDraftSync.changed()
                    eventually { fixture.reads.get() > after }
                    assertFalse(engine.state.value.draftIds.contains(newId))
                    assertEquals("active", fixture.rows.getValue(newId).getString("state"))

                    val staleId = UUID.randomUUID().toString()
                    val stale = JSONObject(firstRemote.toString()).put("targetId", staleId).put("attachments", JSONArray())
                    val staleWrapper = stale.getJSONObject("content").put("fileAssets", JSONArray()).put("fileMimes", JSONArray())
                    val staleDocument = staleWrapper.getJSONObject("body").put("photos", JSONArray())
                    val created = Instant.ofEpochMilli(staleDocument.getLong("createdAt")).atZone(ZoneId.of("Asia/Shanghai"))
                    // A legacy blank snapshot contains calendar defaults, with no explicit date change.
                    staleDocument.remove("initialDateTime")
                    staleDocument.getJSONObject("fields")
                        .put("date", created.toLocalDate().toString())
                        .put("time", created.format(DateTimeFormatter.ofPattern("HH:mm")))
                        .put("text", "\n\u200B")
                    fixture.secondClient(staleId, stale)
                    val applied = engine.privateDraftSync.applied.value
                    engine.privateDraftSync.changed()
                    eventually { engine.privateDraftSync.applied.value > applied && engine.privateDraftSync.status.value.name == "SYNCED" }
                    assertNull(engine.db.drafts().get("peng", staleId))

                    assertTrue(engine.selectDraftStamped(checkNotNull(engine.state.value.stamp), second))
                    assertTrue(engine.persistEntryFields(checkNotNull(engine.state.value.stamp), JSONObject().put("text", "\u200B\n")))
                    eventually { fixture.rows[second]?.getString("state") == "deleted" }
                    assertNull(engine.db.drafts().get("peng", second))
                } finally { worker.cancelAndJoin() }
            }
        } finally { engine.privateDraftEditorAllows = previousGate }
    }

    @Test fun formStorageKeepsOnlyEffectiveInputsForTheAuthenticatedRole() = runBlocking {
        val context = C01Fixture.context
        val engine = LabEngine.get(context, false)
        val installation = InstallationIdentity(context).installationId
        val unique = UUID.randomUUID().toString().take(12)
        val device = "form-device-$unique"
        val epoch = "form-epoch-$unique"
        suspend fun signIn(role: String) = engine.acceptDeviceSession(
            engine.captureDeviceAuthNonce(), installation,
            JSONObject().put("role", role).put("state", "bound").put("installationId", installation)
                .put("bindingGeneration", 1).put("deviceId", device).put("sessionId", "session-$role-$unique")
                .put("datasetEpoch", epoch).put("authGeneration", "auth-$unique")
                .put("sessionGeneration", 1).put("token", "a".repeat(64)),
        )
        assertTrue(signIn("peng"))
        val peng = checkNotNull(engine.state.value.stamp)
        val notesKey = "notes-forms|$epoch|$device"
        val questionKey = "questions-forms|$epoch|$device"
        val noteId = "note:peng:${UUID.randomUUID()}"
        val row = JSONObject().put("id", noteId).put("businessDate", "2026-11-25").put("phase", "EDIT")
            .put("text", "\n \u200B").put("stickerId", "")
        val note = JSONObject().put(noteId, row)
        assertTrue(engine.writePageCache(peng, notesKey, note.toString()))
        assertNull(engine.db.drafts().cached("peng", notesKey))
        row.put("stickerId", "synthetic-sticker")
        assertTrue(engine.writePageCache(peng, notesKey, note.toString()))
        assertNotNull(engine.db.drafts().cached("peng", notesKey))
        val answer = JSONObject().put("assignmentId", "assignment-1").put("date", "2026-11-25").put("phase", "EDIT")
            .put("question", "预置题目").put("text", " \n\u2060")
        val answers = JSONObject().put("assignment-1_2026-11-25", answer)
        assertTrue(engine.writePageCache(peng, questionKey, answers.toString()))
        assertNull(engine.db.drafts().cached("peng", questionKey))
        answer.put("text", "有内容的回答")
        assertTrue(engine.writePageCache(peng, questionKey, answers.toString()))
        assertNotNull(engine.db.drafts().cached("peng", questionKey))
        row.put("stickerId", "")
        assertTrue(engine.writePageCache(peng, notesKey, note.toString()))
        assertNull(engine.db.drafts().cached("peng", notesKey))
        assertTrue(signIn("ping"))
        val ping = checkNotNull(engine.state.value.stamp)
        assertNull(engine.readPageCache(ping, questionKey))
        assertNotNull(engine.db.drafts().cached("peng", questionKey))
        assertFalse(engine.writePageCache(peng, questionKey, answers.toString()))
    }

    private suspend fun eventually(condition: suspend () -> Boolean) = withTimeout(30_000) {
        while (!condition()) delay(100)
    }

    private fun png(color: Int): ByteArray = ByteArrayOutputStream().use { bytes ->
        val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        bitmap.recycle()
        bytes.toByteArray()
    }

    private class Fixture(private val author: String) : AutoCloseable {
        @Volatile var online = false
        val rows = ConcurrentHashMap<String, JSONObject>()
        val files = ConcurrentHashMap<String, ByteArray>()
        val reads = AtomicInteger()
        val fileGets = AtomicInteger()
        val puts = ConcurrentHashMap<String, AtomicInteger>()
        private val sequence = AtomicInteger()
        private val service = ServerSocket(47831, 20, InetAddress.getByName("127.0.0.1"))
        private val listener = thread(isDaemon = true, name = "private-draft-1050-fixture") {
            try {
                while (!service.isClosed) service.accept().use { socket ->
                    socket.soTimeout = 6_000
                    runCatching { respond(BufferedInputStream(socket.getInputStream()), socket.getOutputStream()) }
                }
            } catch (_: SocketException) { }
        }

        fun saveFile(bytes: ByteArray): String = hash(bytes).also { files[it] = bytes }
        fun secondClient(id: String, edit: JSONObject) {
            rows[id] = edit.put("kind", "diary").put("draftId", id).put("sourceId", "draft-b")
                .put("seq", sequence.incrementAndGet()).put("parentMutationId", rows[id]?.getString("mutationId") ?: JSONObject.NULL)
                .put("mutationId", UUID.randomUUID().toString()).put("editedAt", System.currentTimeMillis()).put("state", "active")
        }

        private fun respond(input: BufferedInputStream, output: java.io.OutputStream) {
            fun line(): String = buildString {
                while (true) {
                    val c = input.read()
                    if (c == -1 || c == 10) break
                    if (c != 13) append(c.toChar())
                }
            }
            val request = line().split(' ')
            if (request.size < 2) return
            val (method, path) = request
            val headers = generateSequence(::line).takeWhile(String::isNotEmpty).toList()
            val length = headers.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
            val bytes = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val n = input.read(bytes, offset, length - offset)
                if (n <= 0) return
                offset += n
            }
            var status = 200
            var json = true
            val now = System.currentTimeMillis()
            val body = when {
                path.startsWith("/api/v2/private-drafts?") -> {
                    reads.incrementAndGet()
                    if (!online) { status = 503; "{}".toByteArray() }
                    else {
                        val after = path.substringAfter("after=").toLong()
                        val changes = rows.values.filter { it.getLong("seq") > after }.sortedBy { it.getLong("seq") }
                        JSONObject().put("rows", JSONArray(changes)).put("cursor", sequence.get()).put("more", false).put("serverTime", now).toString().toByteArray()
                    }
                }
                path.startsWith("/api/v2/private-draft-files/") -> {
                    val id = path.substringAfterLast('/')
                    when (method) {
                        "PUT" -> { check(hash(bytes) == id); files[id] = bytes; JSONObject().put("sha256", id).put("bytes", length).toString().toByteArray() }
                        else -> files[id]?.also { json = false; if (method == "GET") fileGets.incrementAndGet() }
                            ?: run { status = 404; "{}".toByteArray() }
                    }
                }
                method == "PUT" && path.startsWith("/api/v2/private-drafts/diary/") -> {
                    val id = path.substringAfterLast('/')
                    puts.computeIfAbsent(id) { AtomicInteger() }.incrementAndGet()
                    val row = JSONObject(bytes.toString(Charsets.UTF_8)).put("kind", "diary").put("draftId", id).put("sourceId", author)
                        .put("seq", sequence.incrementAndGet())
                    rows[id] = row
                    JSONObject().put("current", row).put("serverTime", now).toString().toByteArray()
                }
                else -> { status = 404; "{}".toByteArray() }
            }
            val content = if (json) "application/json" else "application/octet-stream"
            output.write("HTTP/1.1 $status Fixture\r\nContent-Type: $content\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
            if (method != "HEAD") output.write(body)
            output.flush()
        }

        private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        override fun close() { service.close(); listener.join(3_000) }
    }
}
