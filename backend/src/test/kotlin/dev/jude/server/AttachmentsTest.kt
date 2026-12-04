package dev.jude.server

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AttachmentsTest {
    private class Fixture(val dir: Path, val database: Database, val store: Attachments) : AutoCloseable {
        override fun close() = database.close()
    }

    private fun fixture(): Fixture {
        val dir = Files.createTempDirectory("jude-attachments")
        val database = Database.open(dir.resolve("state.db"))
        return Fixture(dir, database, Attachments(dir.resolve("attachments"), database))
    }

    private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    @Test
    fun `identical bytes are stored once and resolve to the same id`() = runTest {
        fixture().use { f ->
            val payload = encode("hello world".toByteArray())
            val first = f.store.put("note.txt", "text/plain", payload)
            val second = f.store.put("renamed.txt", "text/plain", payload)

            assertEquals(first.id, second.id)
            assertEquals(first.name, second.name)
            assertEquals(1, f.database.attachments().size)
            assertTrue(Files.isRegularFile(f.store.pathFor(first.id)))
        }
    }

    @Test
    fun `bytes round-trip through the data url`() = runTest {
        fixture().use { f ->
            val bytes = byteArrayOf(1, 2, 3, 4)
            val info = f.store.put("blob.bin", "application/octet-stream", encode(bytes))
            val (name, url) = assertNotNull(f.store.dataUrl(info.id))

            assertEquals("blob.bin", name)
            assertTrue(url.startsWith("data:application/octet-stream;base64,"))
            assertEquals(encode(bytes), url.substringAfter("base64,"))
        }
    }

    @Test
    fun `already-decoded bytes are stored once with their name and mime`() = runTest {
        fixture().use { f ->
            val first = f.store.putBytes("ticket.pdf", "application/pdf", "ticket".toByteArray())
            val second = f.store.putBytes("renamed.pdf", "application/pdf", "ticket".toByteArray())

            assertEquals(first.id, second.id)
            assertEquals(first.name, second.name)
            assertEquals("application/pdf", first.mime)
            assertEquals(6L, first.size)
            assertTrue(Files.isRegularFile(f.store.pathFor(first.id)))
            assertEquals(1, f.database.attachments().size)
        }
    }

    @Test
    fun `non-base64 and empty payloads are rejected`() = runTest {
        fixture().use { f ->
            assertFailsWith<AttachmentRejected> { f.store.put("a.txt", "text/plain", "not base64!!") }
            assertFailsWith<AttachmentRejected> { f.store.put("a.txt", "text/plain", "") }
        }
    }

    @Test
    fun `oversized payloads are rejected`() = runTest {
        fixture().use { f ->
            val oversized = ByteArray(Attachments.MAX_BYTES + 1)
            assertFailsWith<AttachmentRejected> {
                f.store.put("big.bin", "application/octet-stream", encode(oversized))
            }
        }
    }

    @Test
    fun `unknown ids and malformed ids resolve to nothing`() = runTest {
        fixture().use { f ->
            assertNull(f.store.info("deadbeef"))
            assertNull(f.store.info("0".repeat(64)))
        }
    }

    @Test
    fun `prune drops orphan files and metadata without bytes`() = runTest {
        fixture().use { f ->
            f.dir.resolve("attachments").createDirectories()
            val orphan = f.dir.resolve("attachments").resolve("a".repeat(64))
            orphan.writeBytes(byteArrayOf(9))

            val info = f.store.put("keep.txt", "text/plain", encode("keep".toByteArray()))
            Files.delete(f.store.pathFor(info.id))

            f.store.prune()

            assertTrue(Files.notExists(orphan))
            assertTrue(f.database.attachments().isEmpty())
        }
    }
}
