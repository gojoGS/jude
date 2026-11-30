package dev.jude.assistant.automation

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import dev.jude.assistant.diagnostics.EventLog

/**
 * Registers location triggers as platform proximity alerts.
 *
 * `LocationManager.addProximityAlert` is the dependency-free mechanism: the system owns the circle
 * and delivers a transition broadcast to our PendingIntent, so no foreground service is needed and
 * [AutomationEngine] applies the usual caps, cooldown, and one-action rule when it arrives.
 *
 * The PendingIntent is FLAG_MUTABLE on purpose: the platform fills in
 * `LocationManager.KEY_PROXIMITY_ENTERING` at delivery, and an immutable PendingIntent drops that
 * fill-in extra. It names our own receiver and is never handed to another app, so nothing else can
 * send through it.
 */
object GeofenceAlerts {

    const val ACTION_GEOFENCE = "dev.jude.assistant.action.GEOFENCE"

    /** One circle per automation; a re-register replaces the previous alert. */
    fun register(context: Context, automation: Automation) {
        val trigger = automation.trigger as? AutomationTrigger.Geofence
        if (trigger == null) {
            remove(context, automation.id)
            return
        }
        val manager = context.applicationContext
            .getSystemService(LocationManager::class.java) ?: return
        remove(context, automation.id, manager)
        try {
            // The engine checks ACCESS_FINE_LOCATION before calling; the platform throws otherwise.
            @SuppressLint("MissingPermission")
            manager.addProximityAlert(
                trigger.latitude,
                trigger.longitude,
                trigger.radiusMeters.toFloat(),
                NO_EXPIRY,
                pendingIntent(context, automation.id),
            )
        } catch (expected: Exception) {
            EventLog.add(
                "Location trigger \"${automation.title}\" not registered: ${expected.message}",
            )
        }
    }

    fun remove(context: Context, id: Long) {
        remove(context, id, context.applicationContext.getSystemService(LocationManager::class.java))
    }

    private fun remove(context: Context, id: Long, manager: LocationManager?) {
        if (manager == null) return
        try {
            manager.removeProximityAlert(pendingIntent(context, id))
        } catch (expected: Exception) {
            EventLog.add("Could not remove location trigger $id: ${expected.message}")
        }
    }

    private fun pendingIntent(context: Context, id: Long): PendingIntent {
        val app = context.applicationContext
        val intent = Intent(app, AutomationGeofenceReceiver::class.java)
            .setAction(ACTION_GEOFENCE)
            .putExtra(AutomationGeofenceReceiver.EXTRA_ID, id)
        return PendingIntent.getBroadcast(
            app,
            AutomationPolicy.geofenceRequestCode(id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }

    /** No expiration: the fence stays until the row is paused, retriggered, or deleted. */
    private const val NO_EXPIRY = -1L
}
