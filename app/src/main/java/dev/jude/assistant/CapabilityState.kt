package dev.jude.assistant

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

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

    /** SMS inbox access. Restricted permission: normally granted by adb or the SMS role. */
    fun smsGranted(context: Context): Boolean = granted(context, Manifest.permission.READ_SMS)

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

    fun dndManager(context: Context): NotificationManager? =
        context.applicationContext.getSystemService(NotificationManager::class.java)

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context.applicationContext, permission) ==
            PackageManager.PERMISSION_GRANTED
}
