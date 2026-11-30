package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.auth.ContentProtection
import cn.heartdiary.m1.lab.sync.LabApi
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

private const val entriesPath = "/api/v2/entries"
private val groups = listOf("diary", "private-drafts", "validation", "errors", "timestamps")

private fun verdict(accepted: Boolean) = if (accepted) "accepted" else "rejected"

private fun JSONObject.repeatedText(): String? =
    if (isNull("text")) null else getString("text").repeat(optInt("repeat", 1))

private fun diaryBodyOfSize(bytes: Int): String {
    val base = """{"entries":[{"id":"entry-size","date":"2026-11-10","revision":1,"orderRevision":0,"text":""}]}"""
    return base.replace("\"text\":\"\"", "\"text\":\"" + "x".repeat(bytes - base.length) + "\"")
}

private suspend fun diaryList(response: JSONObject, input: JSONObject): String {
    val reply = FixtureHttp.read(entriesPath, 200, response.toString())
    check(reply.body.raw() == response.raw()) { "List payload changed during decoding" }
    val list = reply.body.getJSONArray("entries")
    val rows = (0 until list.length()).map { index ->
        val row = list.getJSONObject(index)
        ReadingRow(row.getString("id"), row.opt("date") as? String, row.optBoolean("favorite"),
            row.optString("text"), row.opt("time") as? String)
    }
    val projected = StoryReadingPolicy.select(rows, StoryReading())
    input.optJSONArray("storyIds")?.let { ids ->
        check(projected.map { it.id } == ids.raw()) { "Unexpected story order" }
    }
    check(projected.size == rows.size)
    return "accepted"
}

private fun applyDraftForm(input: JSONObject): String {
    val role = input.optString("role", "peng")
    val kind = input.getString("kind")
    val epoch = "epoch"
    val device = "device-a"
    fun apply(mutation: JSONObject, old: String?): PrivateFormApply? {
        val content = mutation.optJSONObject("content") ?: return null
        val body = content.optJSONObject("body") ?: return null
        check(content.getJSONArray("fileMimes").length() == 0 && content.getJSONArray("fileAssets").length() == 0)
        val target = mutation.getString("targetId")
        val key = PrivateDraftForms.key(role, epoch, device, kind, target) ?: return null
        return PrivateDraftForms.apply(role, epoch, device, key, old, kind, input.getString("draftId"), target, body, null)
    }
    var old: String? = null
    input.optJSONArray("seed")?.let { seeds ->
        for (i in 0 until seeds.length()) old = checkNotNull(apply(seeds.getJSONObject(i), old)).value
    }
    val mutation = input.getJSONObject("mutation")
    val applied = apply(mutation, old) ?: return "rejected"
    val body = mutation.getJSONObject("content").getJSONObject("body")
    val form = JSONObject(checkNotNull(applied.value)).getJSONObject(mutation.getString("targetId"))
    check(form.getString("text") == body.getString("text") && form.getString("phase") == "EDIT")
    return "accepted"
}

private fun retryDraftMutation(input: JSONObject): String {
    val initial = input.getJSONArray("seed").getJSONObject(0)
    val ledger = DraftLedger()
    ledger.next = initial
    check(ledger.promote() === initial)
    val retry = checkNotNull(ledger.promote())
    check(retry.raw() == input.getJSONObject("mutation").raw()) { "Retry changed the frozen mutation" }
    check(retry.getLong("editedAt") == initial.getLong("editedAt"))
    return "accepted"
}

