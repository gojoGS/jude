package dev.jude.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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

    private fun read(context: Context): List<CalendarEventSnapshot> {
        val raw = prefs(context).getString(KEY_DELETES, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                CalendarEventSnapshot(
                    eventId = item.optLong("eventId", 0L),
                    calendarId = item.optLong("calendarId", 0L),
                    title = item.optString("title"),
                    begin = item.optLong("begin", 0L),
                    end = item.optLong("end", 0L),
                    allDay = item.optBoolean("allDay", false),
                    location = item.optString("location"),
                    description = item.optString("description"),
                    timezone = item.optString("timezone"),
                    recurring = item.optBoolean("recurring", false),
                    deletedAt = item.optLong("deletedAt", 0L),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun write(context: Context, records: List<CalendarEventSnapshot>) {
        val array = JSONArray()
        for (record in records) {
            array.put(
                JSONObject()
                    .put("eventId", record.eventId)
                    .put("calendarId", record.calendarId)
                    .put("title", record.title)
                    .put("begin", record.begin)
                    .put("end", record.end)
                    .put("allDay", record.allDay)
                    .put("location", record.location)
                    .put("description", record.description)
                    .put("timezone", record.timezone)
                    .put("recurring", record.recurring)
                    .put("deletedAt", record.deletedAt),
            )
        }
        prefs(context).edit().putString(KEY_DELETES, array.toString()).apply()
    }
}
