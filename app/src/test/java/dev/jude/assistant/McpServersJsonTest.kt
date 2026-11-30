package dev.jude.assistant

import dev.jude.assistant.backend.McpServersApi
import dev.jude.assistant.backend.McpServersJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `/mcp/servers` parser and the wire error wording, with no network involved. */
class McpServersJsonTest {

    @Test
    fun `a full list row is parsed without keeping any token`() {
        val raw = """
            {
              "servers": [
                {
                  "id": "srv-1",
                  "name": "Home Assistant",
                  "url": "https://ha.example.test/mcp",
                  "enabled": true,
                  "hasToken": true,
                  "connected": true,
                  "toolCount": 7,
                  "token": "must-never-be-read"
                }
              ]
            }
        """.trimIndent()

        val rows = McpServersJson.parse(raw)

        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals("srv-1", row.id)
        assertEquals("Home Assistant", row.name)
        assertEquals("https://ha.example.test/mcp", row.url)
        assertTrue(row.enabled)
        assertTrue(row.hasToken)
        assertTrue(row.connected)
        assertEquals(7, row.toolCount)
        assertFalse(row.toString().contains("must-never-be-read"))
    }

    @Test
    fun `defaults and a missing id are handled`() {
        val raw = """
            {
              "servers": [
                {"id": "srv-1", "name": "Plain", "url": "https://plain.example.test/mcp"},
                {"name": "No id", "url": "https://ignored.example.test/mcp"}
              ]
            }
        """.trimIndent()

        val rows = McpServersJson.parse(raw)

        assertEquals(1, rows.size)
        assertEquals("Plain", rows.single().name)
        assertTrue(rows.single().enabled)
        assertFalse(rows.single().hasToken)
        assertFalse(rows.single().connected)
        assertEquals(0, rows.single().toolCount)
    }

    @Test
    fun `a single server response is parsed for add and edit`() {
        val row = McpServersJson.parseOne(
            """{"id":"srv-2","name":"Calendar","url":"https://cal.example.test/mcp","enabled":false,"hasToken":false}""",
        )

        assertEquals("srv-2", row?.id)
        assertEquals("Calendar", row?.name)
        assertFalse(row!!.enabled)
        assertNull(McpServersJson.parseOne("{}"))
        assertNull(McpServersJson.parseOne("not json"))
    }

    @Test
    fun `wire errors prefer the backend reason and explain the common statuses`() {
        assertEquals(
            "a server named \"Home\" already exists",
            McpServersApi.errorMessage(409, """{"error":"a server named \"Home\" already exists"}"""),
        )
        assertEquals(
            "The laptop could not reach that URL.",
            McpServersApi.errorMessage(502, "not json"),
        )
        assertEquals(
            "The laptop rejected this phone's token. Pair again in Connection.",
            McpServersApi.errorMessage(401, "{}"),
        )
        assertEquals("The laptop answered HTTP 418.", McpServersApi.errorMessage(418, "{}"))
    }
}
