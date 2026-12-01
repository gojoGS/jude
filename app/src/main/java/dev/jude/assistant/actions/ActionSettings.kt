package dev.jude.assistant.actions

import android.content.Context
import androidx.core.content.edit

/**
 * User-facing capability controls, stored locally. The agent never sees these switches; disabled
 * tools simply return an error, and blocked packages cannot be opened.
 */
object ActionSettings {

    private const val PREFS = "jude_actions"
    private const val KEY_ENABLED = "actions_enabled"
    private const val KEY_BACKGROUND = "background_enabled"
    private const val KEY_BRIDGE_STOPPED = "bridge_stopped"
    private const val KEY_DISABLED_TOOLS = "disabled_tools"
    private const val KEY_BLOCKED_PACKAGES = "blocked_packages"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun actionsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setActionsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_ENABLED, enabled) }
    }

    fun backgroundEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BACKGROUND, true)

    fun setBackgroundEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_BACKGROUND, enabled) }
    }

    /**
     * The user stopped the bridge from its notification. It outranks the automatic starts on a
     * foreground resume and on boot, which would otherwise undo the stop minutes later; only an
     * explicit start from the settings screen clears it.
     */
    fun bridgeStopped(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BRIDGE_STOPPED, false)

    fun setBridgeStopped(context: Context, stopped: Boolean) {
        prefs(context).edit { putBoolean(KEY_BRIDGE_STOPPED, stopped) }
    }

    fun isToolEnabled(context: Context, tool: String): Boolean =
        !prefs(context).getStringSet(KEY_DISABLED_TOOLS, emptySet()).orEmpty().contains(tool)

    fun setToolEnabled(context: Context, tool: String, enabled: Boolean) {
        val current = prefs(context).getStringSet(KEY_DISABLED_TOOLS, emptySet()).orEmpty().toMutableSet()
        if (enabled) current.remove(tool) else current.add(tool)
        prefs(context).edit { putStringSet(KEY_DISABLED_TOOLS, current) }
    }

    fun blockedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLOCKED_PACKAGES, emptySet()).orEmpty().toSet()

    fun setBlockedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit { putStringSet(KEY_BLOCKED_PACKAGES, packages) }
    }

    fun isPackageBlocked(context: Context, packageName: String): Boolean =
        blockedPackages(context).contains(packageName)
}
