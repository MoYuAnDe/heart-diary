package cn.heartdiary.m1.lab.message

fun main() {
    val stream = "abc123".repeat(5) + "ab"
    fun cursor(sequence: Long) = checkNotNull(MessageCursor.parse("$stream.$sequence"))
    check(MessageCursor.parse("$stream.00") == null)
    check(MessageCursor.parse("$stream.9007199254740992") == null)
    check(MessageCursor.parse("wrong.10") == null)

    val initial = MessageCatchup(null)
    check(initial.baseline(cursor(3)) == MessageProgress(cursor(3), null, 0))
    val latest = MessageRef("group", 2)
    check(initial.messages(cursor(4), listOf(MessageRef("other", 1)), more = true) == null)
    check(initial.messages(cursor(5), listOf(latest), more = true) == null)
    val unrelated = MessageRef("other", 1)
    check(initial.messages(cursor(6), emptyList(), more = false) == MessageProgress(cursor(6), latest, 2, listOf(unrelated,latest)))
    check(initial.messages(cursor(6), listOf(latest), more = false) == null)

    val resumed = MessageCatchup(cursor(6))
    check(resumed.messages(cursor(7), listOf(MessageRef("group", 3)), more = false) ==
        MessageProgress(cursor(7), MessageRef("group", 3), 1))

    val burst = MessageCatchup(cursor(10))
    val firstPage = (1..7).map { MessageRef("burst-$it", 1) }
    val lastPage = (8..10).map { MessageRef("burst-$it", 1) }
    check(burst.messages(cursor(17), firstPage, more = true) == null)
    check(burst.messages(cursor(17), firstPage, more = true) == null)
    val combined = checkNotNull(burst.messages(cursor(20), lastPage, more = false))
    check(combined.latest == MessageRef("burst-10", 1))
    check(combined.notificationCount == 10) {
        "A combined reminder must count all ten delivered notifications"
    }
    check(remainingSystemMessages(listOf(unrelated,latest),listOf(MessageRef("group",1))) == listOf(unrelated,latest))
    check(remainingSystemMessages(listOf(unrelated,latest),listOf(latest)) == listOf(unrelated))
    check(remainingSystemMessages(listOf(latest),listOf(latest)) == emptyList<MessageRef>())
    check(mergeSystemMessageRefs(listOf(unrelated,latest),listOf(MessageRef("group",3))) == listOf(unrelated,MessageRef("group",3)))
    check(burst.messages(cursor(21), listOf(MessageRef("burst-10", 2)), more = false) ==
        MessageProgress(cursor(21), MessageRef("burst-10", 2), 1))

    val replacement = checkNotNull(MessageCursor.parse("${"e".repeat(32)}.0"))
    check(runCatching { resumed.messages(replacement, listOf(latest), false) }.isFailure)
    check(resumed.baseline(replacement) == MessageProgress(replacement, null, 0))
    check(resumed.messages(replacement.copy(sequence = 1), emptyList(), false) ==
        MessageProgress(replacement.copy(sequence = 1), null, 0))
    println("Message delivery cursor and catch-up passed")
}
