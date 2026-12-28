package dev.jude.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Exercises the real HTTP shapes against a stub OpenCode server: auth header, session creation body,
 * prompt body, title lookup, MCP readiness parsing, and event stream framing.
 */
class OpencodeApiTest {
    private val servers = mutableListOf<HttpServer>()

    @AfterTest
    fun tearDown() {
        servers.forEach { it.stop(0) }
        servers.clear()
    }

    private fun serveUrl(handler: (HttpExchange) -> Unit): String {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                handler(exchange)
            } finally {
                exchange.close()
            }
        }
        server.start()
        servers += server
        return "http://127.0.0.1:${server.address.port}"
    }

    private fun serve(handler: (HttpExchange) -> Unit): OpencodeApi =
        OpencodeApi(serveUrl(handler), { "pw" })

    private fun HttpExchange.respond(status: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        responseHeaders.add("content-type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun HttpExchange.body(): String = requestBody.bufferedReader().readText()

    private fun expectedAuth(): String =
        "Basic " + Base64.getEncoder().encodeToString("opencode:pw".toByteArray())

    @Test
    fun `requests carry basic auth and parse json`() = runTest {
        var seenAuth: String? = null
        val api = serve { exchange ->
            seenAuth = exchange.requestHeaders.getFirst("authorization")
            exchange.respond(200, """{"data":{"id":"sess-1"}}""")
        }

        val response = api.request("GET", "/api/session")

        assertEquals(expectedAuth(), seenAuth)
        assertTrue(response.ok)
        assertEquals("sess-1", response.json?.get("data")?.let { (it as JsonObject)["id"]?.jsonPrimitive?.content })
    }

    @Test
    fun `missing password fails without a request`() = runTest {
        val api = OpencodeApi("http://127.0.0.1:1", { null })
        val response = api.request("GET", "/api/session")
        assertEquals(503, response.status)
        assertTrue(!response.ok)
    }

    @Test
    fun `mcp readiness maps names to states`() = runTest {
        val api = serve { exchange ->
            exchange.respond(
                200,
                """
                {"data":[
                  {"name":"phone","status":{"status":"connected"}},
                  {"name":"feedback","status":{"status":"connecting"}}
                ]}
                """.trimIndent(),
            )
        }

        assertEquals(
            mapOf("phone" to "connected", "feedback" to "connecting"),
            api.servers(),
        )
    }

    @Test
    fun `session creation sends directory and agent`() = runTest {
        var received = ""
        val api = serve { exchange ->
            received = exchange.body()
            exchange.respond(200, """{"data":{"id":"sess-9"}}""")
        }

        val response = api.createSession("C:\\work", "jude")

        assertTrue(response.ok)
        assertTrue(received.contains("\"directory\":\"C:\\\\work\""), received)
        assertTrue(received.contains("\"agent\":\"jude\""), received)
    }

    @Test
    fun `prompt sends text and files`() = runTest {
        var received = ""
        val api = serve { exchange ->
            received = exchange.body()
            exchange.respond(200, "{}")
        }

        api.prompt(
            "sess-1",
            "hi",
            listOf(buildJsonObject { put("uri", "data:text/plain;base64,aGk=") }),
        )

        assertTrue(received.contains("\"text\":\"hi\""), received)
        assertTrue(received.contains("data:text/plain;base64,aGk="), received)
    }

    @Test
    fun `prompt is not cut off by the short control timeout`() = runTest {
        val url = serveUrl { exchange ->
            Thread.sleep(400)
            exchange.respond(200, "{}")
        }
        val api = OpencodeApi(
            base = url,
            password = { "pw" },
            requestTimeout = Duration.ofMillis(100),
            promptTimeout = Duration.ofSeconds(5),
        )

        val response = api.prompt("sess-1", "hi", emptyList())

        assertTrue(response.ok, response.text)
    }

    @Test
    fun `title is read from the session payload`() = runTest {
        val api = serve { exchange ->
            exchange.respond(200, """{"data":{"id":"s","title":"Morning planning"}}""")
        }
        assertEquals("Morning planning", api.title("s"))
    }

    @Test
    fun `model list is scoped to the workspace directory`() = runTest {
        var uri = ""
        val api = serve { exchange ->
            uri = exchange.requestURI.toString()
            exchange.respond(200, """{"data":[{"id":"m","providerID":"opencode-go","type":"chat"}]}""")
        }

        val response = api.models("C:\\work dir")

        assertTrue(response.ok)
        assertTrue(uri.contains("/api/model?"), uri)
        assertTrue(uri.contains("location%5Bdirectory%5D=C%3A%5Cwork%20dir"), uri)
    }

    @Test
    fun `agent list is scoped to the workspace directory`() = runTest {
        var uri = ""
        val api = serve { exchange ->
            uri = exchange.requestURI.toString()
            exchange.respond(200, """{"data":[{"id":"jude","steps":6}]}""")
        }

        assertTrue(api.agents("C:\\work").ok)
        assertTrue(uri.contains("/api/agent?"), uri)
    }

    @Test
    fun `switch model sends the model ref`() = runTest {
        var received = ""
        val api = serve { exchange ->
            received = exchange.body()
            exchange.respond(204, "")
        }

        val response = api.switchModel("sess-1", "opencode-go", "deepseek-v4.1-flash", variant = null)

        assertTrue(response.ok)
        assertTrue(received.contains("\"providerID\":\"opencode-go\""), received)
        assertTrue(received.contains("\"id\":\"deepseek-v4.1-flash\""), received)
        assertTrue(!received.contains("variant"), received)
    }

    @Test
    fun `messages are read from the session message endpoint`() = runTest {
        var path = ""
        val api = serve { exchange ->
            path = exchange.requestURI.toString()
            exchange.respond(200, """{"data":[]}""")
        }

        assertTrue(api.messages("sess-7").ok)
        assertEquals("/api/session/sess-7/message", path)
    }

    @Test
    fun `stream frames are dispatched in order`() = runTest {
        val api = serve { exchange ->
            val frames = """
                data: {"type":"session.text.delta","data":{"sessionID":"s1","delta":"a"}}

                data: {"type":"session.text.delta","data":{"sessionID":"s1","delta":"b"}}

                data: {"type":"session.execution.succeeded","data":{"sessionID":"s1"}}

            """.trimIndent() + "\n\n"
            val bytes = frames.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("content-type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        val seen = mutableListOf<String>()
        api.streamEvents { type, data ->
            seen += "$type:${data["sessionID"]?.jsonPrimitive?.content}"
        }

        assertEquals(
            listOf("session.text.delta:s1", "session.text.delta:s1", "session.execution.succeeded:s1"),
            seen,
        )
    }
}
