package dev.jude.assistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.Calendar

/**
 * Schedules Jude-owned reminders with AlarmManager. Unlike Clock intents these work while the app
 * is in the background, and the entries are stored so they can be re-scheduled after reboot.
 */
class ReminderScheduler(context: Context) {

    data class ScheduleResult(val scheduled: Boolean, val exact: Boolean)

    private val context = context.applicationContext
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val store = ReminderStore(context)

    fun schedule(reminder: Reminder): ScheduleResult {
        val manager = alarmManager ?: return ScheduleResult(false, false)
        val exact = manager.canScheduleExactAlarms()
        val operation = pendingIntent(reminder.id)
        return try {
            if (exact) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAt, operation)
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAt, operation)
            }
            ScheduleResult(true, exact)
        } catch (e: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAt, operation)
            ScheduleResult(true, false)
        } catch (e: Exception) {
            ScheduleResult(false, false)
        }
    }

    fun cancel(id: Long) {
        alarmManager?.cancel(pendingIntent(id))
    }

    /** Re-arms everything after boot or an app update. Missed reminders fire shortly after boot. */
    fun rescheduleAll() {
        val now = System.currentTimeMillis()
        for (reminder in store.all()) {
            var effective = reminder
            if (reminder.triggerAt <= now) {
                if (reminder.kind == "alarm" && reminder.days.isNotEmpty()) {
                    effective = reminder.copy(
                        triggerAt = nextAlarmTime(
                            reminder.hour,
                            reminder.minute,
                            reminder.days.toSet(),
                            now + 1_000L,
                        ),
                    )
                } else {
                    effective = reminder.copy(triggerAt = now + 2_000L)
                }
                store.update(effective)
            }
            schedule(effective)
        }
    }

    private fun pendingIntent(id: Long): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java)
            .putExtra(ReminderReceiver.EXTRA_ID, id)
        return PendingIntent.getBroadcast(
            context,
            (id xor (id ushr 32)).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        /**
         * Next occurrence of a local-time alarm. Empty [days] means the next time that clock time
         * occurs (today or tomorrow). Day values are Calendar constants (1=Sunday … 7=Saturday).
         */
        fun nextAlarmTime(hour: Int, minute: Int, days: Set<Int>, from: Long): Long {
            val base = Calendar.getInstance().apply { timeInMillis = from }
            for (offset in 0..7) {
                val candidate = (base.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, offset)
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (candidate.timeInMillis <= from) continue
                if (days.isEmpty() || days.contains(candidate.get(Calendar.DAY_OF_WEEK))) {
                    return candidate.timeInMillis
                }
            }
            // Unreachable when days is 1..7, but keep a sane fallback.
            return (base.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }
}
