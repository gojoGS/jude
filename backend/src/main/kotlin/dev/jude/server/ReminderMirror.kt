package dev.jude.server

import dev.jude.contracts.JudeJson
import dev.jude.contracts.ReminderRecord
import dev.jude.contracts.RemindersResponse
import dev.jude.contracts.RemindersUpdate
import java.nio.file.Files
import java.nio.file.Path
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * The durable copy of the phone's reminders and tasks.
 *
 * Reminders are scheduled and displayed on the phone, but a reinstall starts with empty app data.
 * The phone pushes its task list here and pulls it back when its own store is empty, so the same
 * rows survive a new install. Timers and alarms are deliberately not mirrored: they are short-lived
 * and stale ones must never fire after a restore.
 *
 * The file lives in the backend home next to `state.db`, carries the reminder text and notes, and
 * is therefore owner-only.
 */
class ReminderMirror(
    private val file: Path,
    private val log: Logger = LoggerFactory.getLogger(ReminderMirror::class.java),
) {

    @Synchronized
    fun snapshot(): RemindersResponse {
        if (!Files.isRegularFile(file)) return RemindersResponse()
        return runCatching {
            JudeJson.decodeFromString<RemindersResponse>(Files.readString(file))
        }.onFailure { error ->
            log.warn("ignoring unreadable reminder mirror {} ({})", file, error::class.simpleName)
        }.getOrDefault(RemindersResponse())
            .let { stored ->
                if (stored.reminders.size > MAX_REMINDERS) {
                    stored.copy(reminders = stored.reminders.take(MAX_REMINDERS))
                } else {
                    stored
                }
            }
    }

    /** Replaces the whole list after validating it, so a delete is represented by absence. */
    @Synchronized
    fun replace(update: RemindersUpdate): RemindersResponse {
        val reminders = validate(update.reminders)
        val response = RemindersResponse(reminders = reminders, updatedAt = System.currentTimeMillis())
        file.parent?.let { Files.createDirectories(it) }
        atomicWrite(file, JudeJson.encodeToString(RemindersResponse.serializer(), response) + "\n")
        restrictToOwner(file)
        log.info("saved {} mirrored reminders", reminders.size)
        return response
    }

    /**
     * One row per id, last write wins. The phone generates its own ids, so a duplicate is a bug
     * worth collapsing instead of rejecting the whole push.
     */
    private fun validate(input: List<ReminderRecord>): List<ReminderRecord> {
        require(input.size <= MAX_REMINDERS) { "at most $MAX_REMINDERS reminders" }
        val byId = LinkedHashMap<Long, ReminderRecord>()
        for (row in input) {
            require(row.id > 0L) { "reminder id must be positive" }
            require(row.kind in KINDS) { "reminder kind must be task, alarm, or timer" }
            require(row.label.length <= MAX_LABEL) { "reminder text is too long" }
            require(row.note.length <= MAX_NOTE) { "reminder note is too long" }
            require(row.triggerAt > 0L) { "reminder time is required" }
            require(row.days.all { it in 1..7 }) { "reminder days must be 1 (Sunday) to 7 (Saturday)" }
            require(row.hour in -1..23) { "reminder hour is out of range" }
            require(row.minute in -1..59) { "reminder minute is out of range" }
            byId[row.id] = row.copy(label = row.label.trim(), note = row.note.trim())
        }
        return byId.values.toList()
    }

    private companion object {
        const val MAX_REMINDERS = 500
        const val MAX_LABEL = 200
        const val MAX_NOTE = 1_000
        val KINDS = setOf("task", "alarm", "timer")
    }
}
