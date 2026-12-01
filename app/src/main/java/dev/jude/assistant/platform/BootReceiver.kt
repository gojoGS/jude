package dev.jude.assistant.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.jude.assistant.automation.AutomationEngine
import dev.jude.assistant.automation.AutomationWatcher
import dev.jude.assistant.backup.BackupScheduler
import dev.jude.assistant.briefing.BriefingScheduler
import dev.jude.assistant.conversation.OutboxScheduler
import dev.jude.assistant.devices.DeviceBridgePolicy
import dev.jude.assistant.devices.DeviceBridgeService
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.diagnostics.ReliabilityWatchStore
import dev.jude.assistant.diagnostics.currentReliabilityGrants
import dev.jude.assistant.reminders.ReminderScheduler
import java.util.concurrent.atomic.AtomicInteger

/**
 * Re-arms Jude-owned reminders after a reboot and restarts the action bridge if the user left
 * background actions enabled.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                ReminderScheduler(context).rescheduleAll()
                BriefingScheduler(context).rescheduleAll()
                JudeWidgetProvider.requestUpdate(context)
                BackupScheduler(context).reschedule()
                // Alarms do not survive a reboot; the queue itself does.
                OutboxScheduler(context).armNext()
                // Foreground services start while the broadcast's start allowlist is fresh. The
                // restore below waits on the calendar provider and missed firings, which can outlive
                // that window; a refused start is recorded and the next foreground resume retries.
                if (DeviceBridgePolicy.canRunInBackground(context)) {
                    DeviceBridgeService.start(context)
                }
                AutomationWatcher.sync(context)
                // One PendingResult for both pieces of asynchronous work: goAsync() hands the
                // receiver's result out once and a second call returns null.
                val pending = goAsync()
                val remaining = AtomicInteger(2)
                val finish = {
                    if (remaining.decrementAndGet() == 0) pending.finish()
                }
                // Time alarms re-arm, a missed firing runs once, and calendar alarms re-arm from
                // the provider (a blocking read off-thread).
                AutomationEngine(context).restore {
                    finish()
                }
                recheckReliability(context, finish)
            }
        }
    }

    /**
     * The grants only change through the system, so they are read again from the live APIs after
     * a reboot or an update. Prefs and the system calls are disk-backed, hence the worker thread.
     */
    private fun recheckReliability(context: Context, onDone: () -> Unit) {
        val appContext = context.applicationContext
        val worker = Thread {
            try {
                runCatching { updateReliabilityWatch(appContext) }
                    .onFailure { error ->
                        EventLog.add("Reliability check failed: ${error.javaClass.simpleName}")
                    }
            } finally {
                onDone()
            }
        }
        worker.name = "jude-reliability-check"
        worker.start()
    }

    private fun updateReliabilityWatch(context: Context) {
        val regressed = ReliabilityWatchStore(context)
            .recordBootCheck(currentReliabilityGrants(context))
        if (regressed.isNotEmpty()) {
            EventLog.add(
                "Background grant reset after boot: " +
                    regressed.joinToString { it.name.lowercase() },
            )
        }
    }
}
