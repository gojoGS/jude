package dev.jude.server

import dev.jude.contracts.Card
import dev.jude.contracts.CardItem
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Turns a successful tool result into the compact card the phone draws above the answer.
 *
 * This is presentation only: the assistant's sentence remains what is spoken, exported, and
 * remembered. Nothing here reads the clock or formats a local time — the phone owns both, and it
 * receives epoch millis plus the phone-formatted `at` strings it already produced.
 */
internal object Cards {

    /** Null when the tool has no card shape, failed, or returned no structured data. */
    // One branch per tool card; each guard returns "no card" instead of nesting the whole table.
    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    fun forTool(name: String, args: JsonObject, outcome: ToolOutcome): Card? {
        if (!outcome.ok) return null
        return when (name) {
            "set_timer" -> timer(args, outcome.data as? JsonObject ?: return null)
            "set_alarm" -> alarm(args, outcome.data as? JsonObject ?: return null)
            "reminder_add", "reminder_update", "reminder_done" ->
                change(args, outcome.data as? JsonObject ?: return null)
            "reminder_list" -> tasks(outcome.data as? JsonObject ?: return null)
            "list_reminders" -> runners(outcome.data as? JsonObject ?: return null)
            "calendar_events" -> calendar(outcome.data as? JsonObject ?: return null)
            "list_add", "list_show", "list_done" -> list(name, outcome.data as? JsonObject ?: return null)
            "list_lists" -> lists(outcome.data)
            "weather" -> weather(outcome.data as? JsonObject ?: return null)
            "file_save" -> file(outcome.data as? JsonObject ?: return null)
            else -> null
        }
    }

    private fun timer(args: JsonObject, data: JsonObject): Card {
        val endsAt = data.long("triggerAt")
        val label = args.str("label")
        return Card(
            kind = Card.TIMER,
            title = label,
            items = listOf(
                CardItem(
                    title = label,
                    detail = "",
                    endsAt = endsAt,
                ),
            ),
            refId = data.long("id"),
        )
    }

    private fun alarm(args: JsonObject, data: JsonObject): Card {
        val hour = data.int("hour")
        val minute = data.int("minute")
        val label = args.str("label")
        return Card(
            kind = Card.ALARM,
            title = label,
            items = listOf(
                CardItem(
                    title = label.ifEmpty { clock(hour, minute) },
                    detail = "",
                    startsAt = data.long("triggerAt"),
                ),
            ),
            refId = data.long("id"),
        )
    }

    private fun change(args: JsonObject, data: JsonObject): Card {
        val item = CardItem(
            title = data.str("text").ifEmpty { args.str("text") }.ifEmpty { "Reminder" },
            detail = "",
            meta = data.str("at"),
            done = data.bool("done"),
            endsAt = data.long("dueAt"),
        )
        return Card(kind = Card.REMINDERS, title = "Reminder", items = listOf(item), refId = data.long("id"))
    }

    private fun tasks(data: JsonObject): Card? {
        val rows = rows(data).map { row ->
            CardItem(
                title = row.str("text"),
                detail = row.str("note"),
                meta = row.str("at"),
                done = row.bool("done"),
                endsAt = row.long("dueAt"),
            )
        }
        return Card(kind = Card.REMINDERS, title = "Reminders", items = bounded(rows))
            .takeIf { rows.isNotEmpty() }
    }

    private fun runners(data: JsonObject): Card? {
        val rows = rows(data).map { row ->
            CardItem(
                title = row.str("label").ifEmpty { row.str("kind").replaceFirstChar { it.uppercase() } },
                detail = "",
                meta = row.str("at"),
                startsAt = row.long("triggerAt"),
                endsAt = row.long("triggerAt"),
            )
        }
        return Card(kind = Card.REMINDERS, title = "Scheduled", items = bounded(rows))
            .takeIf { rows.isNotEmpty() }
    }

    private fun calendar(data: JsonObject): Card? {
        val rows = (data["events"] as? JsonArray).orEmptyObjects().map { event ->
            CardItem(
                title = event.str("title").ifEmpty { "Event" },
                detail = listOf(event.str("location"), event.str("calendar"))
                    .filter { it.isNotEmpty() }
                    .joinToString(" · "),
                startsAt = event.long("startAt"),
                endsAt = event.long("endAt"),
            )
        }
        return Card(kind = Card.EVENTS, title = "Calendar", items = bounded(rows))
            .takeIf { rows.isNotEmpty() }
    }

