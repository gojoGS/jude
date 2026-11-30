package dev.jude.assistant.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Fires one time-triggered automation. The receiver is deliberately thin: the engine re-arms before
 * running and does the caps, so an alarm that arrives twice still produces one firing.
 *
 * A phone action can do network or provider work, so the broadcast is held open until the engine's
 * work ends instead of dropping the process priority the moment onReceive returns.
 */
class AutomationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        if (id <= 0L) return
        val pending = goAsync()
        val finished = AtomicBoolean(false)
        val done = {
            if (finished.compareAndSet(false, true)) pending.finish()
        }
        try {
            AutomationEngine(context).onTimeAlarm(id, onDone = done)
        } catch (
            // done() must run before any failure, including an Error, leaves the receiver.
            @Suppress("TooGenericExceptionCaught") t: Throwable,
        ) {
            done()
            throw t
        }
    }

    companion object {
        const val EXTRA_ID = "automation_id"
    }
}
