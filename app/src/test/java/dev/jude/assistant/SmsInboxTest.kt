package dev.jude.assistant

import dev.jude.assistant.actions.SmsInbox
import dev.jude.assistant.actions.SmsMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test


class SmsInboxTest {

    private fun message(from: String, text: String, at: Long) =
        SmsMessage(from = from, text = text, at = at)

    @Test
    fun `merge keeps newest first and drops an exact duplicate`() {
        val existing = listOf(message("Alice", "See you at six", 100L))
        val incoming = listOf(
            message("Bob", "Running late", 200L),
            message("Alice", "See you at six", 100L),
        )

        val merged = SmsInbox.merge(existing, incoming)

        assertEquals(listOf("Bob", "Alice"), merged.map { it.from })
        assertEquals(2, merged.size)
    }

    @Test
    fun `exact dedupe keeps two genuine identical texts with different timestamps`() {
        val existing = listOf(message("Alice", "ok", 100_000L))
        val next = listOf(message("Alice", "ok", 130_000L))

        val merged = SmsInbox.merge(existing, next)

        assertEquals(2, merged.size)
        assertEquals(listOf(130_000L, 100_000L), merged.map { it.at })
    }

    @Test
    fun `debug repost collapse drops an adb repost with a fresh timestamp`() {
        val existing = listOf(message("Alice", "See you at six", 100_000L))
        val repost = listOf(message("Alice", "See you at six", 140_000L))

        assertEquals(1, SmsInbox.merge(existing, repost, collapseReposts = true).size)
    }

    @Test
    fun `merge caps at the newest messages`() {
        val existing = (1L..5L).map { message("Alice", "message $it", it * 1_000L) }

        val merged = SmsInbox.merge(emptyList(), existing, cap = 3)

        assertEquals(listOf("message 5", "message 4", "message 3"), merged.map { it.text })
    }

    @Test
    fun `contact filter matches sender name or number ignoring case`() {
        val messages = listOf(
            message("Alice", "See you at six", 300L),
            message("+36301234567", "Package delivered", 200L),
            message("Bob", "Running late", 100L),
        )

        assertEquals(listOf("Alice"), SmsInbox.filter(messages, contact = "alice").map { it.from })
        assertEquals(
            listOf("+36301234567"),
            SmsInbox.filter(messages, contact = "3012").map { it.from },
        )
        assertEquals(emptyList<SmsMessage>(), SmsInbox.filter(messages, contact = "Carol"))
    }

    @Test
    fun `keyword filter matches the text ignoring case`() {
        val messages = listOf(
            message("Alice", "See you at SIX", 300L),
            message("Bob", "Running late", 200L),
        )

        assertEquals(listOf("Alice"), SmsInbox.filter(messages, query = "six").map { it.from })
        assertEquals(emptyList<SmsMessage>(), SmsInbox.filter(messages, query = "appointment"))
    }

    @Test
    fun `keyword filter ignores accents and case`() {
        val messages = listOf(
            message("Rendelo", "Pszichiátria időpont 2027. január 19.", 300L),
            message("Bob", "Running late", 200L),
        )

        assertEquals(listOf("Rendelo"), SmsInbox.filter(messages, query = "pszichiatria").map { it.from })
        assertEquals(listOf("Rendelo"), SmsInbox.filter(messages, query = "idopont").map { it.from })
        assertEquals(listOf("Rendelo"), SmsInbox.filter(messages, query = "JANUAR").map { it.from })
    }

    @Test
    fun `contact and keyword filters combine`() {
        val messages = listOf(
            message("Alice", "See you at six", 300L),
            message("Bob", "Six tickets left", 200L),
        )

        assertEquals(
            listOf("Alice"),
            SmsInbox.filter(messages, contact = "Alice", query = "six").map { it.from },
        )
    }

    @Test
    fun `conversation grouping counts messages and orders by last time`() {
        val messages = listOf(
            message("Alice", "First", 100L),
            message("Bob", "Only", 200L),
            message("alice", "Second", 300L),
        )

        val conversations = SmsInbox.conversations(messages)

        assertEquals(listOf("Alice", "Bob"), conversations.map { it.from })
        assertEquals(2, conversations[0].count)
        assertEquals(300L, conversations[0].lastAt)
        assertEquals(1, conversations[1].count)
    }

    @Test
    fun `message collapses whitespace and caps stored fields`() {
        val normalized = SmsInbox.message("  Alice \n Smith ", "  hello\n\nworld  ", 100L)

        assertEquals("Alice Smith", normalized?.from)
        assertEquals("hello world", normalized?.text)

        val long = SmsInbox.message("a".repeat(100), "b".repeat(600), 100L)
        assertEquals(SmsInbox.MAX_FROM_CHARS, long?.from?.length)
        assertEquals(SmsInbox.MAX_TEXT_CHARS, long?.text?.length)
    }

    @Test
    fun `blank or undated messages are rejected`() {
        assertNull(SmsInbox.message("", "hello", 100L))
        assertNull(SmsInbox.message("Alice", " ", 100L))
        assertNull(SmsInbox.message("Alice", "hello", 0L))
    }
}
