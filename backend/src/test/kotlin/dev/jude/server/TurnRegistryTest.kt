package dev.jude.server

import dev.jude.contracts.TurnEvent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TurnRegistryTest {
    private val events = mutableListOf<TurnEvent>()

    private fun newTurn(conversationId: String = "c1", sessionId: String = "s1") = Turn(
        conversationId = conversationId,
        sessionID = sessionId,
        sink = { events += it },
    )

    private fun delta(sessionID: String, text: String) = buildJsonObject {
        put("sessionID", sessionID)
        put("delta", text)
    }

    private fun execution(sessionID: String, type: String) = Triple(
        type,
        buildJsonObject { put("sessionID", sessionID) },
        Unit,
    )

    @Test
    fun `second turn for the same conversation is rejected`() = runTest {
        val registry = TurnRegistry()
        assertTrue(registry.register(newTurn()))
        assertFalse(registry.register(newTurn()))
    }

    @Test
    fun `deltas accumulate and done carries the full text`() = runTest {
        val registry = TurnRegistry()
        val turn = newTurn()
        registry.register(turn)

        registry.onEvent("session.text.delta", delta("s1", "Hello "))
        registry.onEvent("session.text.delta", delta("s1", "there"))
        registry.onEvent("session.execution.succeeded", buildJsonObject { put("sessionID", "s1") })

        assertEquals(
            listOf(
                TurnEvent.Delta("Hello "),
                TurnEvent.Delta("there"),
                TurnEvent.Done("Hello there"),
            ),
            events,
        )
        assertTrue(turn.finished)
    }

    @Test
    fun `events for another session are ignored`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn(sessionId = "s1"))

        registry.onEvent("session.text.delta", delta("other", "nope"))
        registry.onEvent("session.execution.succeeded", buildJsonObject { put("sessionID", "other") })

        assertTrue(events.isEmpty())
    }

    @Test
    fun `failure carries the agent message and partial text`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())

        registry.onEvent("session.text.delta", delta("s1", "partial"))
        registry.onEvent(
            "session.execution.failed",
            buildJsonObject {
                put("sessionID", "s1")
                put("error", buildJsonObject { put("message", "model exploded") })
            },
        )

        assertEquals(TurnEvent.Failed("model exploded", "partial"), events.last())
    }

    @Test
    fun `interrupt becomes a cancellation`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())

        registry.onEvent("session.execution.interrupted", buildJsonObject { put("sessionID", "s1") })

        assertEquals(TurnEvent.Cancelled(""), events.single())
    }

    @Test
    fun `terminal frame is written once`() = runTest {
        val registry = TurnRegistry()
        val turn = newTurn()
        registry.register(turn)

        turn.finish(TurnEvent.Done("a"))
        turn.finish(TurnEvent.Done("b"))
        turn.send(TurnEvent.Delta("late"))

        assertEquals(listOf<TurnEvent>(TurnEvent.Done("a")), events)
    }
}
