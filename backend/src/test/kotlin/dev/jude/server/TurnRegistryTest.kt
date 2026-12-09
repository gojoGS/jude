package dev.jude.server

import dev.jude.contracts.JudeJson
import dev.jude.contracts.TurnEvent
import dev.jude.contracts.UsageStats
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
    fun `only one turn slot can be claimed`() = runTest {
        val registry = TurnRegistry()
        assertTrue(registry.claim())
        assertFalse(registry.claim())
        registry.release()
        assertTrue(registry.claim())
    }

    @Test
    fun `a registered turn blocks the claim`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())
        assertFalse(registry.claim())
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
    fun `an active turn is not cut off by the idle deadline`() = runTest {
        val turn = Turn(
            conversationId = "c1",
            sessionID = "s1",
            sink = { events += it },
            clock = { testScheduler.currentTime },
        )
        var finished: Boolean? = null
        val waiter = launch { finished = turn.awaitDoneOrIdle(1_000) }

        advanceTimeBy(800)
        turn.delta("still working")
        advanceTimeBy(800)
        assertNull(finished, "activity must push the idle deadline out")

        turn.succeed()
        advanceUntilIdle()
        assertEquals(true, finished)
        waiter.join()
    }

    @Test
    fun `a silent turn hits the idle deadline`() = runTest {
        val turn = Turn(
            conversationId = "c1",
            sessionID = "s1",
            sink = { events += it },
            clock = { testScheduler.currentTime },
        )
        var finished: Boolean? = null
        launch { finished = turn.awaitDoneOrIdle(1_000) }

        advanceTimeBy(1_100)
        advanceUntilIdle()

        assertEquals(false, finished)
    }

    @Test
    fun `tool start and finish become status events with raw names`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())

        registry.onEvent(
            "session.tool.input.started",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
                put("name", "phone_spotify_play")
            },
        )
        registry.onEvent(
            "session.tool.success",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
            },
        )

        assertEquals(
            listOf<TurnEvent>(
                TurnEvent.Tool("phone_spotify_play", TurnEvent.Tool.RUNNING),
                TurnEvent.Tool("phone_spotify_play", TurnEvent.Tool.FINISHED),
            ),
            events,
        )
    }

    @Test
    fun `a google write becomes an action history entry`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())

        registry.onEvent(
            "session.tool.input.started",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
                put("name", "google-workspace_modify_gmail_message_labels")
                put(
                    "input",
                    buildJsonObject {
                        put("message_id", "m1")
                        put("add_label_ids", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("STARRED")) })
                    },
                )
            },
        )
        registry.onEvent(
            "session.tool.success",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
            },
        )

        val log = events.filterIsInstance<TurnEvent.ActionLog>().single()
        assertEquals("google-workspace_modify_gmail_message_labels", log.tool)
        assertEquals("Mail +STARRED", log.summary)
        assertTrue(log.ok)
    }

    @Test
    fun `a google read stays out of the action history`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())

        registry.onEvent(
            "session.tool.input.started",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
                put("name", "google-workspace_search_gmail_messages")
            },
        )
        registry.onEvent(
            "session.tool.success",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
            },
        )

        assertTrue(events.none { it is TurnEvent.ActionLog })
    }

    @Test
    fun `a failed tool also finishes its status`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())

        registry.onEvent(
            "session.tool.input.started",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
                put("name", "feedback_file_issue")
            },
        )
        registry.onEvent(
            "session.tool.failed",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
            },
        )

        assertEquals(
            TurnEvent.Tool("feedback_file_issue", TurnEvent.Tool.FINISHED),
            events.last(),
        )
    }

    @Test
    fun `parallel tools finish only after the last one`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())

        for ((id, name) in listOf("call-1" to "phone_spotify_status", "call-2" to "google-workspace_get_events")) {
            registry.onEvent(
                "session.tool.input.started",
                buildJsonObject {
                    put("sessionID", "s1")
                    put("id", id)
                    put("name", name)
                },
            )
        }
        registry.onEvent(
            "session.tool.success",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
            },
        )

        assertEquals(2, events.size)

        registry.onEvent(
            "session.tool.success",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-2")
            },
        )

        assertEquals(
            TurnEvent.Tool("google-workspace_get_events", TurnEvent.Tool.FINISHED),
            events.last(),
        )
    }

    @Test
    fun `tool events after the terminal frame are ignored`() = runTest {
        val registry = TurnRegistry()
        registry.register(newTurn())

        registry.onEvent(
            "session.execution.succeeded",
            buildJsonObject { put("sessionID", "s1") },
        )
        registry.onEvent(
            "session.tool.input.started",
            buildJsonObject {
                put("sessionID", "s1")
                put("id", "call-1")
                put("name", "phone_spotify_play")
            },
        )

        assertEquals(listOf<TurnEvent>(TurnEvent.Done("")), events)
    }

    @Test
    fun `tool status serializes with the tool wire type`() = runTest {
        val encoded = JudeJson.encodeToString(
            TurnEvent.serializer(),
            TurnEvent.Tool("phone_spotify_play", TurnEvent.Tool.RUNNING),
        )

        assertEquals(
            """{"type":"tool","name":"phone_spotify_play","phase":"running"}""",
            encoded,
        )
    }

    @Test
    fun `usage is persisted and sent between the reply and done`() = runTest {
        val registry = TurnRegistry()
        var persisted: UsageStats? = null
        val usage = UsageStats(
            costUsd = 0.0031,
            inputTokens = 12_000,
            outputTokens = 340,
            cachedInputTokens = 1_000,
        )
        registry.register(
            Turn(
                conversationId = "c1",
                sessionID = "s1",
                usageReader = { usage },
                usageSink = { persisted = it },
                sink = { events += it },
            ),
        )

        registry.onEvent("session.text.delta", delta("s1", "hi"))
        registry.onEvent("session.execution.succeeded", buildJsonObject { put("sessionID", "s1") })

        assertEquals(usage, persisted)
        assertEquals(
            listOf(
                TurnEvent.Delta("hi"),
                TurnEvent.Usage(0.0031, 12_000, 340, 1_000),
                TurnEvent.Done("hi"),
            ),
            events,
        )
    }

    @Test
    fun `a failed usage reading still closes the turn`() = runTest {
        val registry = TurnRegistry()
        registry.register(
            Turn(
                conversationId = "c1",
                sessionID = "s1",
                usageReader = { error("message list unavailable") },
                sink = { events += it },
            ),
        )

        registry.onEvent("session.execution.succeeded", buildJsonObject { put("sessionID", "s1") })

        assertEquals(listOf<TurnEvent>(TurnEvent.Done("")), events)
    }

    @Test
    fun `empty usage adds no event`() = runTest {
        val registry = TurnRegistry()
        registry.register(
            Turn(
                conversationId = "c1",
                sessionID = "s1",
                usageReader = { UsageStats() },
                sink = { events += it },
            ),
        )

        registry.onEvent("session.execution.succeeded", buildJsonObject { put("sessionID", "s1") })

        assertEquals(listOf<TurnEvent>(TurnEvent.Done("")), events)
    }

    @Test
    fun `sole turn is reported only when exactly one is running`() = runTest {
        val registry = TurnRegistry()
        assertNull(registry.soleTurn())

        val first = newTurn(conversationId = "c1", sessionId = "s1")
        registry.register(first)
        assertEquals(first, registry.soleTurn())

        registry.register(newTurn(conversationId = "c2", sessionId = "s2"))
        assertNull(registry.soleTurn())

        registry.remove(first)
        assertEquals("c2", registry.soleTurn()?.conversationId)
    }

    @Test
    fun `recall event serializes with the recall wire type`() = runTest {
        val encoded = JudeJson.encodeToString(
            TurnEvent.serializer(),
            TurnEvent.Recall("c1", "Kitchen", 1_700_000_000_000, "second quote"),
        )

        assertEquals(
            """{"type":"recall","conversationId":"c1","title":"Kitchen",""" +
                """"updatedAt":1700000000000,"snippet":"second quote"}""",
            encoded,
        )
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
