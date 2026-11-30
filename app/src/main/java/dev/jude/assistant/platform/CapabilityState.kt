package dev.jude.assistant.platform

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.jude.assistant.capture.ScreenReaderService
import dev.jude.assistant.capture.ScreenSettings


/**
 * Android permission and special-access state. This is deliberately separate from
 * [ActionSettings]: those are user switches, these are grants the system owns.
 *
 * Every check is cheap enough to run while building the settings screen or a device status.
 */
object CapabilityState {

    fun notificationAccess(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context.applicationContext)
            .contains(context.packageName)

    fun dndAccess(context: Context): Boolean = dndManager(context)
        ?.isNotificationPolicyAccessGranted == true

    fun contactsGranted(context: Context): Boolean = granted(context, Manifest.permission.READ_CONTACTS)

    fun callGranted(context: Context): Boolean = granted(context, Manifest.permission.CALL_PHONE)

    fun coarseLocationGranted(context: Context): Boolean =
        granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun fineLocationGranted(context: Context): Boolean =
        granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    /**
     * Android 10+ needs the "Allow all the time" grant before a location callback or proximity
     * alert is delivered while the app is in the background. It is a separate runtime grant, and
     * the system only offers it from app settings on Android 11+.
     */
    fun backgroundLocationGranted(context: Context): Boolean =
        granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    /** A location trigger needs a precise fix and delivery in the background. */
    fun geofenceGranted(context: Context): Boolean =
        fineLocationGranted(context) && backgroundLocationGranted(context)

    /** Either grant is enough for a last-known fix; precise location is needed for a GPS fix. */
    fun locationGranted(context: Context): Boolean =
        coarseLocationGranted(context) || fineLocationGranted(context)

    /** SMS inbox access. Restricted permission: normally granted by adb or the SMS role. */
    fun smsGranted(context: Context): Boolean = granted(context, Manifest.permission.READ_SMS)

    /** The phone's own calendar provider. Reading events needs only this grant. */
    fun calendarGranted(context: Context): Boolean = granted(context, Manifest.permission.READ_CALENDAR)

    /**
     * Creating, changing, or deleting events needs a second runtime grant. Reads keep working
     * without it, so a denied write never takes the read path down with it.
     */
    fun calendarWriteGranted(context: Context): Boolean =
        granted(context, Manifest.permission.WRITE_CALENDAR)

    /** Android 14+ special access: alarms may open over the lock screen instead of only notifying. */
    fun fullScreenIntentAccess(context: Context): Boolean =
        context.applicationContext.getSystemService(NotificationManager::class.java)
            ?.canUseFullScreenIntent() ?: false

    /**
     * True when this app is listed in the system's enabled accessibility services. The service
     * may still be reconnecting, so the conversation action also checks [ScreenReaderService.connected].
     */
    fun accessibilityGranted(context: Context): Boolean {
        val raw = try {
            Settings.Secure.getString(
                context.applicationContext.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        } catch (e: Exception) {
            null
        }
        return ScreenSettings.serviceEntries(raw).any { entry ->
            ScreenSettings.matchesService(
                entry,
                context.packageName,
                ScreenReaderService::class.java.name,
            )
        }
    }

    /** Opens the system screen where Jude's screen reader is enabled. */
    fun accessibilitySettingsIntent(): android.content.Intent =
        android.content.Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    /** Whether the app may post notifications at all. Android 13+ also needs POST_NOTIFICATIONS. */
    fun notificationsEnabled(context: Context): Boolean =
        NotificationManagerCompat.from(context.applicationContext).areNotificationsEnabled()

    /** True when the app is exempt from battery optimization; background work survives better. */
    fun batteryOptimizationIgnored(context: Context): Boolean =
        context.applicationContext.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** Whether AlarmManager may use exact alarms. Missing means reminders fire late. */
    fun exactAlarmsAllowed(context: Context): Boolean =
        context.applicationContext.getSystemService(AlarmManager::class.java)
            ?.canScheduleExactAlarms() == true

    /**
     * Requests the battery exemption for this package. The platform screen is the only supported
     * way to grant it; the manifest carries REQUEST_IGNORE_BATTERY_OPTIMIZATIONS.
     */
    fun batteryOptimizationRequestIntent(context: Context): android.content.Intent =
        android.content.Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(android.net.Uri.parse("package:${context.packageName}"))

    /** Fallback list of apps with a battery exemption, for when the direct request is refused. */
    fun batteryOptimizationSettingsIntent(): android.content.Intent =
        android.content.Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    /** This app's notification channel settings, where the user can re-enable notifications. */
    fun notificationSettingsIntent(context: Context): android.content.Intent =
        android.content.Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    /** Exact-alarm access. With USE_EXACT_ALARM this is normally already granted. */
    fun exactAlarmSettingsIntent(context: Context): android.content.Intent =
        android.content.Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            .setData(android.net.Uri.parse("package:${context.packageName}"))

    fun listenerComponent(context: Context): ComponentName =
        ComponentName(context.applicationContext, JudeNotificationListener::class.java)

    /** What to tell the user when notification access is missing. */
    fun notificationAccessHint(): String =
        "Notification access is not granted. Open Jude settings, Actions, Access, and turn on notification access for Jude."

    /** Opens the system screen where the user enables Jude's notification listener. */
    fun notificationAccessIntent(context: Context): android.content.Intent =
        android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    /** Opens the system screen where the user grants Do Not Disturb policy access. */
    fun dndAccessIntent(context: Context): android.content.Intent =
        android.content.Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)

    /** Opens this app's full-screen intent grant, where Android 14+ lists the access switch. */
    fun fullScreenIntentAccessIntent(context: Context): android.content.Intent =
        android.content.Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
            .setData(android.net.Uri.parse("package:${context.packageName}"))

    /**
     * This app's entry in system Settings. A runtime permission the user denied for good can only
     * be re-allowed there, so the location and calendar rows link to it when the dialog no longer
     * appears.
     */
    fun appSettingsIntent(context: Context): android.content.Intent =
        android.content.Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(android.net.Uri.parse("package:${context.packageName}"))

    fun dndManager(context: Context): NotificationManager? =
        context.applicationContext.getSystemService(NotificationManager::class.java)

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context.applicationContext, permission) ==
            PackageManager.PERMISSION_GRANTED
}
