package dev.jude.contracts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The reminder mirror's wire shape, kept identical on the phone and the backend. */
class RemindersTest {

    private val task = ReminderRecord(
        id = 1_768_000_000_000_123L,
        kind = "task",
        triggerAt = 1_786_000_000_000L,
        label = "Renew the passport",
        note = "Reference: 1234",
        days = emptyList(),
        hour = -1,
        minute = -1,
        done = false,
        completedAt = 0L,
        lastFiredAt = 0L,
        createdAt = 1_767_000_000_000L,
    )

    @Test
    fun `a snapshot round-trips through the shared codec`() {
        val snapshot = RemindersResponse(reminders = listOf(task), updatedAt = 1_786_100_000_000L)

        val decoded = JudeJson.decodeFromString<RemindersResponse>(
            JudeJson.encodeToString(RemindersResponse.serializer(), snapshot),
        )

        assertEquals(snapshot, decoded)
    }

    @Test
    fun `a row from an older build keeps its defaults`() {
        val decoded = JudeJson.decodeFromString<ReminderRecord>(
            """{"id":7,"triggerAt":1786000000000,"label":"Water the plants","createdAt":1767000000000}""",
        )

        assertEquals("task", decoded.kind)
        assertEquals(-1, decoded.hour)
        assertEquals(-1, decoded.minute)
        assertEquals(false, decoded.done)
        assertTrue(decoded.days.isEmpty())
    }

    @Test
    fun `an update carries a whole list so an absent row means deleted`() {
        val update = RemindersUpdate(reminders = listOf(task))

        val decoded = JudeJson.decodeFromString<RemindersUpdate>(
            JudeJson.encodeToString(RemindersUpdate.serializer(), update),
        )

        assertEquals(update, decoded)
    }
}
