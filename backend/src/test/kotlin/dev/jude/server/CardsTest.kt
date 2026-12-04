package dev.jude.server

import dev.jude.contracts.Card
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tool-result -> card mapping: what is drawn, what is not, and the hard caps. */
class CardsTest {

    @Test
    fun `a timer card names the timer and carries its id and end`() {
        val card = Cards.forTool(
            "set_timer",
            buildJsonObject { put("seconds", 300); put("label", "pasta") },
            ToolOutcome(true, data = buildJsonObject { put("id", 42L); put("triggerAt", 1_700_000_000_000L) }),
        )!!

        assertEquals(Card.TIMER, card.kind)
        assertEquals(42L, card.refId)
        assertEquals("pasta", card.items.single().title)
        assertEquals(1_700_000_000_000L, card.items.single().endsAt)
    }

    @Test
    fun `a timer without a label still has a title`() {
        val card = Cards.forTool(
            "set_timer",
            buildJsonObject { put("seconds", 60) },
            ToolOutcome(true, data = buildJsonObject { put("id", 1L); put("triggerAt", 5L) }),
        )!!
        assertEquals("", card.items.single().title)
        assertEquals("", card.title)
    }

    @Test
    fun `an alarm falls back to its clock time when unlabelled`() {
        val card = Cards.forTool(
            "set_alarm",
            buildJsonObject { put("hour", 7); put("minute", 5) },
            ToolOutcome(
                true,
                data = buildJsonObject {
                    put("id", 9L)
                    put("hour", 7)
                    put("minute", 5)
                    put("triggerAt", 1234L)
                },
            ),
        )!!

        assertEquals(Card.ALARM, card.kind)
        assertEquals("07:05", card.items.single().title)
        assertEquals(1234L, card.items.single().startsAt)
    }

    @Test
    fun `a reminder change draws one row with its phone-formatted time`() {
        val card = Cards.forTool(
            "reminder_add",
            buildJsonObject { put("text", "call the vet") },
            ToolOutcome(
                true,
                data = buildJsonObject {
                    put("id", 3L)
                    put("text", "call the vet")
                    put("at", "today 17:00")
                    put("dueAt", 99L)
                    put("done", false)
                },
            ),
        )!!

        val row = card.items.single()
        assertEquals(Card.REMINDERS, card.kind)
        assertEquals("call the vet", row.title)
        assertEquals("today 17:00", row.meta)
        assertEquals(99L, row.endsAt)
        assertFalse(row.done)
    }

    @Test
    fun `a reminder list keeps done flags and order`() {
        val card = Cards.forTool(
            "reminder_list",
            JsonObject(emptyMap()),
            ToolOutcome(
                true,
                data = buildJsonObject {
                    put(
                        "reminders",
                        buildJsonArray {
                            add(buildJsonObject { put("text", "first"); put("at", "today 09:00") })
                            add(
                                buildJsonObject {
                                    put("text", "second")
                                    put("at", "Mon 10:00")
                                    put("done", true)
                                },
                            )
                        },
                    )
                },
            ),
        )!!

        assertEquals(listOf("first", "second"), card.items.map { it.title })
        assertEquals(listOf(false, true), card.items.map { it.done })
    }

    @Test
    fun `an empty reminder list draws no card`() {
        val card = Cards.forTool(
            "reminder_list",
            JsonObject(emptyMap()),
            ToolOutcome(true, data = buildJsonObject { put("reminders", buildJsonArray { }) }),
        )
        assertNull(card)
    }

