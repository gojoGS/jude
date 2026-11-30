package dev.jude.assistant.briefing

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.ZoneId

/**
 * Schedules briefings with AlarmManager, mirroring [ReminderScheduler]: one exact alarm per
 * briefing for its next occurrence, re-armed after every firing and after a reboot. Nothing is
 * armed while the master switch is off or the list is empty.
 */
class BriefingScheduler(context: Context) {

    data class ScheduleResult(val scheduled: Boolean, val triggerAt: Long, val exact: Boolean)

    private val context = context.applicationContext
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val store = BriefingStore(context)

    /** Arms the next weekday occurrence at the briefing's local time. */
    fun scheduleNext(
        briefing: Briefing,
        from: Long = System.currentTimeMillis(),
    ): ScheduleResult {
        if (!store.enabled() || !briefing.enabled) return ScheduleResult(false, 0L, false)
        val next = BriefingSchedule.nextFire(
            briefing.hour,
            briefing.minute,
            briefing.days.toSet(),
            from,
            ZoneId.systemDefault(),
        ) ?: return ScheduleResult(false, 0L, false)
        return scheduleAt(briefing, next)
    }

    /** Arms one specific instant, used when a briefing waits for quiet hours to end. */
    fun scheduleAt(briefing: Briefing, triggerAt: Long): ScheduleResult {
        val manager = alarmManager ?: return ScheduleResult(false, triggerAt, false)
        val operation = pendingIntent(briefing.id)
        val exact = manager.canScheduleExactAlarms()
        return try {
            if (exact) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            }
            ScheduleResult(true, triggerAt, exact)
        } catch (e: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            ScheduleResult(true, triggerAt, false)
        } catch (e: Exception) {
            ScheduleResult(false, triggerAt, false)
        }
    }

    fun cancel(id: Long) {
        alarmManager?.cancel(pendingIntent(id))
    }

    /** Re-arms everything after boot or an app update; also clears alarms when paused. */
    fun rescheduleAll() {
        if (!store.enabled()) {
            cancelAll()
            return
        }
        for (briefing in store.all()) {
            if (briefing.enabled) scheduleNext(briefing) else cancel(briefing.id)
        }
    }

    fun cancelAll() {
        for (briefing in store.all()) cancel(briefing.id)
    }

    private fun pendingIntent(id: Long): PendingIntent {
        val intent = Intent(context, BriefingReceiver::class.java)
            .putExtra(BriefingReceiver.EXTRA_ID, id)
        return PendingIntent.getBroadcast(
            context,
            BriefingPolicy.alarmRequestCode(id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
