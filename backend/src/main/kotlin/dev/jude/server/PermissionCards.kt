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
 * Cards for resources created by permission-gated actions. The phone's action chip records what
 * the user allowed or declined; these cards only describe the resource that exists afterwards, so
 * a permission result is never drawn twice.
 *
 * Only tools in the phone catalog with `confirm = true` and feedback filing reach this. A failed or
 * unanswered permission request never becomes a resource card.
 */
internal object PermissionCards {

    fun forTool(name: String, args: JsonObject, outcome: ToolOutcome): Card? {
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

    /**
     * The GitHub issue that was filed, or null when nothing was created. A declined or failed
     * filing leaves the phone's permission chip as the only transcript record.
     */
    fun feedback(args: JsonObject, outcome: ToolOutcome): Card? {
        if (!outcome.ok) return null
        val data = outcome.data as? JsonObject ?: return null
        if (data.bool("declined")) return null
        val title = data.str("title").ifEmpty { args.str("title") }.ifEmpty { "Issue" }
        val number = data.str("number")
        val repo = data.str("repo")
        val kind = kindLabel(data.str("kind").ifEmpty { args.str("kind") })
        return Card(
            kind = Card.ACTION,
            title = "GitHub issue",
            items = listOf(
                CardItem(
                    title = title,
                    meta = if (number.isEmpty()) "" else "#$number",
                    detail = listOf(repo, kind).filter { it.isNotEmpty() }.joinToString(" · "),
                ),
            ),
            note = "Filed after you allowed it.",
        )
    }

    /**
     * The short error chip when an allowed feedback filing could not create an issue. A decline is
     * left to the permission chip, and a success is left to [feedback].
     */
    fun feedbackError(args: JsonObject, outcome: ToolOutcome): String? {
        if (outcome.ok) return null
        val data = outcome.data as? JsonObject
        if (data?.bool("declined") == true) return null
        val kind = kindLabel(data?.str("kind").orEmpty().ifEmpty { args.str("kind") })
        val reason = outcome.message.trim()
        return if (reason.isEmpty()) {
            "Couldn't file the $kind"
        } else {
            "Couldn't file the $kind · ${clip(reason)}"
        }
    }

    /** A confirm tool reports a decline with the sheet's own title and fields. */
    private fun declined(data: JsonObject?): Card? {
        if (data?.bool("declined") != true) return null
        val title = data.str("title").ifEmpty { "Action" }
        return declinedCard(data, title)
    }

    private fun declinedCard(data: JsonObject, title: String): Card = Card(
        kind = Card.ACTION,
        title = "Declined",
        items = detailItems(title, data),
        note = DECLINED_NOTE,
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
        "bug" -> "bug report"
        "feature" -> "feature request"
        else -> "feedback"
    }

    private fun clip(message: String, limit: Int = 80): String {
        val line = message.lineSequence().firstOrNull()?.trim().orEmpty().trimEnd('.')
        return if (line.length <= limit) line else line.take(limit - 1).trimEnd() + "…"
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
}
