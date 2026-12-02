package dev.jude.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpToolCatalogTest {

    private fun server(id: String, name: String, url: String = "https://$id.example/mcp") =
        RemoteMcpServer(id = id, name = name, url = url)

    private class FakeProbe : McpToolProbe {
        val results = mutableMapOf<String, McpToolListing?>()

        // listings probes the enabled servers in parallel, so a plain counter loses increments and
        // the call assertions then fail on timing alone. PIT hit this while calculating coverage.
        private val probed = AtomicInteger()
        val calls: Int get() = probed.get()

        @Volatile
        var lastServer: RemoteMcpServer? = null

        override suspend fun list(server: RemoteMcpServer): McpToolListing? {
            probed.incrementAndGet()
            lastServer = server
            return results[server.id]
        }
    }

    @Test
    fun `a listing is cached for the ttl and read again afterwards`() = runTest {
        val probe = FakeProbe()
        var clock = 1_000L
        val catalog = McpToolCatalog(probe = probe, ttlMs = 60_000, now = { clock })
        val home = server("a", "Home Assistant")
        probe.results["a"] = McpToolListing(listOf("turn_on"), 1)

        assertEquals("turn_on", catalog.listings(listOf(home)).getValue("a").names.single())
        assertEquals("turn_on", catalog.listings(listOf(home)).getValue("a").names.single())
        assertEquals(1, probe.calls)

        clock += 60_000
        catalog.listings(listOf(home))
        assertEquals(2, probe.calls)
    }

    @Test
    fun `one failed server does not hide another and a disabled server is not probed`() = runTest {
        val probe = FakeProbe()
        val catalog = McpToolCatalog(probe = probe)
        probe.results["a"] = null
        probe.results["b"] = McpToolListing(listOf("alpha", "beta"), 2)
        val disabled = server("c", "Off").copy(enabled = false)

        val listings = catalog.listings(listOf(server("a", "Broken"), server("b", "Working"), disabled))

        assertNull(listings["a"])
        assertEquals(listOf("alpha", "beta"), listings.getValue("b").names)
        assertNull(listings["c"])
        assertEquals(2, probe.calls)
    }

    @Test
    fun `invalidate drops cached results after a save`() = runTest {
        val probe = FakeProbe()
        val catalog = McpToolCatalog(probe = probe)
        val home = server("a", "Home")
        probe.results["a"] = McpToolListing(emptyList(), 0)

        catalog.listings(listOf(home))
        catalog.invalidate()
        catalog.listings(listOf(home))

        assertEquals(2, probe.calls)
    }

    @Test
    fun `the http probe initializes, reads the session header, and lists tools over sse`() = runTest {
        val bridge = ToyMcpServer(toolCount = 3)
        try {
            val listing = HttpMcpToolProbe(timeoutMs = 2_000)
                .list(server("toy", "Toy", bridge.url).copy(token = "tok"))

            val known = assertNotNull(listing)
            assertEquals(3, known.total)
            assertEquals(listOf("tool_1", "tool_2", "tool_3"), known.names)
            assertEquals("s1", bridge.sessionOnTools, "tools/list carries the initialize session")
            assertEquals("Bearer tok", bridge.authorizationOnInit)
        } finally {
            bridge.stop()
        }
    }

    @Test
    fun `the http probe caps names but keeps the real total`() = runTest {
        val bridge = ToyMcpServer(toolCount = 60)
        try {
            val listing = assertNotNull(
                HttpMcpToolProbe(timeoutMs = 2_000).list(server("toy", "Toy", bridge.url)),
            )
            assertEquals(60, listing.total)
            assertEquals(50, listing.names.size)
        } finally {
            bridge.stop()
        }
    }

    @Test
    fun `an http failure returns null instead of a fake catalog`() = runTest {
        val listing = HttpMcpToolProbe(timeoutMs = 1_000)
            .list(server("dead", "Dead", "http://127.0.0.1:1/mcp"))
        assertNull(listing)
    }

    /** A minimal streamable-HTTP MCP endpoint: initialize, initialized, tools/list, DELETE. */
    private class ToyMcpServer(toolCount: Int) {
        @Volatile
        var sessionOnTools: String? = null

        @Volatile
        var authorizationOnInit: String? = null

        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url: String = "http://127.0.0.1:${server.address.port}/mcp"

        init {
            server.createContext("/mcp") { exchange ->
                val text = exchange.requestBody.bufferedReader().readText()
                if (text.isBlank()) {
                    exchange.sendResponseHeaders(204, -1)
                    exchange.close()
                    return@createContext
                }
                val request = Json.parseToJsonElement(text).jsonObject
                val method = request["method"]?.jsonPrimitive?.content
                when (method) {
                    "initialize" -> {
                        authorizationOnInit = exchange.requestHeaders.getFirst("Authorization")
                        exchange.responseHeaders.add("Mcp-Session-Id", "s1")
                        val body = reply(
                            request["id"]?.jsonPrimitive?.content ?: "1",
                            """{"protocolVersion":"2025-06-18","capabilities":{"tools":{}},"serverInfo":{"name":"toy","version":"1"}}""",
                        )
                        exchange.replyJson(body)
                    }

                    "notifications/initialized" -> {
                        exchange.sendResponseHeaders(202, -1)
                        exchange.close()
                    }

                    "tools/list" -> {
                        sessionOnTools = exchange.requestHeaders.getFirst("Mcp-Session-Id")
                        val tools = (1..toolCount).joinToString(",") {
                            """{"name":"tool_$it","inputSchema":{"type":"object"}}"""
                        }
                        val body = "data: " + reply(
                            request["id"]?.jsonPrimitive?.content ?: "2",
                            """{"tools":[$tools]}""",
                        )
                        exchange.responseHeaders.add("Content-Type", "text/event-stream")
                        exchange.replyText(body)
                    }

                    else -> {
                        exchange.sendResponseHeaders(400, -1)
                        exchange.close()
                    }
                }
            }
            server.start()
        }

        fun stop() = server.stop(0)
    }

    private companion object {
        fun reply(id: String, result: String): String =
            """{"jsonrpc":"2.0","id":$id,"result":$result}"""

        fun HttpExchange.replyJson(body: String) {
            responseHeaders.add("Content-Type", "application/json")
            replyText(body)
        }

        fun HttpExchange.replyText(body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            sendResponseHeaders(200, bytes.size.toLong())
            responseBody.use { it.write(bytes) }
        }
    }
}
