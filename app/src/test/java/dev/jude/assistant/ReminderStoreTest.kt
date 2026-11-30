package dev.jude.assistant

import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderJson
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The prefs file format, exercised through the same codec [ReminderStore] uses. The old fixture is
 * an alarm written before notes, done state, and fire bookkeeping existed.
 */
class ReminderStoreTest {

    private val oldFormat = """
        [
          {
            "id": 1700000000000001,
            "kind": "alarm",
            "triggerAt": 1700003600000,
            "label": "Wake up",
            "days": [2, 3, 4, 5, 6],
            "hour": 7,
            "minute": 0,
            "createdAt": 1700000000000
          }
        ]
    """.trimIndent()

    @Test
    fun `an old-format entry loads with the new defaults`() {
        val loaded = ReminderJson.decode(oldFormat)

        assertEquals(1, loaded.size)
        val alarm = loaded.single()
        assertEquals(1700000000000001L, alarm.id)
        assertEquals("alarm", alarm.kind)
        assertEquals(1700003600000L, alarm.triggerAt)
        assertEquals("Wake up", alarm.label)
        assertEquals(listOf(2, 3, 4, 5, 6), alarm.days)
        assertEquals(7, alarm.hour)
        assertEquals(0, alarm.minute)
        assertEquals(1700000000000L, alarm.createdAt)
        assertEquals("", alarm.note)
        assertFalse(alarm.done)
        assertEquals(0L, alarm.completedAt)
        assertEquals(0L, alarm.lastFiredAt)
    }

    @Test
    fun `a new reminder round-trips through the store format`() {
        val reminders = listOf(
            Reminder(
                id = 11L,
                kind = "task",
                triggerAt = 1_800_000_000_000L,
                label = "Call the landlord",
                note = "Ask about the boiler",
                days = listOf(5),
                hour = 17,
                minute = 0,
                done = true,
                completedAt = 1_799_000_000_000L,
                lastFiredAt = 1_798_000_000_000L,
                createdAt = 1_797_000_000_000L,
            ),
            Reminder(
                id = 12L,
                kind = "timer",
                triggerAt = 1_800_000_060_000L,
                label = "pasta",
                createdAt = 1_800_000_000_000L,
            ),
        )

        val decoded = ReminderJson.decode(ReminderJson.encode(reminders))

        assertEquals(reminders, decoded)
    }

    @Test
    fun `the encoded format keeps the old keys and adds the new ones`() {
        val json = JSONArray(ReminderJson.encode(listOf(Reminder(1L, "alarm", 2L, "Wake")))).getJSONObject(0)

        assertTrue(json.has("id"))
        assertTrue(json.has("kind"))
        assertTrue(json.has("triggerAt"))
        assertTrue(json.has("label"))
        assertTrue(json.has("days"))
        assertTrue(json.has("hour"))
        assertTrue(json.has("minute"))
        assertTrue(json.has("createdAt"))
        assertTrue(json.has("note"))
        assertTrue(json.has("done"))
        assertTrue(json.has("completedAt"))
        assertTrue(json.has("lastFiredAt"))
    }

    @Test
    fun `a corrupt file is an empty store`() {
        assertEquals(emptyList<Reminder>(), ReminderJson.decode("not json"))
    }
}
