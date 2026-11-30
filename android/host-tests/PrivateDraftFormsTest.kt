package cn.heartdiary.m1.lab.data

import org.json.JSONObject

private const val epoch = "synthetic-epoch"
private const val device = "synthetic-device"

private fun map(slot: String, row: JSONObject) = JSONObject().put(slot, row).toString()

private fun editRow(vararg fields: Pair<String, Any>): JSONObject =
    JSONObject().put("phase", "EDIT").also { row -> fields.forEach { (key, value) -> row.put(key, value) } }

fun main() {
    val firstOrigin = "https://first-diary.example.org"
    val secondOrigin = "https://second-diary.example.org"
    check(albumCommentStorageOrigin(firstOrigin) == firstOrigin)
    check(albumCommentStorageOrigin(secondOrigin) == secondOrigin)
    check(albumCommentStorageOrigin("http://127.0.0.1:47831") == "http://127.0.0.1:47831")
    val scopedKey = "album-comment-forms|" + cacheDigest("${albumCommentStorageOrigin(firstOrigin)}|$epoch|$device")
    check(scopedKey == "album-comment-forms|" + cacheDigest("$firstOrigin|$epoch|$device"))
    check(scopedKey != "album-comment-forms|" + cacheDigest("${albumCommentStorageOrigin(secondOrigin)}|$epoch|$device"))
    check(scopedKey != "album-comment-forms|" + cacheDigest("$firstOrigin|other-epoch|$device"))
    check(scopedKey != "album-comment-forms|" + cacheDigest("$firstOrigin|$epoch|other-device"))
    val first = "f530eb2e-460e-406f-b83f-7f9d5435a111"
    val second = "f530eb2e-460e-406f-b83f-7f9d5435a222"
    val key = "notes-forms|$epoch|$device"
    val note = JSONObject().put("id", first).put("phase", "EDIT")
        .put("text", "a private note").put("stickerId", "sticker-1").put("businessDate", "2026-11-10")
        .put("remote", JSONObject().put("token", "secret")).put("deviceSecret", "private")
    val another = JSONObject(note.toString()).put("id", second)
    val cache = JSONObject().put(first, note).put(second, another).toString()
    val edits = PrivateDraftForms.capture("peng", epoch, device, key, null, cache)
    check(edits.size == 2 && edits.map { it.draftId }.toSet().size == 2)
    check(edits.all { it.content!!.optString("stickerId") == "sticker-1" })
    check(edits.all { !it.content!!.has("remote") && !it.content!!.has("deviceSecret") })
    check(PrivateDraftForms.capture("admin", epoch, device, key, null, cache).isEmpty())
    check(PrivateDraftForms.capture("peng", epoch, "different", key, null, cache).isEmpty())
    check(PrivateDraftForms.capture("peng", epoch, device, key, cache, cache).isEmpty())
    val frozen = JSONObject(note.toString()).put("phase", "PENDING").put("frozen",
        JSONObject().put("operationId", "test-receipt").put("deviceId", device).put("datasetEpoch", epoch)
            .put("payload", JSONObject().put("token", "secret")).toString())
    check(PrivateDraftForms.capture("peng", epoch, device, key, null, map(first, frozen)).isEmpty())
    val originalWire = JSONObject(frozen.getString("frozen")).put("expectedRevision", JSONObject.NULL)
        .put("payload", JSONObject().put("noteId", first).put("content", "a private note").put("businessDate", "2026-11-10"))
        .toString()
    val pending = map(first, JSONObject(frozen.toString()).put("frozen", originalWire))
    val lookup = PrivateDraftForms.pendingReceipts("peng", epoch, device, key, pending).single()
    check(lookup.operationId == "test-receipt" && lookup.wire == originalWire && lookup.method == "PUT")
    check(PrivateDraftForms.pendingReceipts("peng", epoch, device, key, map(first, JSONObject(frozen.toString()).put("method", "DELETE").put("frozen", originalWire))).isEmpty())
    val receipt = JSONObject().put("status", 200).put("result", JSONObject().put("kind", "small_note").put("id", first).put("revision", 1))
    check(PrivateDraftForms.acceptReceipt("peng", epoch, device, key, pending, lookup, 404, JSONObject()) == null)
    check(PrivateDraftForms.acceptReceipt("peng", epoch, device, key, map(first, frozen), lookup, 200, receipt) == null)
    val reconciled = PrivateDraftForms.acceptReceipt("peng", epoch, device, key, pending, lookup, 200, receipt)!!
    check(JSONObject(reconciled.value!!).isNull(first))
    check(PrivateDraftForms.capture("peng", epoch, device, key, pending, reconciled.value).single().operationId == "test-receipt")
    val saved = JSONObject(note.toString()).put("phase", "SAVED").put("frozen", JSONObject.NULL)
    val completed = PrivateDraftForms.capture("peng", epoch, device, key, map(first, frozen), map(first, saved)).single()
    check(completed.operationId == "test-receipt" && completed.content == null)
    val edit = edits.first { it.targetId == first }
    val blank = JSONObject(note.toString()).put("text", " \t\n\u200B\u2060\u034F").put("stickerId", "")
    check(PrivateDraftForms.capture("peng", epoch, device, key, null, map(first, blank)).isEmpty())
    check(PrivateDraftForms.capture("peng", epoch, device, key, map(first, blank), map(first, blank), legacy = true).isEmpty())
    check(filterPageDrafts(key, map(first, blank)) == null)
    val clear = PrivateDraftForms.capture("peng", epoch, device, key, map(first, note), map(first, blank)).single()
    check(clear.cleared && clear.content == null && clear.operationId == null && clear.draftId == edit.draftId)
    val stickerOnly = JSONObject(blank.toString()).put("stickerId", "sticker-1")
    check(filterPageDrafts(key, map(first, stickerOnly)) != null)
    check(PrivateDraftForms.capture("peng", epoch, device, key, null, map(first, stickerOnly)).single().content != null)
    val legacyBlank = JSONObject(edit.content.toString()).put("text", "\u200B\n").put("stickerId", "")
    check(PrivateDraftForms.apply("peng", epoch, device, key, null, edit.kind, edit.draftId, edit.targetId, legacyBlank, null)!!.value == null)
    check(PrivateDraftForms.apply("peng", epoch, device, key, map(first, note), edit.kind, edit.draftId, edit.targetId, legacyBlank, null)!!.value == map(first, note))
    check(filterPageDrafts(key, pending) == pending)
    val questionKey = PrivateDraftForms.key("peng", epoch, device, "questions", null)!!
    val blankAnswer = editRow("assignmentId" to "question-1", "date" to "2026-11-10", "question" to "Default question", "text" to "\u200B")
    check(filterPageDrafts(questionKey, map("question-1_2026-11-10", blankAnswer)) == null)
    check(PrivateDraftForms.capture("peng", epoch, device, questionKey, null, map("question-1_2026-11-10", blankAnswer)).isEmpty())
    val current = PrivateDraftForms.localVersion("peng", epoch, device, key, cache, edit.draftId)
    check(current!!.content!!.getString("text") == "a private note")
    check(PrivateDraftForms.localVersion("peng", epoch, device, key, pending, edit.draftId) == null)
    val copy = PrivateDraftForms.apply("peng", epoch, device, key, null, edit.kind, edit.draftId, edit.targetId, edit.content, null)
    check(JSONObject(copy!!.value!!).getJSONObject(first).getString("text") == "a private note")
    check(PrivateDraftForms.apply("ping", epoch, device, key, null, edit.kind, edit.draftId, edit.targetId, edit.content, null) == null)
    check(PrivateDraftForms.apply("peng", epoch, device, key, map(first, frozen), edit.kind, edit.draftId, edit.targetId, edit.content, null) == null)

    val date = "2026-11-10"
    val examples = listOf(
        Triple("comments", first, editRow("id" to first, "entryId" to "entry-1", "text" to "comment", "moodOptionId" to "mood-1")),
        Triple("questions", "question-1_$date", editRow("assignmentId" to "question-1", "date" to date, "question" to "question", "text" to "unsubmitted answer")),
        Triple("wishes", first, editRow("id" to first, "text" to "wish", "done" to true)),
        Triple("suggestions", "suggestion:peng:$first", editRow("id" to "suggestion:peng:$first", "title" to "suggestion", "description" to "detail", "canEditDescription" to false)),
        Triple("events", first, editRow("id" to first, "date" to date, "title" to "event", "annual" to true)),
        Triple("moods", "${date}_peng", editRow("date" to date, "role" to "peng", "moodKey" to "happy"))
    )
    for ((kind, slot, row) in examples) {
        val storageKey = PrivateDraftForms.key("peng", epoch, device, kind, null)!!
        val captured = PrivateDraftForms.capture("peng", epoch, device, storageKey, null, map(slot, row), legacy = true).single()
        check(captured.legacy && captured.kind == kind)
        val imported = PrivateDraftForms.apply("peng", epoch, device, storageKey, null, kind, captured.draftId, captured.targetId, captured.content, null)!!
        val editable = JSONObject(imported.value!!).getJSONObject(slot)
        check(editable.getString("phase") == "EDIT" && editable.isNull("frozen") && editable.isNull("remote"))
    }
    val profileKey = PrivateDraftForms.key("peng", epoch, device, "couple", "peng")!!
    val original = JSONObject().put("accountKey", "peng").put("datasetEpoch", epoch).put("bucket", "drafts").put("assetId", "avatar-1").put("localId", "device-local-path")
    val profile = editRow("target" to "peng", "name" to "nickname", "avatar" to "avatar-1", "local" to original)
    val avatar = PrivateDraftForms.capture("peng", epoch, device, profileKey, null, profile.toString()).single()
    check(avatar.content!!.isNull("local") && avatar.content.getString("originalAssetId") == "avatar-1")
    check(PrivateDraftForms.apply("peng", epoch, device, profileKey, null, avatar.kind, avatar.draftId, avatar.targetId, avatar.content, null) == null)
    val restoredAvatar = PrivateDraftForms.apply("peng", epoch, device, profileKey, null, avatar.kind, avatar.draftId, avatar.targetId, avatar.content, original)
    check(JSONObject(restoredAvatar!!.value!!).getJSONObject("local").getString("assetId") == "avatar-1")
    check(PrivateDraftForms.key("peng", epoch, device, "couple", "ping") == null)
    val albumKey = PrivateDraftForms.key("peng", epoch, device, "album", null)!!
    val photo = editRow("id" to "photo-1", "version" to 1, "batchId" to first, "batchOrder" to 3, "precision" to "day", "date" to date, "caption" to "caption", "local" to original)
    val photoEdit = PrivateDraftForms.capture("peng", epoch, device, albumKey, null, map("photo-1", photo)).single()
    check(photoEdit.content!!.getInt("batchOrder") == 3)
    val photoCopy = PrivateDraftForms.apply("peng", epoch, device, albumKey, null, "album", photoEdit.draftId, photoEdit.targetId, photoEdit.content, original)
    check(JSONObject(photoCopy!!.value!!).getJSONObject("photo-1").getString("caption") == "caption")
    val albumWire = JSONObject(originalWire).put("payload", JSONObject().put("albumId", "photo-1").put("assetId", "avatar-1")).toString()
    val pendingPhoto = JSONObject(photo.toString()).put("phase", "PENDING").put("frozen", albumWire)
    val photoLookup = PrivateDraftForms.pendingReceipts("peng", epoch, device, albumKey, map("photo-1", pendingPhoto)).single()
    check(photoLookup.path == null && photoLookup.wire == albumWire)
    val verifiedPhoto = map("photo-1", pendingPhoto.put("verified", true))
    check(PrivateDraftForms.pendingReceipts("peng", epoch, device, albumKey, verifiedPhoto).single().path == "/api/v2/album/photo-1")

    val albumCommentsKey = PrivateDraftForms.albumCommentKey(epoch, device)
    check(albumCommentsKey == "album-comment-forms|" + cacheDigest("${cn.heartdiary.m1.lab.BuildConfig.API_BASE}|$epoch|$device"))
    val frozenCommentWire = JSONObject().put("operationId", "keep-original-operation").put("deviceId",device)
        .put("datasetEpoch",epoch).put("expectedRevision",JSONObject.NULL)
        .put("payload",JSONObject().put("commentId",first).put("photoId","photo-1").put("text","pending"))
        .toString()
    val frozenComment = editRow("id" to first,"text" to "pending").put("phase","PENDING")
        .put("frozen",frozenCommentWire)
    val frozenRows=map(PrivateDraftForms.albumCommentSlot("photo-1",first),frozenComment)
    val preserved=PrivateDraftForms.pendingReceipts("peng",epoch,device,albumCommentsKey,frozenRows).single()
    check(preserved.operationId=="keep-original-operation" && preserved.wire==frozenCommentWire)
    val firstComment = editRow("id" to first, "text" to "original")
    val legacyAlbumComment = map("photo-1", firstComment)
    val secondCommentSlot = PrivateDraftForms.albumCommentSlot("photo-1", second)
    val secondComment = editRow("id" to second, "text" to "another")
    val secondEdit = PrivateDraftForms.capture("peng", epoch, device, albumCommentsKey, null, map(secondCommentSlot, secondComment)).single()
    val twoComments = PrivateDraftForms.apply("peng", epoch, device, albumCommentsKey, legacyAlbumComment, "album-comments", secondEdit.draftId, second, secondEdit.content, null)
    val commentRows = JSONObject(twoComments!!.value!!)
    check(commentRows.getJSONObject("photo-1").getString("id") == first)
    check(commentRows.getJSONObject(secondCommentSlot).getString("id") == second)
    check(PrivateDraftForms.capture("peng", epoch, device, albumCommentsKey, null, twoComments.value).map { it.draftId }.toSet().size == 2)

    check(PrivateDraftForms.capture("peng", epoch, device, "questions-catalog|$epoch|$device", null, cache).isEmpty())
    check(PrivateDraftForms.capture("peng", epoch, device, "monthly-forms-v1|$epoch|$device", null, cache).isEmpty())
    println("Private form projections, ordered attachments, same-photo comments, owner scoping and receipt completion passed")
}
