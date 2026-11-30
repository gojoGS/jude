package dev.jude.assistant.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.conversation.OutboxAttachment
import dev.jude.assistant.conversation.OutboxEntry
import dev.jude.assistant.conversation.OutboxFailure
import dev.jude.assistant.conversation.OutboxLogic
import dev.jude.assistant.conversation.OutboxQueueResult
import dev.jude.assistant.data.db.JudeDatabase
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OutboxRepositoryTest {

    private lateinit var context: Context
    private lateinit var database: JudeDatabase
    private lateinit var repository: OutboxRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteSharedPreferences("jude_outbox")
        database = Room.inMemoryDatabaseBuilder(context, JudeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = OutboxRepository(context, database, LegacyStoresImport(context, database))
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun entry(id: String, createdAt: Long = 1L) = OutboxEntry(
        id = id,
        conversationId = "conv-a",
        text = "hello",
        createdAt = createdAt,
    )

    @Test
    fun `enqueue persists in insertion order`() = runTest {
        repository.enqueue(entry("a", createdAt = 1L), bytes = null)
        repository.enqueue(entry("b", createdAt = 2L), bytes = null)

        assertEquals(listOf("a", "b"), repository.entries().map { it.id })
    }

    @Test
    fun `an attachment copy is written before the row and deleted with it`() = runTest {
        val attachment = OutboxAttachment(name = "scan.pdf", mime = "application/pdf")
        val result = repository.enqueue(entry("with-file").copy(attachment = attachment), "bytes".toByteArray())

        val stored = (result as OutboxQueueResult.Queued).entry
        val path = stored.attachment?.path.orEmpty()
        assertTrue(File(path).isFile)
        assertEquals(5L, stored.attachment?.size)

        repository.remove("with-file")

        assertFalse(File(path).exists())
        assertTrue(repository.entries().isEmpty())
    }

    @Test
    fun `a duplicate id reports the entry that is already queued`() = runTest {
        val attachment = OutboxAttachment(name = "scan.pdf", mime = "application/pdf")
        val first = repository.enqueue(entry("dup").copy(attachment = attachment), "abc".toByteArray())
        val firstStored = (first as OutboxQueueResult.Queued).entry

        val second = repository.enqueue(entry("dup").copy(attachment = attachment), "abc".toByteArray())

        val secondStored = (second as OutboxQueueResult.Queued).entry
        assertEquals(firstStored.attachment?.path, secondStored.attachment?.path)
        assertEquals(listOf("dup"), repository.entries().map { it.id })
        assertTrue(File(secondStored.attachment?.path.orEmpty()).isFile)
    }

    @Test
    fun `a duplicate id never leaves an orphan attachment file`() = runTest {
        repository.enqueue(entry("orphan"), bytes = null)
        val attachment = OutboxAttachment(name = "scan.pdf", mime = "application/pdf")

        val second = repository.enqueue(entry("orphan").copy(attachment = attachment), "abc".toByteArray())

        val stored = (second as OutboxQueueResult.Queued).entry
        assertNull(stored.attachment)
        val orphaned = File(context.filesDir, "outbox")
            .listFiles()
            .orEmpty()
            .filter { it.name.startsWith("orphan") }
        assertEquals(emptyList<File>(), orphaned)
        assertEquals(1, repository.entries().size)
    }

    @Test
    fun `the queue cap refuses one more entry and keeps the oldest`() = runTest {
        repeat(OutboxLogic.MAX_ENTRIES) { index ->
            repository.enqueue(entry("id-$index", createdAt = index.toLong()), bytes = null)
        }

        val overflow = repository.enqueue(entry("overflow", createdAt = 999L), bytes = null)

        assertEquals(OutboxQueueResult.Full, overflow)
        assertEquals(OutboxLogic.MAX_ENTRIES, repository.entries().size)
        assertEquals("id-0", repository.entries().first().id)
    }

    @Test
    fun `failures, retries, and backoff reset are persisted`() = runTest {
        repository.enqueue(entry("a"), bytes = null)

        val failed = repository.recordFailure("a", OutboxFailure.DEFINITIVE, 10L, "HTTP 500")
        assertEquals(true, failed?.manualRetry)
        assertEquals("HTTP 500", repository.get("a")?.lastError)

        val retried = repository.markForRetry("a")
        assertEquals(false, retried?.manualRetry)
        assertNull(repository.get("a")?.lastError)

        repository.recordFailure("a", OutboxFailure.TRANSPORT, 20L, "offline")
        val reset = repository.resetBackoff()
        assertEquals(0, reset.single().attempts)
        assertEquals(0L, repository.earliestAttempt())
    }

    @Test
    fun `removing an id that is already gone is a no-op`() = runTest {
        assertNull(repository.remove("missing"))
        assertTrue(repository.entries().isEmpty())
    }
}
