package dev.jude.assistant.briefing

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import dev.jude.assistant.data.LocalJson
import dev.jude.assistant.platform.JudeWidgetProvider
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** Same-process ping so an open Briefings screen redraws after a run finishes. */
const val BRIEFING_RUN_ACTION = "dev.jude.assistant.action.BRIEFING_RUN"

/**
 * A scheduled briefing: a prompt Jude runs on its own and delivers as a quiet notification.
 * [days] are ISO weekday numbers (1 = Monday … 7 = Sunday). Nothing runs while the list is empty.
 */
@Serializable
data class Briefing(
    val id: Long = 0L,
    val name: String = "",
    val prompt: String = "",
    val hour: Int = 7,
    val minute: Int = 0,
    val days: List<Int> = listOf(1, 2, 3, 4, 5),
    val enabled: Boolean = true,
    val speak: Boolean = false,
    /** Deliver through quiet hours: the user explicitly wants this brief to interrupt. */
    val interrupt: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

/** The outcome of one firing, kept only for the status line on the settings screen. */
@Serializable
data class BriefingRun(
    val at: Long = 0L,
    val outcome: String = "",
    val detail: String = "",
) {
    companion object {
        const val DELIVERED = "delivered"
        const val FAILED = "failed"
        const val SKIPPED = "skipped"
    }
}

/**
 * The `jude_briefings` file. Each row is one [Briefing]; defaults make an older row load without
 * the fields added later, and the store records the shape it wrote.
 */
internal object BriefingJson {

    const val PREFS = "jude_briefings"

    /** Bump when the stored row changes shape; the store stamps it once. */
    const val SCHEMA_VERSION = 1

    fun encode(briefings: List<Briefing>): String =
        LocalJson.encodeEach(Briefing.serializer(), briefings)

    fun decode(raw: String?): List<Briefing> =
        LocalJson.decodeEach(raw, Briefing.serializer()).map { briefing ->
            briefing.copy(
                hour = briefing.hour.coerceIn(0, 23),
                minute = briefing.minute.coerceIn(0, 59),
                days = briefing.days.filter { it in 1..7 },
            )
        }
}

/**
 * Briefings in SharedPreferences (file `jude_briefings`), the same shape as [ReminderStore].
 *
 * The master switch defaults off: a fresh install can never start a turn on its own. The settings
 * screen turns it on when the user saves their first briefing.
 */
class BriefingStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences(BriefingJson.PREFS, Context.MODE_PRIVATE)
        .also { LocalJson.ensureVersion(it, BriefingJson.PREFS, BriefingJson.SCHEMA_VERSION) }

    @Synchronized
    fun all(): List<Briefing> =
        BriefingJson.decode(prefs.getString(KEY_BRIEFINGS, null))
            .sortedWith(compareBy({ it.hour }, { it.minute }, { it.name }))

    @Synchronized
    fun get(id: Long): Briefing? = all().firstOrNull { it.id == id }

    @Synchronized
    fun add(briefing: Briefing) {
        save(all() + briefing)
    }

    @Synchronized
    fun update(briefing: Briefing) {
        save(all().map { if (it.id == briefing.id) briefing else it })
    }

    /** Removing a briefing also drops its last-run line and its conversation is left intact. */
    @Synchronized
    fun remove(id: Long) {
        save(all().filterNot { it.id == id })
        val runs = readRuns().toMutableMap()
        if (runs.remove(id.toString()) != null) writeRuns(runs)
    }

    fun nextId(): Long =
        System.currentTimeMillis() * 1000L + Random.nextInt(1000)

    // ------------------------------------------------------------ delivery

    /** Master switch. Off by default so an install with no briefings stays silent. */
    fun enabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLED, enabled) }
        // The widget's briefing line is "Off" while paused and a time otherwise.
        JudeWidgetProvider.requestUpdate(appContext)
    }

    fun quietStartMinutes(): Int = prefs.getInt(KEY_QUIET_START, DEFAULT_QUIET_START)

    fun quietEndMinutes(): Int = prefs.getInt(KEY_QUIET_END, DEFAULT_QUIET_END)

    /** Equal bounds mean no quiet hours; the settings screen says so. */
    fun setQuietHours(startMinutes: Int, endMinutes: Int) {
        prefs.edit {
            putInt(KEY_QUIET_START, startMinutes.coerceIn(0, 24 * 60 - 1))
            putInt(KEY_QUIET_END, endMinutes.coerceIn(0, 24 * 60 - 1))
        }
    }

    // ----------------------------------------------------------- last run

    @Synchronized
    fun run(id: Long): BriefingRun? = readRuns()[id.toString()]

    @Synchronized
    fun setRun(id: Long, run: BriefingRun) {
        writeRuns(readRuns().toMutableMap().apply { put(id.toString(), run) })
        // The settings screen may be open while an alarm fires; let it redraw its last-run lines
        // without waiting for a pause/resume cycle.
        appContext.sendBroadcast(
            Intent(BRIEFING_RUN_ACTION).setPackage(appContext.packageName),
        )
    }

    private fun save(briefings: List<Briefing>) {
        prefs.edit { putString(KEY_BRIEFINGS, BriefingJson.encode(briefings)) }
        // The home-screen widget shows the next briefing time.
        JudeWidgetProvider.requestUpdate(appContext)
    }

    private fun readRuns(): Map<String, BriefingRun> {
        val raw = prefs.getString(KEY_RUNS, null) ?: return emptyMap()
        return LocalJson.decode(raw, RUNS_SERIALIZER, emptyMap())
    }

    private fun writeRuns(runs: Map<String, BriefingRun>) {
        prefs.edit { putString(KEY_RUNS, LocalJson.encode(RUNS_SERIALIZER, runs)) }
    }

    private companion object {
        const val KEY_BRIEFINGS = "briefings"
        const val KEY_RUNS = "runs"
        const val KEY_ENABLED = "enabled"
        const val KEY_QUIET_START = "quiet_start"
        const val KEY_QUIET_END = "quiet_end"
        const val DEFAULT_QUIET_START = 22 * 60
        const val DEFAULT_QUIET_END = 7 * 60

        val RUNS_SERIALIZER = MapSerializer(String.serializer(), BriefingRun.serializer())
    }
}
