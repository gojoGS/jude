package dev.jude.assistant

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test


class OutboxStoreTest {

    private fun entry(
        id: String,
        conversationId: String = "conv-a",
        createdAt: Long = 1_000L,
        attempts: Int = 0,
        nextAttemptAt: Long = 0L,
        manualRetry: Boolean = false,
        attachment: OutboxAttachment? = null,
    ) = OutboxEntry(
        id = id,
        conversationId = conversationId,
        text = "hello $id",
        language = "hu",
        attachment = attachment,
        createdAt = createdAt,
        attempts = attempts,
        nextAttemptAt = nextAttemptAt,
        lastError = null,
        manualRetry = manualRetry,
    )

    @Test
    fun fifoOrderSurvivesSerialization() {
        val original = listOf(entry("a", createdAt = 1L), entry("b", createdAt = 2L), entry("c", createdAt = 3L))
        val decoded = OutboxCodec.decode(OutboxCodec.encode(original))
        assertEquals(listOf("a", "b", "c"), decoded.map { it.id })
        assertEquals(listOf("a", "b", "c"), OutboxLogic.due(decoded, now = 10L).map { it.id })
    }

    @Test
    fun queuedTranscriptStateSurvivesEncodingButIsNotPushedToTheBackend() {
        val conversation = Conversation(
            id = "conv-a",
            title = "Train",
            updatedAt = 10L,
            messages = listOf(
                StoredMessage(
                    fromUser = true,
                    text = "are we there yet",
                    delivery = MessageDelivery.WAITING,
                    requestId = "request-1",
                ),
            ),
        )
        val decoded = ConversationCodec.decode(ConversationCodec.encode(conversation))!!
        assertEquals(MessageDelivery.WAITING, decoded.messages.single().delivery)
        assertEquals("request-1", decoded.messages.single().requestId)

        val pushed = ConversationCodec.decode(
            ConversationCodec.encode(conversation, includeQueued = false),
        )!!
        assertTrue(pushed.messages.isEmpty())
    }

    @Test
    fun capKeepsTheOldestAndRefusesTheNewest() {
        var entries = emptyList<OutboxEntry>()
        for (index in 1..OutboxLogic.MAX_ENTRIES) {
            entries = OutboxLogic.append(entries, entry("id-$index"))!!
        }
        assertEquals(OutboxLogic.MAX_ENTRIES, entries.size)
        assertEquals("id-1", entries.first().id)
        assertNull(OutboxLogic.append(entries, entry("overflow")))
        assertEquals("id-1", entries.first().id)
    }

    @Test
    fun serializationRoundTripKeepsEveryField() {
        val attachment = OutboxAttachment(
            name = "scan.pdf",
            mime = "application/pdf",
            size = 42L,
            path = "/tmp/outbox/id-1",
        )
        val original = entry(
            id = "id-1",
            createdAt = 5_000L,
            attempts = 3,
            nextAttemptAt = 900_000L,
            manualRetry = true,
            attachment = attachment,
        ).copy(lastError = "backend HTTP 500")
        val decoded = OutboxCodec.decode(OutboxCodec.encode(listOf(original))).single()

        assertEquals(original, decoded)
        assertEquals(attachment, decoded.attachment)
        assertTrue(decoded.manualRetry)
    }

    @Test
    fun backoffFollowsTheScheduleAndCapsAtThirtyMinutes() {
        val expected = listOf(
            1 to 30_000L,
            2 to 120_000L,
            3 to 300_000L,
            4 to 900_000L,
            5 to 1_800_000L,
            6 to 1_800_000L,
            20 to 1_800_000L,
        )
        for ((attempts, delay) in expected) {
            assertEquals(delay, OutboxBackoff.delayFor(attempts))
        }
        assertEquals(TimeUnit.MINUTES.toMillis(30), OutboxBackoff.delayFor(99))
    }

