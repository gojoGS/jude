package dev.jude.assistant.calendar

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One expanded instance row, as read from `CalendarContract.Instances`. */
data class CalendarEvent(
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val title: String,
    val location: String,
    val description: String,
    val calendar: String,
    val organizer: String,
    val selfStatus: Int,
    /** The provider event id, so update_event and delete_event can address this row. */
    val id: Long = 0L,
)

/**
 * Pure calendar logic: window parsing/defaulting/validation, declined and keyword filtering, sort,
 * limit, and time rendering. [CalendarReader] only reads rows and `DeviceActions` only builds JSON,
 * so the behavior that is easy to get wrong is testable off-device with a fixed [ZoneId].
 *
 * All-day instances begin at UTC midnight in the provider. Rendering them in the device zone would
 * shift the date for anyone east or west of UTC, so all-day values stay date-only.
 */
object CalendarEvents {

    const val DEFAULT_WINDOW_MS = 24L * 60 * 60 * 1000
    const val MAX_WINDOW_MS = 31L * 24 * 60 * 60 * 1000
    const val DEFAULT_LIMIT = 20
    const val MAX_LIMIT = 50
    const val MAX_QUERY_CHARS = 100

    /** Newest bound on provider rows read before filtering; a 31-day window stays well under it. */
    const val MAX_ROWS = 500

    /** `CalendarContract.Attendees.STATUS_DECLINED`, mirrored so this file stays Android-free. */
    const val STATUS_DECLINED = 2

    data class Window(
        val start: Long,
        val end: Long,
        val limit: Int,
        /** True when neither bound was given, so the caller can say "the next 24 hours". */
        val defaulted: Boolean,
    )

    sealed interface WindowResult {
        data class Ok(val window: Window) : WindowResult
        data class Invalid(val message: String) : WindowResult
    }

    data class Selection(
        val events: List<CalendarEvent>,
        val matched: Int,
        val truncated: Boolean,
    )

    private val isoOffset = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx", Locale.US)
    private val windowFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
    private val marks = Regex("\\p{M}+")

    /**
     * Parses the optional bounds and limit. RFC3339 without a zone is read as local time, a bare
     * integer as epoch millis. The default is now to 24 hours later, at most 31 days.
     */
    fun window(
        startArg: String?,
        endArg: String?,
        limitArg: Int?,
        now: Long,
        zone: ZoneId,
    ): WindowResult {
        val startText = startArg?.trim().orEmpty()
        val endText = endArg?.trim().orEmpty()
        val start = if (startText.isEmpty()) now else parseTime(startText, zone)
            ?: return WindowResult.Invalid(
                "Could not read start \"$startText\". Use RFC3339, e.g. 2026-02-01T09:00:00+01:00, or epoch millis.",
            )
        val end = if (endText.isEmpty()) {
            if (start > Long.MAX_VALUE - DEFAULT_WINDOW_MS) {
                return WindowResult.Invalid("The start time is out of range.")
            }
            start + DEFAULT_WINDOW_MS
        } else {
            parseTime(endText, zone)
                ?: return WindowResult.Invalid(
                    "Could not read end \"$endText\". Use RFC3339, e.g. 2026-02-01T18:00:00+01:00, or epoch millis.",
                )
        }
        if (end <= start) {
            return WindowResult.Invalid("The end must be after the start.")
        }
        if (end - start > MAX_WINDOW_MS) {
            return WindowResult.Invalid(
                "The window can be at most 31 days. Ask for a shorter range or split it.",
            )
        }
        val limit = when {
            limitArg == null -> DEFAULT_LIMIT
            limitArg < 1 -> return WindowResult.Invalid("Calendar limit must be between 1 and $MAX_LIMIT.")
            else -> limitArg.coerceAtMost(MAX_LIMIT)
        }
        return WindowResult.Ok(
            Window(start = start, end = end, limit = limit, defaulted = startText.isEmpty() && endText.isEmpty()),
        )
    }

    /** Epoch millis for a bare integer, otherwise an RFC3339/local date-time at [zone]. */
    fun parseTime(raw: String, zone: ZoneId): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
        runCatching {
            LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()?.let { return it }
        return runCatching {
            LocalDate.parse(text).atStartOfDay(zone).toInstant().toEpochMilli()
        }.getOrNull()
    }

    /**
     * Declined events are dropped unless asked for, [query] matches title or description ignoring
     * case and accents, and the result is sorted by start and cut to [limit].
     */
    fun select(
        rows: List<CalendarEvent>,
        query: String?,
        includeDeclined: Boolean,
        limit: Int,
    ): Selection {
        val needle = fold(query.orEmpty())
        val matched = rows
            .asSequence()
            .filter { includeDeclined || it.selfStatus != STATUS_DECLINED }
            .filter {
                needle.isEmpty() ||
                    fold(it.title).contains(needle) ||
                    fold(it.description).contains(needle)
            }
            .sortedWith(compareBy({ it.begin }, { fold(it.title) }, { it.calendar }))
            .toList()
        val capped = limit.coerceIn(1, MAX_LIMIT)
        return Selection(
            events = matched.take(capped),
            matched = matched.size,
            truncated = matched.size > capped,
        )
    }

    /** ISO-8601 with the local offset, e.g. `2026-02-01T09:00:00+01:00`. */
    fun isoText(millis: Long, zone: ZoneId): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).format(isoOffset)

    /** Start value: an offset time for a timed event, a UTC date for an all-day event. */
    fun startText(event: CalendarEvent, zone: ZoneId): String = timeText(event.begin, event.allDay, zone)

    /** End value. For an all-day event this is the exclusive next UTC midnight, as a date. */
    fun endText(event: CalendarEvent, zone: ZoneId): String = timeText(event.end, event.allDay, zone)

    /**
     * One bound rendered the way the contract describes it: an offset time for a timed event, a UTC
     * date for an all-day event. Writes reuse it so a created or changed event reads back the same.
     */
    fun timeText(millis: Long, allDay: Boolean, zone: ZoneId): String =
        if (allDay) {
            Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString()
        } else {
            isoText(millis, zone)
        }

    /** Compact local time for the spoken summary, without seconds or offset. */
    fun windowLabel(millis: Long, zone: ZoneId): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).format(windowFormat)

    /** Attendee status as words: `CalendarContract.Attendees.STATUS_*`. */
    fun statusLabel(status: Int): String = when (status) {
        1 -> "accepted"
        2 -> "declined"
        3 -> "invited"
        4 -> "tentative"
        5 -> "delegated"
        else -> "none"
    }

    private fun fold(value: String): String =
        Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
            .replace(marks, "")
            .lowercase(Locale.US)
}
