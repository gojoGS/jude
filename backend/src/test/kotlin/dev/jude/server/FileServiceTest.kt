package dev.jude.server

import com.sun.net.httpserver.HttpServer
import dev.jude.contracts.FileTools
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileServiceTest {

    @Test
    fun `file save copies the fetched file into the attachment store`() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/attachments/ticket") { exchange ->
            try {
                val body = "%PDF ticket".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/pdf")
                exchange.responseHeaders.add("Content-Disposition", "attachment; filename=\"ticket.pdf\"")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } finally {
                exchange.close()
            }
        }
        server.start()
        val dir = Files.createTempDirectory("jude-file-service")
        val database = Database.open(dir.resolve("state.db"))
        try {
            val store = Attachments(dir.resolve("attachments"), database)
            val outcome = FileService(store).call(
                FileTools.SAVE,
                buildJsonObject { put("url", "http://127.0.0.1:${server.address.port}/attachments/ticket") },
            )

            assertTrue(outcome.ok, outcome.message)
            val data = outcome.data as JsonObject
            val id = data["id"]!!.jsonPrimitive.content
            assertEquals("ticket.pdf", data["name"]!!.jsonPrimitive.content)
            assertEquals("application/pdf", data["mime"]!!.jsonPrimitive.content)
            assertTrue(Files.isRegularFile(store.pathFor(id)))
            assertTrue(outcome.message.contains("ticket.pdf"), outcome.message)
        } finally {
            database.close()
            server.stop(0)
        }
    }

    @Test
    fun `file save without a url fails before fetching anything`() = runTest {
        val dir = Files.createTempDirectory("jude-file-service-empty")
        val database = Database.open(dir.resolve("state.db"))
        try {
            val outcome = FileService(Attachments(dir.resolve("attachments"), database))
                .call(FileTools.SAVE, buildJsonObject { })

            assertTrue(!outcome.ok)
            assertTrue(outcome.message.contains("url"), outcome.message)
        } finally {
            database.close()
        }
    }
}
