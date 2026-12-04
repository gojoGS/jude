package dev.jude.assistant.voice

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

/** The socket teardown races behind #56, including callbacks from replaced sessions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SonioxSttEngineTest {

    private class FakeSocket(private val url: Request) : WebSocket {
        val sentText = mutableListOf<String>()
        var accepted = true
        var sentBytes = 0
        var onSendBytes: (() -> Unit)? = null

        @Volatile
        var closedAt: Pair<Int, String>? = null

        @Volatile
        var frameAfterClose = false

        override fun request(): Request = url

        override fun queueSize(): Long = 0L

        override fun send(text: String): Boolean {
            sentText += text
            return true
        }

        override fun send(bytes: ByteString): Boolean {
            onSendBytes?.invoke()
            if (closedAt != null) frameAfterClose = true
            sentBytes++
            return accepted
        }

        override fun close(code: Int, reason: String?): Boolean {
            closedAt = code to reason.orEmpty()
            return true
        }

        override fun cancel() = Unit
    }

    private data class Session(val socket: FakeSocket, val listener: WebSocketListener)

    private class RecordingListener : SonioxSttEngine.Listener {
        val errors = mutableListOf<String>()
        var opens = 0
        var closes = 0

        override fun onPartial(text: String) = Unit

        override fun onOpen() {
            opens++
        }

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
        val sessions = mutableListOf<Session>()
        val engine = SonioxSttEngine(listener) { _, webSocketListener ->
            val socket = FakeSocket(Request.Builder().url("wss://stt.example/transcribe").build())
            sessions += Session(socket, webSocketListener)
            socket
        }

        fun start(open: Boolean): Session {
            engine.start("test-key")
            val session = sessions.last()
            if (open) session.listener.onOpen(session.socket, response(session.socket))
            return session
        }

        fun frame(): ByteArray = byteArrayOf(1, 2, 3, 4)

        fun response(socket: FakeSocket): Response = Response.Builder()
            .request(socket.request())
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching Protocols")
            .build()
    }

    @Test
    fun `a frame after the auto-endpoint close is dropped quietly`() {
        val harness = Harness()
        val session = harness.start(open = true)
        val engine = harness.engine

        assertEquals(SendResult.Sent, engine.sendAudio(harness.frame()))
        engine.cancel()
        assertEquals(SendResult.Closed, engine.sendAudio(harness.frame()))

        assertTrue(harness.listener.errors.isEmpty())
        assertEquals(1000 to "done", session.socket.closedAt)
    }

    @Test
    fun `a frame before the socket opened is dropped quietly`() {
        val harness = Harness()
        harness.start(open = false)

        assertEquals(SendResult.Closed, harness.engine.sendAudio(harness.frame()))
        assertTrue(harness.listener.errors.isEmpty())
    }

    @Test
    fun `a peer close through onClosing ends the stream quietly`() {
        val harness = Harness()
        val session = harness.start(open = true)
        val engine = harness.engine

        session.listener.onClosing(session.socket, 1000, "")

        assertFalse(engine.isRunning())
        assertFalse(engine.isOpen())
        assertEquals(SendResult.Closed, engine.sendAudio(harness.frame()))
        assertTrue(harness.listener.errors.isEmpty())
        assertEquals(1000 to "", session.socket.closedAt)

        session.listener.onClosed(session.socket, 1000, "")
        session.listener.onClosed(session.socket, 1000, "")

        assertEquals(1, harness.listener.closes)
    }

    @Test
    fun `a locally initiated close notifies once when the socket callback arrives`() {
        val harness = Harness()
        val session = harness.start(open = true)

        session.listener.onMessage(session.socket, """{"finished":true}""")
        session.listener.onClosed(session.socket, 1000, "")

        assertEquals(1, harness.listener.closes)
    }

    @Test
    fun `a refused frame on an open stream is still reported as failed`() {
        val harness = Harness()
        val session = harness.start(open = true)
        session.socket.accepted = false

        assertEquals(SendResult.Failed, harness.engine.sendAudio(harness.frame()))
    }

    @Test
    fun `closing under a busy sender never sends into the closed socket`() {
        val harness = Harness()
        val session = harness.start(open = true)
        val engine = harness.engine
        val results = Collections.synchronizedList(mutableListOf<SendResult>())
        val sendEntered = CountDownLatch(1)
        val releaseSend = CountDownLatch(1)
        session.socket.onSendBytes = {
            sendEntered.countDown()
            releaseSend.await()
        }

        val sender = thread(isDaemon = true, name = "stt-send-race") {
            results += engine.sendAudio(harness.frame())
        }
        lateinit var closer: Thread

        try {
            assertTrue("sender did not enter the socket", sendEntered.await(5, TimeUnit.SECONDS))
            closer = thread(isDaemon = true, name = "stt-close-race") {
                engine.cancel()
            }
            awaitBlockedOrFinished(closer)
            assertEquals("closer must wait for the in-flight send", Thread.State.BLOCKED, closer.state)
        } finally {
            releaseSend.countDown()
        }
        sender.join(5_000)
        closer.join(5_000)

        assertFalse(sender.isAlive)
        assertFalse(closer.isAlive)
        assertEquals(listOf(SendResult.Sent), results)
        assertFalse("a close must never surface as a send failure", results.contains(SendResult.Failed))
        assertFalse("no frame may be pushed after the close frame", session.socket.frameAfterClose)
    }

    @Test
    fun `a stale onOpen cannot replace the live session socket`() {
        val harness = Harness()
        val abandoned = harness.start(open = false)
        harness.engine.cancel()
        val live = harness.start(open = true)

        abandoned.listener.onOpen(abandoned.socket, harness.response(abandoned.socket))

        assertTrue(harness.engine.isOpen())
        assertEquals(1, harness.listener.opens)
        assertEquals(SendResult.Sent, harness.engine.sendAudio(harness.frame()))
        assertEquals(0, abandoned.socket.sentBytes)
        assertEquals(1, live.socket.sentBytes)
    }

    @Test
    fun `a stale onClosed cannot clear the live session flags`() {
        val harness = Harness()
        val abandoned = harness.start(open = false)
        harness.engine.cancel()
        val live = harness.start(open = true)

        abandoned.listener.onClosed(abandoned.socket, 1000, "")

        assertTrue(harness.engine.isOpen())
        assertEquals(0, harness.listener.closes)
        assertEquals(SendResult.Sent, harness.engine.sendAudio(harness.frame()))
        assertEquals(1, live.socket.sentBytes)
    }

    @Test
    fun `a stale onFailure cannot clear the live session flags`() {        val harness = Harness()
        val abandoned = harness.start(open = false)
        harness.engine.cancel()
        val live = harness.start(open = true)

        abandoned.listener.onFailure(abandoned.socket, IllegalStateException("old socket"), null)

        assertTrue(harness.engine.isOpen())
        assertTrue(harness.listener.errors.isEmpty())
        assertEquals(SendResult.Sent, harness.engine.sendAudio(harness.frame()))
        assertEquals(1, live.socket.sentBytes)
    }

    @Test
    fun `an open after the turn was cancelled does not attach capture`() {
        val harness = Harness()
        val session = harness.start(open = false)
        harness.engine.cancel()

        // The handshake completes after the user discarded the turn.
        session.listener.onOpen(session.socket, harness.response(session.socket))

        assertEquals(0, harness.listener.opens)
        assertFalse(harness.engine.isOpen())
        assertEquals(SendResult.Closed, harness.engine.sendAudio(harness.frame()))
    }

    @Test
    fun `a failure after the turn ended is not reported`() {
        val harness = Harness()
        val session = harness.start(open = true)
        harness.engine.cancel()

        // OkHttp reports the teardown failure of the socket cancel() just closed.
        session.listener.onFailure(session.socket, IllegalStateException("socket closed"), null)

        assertTrue(harness.listener.errors.isEmpty())
    }

    @Test
    fun `a failure on a live stream is reported`() {
        val harness = Harness()
        val session = harness.start(open = true)

        session.listener.onFailure(session.socket, IllegalStateException("connection reset"), null)

        assertEquals(listOf("connection reset"), harness.listener.errors)
        assertFalse(harness.engine.isRunning())
        assertEquals(SendResult.Closed, harness.engine.sendAudio(harness.frame()))
    }

    /** Waits up to five seconds for the thread to block on the session lock or to finish. */
    private fun awaitBlockedOrFinished(thread: Thread) {
        val deadline = System.currentTimeMillis() + 5_000
        while (thread.isAlive && thread.state != Thread.State.BLOCKED) {
            if (System.currentTimeMillis() > deadline) return
            thread.join(10)
        }
    }
}
