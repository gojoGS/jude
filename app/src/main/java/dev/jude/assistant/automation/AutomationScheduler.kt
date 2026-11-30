package dev.jude.assistant.automation

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.jude.assistant.diagnostics.EventLog
import java.time.ZoneId

/**
 * Schedules automations that need a clock alarm: a time trigger's next occurrence, or a calendar
 * trigger's lead window, with AlarmManager mirroring [ReminderScheduler]. One exact alarm per
 * automation; the receiver re-arms the next occurrence before running, so a crash or a dead process
 * never loses the series. Exact alarms are used only when the platform allows them; otherwise the
 * firing still happens, just possibly late.
 */
class AutomationScheduler(context: Context) {

    data class ScheduleResult(val scheduled: Boolean, val triggerAt: Long, val exact: Boolean)

    private val context = context.applicationContext
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    /** Arms the next occurrence strictly after now. A one-shot in the past is not armed. */
    fun schedule(automation: Automation, from: Long = System.currentTimeMillis()): ScheduleResult {
        if (!automation.enabled) return ScheduleResult(false, 0L, false)
        val next = AutomationSchedule.nextFire(automation.trigger, from, ZoneId.systemDefault())
            ?: return ScheduleResult(false, 0L, false)
        return scheduleAt(automation, next)
    }

    // Lint cannot see the runtime grant check and USE_EXACT_ALARM in the manifest; the exact
    // call is guarded by canScheduleExactAlarms() and a SecurityException fallback below.
    @SuppressLint("MissingPermission")
    fun scheduleAt(automation: Automation, triggerAt: Long): ScheduleResult {
        val manager = alarmManager ?: return ScheduleResult(false, triggerAt, false)
        val operation = pendingIntent(automation.id)
        val exact = manager.canScheduleExactAlarms()
        return try {
            if (exact) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            }
            ScheduleResult(true, triggerAt, exact)
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            ScheduleResult(true, triggerAt, false)
        } catch (
            // AlarmManager throws vendor runtime exceptions besides the documented SecurityException.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            EventLog.add("Could not schedule automation ${automation.id}: ${expected.message}")
            ScheduleResult(false, triggerAt, false)
        }
    }

    fun cancel(id: Long) {
        alarmManager?.cancel(pendingIntent(id))
    }

    fun cancelAll() {
        AutomationStore(context).all().forEach { cancel(it.id) }
    }

    private fun pendingIntent(id: Long): PendingIntent {
        val intent = Intent(context, AutomationReceiver::class.java)
            .putExtra(AutomationReceiver.EXTRA_ID, id)
        return PendingIntent.getBroadcast(
            context,
            AutomationPolicy.alarmRequestCode(id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
