package dev.jude.assistant.platform

import dev.jude.assistant.briefing.Briefing
import dev.jude.assistant.briefing.BriefingSchedule
import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderLogic
import java.time.ZoneId

/**
 * What the home-screen widget shows: the next reminder, the next briefing, and whichever of the
 * two fires first. Pure Kotlin so the selection across two stores, the skip rules, and the time
 * wording stay unit-tested without Android rendering.
 */
object WidgetNext {

    enum class Kind { REMINDER, BRIEFING }

    /** One scheduled thing, already labelled in the words the widget prints. */
    data class Item(
        val kind: Kind,
        val title: String,
        val at: Long,
        val time: String,
    )

    data class Summary(
        val reminder: Item? = null,
        val briefing: Item? = null,
        val next: Item? = null,
    )

    /**
     * The soonest open reminder strictly after [now]. Repeats roll to their next local occurrence;
     * a done reminder, a repeating one with no days, and a one-shot whose time has passed are all
     * intentionally absent, so the widget can say "Nothing scheduled" instead of showing a stale
     * row.
     */
    fun nextReminder(
        reminders: List<Reminder>,
        now: Long,
        zone: ZoneId,
    ): Pair<Reminder, Long>? = reminders
        .asSequence()
        .mapNotNull { reminder ->
            ReminderLogic.nextOccurrence(reminder, now, zone)?.let { reminder to it }
        }
        .minByOrNull { it.second }

    /** The soonest firing among enabled briefings, or null while briefings are off. */
    fun nextBriefing(
        briefings: List<Briefing>,
        enabled: Boolean,
        now: Long,
        zone: ZoneId,
    ): Pair<Briefing, Long>? {
        if (!enabled) return null
        return briefings
            .asSequence()
            .filter { it.enabled }
            .mapNotNull { briefing ->
                BriefingSchedule.nextFire(
                    briefing.hour,
                    briefing.minute,
                    briefing.days.toSet(),
                    now,
                    zone,
                )?.let { briefing to it }
            }
            .minByOrNull { it.second }
    }

    fun build(
        reminders: List<Reminder>,
        briefings: List<Briefing>,
        briefingsEnabled: Boolean,
        now: Long,
        zone: ZoneId,
    ): Summary {
        val reminder = nextReminder(reminders, now, zone)?.let { (stored, at) ->
            Item(
                kind = Kind.REMINDER,
                title = ReminderLogic.title(stored),
                at = at,
                time = ReminderLogic.atDescription(at, now, zone),
            )
        }
        val briefing = nextBriefing(briefings, briefingsEnabled, now, zone)?.let { (stored, at) ->
            Item(
                kind = Kind.BRIEFING,
                title = stored.name.trim().ifBlank { "Briefing" },
                at = at,
                time = ReminderLogic.atDescription(at, now, zone),
            )
        }
        val next = when {
            reminder == null -> briefing
            briefing == null -> reminder
            reminder.at <= briefing.at -> reminder
            else -> briefing
        }
        return Summary(reminder = reminder, briefing = briefing, next = next)
    }
}
