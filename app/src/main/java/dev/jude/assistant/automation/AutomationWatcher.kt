package dev.jude.assistant.automation

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.jude.assistant.diagnostics.EventLog

/**
 * Keeps [AutomationService] alive only while an enabled automation watches charging or Wi-Fi.
 * Runtime receivers need a live process, and a foreground service is the only shape Android lets a
 * self-hosted app keep for this without a system grant.
 */
object AutomationWatcher {

    /** True when at least one enabled automation needs a runtime battery or Wi-Fi receiver. */
    fun needed(context: Context): Boolean = AutomationStore(context).all().any { automation ->
        automation.enabled &&
            (automation.trigger is AutomationTrigger.Power || automation.trigger is AutomationTrigger.Wifi)
    }

    fun sync(context: Context) {
        if (needed(context)) start(context) else stop(context)
    }

    fun start(context: Context) {
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AutomationService::class.java)
                    .setAction(AutomationService.ACTION_WATCH),
            )
        } catch (expected: Exception) {
            EventLog.add(
                "Automation watcher start refused: ${expected.javaClass.simpleName}: ${expected.message}",
            )
        }
    }

    /**
     * Asks the service to drop its watchers instead of killing it: a prompt turn may be in flight,
     * and only the service knows how to let it finish. A background start is refused when nothing is
     * running yet, which is exactly when stopService is enough.
     */
    fun stop(context: Context) {
        val intent = Intent(context, AutomationService::class.java)
            .setAction(AutomationService.ACTION_STOP)
        try {
            context.startService(intent)
        } catch (_: Exception) {
            context.stopService(intent)
        }
    }
}
