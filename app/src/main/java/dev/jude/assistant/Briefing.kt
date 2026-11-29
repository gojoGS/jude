package dev.jude.assistant

import android.content.Context
import android.content.Intent
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject


/** Same-process ping so an open Briefings screen redraws after a run finishes. */
const val BRIEFING_RUN_ACTION = "dev.jude.assistant.action.BRIEFING_RUN"

/**
 * A scheduled briefing: a prompt Jude runs on its own and delivers as a quiet notification.
 * [days] are ISO weekday numbers (1 = Monday … 7 = Sunday). Nothing runs while the list is empty.
 */
data class Briefing(
    val id: Long,
    val name: String,
    val prompt: String,
    val hour: Int,
    val minute: Int,
    val days: List<Int> = listOf(1, 2, 3, 4, 5),
    val enabled: Boolean = true,
    val speak: Boolean = false,
    /** Deliver through quiet hours: the user explicitly wants this brief to interrupt. */
    val interrupt: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

/** The outcome of one firing, kept only for the status line on the settings screen. */
data class BriefingRun(
    val at: Long,
    val outcome: String,
    val detail: String = "",
) {
    companion object {
        const val DELIVERED = "delivered"
        const val FAILED = "failed"
        const val SKIPPED = "skipped"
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
        .getSharedPreferences("jude_briefings", Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<Briefing> {
        val raw = prefs.getString(KEY_BRIEFINGS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let(::fromJson)
            }.sortedWith(compareBy({ it.hour }, { it.minute }, { it.name }))
        } catch (e: Exception) {
            emptyList()
        }
    }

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
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        // The widget's briefing line is "Off" while paused and a time otherwise.
        JudeWidgetProvider.requestUpdate(appContext)
    }

    fun quietStartMinutes(): Int = prefs.getInt(KEY_QUIET_START, DEFAULT_QUIET_START)

    fun quietEndMinutes(): Int = prefs.getInt(KEY_QUIET_END, DEFAULT_QUIET_END)

    /** Equal bounds mean no quiet hours; the settings screen says so. */
    fun setQuietHours(startMinutes: Int, endMinutes: Int) {
        prefs.edit()
            .putInt(KEY_QUIET_START, startMinutes.coerceIn(0, 24 * 60 - 1))
            .putInt(KEY_QUIET_END, endMinutes.coerceIn(0, 24 * 60 - 1))
            .apply()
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
        val array = JSONArray()
        briefings.forEach { array.put(toJson(it)) }
        prefs.edit().putString(KEY_BRIEFINGS, array.toString()).apply()
        // The home-screen widget shows the next briefing time.
        JudeWidgetProvider.requestUpdate(appContext)
    }

    private fun readRuns(): Map<String, BriefingRun> {
        val raw = prefs.getString(KEY_RUNS, null) ?: return emptyMap()
        return try {
            val json = JSONObject(raw)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = json.optJSONObject(key) ?: continue
                    put(
                        key,
                        BriefingRun(
                            at = item.optLong("at", 0L),
                            outcome = item.optString("outcome"),
                            detail = item.optString("detail"),
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun writeRuns(runs: Map<String, BriefingRun>) {
        val json = JSONObject()
        for ((id, run) in runs) {
            json.put(
                id,
                JSONObject()
                    .put("at", run.at)
                    .put("outcome", run.outcome)
                    .put("detail", run.detail),
            )
        }
        prefs.edit().putString(KEY_RUNS, json.toString()).apply()
    }

    private fun toJson(briefing: Briefing): JSONObject = JSONObject()
        .put("id", briefing.id)
        .put("name", briefing.name)
        .put("prompt", briefing.prompt)
        .put("hour", briefing.hour)
        .put("minute", briefing.minute)
        .put("days", JSONArray(briefing.days))
        .put("enabled", briefing.enabled)
        .put("speak", briefing.speak)
        .put("interrupt", briefing.interrupt)
        .put("createdAt", briefing.createdAt)

    private fun fromJson(json: JSONObject): Briefing {
        val daysJson = json.optJSONArray("days")
        val days = buildList {
            if (daysJson != null) {
                for (i in 0 until daysJson.length()) {
                    val day = daysJson.optInt(i)
                    if (day in 1..7) add(day)
                }
            }
        }
        return Briefing(
            id = json.optLong("id"),
            name = json.optString("name"),
            prompt = json.optString("prompt"),
            hour = json.optInt("hour", 7).coerceIn(0, 23),
            minute = json.optInt("minute", 0).coerceIn(0, 59),
            days = days,
            enabled = json.optBoolean("enabled", true),
            speak = json.optBoolean("speak", false),
            interrupt = json.optBoolean("interrupt", false),
            createdAt = json.optLong("createdAt"),
        )
    }

    private companion object {
        const val KEY_BRIEFINGS = "briefings"
        const val KEY_RUNS = "runs"
        const val KEY_ENABLED = "enabled"
        const val KEY_QUIET_START = "quiet_start"
        const val KEY_QUIET_END = "quiet_end"
        const val DEFAULT_QUIET_START = 22 * 60
        const val DEFAULT_QUIET_END = 7 * 60
    }
}
