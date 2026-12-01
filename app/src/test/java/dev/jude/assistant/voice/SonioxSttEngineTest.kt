package dev.jude.assistant.voice

import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The teardown race behind #56: an auto endpoint closes the socket while the capture thread still
 * has a frame in flight. That frame must come back as [SendResult.Closed], never as a failure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SonioxSttEngineTest {

    private class FakeSocket(private val url: Request) : WebSocket {
        val sentText = mutableListOf<String>()
        var accepted = true
        var closedAt: Pair<Int, String>? = null
        var frameAfterClose = false

        override fun request(): Request = url

        override fun queueSize(): Long = 0L

        override fun send(text: String): Boolean {
            sentText += text
            return true
        }

        override fun send(bytes: ByteString): Boolean {
            if (closedAt != null) frameAfterClose = true
            return accepted
        }

        override fun close(code: Int, reason: String?): Boolean {
            closedAt = code to reason.orEmpty()
            return true
        }

        override fun cancel() = Unit
    }

    private class RecordingListener : SonioxSttEngine.Listener {
        val errors = mutableListOf<String>()
        var closes = 0

        override fun onPartial(text: String) = Unit

        override fun onSegment(text: String, language: String) = Unit

        override fun onClosed() {
            closes++
        }

        override fun onError(message: String) {
            errors += message
        }
    }

    private class Harness {
        val listener = RecordingListener()
        val socket = FakeSocket(Request.Builder().url("wss://stt.example/transcribe").build())
        lateinit var socketListener: WebSocketListener
        var engine: SonioxSttEngine? = null

        fun start(open: Boolean) {
            val created = SonioxSttEngine(listener) { _, webSocketListener ->
                socketListener = webSocketListener
                socket
            }
            engine = created
            created.start("test-key")
            if (open) {
                socketListener.onOpen(socket, response())
            }
        }

        fun frame(): ByteArray = byteArrayOf(1, 2, 3, 4)

        private fun response(): Response = Response.Builder()
            .request(socket.request())
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching Protocols")
            .build()
    }

    @Test
    fun `a frame after the auto-endpoint close is dropped quietly`() {
        val harness = Harness().apply { start(open = true) }
        val engine = requireNotNull(harness.engine)

        assertEquals(SendResult.Sent, engine.sendAudio(harness.frame()))
        engine.cancel()
        assertEquals(SendResult.Closed, engine.sendAudio(harness.frame()))

        assertTrue(harness.listener.errors.isEmpty())
        assertEquals(1000 to "done", harness.socket.closedAt)
    }

    @Test
    fun `a frame before the socket opened is dropped quietly`() {
        val harness = Harness().apply { start(open = false) }
        val engine = requireNotNull(harness.engine)

        assertEquals(SendResult.Closed, engine.sendAudio(harness.frame()))
        assertTrue(harness.listener.errors.isEmpty())
    }

    @Test
    fun `a peer close is not turned into a failed send`() {
        val harness = Harness().apply { start(open = true) }
        val engine = requireNotNull(harness.engine)

        harness.socketListener.onClosed(harness.socket, 1000, "")

        assertEquals(SendResult.Closed, engine.sendAudio(harness.frame()))
        assertTrue(harness.listener.errors.isEmpty())
        assertEquals(1, harness.listener.closes)
    }

    @Test
    fun `a refused frame on an open stream is still reported as failed`() {
        val harness = Harness().apply { start(open = true) }
        val engine = requireNotNull(harness.engine)

        harness.socket.accepted = false

        assertEquals(SendResult.Failed, engine.sendAudio(harness.frame()))
    }

    @Test
    fun `closing under a busy sender never sends into the closed socket`() {
        val harness = Harness().apply { start(open = true) }
        val engine = requireNotNull(harness.engine)
        val results = Collections.synchronizedSet(mutableSetOf<SendResult>())
        val started = CountDownLatch(1)

        val sender = thread(name = "stt-send-race") {
            started.await()
            repeat(SEND_ATTEMPTS) { results += engine.sendAudio(harness.frame()) }
        }
        started.countDown()
        engine.cancel()
        sender.join(SENDER_JOIN_MS)

        assertFalse(sender.isAlive)
        assertFalse("a close must never surface as a send failure", results.contains(SendResult.Failed))
        assertFalse("no frame may be pushed after the close frame", harness.socket.frameAfterClose)
    }

    private companion object {
        const val SEND_ATTEMPTS = 5_000
        const val SENDER_JOIN_MS = 5_000L
    }
}
