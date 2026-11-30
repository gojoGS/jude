package dev.jude.assistant.diagnostics

import android.content.Context
import androidx.core.content.edit
import dev.jude.assistant.platform.CapabilityState

/**
 * The checklist rows whose state Android can actually report. Autostart is absent on purpose: no
 * OEM exposes it, so it can never be recorded as granted or as a regression.
 */
private val verifiableItems = listOf(
    ReliabilityItem.BATTERY,
    ReliabilityItem.NOTIFICATIONS,
    ReliabilityItem.EXACT_ALARMS,
)

/** The live grant facts behind the checklist; every field is read from the platform, never guessed. */
internal data class ReliabilityGrants(
    val batteryOptimizationIgnored: Boolean = false,
    val notificationsEnabled: Boolean = false,
    val exactAlarmsAllowed: Boolean = false,
) {
    fun granted(item: ReliabilityItem): Boolean = when (item) {
        ReliabilityItem.BATTERY -> batteryOptimizationIgnored
        ReliabilityItem.NOTIFICATIONS -> notificationsEnabled
        ReliabilityItem.EXACT_ALARMS -> exactAlarmsAllowed
        // Manual on every OEM, so it can never be a verified grant.
        ReliabilityItem.AUTOSTART -> false
    }
}

/** Reads the same three APIs the checklist rows use; cheap enough for a screen or a prompt. */
internal fun currentReliabilityGrants(context: Context): ReliabilityGrants = ReliabilityGrants(
    batteryOptimizationIgnored = CapabilityState.batteryOptimizationIgnored(context),
    notificationsEnabled = CapabilityState.notificationsEnabled(context),
    exactAlarmsAllowed = CapabilityState.exactAlarmsAllowed(context),
)

/**
 * [verified] is the grant snapshot the user last saw or acknowledged, and [pending] is what a boot
 * check found missing and nobody has acknowledged yet. Both only ever name verifiable items.
 */
internal data class ReliabilityWatch(
    val verified: ReliabilityGrants = ReliabilityGrants(),
    val pending: List<ReliabilityItem> = emptyList(),
)

/** A fresh install starts from the live grants, so a step that was never on is not a regression. */
internal fun startReliabilityWatch(current: ReliabilityGrants): ReliabilityWatch =
    ReliabilityWatch(verified = current)

/**
 * After a reboot or an app update, a grant that was verified before and is missing now regressed.
 * Grants present now are remembered too, so a later reset of a newly granted item is still caught.
 */
internal fun bootCheckReliabilityWatch(
    previous: ReliabilityWatch,
    current: ReliabilityGrants,
): ReliabilityWatch = ReliabilityWatch(
    verified = previous.verified.merge(current),
    pending = verifiableItems.filter { previous.verified.granted(it) && !current.granted(it) },
)

/** Remembers an item the app has now seen granted, without touching a pending prompt. */
internal fun observeReliabilityGrants(
    watch: ReliabilityWatch,
    current: ReliabilityGrants,
): ReliabilityWatch = watch.copy(verified = watch.verified.merge(current))

/** Acknowledging the prompt takes the live grants as the new baseline and clears the prompt. */
internal fun acknowledgeReliabilityWatch(current: ReliabilityGrants): ReliabilityWatch =
    ReliabilityWatch(verified = current)

/**
 * The regressions still worth showing: a boot found them missing and they are still missing. An
 * item granted again drops out, so a fixed item never lingers in the prompt.
 */
internal fun openReliabilityRegressions(
    watch: ReliabilityWatch?,
    current: ReliabilityGrants,
): List<ReliabilityItem> {
    if (watch == null) return emptyList()
    return watch.pending.filter { !current.granted(it) }
}

/** What the app-open prompt has to say. */
internal sealed interface ReliabilityPrompt {
    /** No watch exists yet, so the checklist has never been dismissed on this install. */
    data object FirstRun : ReliabilityPrompt

    /** A boot check found these grants missing after they had been verified. */
    data class Regressed(val items: List<ReliabilityItem>) : ReliabilityPrompt
}

/** Null when there is nothing to show; the first run stays until it is acknowledged. */
internal fun reliabilityPrompt(
    watch: ReliabilityWatch?,
    current: ReliabilityGrants,
): ReliabilityPrompt? {
    if (watch == null) return ReliabilityPrompt.FirstRun
    val items = openReliabilityRegressions(watch, current)
    return if (items.isEmpty()) null else ReliabilityPrompt.Regressed(items)
}

private fun ReliabilityGrants.merge(other: ReliabilityGrants): ReliabilityGrants = ReliabilityGrants(
    batteryOptimizationIgnored = batteryOptimizationIgnored || other.batteryOptimizationIgnored,
    notificationsEnabled = notificationsEnabled || other.notificationsEnabled,
    exactAlarmsAllowed = exactAlarmsAllowed || other.exactAlarmsAllowed,
)

/**
 * Persists the watch beside the self-test. The whole record doubles as the "first run seen" flag:
 * it is written when the prompt is acknowledged, so a kill before that shows it again.
 */
internal class ReliabilityWatchStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Null until the first-run prompt has been acknowledged. */
    fun load(): ReliabilityWatch? {
        if (!prefs.getBoolean(KEY_SEEN, false)) return null
        return ReliabilityWatch(
            verified = ReliabilityGrants(
                batteryOptimizationIgnored = prefs.getBoolean(KEY_BATTERY, false),
                notificationsEnabled = prefs.getBoolean(KEY_NOTIFICATIONS, false),
                exactAlarmsAllowed = prefs.getBoolean(KEY_EXACT_ALARMS, false),
            ),
            pending = prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty()
                .mapNotNull { name -> ReliabilityItem.entries.firstOrNull { it.name == name } },
        )
    }

    /** Merges a live grant into the baseline; null while the first-run prompt is unanswered. */
    fun observe(current: ReliabilityGrants): ReliabilityWatch? {
        val watch = load() ?: return null
        val updated = observeReliabilityGrants(watch, current)
        if (updated != watch) save(updated)
        return updated
    }

    /** The boot path: without a record the first-run prompt has not been answered, so leave it. */
    fun recordBootCheck(current: ReliabilityGrants): List<ReliabilityItem> {
        val previous = load() ?: return emptyList()
        val updated = bootCheckReliabilityWatch(previous, current)
        save(updated)
        return updated.pending
    }

    fun acknowledge(current: ReliabilityGrants) {
        save(acknowledgeReliabilityWatch(current))
    }

    private fun save(watch: ReliabilityWatch) {
        prefs.edit {
            putBoolean(KEY_SEEN, true)
            putBoolean(KEY_BATTERY, watch.verified.batteryOptimizationIgnored)
            putBoolean(KEY_NOTIFICATIONS, watch.verified.notificationsEnabled)
            putBoolean(KEY_EXACT_ALARMS, watch.verified.exactAlarmsAllowed)
            putStringSet(KEY_PENDING, watch.pending.map { it.name }.toSet())
        }
    }

    private companion object {
        const val PREFS = "jude_reliability_watch"
        const val KEY_SEEN = "seen"
        const val KEY_BATTERY = "battery"
        const val KEY_NOTIFICATIONS = "notifications"
        const val KEY_EXACT_ALARMS = "exact_alarms"
        const val KEY_PENDING = "pending"
    }
}