    @Test
    fun transportFailureSchedulesBackoffAndDefinitiveFailureWaitsForRetry() {
        val now = 1_000_000L
        val transport = OutboxLogic.recordFailure(
            entry("t", attempts = 1),
            OutboxFailure.TRANSPORT,
            now,
            "connection refused",
        )
        assertEquals(2, transport.attempts)
        assertEquals(now + OutboxBackoff.delayFor(2), transport.nextAttemptAt)
        assertFalse(transport.manualRetry)
        assertEquals("connection refused", transport.lastError)

        val http = OutboxLogic.recordFailure(
            entry("h", attempts = 1, nextAttemptAt = now + 30_000L),
            OutboxFailure.DEFINITIVE,
            now,
            "backend HTTP 500",
        )
        assertEquals(1, http.attempts)
        assertEquals(now + 30_000L, http.nextAttemptAt)
        assertTrue(http.manualRetry)
        assertTrue(OutboxLogic.due(listOf(http), now + TimeUnit.HOURS.toMillis(1)).isEmpty())
    }

    @Test
    fun httpResponsesAreDefinitiveAndTransportLossesAreNot() {
        assertEquals(OutboxFailure.DEFINITIVE, OutboxFailure.of(hasHttpResponse = true))
        assertEquals(OutboxFailure.TRANSPORT, OutboxFailure.of(hasHttpResponse = false))
    }

    @Test
    fun cancelRemovesOnlyTheMatchingEntry() {
        val first = entry("first")
        val second = entry("second")
        val (remaining, removed) = OutboxLogic.removeEntry(listOf(first, second), "second")

        assertEquals(listOf("first"), remaining.map { it.id })
        assertEquals(second, removed)
        assertEquals(listOf(first), OutboxLogic.removeEntry(listOf(first), "missing").first)
        assertNull(OutboxLogic.removeEntry(listOf(first), "missing").second)
    }

    @Test
    fun oneAttemptPerPassInFifoOrder() {
        val pass = OutboxPass(
            listOf(
                entry("a", nextAttemptAt = 0L),
                entry("b", nextAttemptAt = 0L),
                entry("c", nextAttemptAt = Long.MAX_VALUE),
                entry("d", nextAttemptAt = 0L, manualRetry = true),
            ),
            now = 10L,
        )
        assertEquals(listOf("a", "b"), pass.planned.map { it.id })
        assertEquals("a", pass.next()?.id)
        assertEquals("b", pass.next()?.id)
        assertNull(pass.next())
    }

    @Test
    fun aStoppedPassReturnsNothingElse() {
        val pass = OutboxPass(listOf(entry("a"), entry("b")), now = 10L)
        assertEquals("a", pass.next()?.id)
        pass.stop()
        assertNull(pass.next())
    }

    @Test
    fun connectivityResetMakesWaitingEntriesDueButLeavesManualFailures() {
        val waiting = entry("waiting", attempts = 4, nextAttemptAt = 10_000L)
        val manual = entry("manual", attempts = 2, nextAttemptAt = 10_000L, manualRetry = true)
        val reset = OutboxLogic.resetBackoff(listOf(waiting, manual))

        assertEquals(0, reset[0].attempts)
        assertEquals(0L, reset[0].nextAttemptAt)
        assertEquals(manual, reset[1])
        assertEquals(0L, OutboxLogic.earliestAttempt(reset))
    }

    @Test
    fun attachmentIsWrittenReadAndDeletedWithItsEntryPath() {
        val root = Files.createTempDirectory("jude-outbox-test").toFile()
        try {
            val bytes = "attachment bytes".toByteArray()
            val file = OutboxFiles.write(root, "entry-1", bytes)
            assertNotNull(file)
            assertTrue(file!!.isFile)
            assertArrayEquals(bytes, file.readBytes())

            OutboxFiles.delete(file)
            assertFalse(file.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun oversizedOrEmptyAttachmentIsNotStored() {
        val root = Files.createTempDirectory("jude-outbox-test").toFile()
        try {
            assertNull(OutboxFiles.write(root, "empty", ByteArray(0)))
            assertNull(OutboxFiles.write(root, "huge", ByteArray((AttachmentLimits.MAX_BYTES + 1).toInt())))
            assertFalse(File(OutboxFiles.dir(root), "huge").exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
