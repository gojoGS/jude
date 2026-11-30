package dev.jude.assistant.diagnostics

import android.content.Context
import androidx.core.content.edit

/**
 * The pending background self-test. It lives beside the reminder store so the screen can compare
 * the scheduled id against the event log without touching the reminder itself.
 */
internal class SelfTestStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("jude_self_test", Context.MODE_PRIVATE)

    fun load(): SelfTestRecord? {
        val id = prefs.getLong(KEY_ID, 0L)
        val at = prefs.getLong(KEY_AT, 0L)
        if (id <= 0L || at <= 0L) return null
        return SelfTestRecord(reminderId = id, scheduledAt = at)
    }

    fun save(record: SelfTestRecord) {
        prefs.edit {
            putLong(KEY_ID, record.reminderId)
            putLong(KEY_AT, record.scheduledAt)
        }
    }

    fun clear() {
        prefs.edit { clear() }
    }

    private companion object {
        const val KEY_ID = "reminder_id"
        const val KEY_AT = "scheduled_at"
    }
}

/**
 * The timestamp of the receiver's fired line for this test, or null. The receiver appends the kind
 * to [reminderFiredEvent], so the id prefix is what identifies the delivery.
 */
internal fun selfTestDeliveredAt(
    record: SelfTestRecord?,
    events: List<EventLogEntry>,
): Long? {
    val id = record?.reminderId ?: return null
    // The receiver appends " (kind)", so the space keeps id 99 from matching id 990.
    val prefix = reminderFiredEvent(id) + " "
    return events.firstOrNull { it.message.startsWith(prefix) }?.at
}
