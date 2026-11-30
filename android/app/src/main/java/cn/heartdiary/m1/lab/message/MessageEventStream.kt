package cn.heartdiary.m1.lab.message

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.BufferedReader

private const val MAX_EVENT_LINE = 12_288
private const val MAX_ITEMS = 16

private fun BufferedReader.boundedLine(): String? {
    val result = StringBuilder()
    while (true) {
        val char = read()
        if (char == -1) return null
        if (char == 10) return result.toString().removeSuffix("\r")
        check(result.length < MAX_EVENT_LINE) { "MESSAGE_FRAME_LIMIT" }
        result.append(char.toChar())
    }
}

internal suspend fun readMessageEvents(
    reader: BufferedReader,
    initial: MessageCursor?,
    onProgress: suspend (MessageProgress) -> Boolean,
) {
    val catchup = MessageCatchup(initial)
    val fields = mutableMapOf<String, String>()
    while (true) {
        currentCoroutineContext().ensureActive()
        val line = reader.boundedLine() ?: return
        if (line.startsWith(":")) continue
        if (line.isNotEmpty()) {
            val field = line.substringBefore(':')
            require(field in setOf("id", "event", "data") && field !in fields)
            fields[field] = line.substringAfter(':', "").removePrefix(" ")
            continue
        }
        if (fields.isEmpty()) continue
        val cursor = requireNotNull(MessageCursor.parse(fields["id"]))
        val body = JSONObject(fields.getValue("data"))
        val progress = when (fields.getValue("event")) {
            "cursor" -> {
                require(body.length() == 0)
                catchup.baseline(cursor)
            }
            "messages" -> {
                val items = body.getJSONArray("items")
                require(body.length() == 2 && items.length() <= MAX_ITEMS)
                val refs = List(items.length()) { index ->
                    val item = items.getJSONObject(index)
                    val revision = item.get("revision")
                    require(item.length() == 2 && (revision is Int || revision is Long))
                    MessageRef(item.get("id") as String, (revision as Number).toLong())
                }
                catchup.messages(cursor, refs, body.get("more") as Boolean)
            }
            else -> error("INVALID_MESSAGE_EVENT")
        }
        fields.clear()
        if (progress != null && !onProgress(progress)) return
    }
}
