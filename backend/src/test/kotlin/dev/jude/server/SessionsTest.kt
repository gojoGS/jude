package dev.jude.server

import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.UsageStats
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SessionsTest {
    private class FakeGateway : OcGateway {
        var sessions = 0
        val dead = mutableSetOf<String>()

        override suspend fun waitForTools(timeoutMs: Long) = true
        override suspend fun createSession(): String? = "sess-${++sessions}"
        override suspend fun sessionAlive(sessionId: String): Boolean = sessionId !in dead
        override suspend fun prompt(sessionId: String, text: String, files: List<JsonObject>) =
            OcResponse(true, 200, JsonObject(emptyMap()), "")
        override suspend fun interrupt(sessionId: String) = OcResponse(true, 200, JsonObject(emptyMap()), "")
        override suspend fun sessionTitle(sessionId: String): String? = null
        override suspend fun models(): List<ModelOption>? = emptyList()
        override suspend fun agent(name: String): AgentDetails? = null
        override suspend fun switchModel(sessionId: String, model: ModelSelection) = true
        override suspend fun usage(sessionId: String, sinceMs: Long): UsageStats? = null
    }

    private fun withSessions(block: suspend (Database, Sessions, FakeGateway) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-sessions")
        val database = Database.open(dir.resolve("state.db"))
        val gateway = FakeGateway()
        try {
            block(database, Sessions(database, gateway), gateway)
        } finally {
            database.close()
        }
    }

    @Test
    fun `a live stored session is reused`() = withSessions { database, sessions, gateway ->
        database.setSession("c1", "live")

        val handle = sessions.ensure("c1")

        assertFalse(handle.recreated)
        assertEquals("live", handle.id)
        assertEquals(0, gateway.sessions)
        assertEquals("live", database.sessionId("c1"))
    }

    @Test
    fun `a dead stored session is replaced`() = withSessions { database, sessions, gateway ->
        database.setSession("c1", "gone")
        gateway.dead += "gone"

        val handle = sessions.ensure("c1")

        assertTrue(handle.recreated)
        assertEquals("sess-1", handle.id)
        assertEquals("sess-1", database.sessionId("c1"))

        val again = sessions.ensure("c1")
        assertFalse(again.recreated)
        assertEquals("sess-1", again.id)
        assertEquals(1, gateway.sessions)
    }

    @Test
    fun `recreate always swaps the session`() = withSessions { database, sessions, _ ->
        database.setSession("c1", "old")

        val created = sessions.recreate("c1")

        assertNotEquals("old", created)
        assertEquals(created, database.sessionId("c1"))
    }
}
