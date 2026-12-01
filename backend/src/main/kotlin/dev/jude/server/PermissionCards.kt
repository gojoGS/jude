package dev.jude.server

import dev.jude.contracts.Card
import dev.jude.contracts.CardItem
import dev.jude.contracts.PhoneTools
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Cards for actions that asked the user to allow them. The chip says what ran; this card keeps the
 * structured detail next to it, so a permission-gated action looks like a timer: badge plus card.
 *
 * Only tools in the phone catalog with `confirm = true`, an explicit `request_confirmation`, and
 * feedback filing reach this. A failed or unanswered permission request never becomes a "Declined"
 * card.
 */
internal object PermissionCards {

    fun forTool(name: String, args: JsonObject, outcome: ToolOutcome): Card? {
        if (name == "request_confirmation") return confirmation(args, outcome)
        if (PhoneTools.all.none { it.name == name && it.confirm }) return null
        val data = outcome.data as? JsonObject
        if (!outcome.ok) return declined(data)
        return when (name) {
            "update_event", "delete_event" -> calendar(name, args, data)
            "reply_notification" -> reply(args, data)
            "set_dnd" -> dnd(args, data)
            "call_contact" -> call(args, data)
            else -> null
        }
    }

    /** The filed issue, the decline, or the failed prompt for `file_issue`. */
    fun feedback(args: JsonObject, outcome: ToolOutcome): Card? {
        val data = outcome.data as? JsonObject ?: return null
        val title = data.str("title").ifEmpty { args.str("title") }.ifEmpty { "Feedback" }
        val label = kindLabel(data.str("kind").ifEmpty { args.str("kind") })
        if (data.bool("declined")) {
            return Card(
                kind = Card.ACTION,
                title = "$label not filed",
                items = listOf(CardItem(title = title)),
                note = DECLINED_NOTE,
            )
        }
        if (data.bool("failed") || !outcome.ok) {
            return failureCard(title, outcome.message)
        }
        val number = data.str("number")
        return Card(
            kind = Card.ACTION,
            title = "$label filed",
            items = listOf(
                CardItem(
                    title = title,
                    meta = if (number.isEmpty()) "" else "#$number",
                    detail = data.str("repo"),
                ),
            ),
            note = "Filed after you allowed it.",
        )
    }

    /** A model-requested confirmation has no tool result shape of its own. */
    private fun confirmation(args: JsonObject, outcome: ToolOutcome): Card {
        val data = outcome.data as? JsonObject
        val title = data?.str("title").orEmpty()
            .ifEmpty { args.str("title") }
            .ifEmpty { "Action" }
        if (!outcome.ok || data == null || data["allowed"] == null) {
            return failureCard(title, outcome.message)
        }
        return when {
            data.bool("declined") -> declinedCard(data, title)
            data.bool("allowed") -> allowedCard(data, title)
            // A timeout or a closed screen is not the user declining; only Cancel sets `declined`.
            else -> notAnsweredCard(data, title)
        }
    }

    private fun allowedCard(data: JsonObject, title: String): Card = Card(
        kind = Card.ACTION,
        title = "Allowed",
        items = detailItems(title, data),
        note = "You allowed this action.",
    )

    private fun declinedCard(data: JsonObject, title: String): Card = Card(
        kind = Card.ACTION,
        title = "Declined",
        items = detailItems(title, data),
        note = DECLINED_NOTE,
    )

    private fun notAnsweredCard(data: JsonObject, title: String): Card = Card(
        kind = Card.ACTION,
        title = "Not answered",
        items = detailItems(title, data),
        note = NOT_ANSWERED_NOTE,
    )

    /** A confirm tool reports a decline with the sheet's own title and fields. */
    private fun declined(data: JsonObject?): Card? {
        if (data?.bool("declined") != true) return null
        val title = data.str("title").ifEmpty { "Action" }
        return declinedCard(data, title)
    }

    private fun failureCard(title: String, message: String): Card = Card(
        kind = Card.ACTION,
        title = "Confirmation failed",
        items = listOf(
            CardItem(
                title = title,
                detail = message.ifBlank { "The confirmation could not be shown." },
            ),
        ),
    )

    private fun detailItems(title: String, data: JsonObject): List<CardItem> {
        val rows = (data["fields"] as? JsonArray).orEmpty().mapNotNull { field ->
            val row = field as? JsonObject ?: return@mapNotNull null
            val value = row.str("value")
            if (value.isEmpty()) return@mapNotNull null
            CardItem(title = value, detail = row.str("label"))
        }
        return (listOf(CardItem(title = title, detail = data.str("message"))) + rows)
            .take(Card.MAX_ITEMS)
    }

    private fun calendar(name: String, args: JsonObject, data: JsonObject?): Card {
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
            note = if (deleted) {
                "Deleted after you allowed it."
            } else {
                "Changed after you allowed it."
            },
        )
    }

    private fun reply(args: JsonObject, data: JsonObject?): Card {
        val app = data?.str("app").orEmpty().ifEmpty { "Notification" }
        return Card(
            kind = Card.ACTION,
            title = "Quick reply sent",
            items = listOf(CardItem(title = app, detail = args.str("text"))),
            note = "Sent after you allowed it.",
        )
    }

    private fun dnd(args: JsonObject, data: JsonObject?): Card {
        val mode = data?.str("actual").orEmpty().ifEmpty { args.str("mode") }
        return Card(
            kind = Card.ACTION,
            title = "Do Not Disturb changed",
            items = listOf(CardItem(title = dndMode(mode))),
            note = "Changed after you allowed it.",
        )
    }

    private fun call(args: JsonObject, data: JsonObject?): Card {
        val name = data?.str("name").orEmpty().ifEmpty { args.str("name") }
        val number = data?.str("number").orEmpty().ifEmpty { args.str("number") }
        val who = name.ifEmpty { number }.ifEmpty { "Contact" }
        return Card(
            kind = Card.ACTION,
            title = "Call started",
            items = listOf(
                CardItem(
                    title = who,
                    detail = number.takeIf { name.isNotEmpty() }.orEmpty(),
                ),
            ),
            note = "The call started after you allowed it.",
        )
    }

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

    private const val DECLINED_NOTE = "You declined this action, so nothing was run."
    private const val NOT_ANSWERED_NOTE = "The confirmation was not answered, so nothing was run."
}
