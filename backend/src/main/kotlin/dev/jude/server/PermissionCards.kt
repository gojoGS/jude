package dev.jude.server

import dev.jude.contracts.Card
import dev.jude.contracts.CardItem
import dev.jude.contracts.PhoneTools
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Cards for actions that asked the user to allow them. The chip says what ran; this card keeps the
 * structured detail next to it, so a permission-gated action looks like a timer: badge plus card.
 *
 * Only tools in the phone catalog with `confirm = true`, plus feedback filing, reach this.
 */
internal object PermissionCards {

    fun forTool(name: String, args: JsonObject, outcome: ToolOutcome): Card? {
        if (name == "request_confirmation") return confirmation(args, outcome)
        if (PhoneTools.all.none { it.name == name && it.confirm }) return null
        // A permission tool that failed for any reason other than a decline has nothing to show.
        if (!outcome.ok && !declined(outcome)) return null
        val data = outcome.data as? JsonObject
        return when (name) {
            "update_event", "delete_event" -> calendar(name, args, data, outcome.ok)
            "reply_notification" -> reply(args, data, outcome.ok)
            "set_dnd" -> dnd(args, data, outcome.ok)
            "call_contact" -> call(args, data, outcome.ok)
            else -> null
        }
    }

    /** The filed issue, or the decline, for `file_issue`; null before a confirmation was asked. */
    fun feedback(args: JsonObject, outcome: ToolOutcome): Card? {
        val data = outcome.data as? JsonObject ?: return null
        val declined = data.bool("declined")
        if (!outcome.ok && !declined) return null
        val title = data.str("title").ifEmpty { args.str("title") }.ifEmpty { "Feedback" }
        val label = kindLabel(data.str("kind").ifEmpty { args.str("kind") })
        val number = data.str("number")
        return Card(
            kind = Card.ACTION,
            title = if (declined) "$label not filed" else "$label filed",
            items = listOf(
                CardItem(
                    title = title,
                    meta = if (number.isEmpty()) "" else "#$number",
                    detail = data.str("repo"),
                ),
            ),
            note = if (declined) {
                "You declined this action, so nothing was sent."
            } else {
                "Filed after you allowed it."
            },
        )
    }

    /** A model-requested confirmation has no tool result shape of its own. */
    private fun confirmation(args: JsonObject, outcome: ToolOutcome): Card {
        val allowed = (outcome.data as? JsonObject)?.bool("allowed") == true
        return Card(
            kind = Card.ACTION,
            title = if (allowed) "Allowed" else "Declined",
            items = listOf(
                CardItem(
                    title = args.str("title").ifEmpty { "Action" },
                    detail = args.str("message"),
                ),
            ),
            note = if (allowed) {
                "You allowed this action."
            } else {
                "You declined this action, so nothing ran."
            },
        )
    }

    private fun calendar(name: String, args: JsonObject, data: JsonObject?, ok: Boolean): Card {
        val deleted = name == "delete_event"
        val title = data?.str("title").orEmpty()
            .ifEmpty { args.str("title") }
            .ifEmpty { "Event" }
        return Card(
            kind = Card.EVENTS,
            title = "Calendar",
            items = listOf(
                CardItem(
                    title = title,
                    startsAt = data?.long("startAt") ?: 0L,
                    endsAt = data?.long("endAt") ?: 0L,
                ),
            ),
            note = when {
                !ok -> "You declined this change, so nothing ran."
                deleted -> "Deleted after you allowed it."
                else -> "Changed after you allowed it."
            },
        )
    }

    private fun reply(args: JsonObject, data: JsonObject?, ok: Boolean): Card {
        val app = data?.str("app").orEmpty().ifEmpty { "Notification" }
        return Card(
            kind = Card.ACTION,
            title = if (ok) "Quick reply sent" else "Quick reply declined",
            items = listOf(CardItem(title = app, detail = args.str("text"))),
            note = if (ok) "Sent after you allowed it." else "You declined this reply.",
        )
    }

    private fun dnd(args: JsonObject, data: JsonObject?, ok: Boolean): Card {
        val mode = data?.str("actual").orEmpty().ifEmpty { args.str("mode") }
        return Card(
            kind = Card.ACTION,
            title = if (ok) "Do Not Disturb changed" else "Do Not Disturb change declined",
            items = listOf(CardItem(title = dndMode(mode))),
            note = if (ok) "Changed after you allowed it." else "You declined this change.",
        )
    }

    private fun call(args: JsonObject, data: JsonObject?, ok: Boolean): Card {
        val name = data?.str("name").orEmpty().ifEmpty { args.str("name") }
        val number = data?.str("number").orEmpty().ifEmpty { args.str("number") }
        val who = name.ifEmpty { number }.ifEmpty { "Contact" }
        return Card(
            kind = Card.ACTION,
            title = if (ok) "Call started" else "Call declined",
            items = listOf(
                CardItem(
                    title = who,
                    detail = number.takeIf { name.isNotEmpty() }.orEmpty(),
                ),
            ),
            note = if (ok) "The call started after you allowed it." else "You declined this call.",
        )
    }

    private fun declined(outcome: ToolOutcome): Boolean =
        outcome.message.contains("cancelled by user", ignoreCase = true)

    private fun kindLabel(kind: String): String = when (kind) {
        "bug" -> "Bug report"
        "feature" -> "Feature request"
        "feedback" -> "Feedback"
        else -> "Issue"
    }

    private fun dndMode(mode: String): String = when (mode) {
        "off" -> "Off"
        "priority" -> "Priority notifications only"
        "alarms" -> "Alarms only"
        "none" -> "Total silence"
        else -> mode.replaceFirstChar { it.uppercase() }
    }

    private fun JsonObject.str(key: String): String =
        ((this[key] as? JsonPrimitive)?.contentOrNull ?: "").trim()

    private fun JsonObject.long(key: String): Long =
        (this[key] as? JsonPrimitive)?.longOrNull ?: 0L

    private fun JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.contentOrNull == "true"
}
