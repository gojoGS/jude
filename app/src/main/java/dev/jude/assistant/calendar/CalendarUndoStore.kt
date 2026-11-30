package dev.jude.assistant.calendar

import android.content.Context
import androidx.core.content.edit
import dev.jude.assistant.data.LocalJson

/**
 * The deleted-event snapshots behind [CalendarWrites.UNDO_WINDOW_MS]. The calendar provider has no
 * trash, so an undo re-inserts the row this store kept. Records are capped and pruned on every save
 * and every lookup, and a restore consumes its record.
 *
 * Same shape as [EventLog]: one JSON string in private preferences, because the app has no
 * database and a delete is rare.
 */
object CalendarUndoStore {

    private const val PREFS = "jude_calendar_undo"
    private const val KEY_DELETES = "deletes"

    /** Bump when the stored row changes shape; the store stamps it once. */
    private const val SCHEMA_VERSION = 1

    private val lock = Any()

    /** Keeps [record] for a later undo, dropping expired ones first. */
    fun save(context: Context, record: CalendarEventSnapshot) {
        synchronized(lock) {
            val now = if (record.deletedAt > 0L) record.deletedAt else System.currentTimeMillis()
            val live = CalendarWrites.prune(read(context), now) + record
            write(context, CalendarWrites.prune(live, now))
        }
    }

    /** Deletes that can still be undone, newest first. */
    fun pending(context: Context, now: Long): List<CalendarEventSnapshot> = synchronized(lock) {
        val records = CalendarWrites.prune(read(context), now)
        write(context, records)
        records
    }

    /** The live record for [eventId], or null when it was undone, never recorded, or expired. */
    fun find(context: Context, eventId: Long, now: Long): CalendarEventSnapshot? {
        val records = pending(context, now)
        return records.firstOrNull { it.eventId == eventId }
    }

    /** Drops the record once its event is back, so a second undo cannot duplicate it. */
    fun forget(context: Context, eventId: Long) {
        synchronized(lock) {
            write(context, read(context).filterNot { it.eventId == eventId })
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .also { LocalJson.ensureVersion(it, PREFS, SCHEMA_VERSION) }

    private fun read(context: Context): List<CalendarEventSnapshot> =
        LocalJson.decodeEach(
            prefs(context).getString(KEY_DELETES, null),
            CalendarEventSnapshot.serializer(),
        )

    private fun write(context: Context, records: List<CalendarEventSnapshot>) {
        prefs(context).edit {
            putString(
                KEY_DELETES,
                LocalJson.encodeEach(CalendarEventSnapshot.serializer(), records),
            )
        }
    }
}
