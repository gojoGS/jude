package dev.jude.assistant.capture

import android.content.Context
import androidx.core.content.edit

/**
 * Local opt-in and opt-outs for screen awareness. Only switches and package names are stored here;
 * captured screen text never reaches these preferences, the event log, or a conversation store.
 *
 * [askEveryTime] is the default: the Read screen action explains itself once more before reading.
 * The service itself performs no background work, so "off" simply hides the action.
 */
object ScreenSettings {

    private const val PREFS = "jude_screen"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ASK_EVERY_TIME = "ask_every_time"
    private const val KEY_BLOCKED_PACKAGES = "blocked_packages"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_ENABLED, enabled) }
    }

    fun askEveryTime(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ASK_EVERY_TIME, true)

    fun setAskEveryTime(context: Context, ask: Boolean) {
        prefs(context).edit { putBoolean(KEY_ASK_EVERY_TIME, ask) }
    }

    fun blockedPackages(context: Context): Set<String> =
        ScreenTextRules.sanitizePackages(
            prefs(context).getStringSet(KEY_BLOCKED_PACKAGES, emptySet()).orEmpty(),
        )

    fun setBlockedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit {
            putStringSet(KEY_BLOCKED_PACKAGES, ScreenTextRules.sanitizePackages(packages))
        }
    }

    fun isBlocked(context: Context, packageName: String): Boolean =
        blockedPackages(context).any { it.equals(packageName.trim(), ignoreCase = true) }

    /**
     * True when a flattened accessibility-service entry names [packageName]/[className]. Entries are
     * colon-separated and may use the short class form (`dev.jude.assistant/.capture.ScreenReaderService`).
     */
    fun matchesService(entry: String, packageName: String, className: String): Boolean {
        val (pkg, rawClass) = entry.trim().split('/', limit = 2).takeIf { it.size == 2 }
            ?: return false
        if (!pkg.equals(packageName, ignoreCase = true)) return false
        val fullClass = if (rawClass.startsWith('.')) pkg + rawClass else rawClass
        return fullClass.equals(className, ignoreCase = true)
    }

    /** Splits the system's `ENABLED_ACCESSIBILITY_SERVICES` value into individual entries. */
    fun serviceEntries(raw: String?): List<String> =
        raw.orEmpty().split(':').map { it.trim() }.filter { it.isNotEmpty() }
}
