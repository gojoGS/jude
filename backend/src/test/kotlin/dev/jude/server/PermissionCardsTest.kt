package dev.jude.server

import dev.jude.contracts.Card
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Permission-gated actions get a structured card next to their chip. */
class PermissionCardsTest {

    @Test
    fun `an allowed calendar change keeps the event and its time`() {
        val card = PermissionCards.forTool(
            "update_event",
            buildJsonObject { put("id", 7) },
            ToolOutcome(
                ok = true,
                data = buildJsonObject {
                    put("id", 7)
                    put("title", "Dentist")
                    put("startAt", 1_700_000_000_000L)
                    put("endAt", 1_700_000_360_000L)
                },
            ),
        )!!

        assertEquals(Card.EVENTS, card.kind)
        assertEquals("Dentist", card.items.single().title)
        assertEquals(1_700_000_000_000L, card.items.single().startsAt)
        assertEquals(1_700_000_360_000L, card.items.single().endsAt)
        assertTrue(card.note.contains("allowed"))
    }

    @Test
    fun `a declined permission still draws a card`() {
        val card = PermissionCards.forTool(
            "delete_event",
            buildJsonObject { put("id", 7); put("title", "Dentist") },
            ToolOutcome(ok = false, message = "cancelled by user"),
        )!!

        assertEquals(Card.EVENTS, card.kind)
        assertEquals("Dentist", card.items.single().title)
        assertTrue(card.note.contains("declined"))
    }

    @Test
    fun `a failed non-decline permission draws no card`() {
        assertNull(
            PermissionCards.forTool(
                "set_dnd",
                buildJsonObject { put("mode", "none") },
                ToolOutcome(ok = false, message = "Do Not Disturb access is missing."),
            ),
        )
    }

    @Test
    fun `an explicit confirmation request draws the approved request`() {
        val card = PermissionCards.forTool(
            "request_confirmation",
            buildJsonObject {
                put("title", "File a bug report")
                put("message", "Files this bug report on GitHub after you allow it.")
            },
            ToolOutcome(ok = true, data = buildJsonObject { put("allowed", true) }),
        )!!

        assertEquals("Allowed", card.title)
        assertEquals("File a bug report", card.items.single().title)
    }

    @Test
    fun `a declined explicit confirmation says nothing ran`() {
        val card = PermissionCards.forTool(
            "request_confirmation",
            buildJsonObject { put("title", "File a bug report") },
            ToolOutcome(ok = true, data = buildJsonObject { put("allowed", false) }),
        )!!

        assertEquals("Declined", card.title)
        assertTrue(card.note.contains("nothing ran"))
    }

    @Test
    fun `a tool without a confirmation never draws a permission card`() {
        assertNull(
            PermissionCards.forTool(
                "set_timer",
                buildJsonObject { put("seconds", 60) },
                ToolOutcome(ok = true),
            ),
        )
    }

    @Test
    fun `a filed bug names the issue and its number`() {
        val card = PermissionCards.feedback(
            buildJsonObject { put("kind", "bug"); put("title", "Badge missing") },
            ToolOutcome(
                ok = true,
                data = buildJsonObject {
                    put("number", 68)
                    put("repo", "gojoGS/jude")
                    put("kind", "bug")
                    put("title", "Badge missing")
                },
            ),
        )!!

        assertEquals(Card.ACTION, card.kind)
        assertEquals("Bug report filed", card.title)
        assertEquals("Badge missing", card.items.single().title)
        assertEquals("#68", card.items.single().meta)
        assertEquals("gojoGS/jude", card.items.single().detail)
    }

    @Test
    fun `a declined bug names what was not filed`() {
        val card = PermissionCards.feedback(
            buildJsonObject { put("kind", "bug"); put("title", "Badge missing") },
            ToolOutcome(
                ok = false,
                message = "The user did not allow filing the bug report. Nothing was sent.",
                data = buildJsonObject {
                    put("declined", true)
                    put("kind", "bug")
                    put("title", "Badge missing")
                },
            ),
        )!!

        assertEquals("Bug report not filed", card.title)
        assertEquals("Badge missing", card.items.single().title)
        assertTrue(card.note.contains("declined"))
    }

    @Test
    fun `invalid feedback arguments draw no card`() {
        assertNull(
            PermissionCards.feedback(
                buildJsonObject { put("kind", "bug") },
                ToolOutcome(ok = false, message = "title is required."),
            ),
        )
    }
}
