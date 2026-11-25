package dev.jude.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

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
                if (ActionSettings.backgroundEnabled(context) &&
                    ActionSettings.actionsEnabled(context) &&
                    BuildConfig.BACKEND_URL.isNotBlank() &&
                    BuildConfig.BACKEND_TOKEN.isNotBlank()
                ) {
                    DeviceBridgeService.start(context)
                }
            }
        }
    }
}
