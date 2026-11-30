package dev.jude.assistant.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Receives one proximity transition from the system. Like [AutomationReceiver] it stays thin: the
 * engine decides whether the direction matches the trigger, strips a stale fence, and applies the
 * caps. The broadcast is held open until that work ends so a notification action is not cut off.
 */
class AutomationGeofenceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        if (id <= 0L) return
        // Older builds and hand-built broadcasts may omit the flag; null then matches nothing.
        val entering = if (intent.hasExtra(LocationManager.KEY_PROXIMITY_ENTERING)) {
            intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, true)
        } else {
            null
        }
        val pending = goAsync()
        val finished = AtomicBoolean(false)
        val done = {
            if (finished.compareAndSet(false, true)) pending.finish()
        }
        try {
            AutomationEngine(context).onGeofence(id, entering, onDone = done)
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