    private fun list(tool: String, data: JsonObject): Card? {
        val name = data.str("list")
        val items = (data["items"] as? JsonArray).orEmptyObjects().map { row ->
            CardItem(title = row.str("text"), done = row.bool("done"))
        }
        // `list_add` and `list_done` report one item without an items array.
        val single = when {
            tool == "list_add" -> CardItem(title = data.str("item"))
            tool == "list_done" -> CardItem(title = data.str("item"), done = true)
            else -> null
        }
        val all = items.ifEmpty { listOfNotNull(single) }
        return Card(kind = Card.LIST, title = name.ifEmpty { "List" }, items = bounded(all))
            .takeIf { all.isNotEmpty() }
    }

    private fun lists(data: kotlinx.serialization.json.JsonElement?): Card? {
        val rows = (data as? JsonArray).orEmptyObjects().map { row ->
            CardItem(title = row.str("list"), meta = "${row.int("remaining")} left")
        }
        return Card(kind = Card.LIST, title = "Lists", items = bounded(rows)).takeIf { rows.isNotEmpty() }
    }

    private fun file(data: JsonObject): Card? {
        val id = data.str("id")
        if (id.isEmpty()) return null
        return Card(
            kind = Card.FILE,
            items = listOf(
                CardItem(
                    title = data.str("name").ifEmpty { "File" },
                    attachmentId = id,
                    mime = data.str("mime"),
                    size = data.long("size"),
                ),
            ),
        )
    }

    private fun weather(data: JsonObject): Card? {
        val place = data.str("place")
        val current = data["current"] as? JsonObject
        val conditions = current?.str("conditions").orEmpty()
        val temperature = current?.double("temperatureC")?.let { "${it.roundC()}°C" }.orEmpty()
        val now = CardItem(
            title = "Now",
            detail = listOf(temperature, conditions).filter { it.isNotEmpty() }.joinToString(" · "),
        )
        val days = (data["daily"] as? JsonArray).orEmptyObjects().map { day ->
            CardItem(
                title = day.str("date"),
                detail = listOf(
                    temperatureRange(day.double("minC"), day.double("maxC")),
                    day.str("conditions"),
                ).filter { it.isNotEmpty() }.joinToString(" · "),
            )
        }
        val items = (listOf(now) + days).filter { it.detail.isNotEmpty() || it.title == "Now" }
        return Card(
            kind = Card.WEATHER,
            title = place,
            items = bounded(items),
        ).takeIf { days.isNotEmpty() || now.detail.isNotEmpty() }
    }

    private fun temperatureRange(min: Double?, max: Double?): String = when {
        min != null && max != null -> "${min.roundC()}–${max.roundC()}°C"
        max != null -> "up to ${max.roundC()}°C"
        min != null -> "down to ${min.roundC()}°C"
        else -> ""
    }

    private fun bounded(items: List<CardItem>): List<CardItem> = items
        .take(Card.MAX_ITEMS)
        .map { item ->
            item.copy(
                title = item.title.clip(),
                detail = item.detail.clip(),
                meta = item.meta.clip(),
            )
        }

    internal fun clock(hour: Int, minute: Int): String =
        hour.toString().padStart(2, '0') + ":" + minute.toString().padStart(2, '0')

    private fun String.clip(): String =
        if (length <= Card.MAX_TEXT) this else take(Card.MAX_TEXT - 1).trimEnd() + "…"

    private fun Double.roundC(): String = kotlin.math.round(this).toInt().toString()

    private fun rows(data: JsonObject): List<JsonObject> =
        (data["reminders"] as? JsonArray).orEmptyObjects()

    private fun JsonArray?.orEmptyObjects(): List<JsonObject> =
        this?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun JsonObject.str(key: String): String =
        ((this[key] as? JsonPrimitive)?.contentOrNull ?: "").trim()

    private fun JsonObject.long(key: String): Long =
        (this[key] as? JsonPrimitive)?.longOrNull ?: 0L

    private fun JsonObject.int(key: String): Int =
        (this[key] as? JsonPrimitive)?.intOrNull ?: 0

    private fun JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonPrimitive)?.doubleOrNull
}
