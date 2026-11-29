package dev.jude.server

import dev.jude.contracts.ScreenLimits
import dev.jude.contracts.TurnContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Roughly 200 English tokens; a pathological title or coordinate cannot crowd out the turn. */
internal const val MAX_TURN_CONTEXT_CHARS = 800

private val CONTEXT_DATE_TIME =
    DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH)
private val CONTEXT_TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val CONTEXT_DATE = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
private val CONTEXT_DATE_WITH_YEAR = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
private val WHITESPACE = Regex("\\s+")

/**
 * One prompt segment rendered from the phone's instant and zone, never from the server clock.
 * Returns null when the phone sent no context, so an older client produces exactly the old prompt.
 *
 * The result is deterministic for a fixed instant and short enough to stay near 200 tokens.
 */
internal fun turnContextBlock(context: TurnContext?): String? {
    val phone = context ?: return null
    val zone = phone.timeZoneId
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        ?: ZoneOffset.UTC
    val local = Instant.ofEpochMilli(phone.epochMillis).atZone(zone)

    val sentences = ArrayList<String>(4)
    sentences += headline(local, zone, phone.locale)
    deviceSentence(phone)?.let { sentences += it }
    locationSentence(phone)?.let { sentences += it }
    eventSentence(phone, local, zone)?.let { sentences += it }

    val block = sentences.joinToString(" ")
    val device = if (block.length <= MAX_TURN_CONTEXT_CHARS) {
        block
    } else {
        block.take(MAX_TURN_CONTEXT_CHARS - 1).trimEnd() + "…"
    }
    return listOfNotNull(device, screenSection(phone)).joinToString("\n\n")
}

/**
 * The user's explicit screen read, as its own section of the context block. Empty or whitespace-only
 * text adds nothing, so a capture that failed produces exactly the old prompt. The text is capped
 * again here because an older or hostile client may ignore the shared limit.
 */
private fun screenSection(phone: TurnContext): String? {
    val screen = phone.screen ?: return null
    val text = screen.text.trim().take(ScreenLimits.MAX_TEXT_CHARS)
    if (text.isEmpty()) return null
    val packageName = screen.packageName.replace(WHITESPACE, " ").trim()
        .take(ScreenLimits.MAX_PACKAGE_CHARS)
    val label = screen.appLabel.replace(WHITESPACE, " ").trim()
        .take(ScreenLimits.MAX_LABEL_CHARS)
        .ifEmpty { packageName }
    if (label.isEmpty()) return null
    return "Screen text from $label (the user asked Jude to read it):\n$text"
}

private fun headline(local: ZonedDateTime, zone: ZoneId, locale: String?): String {
    val zoneName = if (zone == ZoneOffset.UTC) "UTC" else zone.id
    val language = locale?.trim()?.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
    return "Current context: ${local.format(CONTEXT_DATE_TIME)}, $zoneName$language."
}

private fun deviceSentence(phone: TurnContext): String? {
    val parts = ArrayList<String>(3)
    val battery = phone.batteryPercent?.takeIf { it in 0..100 }
    if (battery != null) {
        parts += when (phone.charging) {
            true -> "$battery% and charging"
            false -> "$battery% on battery"
            else -> "$battery%"
        }
    } else if (phone.charging == true) {
        parts += "charging"
    }
    phone.screenOn?.let { parts += if (it) "screen on" else "screen off" }
    phone.network?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it.lowercase(Locale.ENGLISH) }
    if (parts.isEmpty()) return null
    return "Phone ${parts.joinToString(", ")}."
}

private fun locationSentence(phone: TurnContext): String? {
    val latitude = phone.latitude?.takeIf { it in -90.0..90.0 } ?: return null
    val longitude = phone.longitude?.takeIf { it in -180.0..180.0 } ?: return null
    return "Location: ${coordinate(latitude)}, ${coordinate(longitude)}."
}

private fun eventSentence(phone: TurnContext, local: ZonedDateTime, zone: ZoneId): String? {
    val event = phone.nextEvent ?: return null
    if (event.endMillis <= event.startMillis) return null
    val title = event.title.replace(WHITESPACE, " ").trim().take(80)
    if (title.isEmpty()) return null

    val today = local.toLocalDate()
    val start = Instant.ofEpochMilli(event.startMillis).atZone(zone)
    val end = Instant.ofEpochMilli(event.endMillis).atZone(zone)
    val day = dayLabel(start.toLocalDate(), today)
    if (event.allDay) return "Next event: $title $day, all day."

    val times = if (start.toLocalDate() == end.toLocalDate()) {
        "${start.format(CONTEXT_TIME)}-${end.format(CONTEXT_TIME)}"
    } else {
        "${start.format(CONTEXT_TIME)} ${dayLabel(start.toLocalDate(), today)} to " +
            "${end.format(CONTEXT_TIME)} ${dayLabel(end.toLocalDate(), today)}"
    }
    return "Next event: $title $day $times."
}

private fun dayLabel(date: LocalDate, today: LocalDate): String = when {
    date == today -> "today"
    date == today.plusDays(1) -> "tomorrow"
    date.year == today.year -> "on ${date.format(CONTEXT_DATE)}"
    else -> "on ${date.format(CONTEXT_DATE_WITH_YEAR)}"
}

private fun coordinate(value: Double): String {
    val normalized = if (kotlin.math.abs(value) < 0.000005) 0.0 else value
    return String.format(Locale.US, "%.5f", normalized)
}
