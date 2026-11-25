package dev.jude.assistant

import android.content.Context

/**
 * User-facing capability controls, stored locally. The agent never sees these switches; disabled
 * tools simply return an error, and blocked packages cannot be opened.
 */
object ActionSettings {

    private const val PREFS = "jude_actions"
    private const val KEY_ENABLED = "actions_enabled"
    private const val KEY_BACKGROUND = "background_enabled"
    private const val KEY_DISABLED_TOOLS = "disabled_tools"
    private const val KEY_BLOCKED_PACKAGES = "blocked_packages"

    /** Tool id -> human label. Order is the settings order. */
    val TOOLS: LinkedHashMap<String, String> = linkedMapOf(
        "set_timer" to "Timers",
        "set_alarm" to "Alarms",
        "control_torch" to "Flashlight",
        "set_volume" to "Volume",
        "open_app" to "Open apps",
        "open_url" to "Open links",
        "take_photo" to "Take photos",
        "screenshot" to "Take screenshots",
        "device_status" to "Read device status",
        "location" to "Location",
        "list_reminders" to "List reminders",
        "cancel_reminder" to "Cancel reminders",
        "list_notifications" to "Read notifications",
        "read_sms" to "Read texts",
        "calendar_events" to "Calendar events",
        "dismiss_notification" to "Dismiss notifications",
        "media_status" to "Now playing",
        "media_control" to "Media controls",
        "set_dnd" to "Do Not Disturb",
        "search_contacts" to "Search contacts",
        "call_contact" to "Calls",
        "compose_sms" to "Compose messages",
        "compose_email" to "Compose email",
        "open_maps" to "Maps",
        "spotify_status" to "Spotify status",
        "spotify_search" to "Spotify search",
        "spotify_play" to "Spotify playback",
        "spotify_pause" to "Pause Spotify",
        "spotify_next" to "Skip Spotify track",
        "spotify_previous" to "Previous Spotify track",
        "spotify_open" to "Open Spotify",
        "request_confirmation" to "Confirmation prompts",
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun actionsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setActionsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun backgroundEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BACKGROUND, true)

    fun setBackgroundEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BACKGROUND, enabled).apply()
    }

    fun isToolEnabled(context: Context, tool: String): Boolean =
        !prefs(context).getStringSet(KEY_DISABLED_TOOLS, emptySet()).orEmpty().contains(tool)

    fun setToolEnabled(context: Context, tool: String, enabled: Boolean) {
        val current = prefs(context).getStringSet(KEY_DISABLED_TOOLS, emptySet()).orEmpty().toMutableSet()
        if (enabled) current.remove(tool) else current.add(tool)
        prefs(context).edit().putStringSet(KEY_DISABLED_TOOLS, current).apply()
    }

    fun blockedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLOCKED_PACKAGES, emptySet()).orEmpty().toSet()

    fun setBlockedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_BLOCKED_PACKAGES, packages).apply()
    }

    fun isPackageBlocked(context: Context, packageName: String): Boolean =
        blockedPackages(context).contains(packageName)
}
