package cn.heartdiary.m1.lab

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.message.MessageCursor
import cn.heartdiary.m1.lab.message.MessageProgress
import cn.heartdiary.m1.lab.message.MessageRef
import cn.heartdiary.m1.lab.message.newMessageNotification
import cn.heartdiary.m1.lab.message.readMessageEvents
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageEventStreamTest {
    private val stream = "0a112233445566778899aabbccddeeff"

    @Test fun mergesCatchupAndIgnoresAnIncompleteOrRepeatedFrame() = runBlocking {
        val data = """
            : connected

            id: $stream.0
            event: cursor
            data: {}

            id: $stream.2
            event: messages
            data: {"items":[{"id":"first","revision":1}],"more":true}

            : heartbeat

            id: $stream.3
            event: messages
            data: {"items":[{"id":"first","revision":2}],"more":false}

            id: $stream.3
            event: messages
            data: {"items":[{"id":"first","revision":2}],"more":false}

            id: $stream.4
            event: messages
            data: {"items":[{"id":"unfinished","revision":1}],"more":false}
        """.trimIndent() + "\n"
        val progress = mutableListOf<MessageProgress>()
        readMessageEvents(data.reader().buffered(), null) { progress.add(it) }
        assertEquals(listOf(
            MessageProgress(MessageCursor(stream, 0), null, 0),
            MessageProgress(MessageCursor(stream, 3), MessageRef("first", 2), 2),
        ), progress)
    }

    @Test fun rejectsOverlongFramesBeforeProcessingAnyCursor() = runBlocking {
        var delivered = false
        val large = "data: " + "x".repeat(15_000) + "\n\n"
        val result = runCatching {
            readMessageEvents(large.reader().buffered(), null) { delivered = true; true }
        }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals(false, delivered)
    }

    @Test fun newDeliveryUpdatesCanAlertOnTheExistingMessageChannel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tap = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        try {
            val update = newMessageNotification(context, tap, 10, byteArrayOf(1, 2, 3))
            assertEquals("new_messages", update.channelId)
            assertEquals(0, update.flags and Notification.FLAG_ONLY_ALERT_ONCE)
            assertEquals(10, update.number)
            assertEquals(null, update.group)
            assertEquals(0, update.flags and Notification.FLAG_AUTO_CANCEL)
            val refreshed = newMessageNotification(context, tap, 1, byteArrayOf(1,2,3), alert = false)
            assertTrue(refreshed.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        } finally {
            tap.cancel()
        }
    }
}
