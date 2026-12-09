package dev.jude.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.jude.contracts.AttachmentLimits
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RemoteFilesTest {

    private fun withServer(handler: (HttpExchange) -> Unit, block: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                handler(exchange)
            } finally {
                exchange.close()
            }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `fetches the bytes and takes the name and mime from the response`() {
        withServer(
            { exchange ->
                val body = "%PDF ticket".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/pdf; charset=binary")
                exchange.responseHeaders.add("Content-Disposition", "attachment; filename=\"ticket.pdf\"")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            },
            { base ->
                val file = RemoteFiles.fetch("$base/attachments/ticket")

                assertEquals("%PDF ticket", String(file.bytes))
                assertEquals("ticket.pdf", file.name)
                assertEquals("application/pdf", file.mime)
            },
        )
    }

    @Test
    fun `falls back to the last path segment when no filename is sent`() {
        withServer(
            { exchange ->
                val body = byteArrayOf(1, 2, 3)
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            },
            { base ->
                val file = RemoteFiles.fetch("$base/attachments/report.bin")

                assertEquals("report.bin", file.name)
                assertEquals("", file.mime)
            },
        )
    }

    @Test
    fun `an error response is a failure, not an empty file`() {
        withServer(
            { exchange -> exchange.sendResponseHeaders(404, -1) },
            { base ->
                val failure = assertFailsWith<RemoteFileException> {
                    RemoteFiles.fetch("$base/attachments/missing")
                }
                assertTrue(failure.message.orEmpty().contains("HTTP 404"), failure.message.orEmpty())
            },
        )
    }

    @Test
    fun `a redirect is not followed`() {
        withServer(
            { exchange ->
                exchange.responseHeaders.add("Location", "/attachments/elsewhere")
                exchange.sendResponseHeaders(302, -1)
            },
            { base ->
                val failure = assertFailsWith<RemoteFileException> {
                    RemoteFiles.fetch("$base/attachments/ticket")
                }
                assertTrue(failure.message.orEmpty().contains("HTTP 302"), failure.message.orEmpty())
            },
        )
    }

    @Test
    fun `only http and https urls are accepted`() {
        assertFailsWith<RemoteFileException> { RemoteFiles.fetch("file:///etc/passwd") }
        assertFailsWith<RemoteFileException> { RemoteFiles.fetch("not a url") }
        assertFailsWith<RemoteFileException> { RemoteFiles.fetch("http://user:secret@127.0.0.1/file") }
    }

    @Test
    fun `a file above the attachment cap is rejected before it is stored`() {
        // A fixed-length response with an intentionally short body is the point of this test, but
        // the JDK HTTP server drops that response before sending headers on newer releases. A raw
        // socket lets the fixture declare the length and stop, exactly as a real server may.
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val thread = thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        while (reader.readLine()?.isNotEmpty() == true) {
                            // Drain the request headers.
                        }
                        val declared = AttachmentLimits.MAX_BYTES + 1
                        socket.getOutputStream().apply {
                            write(
                                (
                                    "HTTP/1.1 200 OK\r\n" +
                                        "Content-Length: $declared\r\n" +
                                        "Content-Type: application/octet-stream\r\n" +
                                        "Connection: close\r\n\r\n"
                                    ).toByteArray(StandardCharsets.US_ASCII),
                            )
                            flush()
                        }
                    }
                }
            }
            val failure = assertFailsWith<RemoteFileException> {
                RemoteFiles.fetch("http://127.0.0.1:${server.localPort}/attachments/big.bin")
            }
            assertTrue(failure.message.orEmpty().contains("too large"), failure.message.orEmpty())
            thread.join(2_000)
        }
    }
}
