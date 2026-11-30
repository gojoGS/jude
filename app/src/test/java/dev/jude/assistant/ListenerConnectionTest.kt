package dev.jude.assistant

import dev.jude.assistant.voice.ListenerConnection
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenerConnectionTest {

    @Test
    fun `already connected returns immediately without waiting`() {
        val connection = ListenerConnection()
        connection.onConnected()

        val startedAt = System.nanoTime()
        val wait = connection.await(5_000L)
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

        assertEquals(ListenerConnection.Wait.READY, wait)
        assertTrue("took ${elapsedMs}ms", elapsedMs < 1_000L)
    }

    @Test
    fun `signal before the timeout returns ready`() {
        val connection = ListenerConnection()
        val (thread, result) = awaitInThread(connection, 5_000L)
        Thread.sleep(25L)

        val startedAt = System.nanoTime()
        connection.onConnected()
        thread.join(2_000L)
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

        assertFalse(thread.isAlive)
        assertEquals(ListenerConnection.Wait.READY, result.get())
        assertTrue("signal took ${elapsedMs}ms", elapsedMs < 2_000L)
    }

    @Test
    fun `timeout returns the failure state within a loose bound`() {
        val connection = ListenerConnection()

        val startedAt = System.nanoTime()
        val wait = connection.await(50L)
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

        assertEquals(ListenerConnection.Wait.TIMED_OUT, wait)
        assertTrue("took ${elapsedMs}ms", elapsedMs < 2_000L)
    }

    @Test
    fun `disconnect during the wait keeps waiting for the same budget`() {
        val connection = ListenerConnection()
        val (thread, result) = awaitInThread(connection, 250L)
        Thread.sleep(25L)

        connection.onDisconnected()
        thread.join(2_000L)

        assertFalse(thread.isAlive)
        assertEquals(ListenerConnection.Wait.TIMED_OUT, result.get())
    }

    @Test
    fun `a reconnect inside the budget still returns ready`() {
        val connection = ListenerConnection()
        connection.onConnected()
        val (thread, result) = awaitInThread(connection, 5_000L)
        Thread.sleep(25L)

        connection.onDisconnected()
        Thread.sleep(25L)
        connection.onConnected()
        thread.join(2_000L)

        assertFalse(thread.isAlive)
        assertEquals(ListenerConnection.Wait.READY, result.get())
    }

    @Test
    fun `main thread is rejected and a worker is allowed`() {
        assertFalse(ListenerConnection.callerAllowed(isMainThread = true))
        assertTrue(ListenerConnection.callerAllowed(isMainThread = false))
    }

    private fun awaitInThread(
        connection: ListenerConnection,
        timeoutMs: Long,
    ): Pair<Thread, AtomicReference<ListenerConnection.Wait>> {
        val result = AtomicReference<ListenerConnection.Wait>()
        val thread = Thread { result.set(connection.await(timeoutMs)) }
        thread.start()
        return thread to result
    }
}