private suspend fun observe(input: JSONObject): String = when (val checkName = input.getString("check")) {
    "diary-list" -> diaryList(input.getJSONObject("response"), input)
    "diary-size" -> {
        val body = diaryBodyOfSize(input.getInt("utf8Bytes"))
        try {
            val result = FixtureHttp.read(entriesPath, 200, body)
            check(result.body.getJSONArray("entries").length() == 1)
            "accepted"
        } catch (e: IllegalStateException) {
            if (e.message != "RESPONSE_LIMIT") throw e
            "RESPONSE_LIMIT"
        }
    }
    "diary-etag" -> {
        val body = input.getJSONObject("response").toString()
        val tag = cacheDigest(body)
        val reply = FixtureHttp.read(entriesPath, input.getInt("httpStatus"), body,
            input.getString("ifNoneMatch"), "\"$tag\"")
        check(reply.etag == tag)
        check(if (reply.status == 304) !reply.body.has("entries") else reply.body.has("entries"))
        reply.status.toString()
    }
    "draft-put" -> when (val check = input.getString("androidCheck")) {
        "form" -> applyDraftForm(input)
        "frozen-retry" -> retryDraftMutation(input)
        else -> error("No draft-put observer for $check")
    }
    "draft-history" -> {
        check(input.getString("androidCheck") == "history-path")
        val path = "/api/v2/private-drafts/${input.getString("kind")}/${input.getString("draftId")}/revisions?after=${input.getLong("after")}"
        try {
            LabApi().call("GET", path, FixtureHttp.token)
            "accepted"
        } catch (_: IllegalArgumentException) {
            "rejected"
        }
    }
    "entry-fields" -> verdict(EntrySubmissionValidation.fields(
        input.repeatedText(), input.opt("why"), if (input.optBoolean("includePhoto")) 1 else 0,
        input.opt("stickerId") as? String
    ).errors.isEmpty())
    "entry-wire" -> {
        val trailing = input.getString("trailingSpace").repeat(input.getInt("repeat"))
        val text = input.getString("text") + trailing
        val wire = input.getString("wireTemplate").replace("@text@", text)
        check(wire.toByteArray(Charsets.UTF_8).size == input.getInt("utf8Bytes"))
        check(EntrySubmissionValidation.fields(text, "", 0, null).errors.isEmpty())
        try {
            check(EntrySubmissionValidation.requireWire(wire) == wire)
            "accepted"
        } catch (e: EntrySubmissionRejected) {
            check(e.errors.size == 1 && "32768" in e.errors.single()) { "Unexpected wire rejection" }
            "rejected"
        }
    }
    "entry-mood" -> {
        val repository = EntryRepository(LabDatabase(), ContentProtection())
        verdict(runCatching {
            repository.fields(JSONObject().put("date", "2026-11-10").put("mood", input.repeatedText()))
        }.isSuccess)
    }
    "note-text" -> verdict(NoteValidation.valid(NoteForm(text = checkNotNull(input.repeatedText()))))
    "wish-text" -> verdict(WishValidation.valid(WishForm(text = checkNotNull(input.repeatedText()))))
    "comment-text" -> verdict(CommentValidation.valid(CommentForm(text = checkNotNull(input.repeatedText()))))
    "question-text" -> verdict(trimQuestionText(checkNotNull(input.repeatedText())).length in 1..2000)
    "date" -> verdict(StoryReadingPolicy.date(input.opt("value") as? String) != null)
    "business-day" -> LocalDate.ofInstant(Instant.parse(input.getString("instant")), fixtureBusinessZone).toString()
    "error" -> {
        val status = if (input.isNull("status")) null else input.getInt("status")
        val body = JSONObject().put("code", input.opt("code"))
        try {
            val reply = FixtureHttp.read(entriesPath, status, body.toString())
            "${reply.status}:${reply.body.getString("code")}"
        } catch (_: IOException) {
            "IOException"
        }
    }
    else -> error("No Android observer for $checkName")
}

fun main(args: Array<String>) = runBlocking {
    val directory = File(args.single())
    val seen = mutableSetOf<String>()
    var passed = 0
    var failed = 0
    var unverified = 0
    FixtureHttp.install()
    for (group in groups) {
        val fixtures = (JsonSlurper().parse(File(directory, "$group.json")) as Map<*, *>)["fixtures"] as List<*>
        check(fixtures.isNotEmpty())
        for (value in fixtures) {
            val fixture = JSONObject(JsonOutput.toJson(value))
            val id = fixture.getString("fixtureId")
            check(seen.add(id)) { "Duplicate fixture $id" }
            for (field in listOf("business", "input", "android", "backend", "expected", "status", "notes")) {
                check(fixture.has(field)) { "$id missing $field" }
            }
            if (fixture.isNull("android")) {
                check(fixture.getString("status") == "unverified") { "$id requires an Android observation" }
                unverified++
                continue
            }
            try {
                val actual = observe(fixture.getJSONObject("input"))
                val expected = fixture.getString("android")
                check(actual == expected) { "expected $expected, observed $actual" }
                println("PASS $id $actual")
                passed++
            } catch (failure: Exception) {
                println("FAIL $id ${failure.message}")
                failed++
            }
        }
    }
    println("Android host: $passed observed, $failed failed, $unverified without Android observation; ${seen.size} shared fixtures.")
    check(failed == 0)
}
