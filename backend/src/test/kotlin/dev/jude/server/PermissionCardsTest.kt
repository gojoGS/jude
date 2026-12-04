package dev.jude.server

import dev.jude.contracts.Card
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Permission-gated actions keep a chip for the answer and a card for the resource they create. */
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
    fun `a declined permission keeps the sheet detail`() {
        val card = PermissionCards.forTool(
            "delete_event",
            buildJsonObject { put("id", 7) },
            ToolOutcome(
                ok = false,
                message = "cancelled by user",
                data = declinedData("Change a calendar event", "Event", "Dentist"),
            ),
        )!!

        assertEquals(Card.ACTION, card.kind)
        assertEquals("Declined", card.title)
        assertEquals("Change a calendar event", card.items.first().title)
        assertEquals("Dentist", card.items[1].title)
        assertEquals("Event", card.items[1].detail)
        assertTrue(card.note.contains("nothing was run"))
    }

    @Test
    fun `a confirmation draws no card because its chip is the permission record`() {
        val args = buildJsonObject { put("title", "File a bug report") }

        assertNull(
            PermissionCards.forTool(
                "request_confirmation",
                args,
                ToolOutcome(
                    ok = false,
                    message = "Phone not connected. Open the Jude app on the phone.",
                    data = buildJsonObject { put("allowed", false) },
                ),
            ),
        )
        assertNull(
            PermissionCards.forTool(
                "request_confirmation",
                args,
                ToolOutcome(ok = true, data = buildJsonObject { put("allowed", true) }),
            ),
        )
        assertNull(
            PermissionCards.forTool(
                "request_confirmation",
                args,
                ToolOutcome(
                    ok = true,
                    data = buildJsonObject { put("allowed", false); put("declined", true) },
                ),
            ),
        )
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
    fun `a filed bug becomes a GitHub issue card`() {
        val args = buildJsonObject { put("kind", "bug"); put("title", "Badge missing") }
        val outcome = ToolOutcome(
            ok = true,
            data = buildJsonObject {
                put("number", 68)
                put("repo", "gojoGS/jude")
                put("kind", "bug")
                put("title", "Badge missing")
            },
        )

        val card = PermissionCards.feedback(args, outcome)!!
        val item = card.items.single()

        assertEquals(Card.ACTION, card.kind)
        assertEquals("GitHub issue", card.title)
        assertEquals("Badge missing", item.title)
        assertEquals("#68", item.meta)
        assertTrue(item.detail.contains("gojoGS/jude"))
        assertTrue(item.detail.contains("bug report"))
        assertTrue(card.note.contains("Filed"))
        assertNull(PermissionCards.feedbackError(args, outcome))
    }

    @Test
    fun `a declined bug leaves the permission chip as the only record`() {
        val args = buildJsonObject { put("kind", "bug"); put("title", "Badge missing") }
        val outcome = ToolOutcome(
            ok = false,
            message = "The user did not allow filing the bug report. Nothing was sent.",
            data = buildJsonObject {
                put("declined", true)
                put("kind", "bug")
                put("title", "Badge missing")
            },
        )

        assertNull(PermissionCards.feedback(args, outcome))
        assertNull(PermissionCards.feedbackError(args, outcome))
    }

    @Test
    fun `an unanswered feedback prompt becomes an error pill`() {
        val args = buildJsonObject { put("kind", "bug"); put("title", "Badge missing") }
        val outcome = ToolOutcome(
            ok = false,
            message = "The confirmation was not answered, so the bug report was not filed.",
            data = buildJsonObject {
                put("declined", false)
                put("kind", "bug")
                put("title", "Badge missing")
            },
        )

        assertNull(PermissionCards.feedback(args, outcome))
        val error = PermissionCards.feedbackError(args, outcome)!!
        assertTrue(error.startsWith("Couldn't file the bug report"))
        assertTrue(error.contains("not answered"))
    }

    @Test
    fun `a feedback prompt that could not be shown becomes an error pill`() {
        val args = buildJsonObject { put("kind", "bug"); put("title", "Badge missing") }
        val outcome = ToolOutcome(
            ok = false,
            message = "Could not ask for confirmation: Phone not connected.",
            data = buildJsonObject {
                put("failed", true)
                put("kind", "bug")
                put("title", "Badge missing")
            },
        )

        assertNull(PermissionCards.feedback(args, outcome))
        val error = PermissionCards.feedbackError(args, outcome)!!
        assertTrue(error.startsWith("Couldn't file the bug report"))
        assertTrue(error.contains("Phone not connected"))
    }

    @Test
    fun `invalid feedback arguments become an error pill`() {
        val args = buildJsonObject { put("kind", "bug") }
        val outcome = ToolOutcome(ok = false, message = "title is required.")

        assertNull(PermissionCards.feedback(args, outcome))
        val error = PermissionCards.feedbackError(args, outcome)!!
        assertTrue(error.startsWith("Couldn't file the bug report"))
        assertTrue(error.contains("title is required"))
    }

    private fun declinedData(title: String, label: String, value: String) = buildJsonObject {
        put("allowed", false)
        put("declined", true)
        put("title", title)
        put("message", "This changes the phone after you allow it.")
        put("kind", "Calendar")
        put("fields", buildJsonArray {
            add(buildJsonObject { put("label", label); put("value", value) })
        })
    }
}
