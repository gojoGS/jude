package dev.jude.assistant.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.automation.AutomationEngine
import dev.jude.assistant.automation.AutomationWatcher
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backup.BackupScheduler
import dev.jude.assistant.briefing.BriefingScheduler
import dev.jude.assistant.conversation.OutboxScheduler
import dev.jude.assistant.devices.DeviceBridgeService
import dev.jude.assistant.reminders.ReminderScheduler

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
                // Time alarms re-arm, a missed firing runs once, calendar alarms re-arm from the
                // provider (a blocking read off-thread), and event watchers come back.
                val pending = goAsync()
                AutomationEngine(context).restore {
                    AutomationWatcher.sync(context)
                    if (ActionSettings.backgroundEnabled(context) &&
                        ActionSettings.actionsEnabled(context) &&
                        BackendConfig(context).isConfigured
                    ) {
                        DeviceBridgeService.start(context)
                    }
                    pending.finish()
                }
            }
        }
    }
}
