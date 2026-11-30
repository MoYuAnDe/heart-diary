package cn.heartdiary.m1.lab.message

internal const val MAX_MESSAGE_SEQUENCE = 9_007_199_254_740_991L
private val cursorPattern = Regex("([a-f0-9]{32})\\.(0|[1-9][0-9]{0,15})")

internal data class MessageCursor(val streamId: String, val sequence: Long) {
    override fun toString() = "$streamId.$sequence"

    companion object {
        fun parse(value: String?): MessageCursor? {
            val match = value?.let(cursorPattern::matchEntire) ?: return null
            val sequence = match.groupValues[2].toLong().takeIf { it <= MAX_MESSAGE_SEQUENCE } ?: return null
            return MessageCursor(match.groupValues[1], sequence)
        }
    }
}

internal data class MessageRef(val id: String, val revision: Long) {
    init {
        require(id.length in 1..200 && id.none { it < ' ' || it == '/' } && revision in 1..MAX_MESSAGE_SEQUENCE)
    }
}

internal const val MAX_SYSTEM_MESSAGE_REFS = 32

internal fun mergeSystemMessageRefs(previous: List<MessageRef>, incoming: List<MessageRef>): List<MessageRef> {
    val byId = linkedMapOf<String, MessageRef>()
    for (ref in previous + incoming) {
        if ((byId[ref.id]?.revision ?: 0) > ref.revision) continue
        byId.remove(ref.id)
        byId[ref.id] = ref
    }
    return byId.values.toList().takeLast(MAX_SYSTEM_MESSAGE_REFS)
}

internal fun remainingSystemMessages(current: List<MessageRef>, confirmed: List<MessageRef>): List<MessageRef> =
    current.filter { card -> confirmed.none { it.id == card.id && it.revision >= card.revision } }

internal data class MessageProgress(
    val cursor: MessageCursor, val latest: MessageRef?, val notificationCount: Int,
    val references: List<MessageRef> = listOfNotNull(latest),
)

internal class MessageCatchup(initial: MessageCursor?) {
    private var cursor = initial
    private var latest: MessageRef? = null
    private var notificationCount = 0
    private var references = emptyList<MessageRef>()

    fun baseline(next: MessageCursor): MessageProgress {
        cursor = next
        latest = null
        notificationCount = 0
        references = emptyList()
        return MessageProgress(next, null, 0)
    }

    fun messages(next: MessageCursor, refs: List<MessageRef>, more: Boolean): MessageProgress? {
        val previous = checkNotNull(cursor)
        require(previous.streamId == next.streamId)
        if (next.sequence <= previous.sequence) return null
        cursor = next
        latest = refs.lastOrNull() ?: latest
        notificationCount += refs.size
        references = mergeSystemMessageRefs(references, refs)
        if (more) return null
        return MessageProgress(next, latest, notificationCount, references).also {
            latest = null
            notificationCount = 0
            references = emptyList()
        }
    }
}