    @Test
    fun `calendar events carry their start and end`() {
        val card = Cards.forTool(
            "calendar_events",
            JsonObject(emptyMap()),
            ToolOutcome(
                true,
                data = buildJsonObject {
                    put(
                        "events",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("title", "Dentist")
                                    put("startAt", 1000L)
                                    put("endAt", 2000L)
                                    put("location", "Clinic")
                                    put("calendar", "Personal")
                                },
                            )
                        },
                    )
                },
            ),
        )!!

        val row = card.items.single()
        assertEquals(Card.EVENTS, card.kind)
        assertEquals("Dentist", row.title)
        assertEquals("Clinic · Personal", row.detail)
        assertEquals(1000L, row.startsAt)
        assertEquals(2000L, row.endsAt)
    }

    @Test
    fun `a list card marks crossed-off items`() {
        val card = Cards.forTool(
            "list_show",
            buildJsonObject { put("list", "shopping") },
            ToolOutcome(
                true,
                data = buildJsonObject {
                    put("list", "shopping")
                    put(
                        "items",
                        buildJsonArray {
                            add(buildJsonObject { put("text", "milk") })
                            add(buildJsonObject { put("text", "bread"); put("done", true) })
                        },
                    )
                },
            ),
        )!!

        assertEquals("shopping", card.title)
        assertEquals(listOf("milk", "bread"), card.items.map { it.title })
        assertEquals(listOf(false, true), card.items.map { it.done })
    }

    @Test
    fun `a single added item still draws a card`() {
        val card = Cards.forTool(
            "list_add",
            buildJsonObject { put("list", "shopping"); put("item", "eggs") },
            ToolOutcome(
                true,
                data = buildJsonObject {
                    put("list", "shopping")
                    put("item", "eggs")
                    put("added", true)
                },
            ),
        )!!
        assertEquals(Card.LIST, card.kind)
        assertEquals("eggs", card.items.single().title)
    }

    @Test
    fun `weather leads with current conditions and keeps the daily rows`() {
        val card = Cards.forTool(
            "weather",
            JsonObject(emptyMap()),
            ToolOutcome(
                true,
                data = buildJsonObject {
                    put("place", "Budapest")
                    put(
                        "current",
                        buildJsonObject {
                            put("temperatureC", 12.4)
                            put("conditions", "Partly cloudy")
                        },
                    )
                    put(
                        "daily",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("date", "2026-11-29")
                                    put("minC", 4.2)
                                    put("maxC", 13.6)
                                    put("conditions", "Rain")
                                },
                            )
                        },
                    )
                },
            ),
        )!!

        assertEquals(Card.WEATHER, card.kind)
        assertEquals("Budapest", card.title)
        assertEquals("Now", card.items.first().title)
        assertEquals("12°C · Partly cloudy", card.items.first().detail)
        assertEquals("4–14°C · Rain", card.items[1].detail)
    }

    @Test
    fun `a saved file draws a card that names its attachment`() {
        val card = Cards.forTool(
            "file_save",
            buildJsonObject { put("url", "http://localhost:8000/attachments/ticket") },
            ToolOutcome(
                true,
                data = buildJsonObject {
                    put("id", "a".repeat(64))
                    put("name", "ticket.pdf")
                    put("mime", "application/pdf")
                    put("size", 2048L)
                },
            ),
        )!!

        val row = card.items.single()
        assertEquals(Card.FILE, card.kind)
        assertEquals("ticket.pdf", row.title)
        assertEquals("a".repeat(64), row.attachmentId)
        assertEquals("application/pdf", row.mime)
        assertEquals(2048L, row.size)
    }

    @Test
    fun `a failed tool never draws a card`() {
        val card = Cards.forTool(
            "set_timer",
            buildJsonObject { put("seconds", 60) },
            ToolOutcome(false, "no timer"),
        )
        assertNull(card)
    }

    @Test
    fun `items and text are bounded`() {
        val many = buildJsonArray {
            repeat(20) { index -> add(buildJsonObject { put("text", "item $index " + "x".repeat(300)) }) }
        }
        val card = Cards.forTool(
            "list_show",
            buildJsonObject { put("list", "long") },
            ToolOutcome(true, data = buildJsonObject { put("list", "long"); put("items", many) }),
        )!!

        assertEquals(Card.MAX_ITEMS, card.items.size)
        assertTrue(card.items.all { it.title.length <= Card.MAX_TEXT })
    }

    @Test
    fun `unknown tools draw nothing`() {
        assertNull(
            Cards.forTool(
                "device_status",
                JsonObject(emptyMap()),
                ToolOutcome(true, data = buildJsonObject { put("batteryPercent", 50) }),
            ),
        )
    }
}
