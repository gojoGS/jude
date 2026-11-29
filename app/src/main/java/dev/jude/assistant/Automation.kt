package dev.jude.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.util.Locale
import kotlin.random.Random

/** How a time trigger repeats. A one-shot keeps its instant in [AutomationTrigger.Time.at]. */
enum class AutomationRepeat { ONCE, DAILY, WEEKDAYS, WEEKLY }

/**
 * What starts an automation. Every trigger is a device event, because the engine runs on the phone:
 * a clock time, a notification, a power change, a Wi-Fi network, a calendar event, an inbound
 * webhook, or a manual/agent run.
 *
 * [AutomationTrigger] stays sealed so adding a kind is a compile-checked change; the engine asks
 * [AutomationMatch] rather than branching on a fixed list, so a new kind only adds one branch there.
 */
sealed interface AutomationTrigger {
    /** [days] are 2=Monday … 7=Saturday, 1=Sunday (Calendar constants, like reminders). */
    data class Time(
        val repeat: AutomationRepeat,
        val at: Long = 0L,
        val hour: Int = 0,
        val minute: Int = 0,
        val days: List<Int> = emptyList(),
    ) : AutomationTrigger

    /** [text] is optional and matches the title or body, ignoring case. */
    data class NotificationMatch(
        val packageName: String,
        val text: String = "",
    ) : AutomationTrigger

    /** [percentAtMost] is 0 when there is no battery threshold. */
    data class Power(
        val plugged: Boolean,
        val percentAtMost: Int = 0,
    ) : AutomationTrigger

    data class Wifi(
        val ssid: String,
        val connected: Boolean = true,
    ) : AutomationTrigger

    /**
     * Fires [leadMinutes] before the next timed calendar event whose title contains [text],
     * ignoring case. An empty [text] matches any timed event; all-day and canceled events never
     * match. [leadMinutes] is 1..1440 so an event cannot be watched more than a day ahead.
     */
    data class CalendarEvent(
        val leadMinutes: Int,
        val text: String = "",
    ) : AutomationTrigger

    /**
     * A circle on the map. Fires on the transition into it, or out of it when [enter] is false;
     * [radiusMeters] is 50..5000 and [label] is an optional place name for the row. The platform
     * proximity alert enforces the circle, so no location fix is read here.
     */
    data class Geofence(
        val latitude: Double,
        val longitude: Double,
        val radiusMeters: Int,
        val enter: Boolean = true,
        val label: String = "",
    ) : AutomationTrigger

    data object Manual : AutomationTrigger

    /**
     * Fires when a host script POSTs `/automations/hooks` with this automation's id. There is no
     * filter: the id, the endpoint's bearer token, and the enabled switch are the whole guard.
     */
    data object Webhook : AutomationTrigger
}

/** What a firing does. Exactly one action runs per firing. */
sealed interface AutomationAction {
    data class Notify(val title: String, val body: String = "") : AutomationAction

    /** A chat turn to the user's own backend; needs the laptop awake. */
    data class Prompt(val prompt: String) : AutomationAction

    /** One existing phone action, identified by its [PhoneAction.id] and its JSON arguments. */
    data class Phone(val tool: String, val argsJson: String = "") : AutomationAction
}

/**
 * One automation owned by the phone, so triggers keep working with the backend down.
 *
 * [lastRunAt] and [lastStatus] are the row's last-run line; [consecutiveFailures] counts prompt
 * failures only, and the engine pauses the automation after [AutomationPolicy.MAX_CONSECUTIVE_FAILURES].
 * Daily counters are kept separately by [AutomationStore] so this record stays a plain list entry.
 */
data class Automation(
    val id: Long,
    val title: String,
    val enabled: Boolean = true,
    val trigger: AutomationTrigger = AutomationTrigger.Manual,
    val action: AutomationAction = AutomationAction.Notify("", ""),
    val lastRunAt: Long = 0L,
    val lastStatus: String = "",
    val consecutiveFailures: Int = 0,
    val createdAt: Long = 0L,
)

/**
 * JSON for the `jude_automations` prefs file. Kept free of Android types so the round trip and the
 * old-format fixture run as JVM tests; the store only supplies SharedPreferences.
 *
 * Every field is read with a default: a file written by an older build, or by a later one with a
 * trigger this build does not know, still loads as an automation instead of failing the whole list.
 */
internal object AutomationJson {

    fun encode(automations: List<Automation>): String {
        val array = JSONArray()
        automations.forEach { array.put(toJson(it)) }
        return array.toString()
    }

    fun decode(raw: String): List<Automation> {
        val array = JSONArray(raw)
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let(::fromJson)
        }
    }

    private fun toJson(automation: Automation): JSONObject = JSONObject()
        .put("id", automation.id)
        .put("title", automation.title)
        .put("enabled", automation.enabled)
        .put("trigger", triggerJson(automation.trigger))
        .put("action", actionJson(automation.action))
        .put("lastRunAt", automation.lastRunAt)
        .put("lastStatus", automation.lastStatus)
        .put("consecutiveFailures", automation.consecutiveFailures)
        .put("createdAt", automation.createdAt)

    private fun triggerJson(trigger: AutomationTrigger): JSONObject = when (trigger) {
        is AutomationTrigger.Time -> JSONObject()
            .put("kind", KIND_TIME)
            .put("repeat", trigger.repeat.name.lowercase(Locale.US))
            .put("at", trigger.at)
            .put("hour", trigger.hour)
            .put("minute", trigger.minute)
            .put("days", JSONArray(trigger.days))
        is AutomationTrigger.NotificationMatch -> JSONObject()
            .put("kind", KIND_NOTIFICATION)
            .put("package", trigger.packageName)
            .put("text", trigger.text)
        is AutomationTrigger.Power -> JSONObject()
            .put("kind", KIND_POWER)
            .put("plugged", trigger.plugged)
            .put("percentAtMost", trigger.percentAtMost)
        is AutomationTrigger.Wifi -> JSONObject()
            .put("kind", KIND_WIFI)
            .put("ssid", trigger.ssid)
            .put("connected", trigger.connected)
        is AutomationTrigger.CalendarEvent -> JSONObject()
            .put("kind", KIND_CALENDAR)
            .put("leadMinutes", trigger.leadMinutes)
            .put("text", trigger.text)
        is AutomationTrigger.Geofence -> JSONObject()
            .put("kind", KIND_GEOFENCE)
            .put("latitude", trigger.latitude)
            .put("longitude", trigger.longitude)
            .put("radiusMeters", trigger.radiusMeters)
            .put("enter", trigger.enter)
            .put("label", trigger.label)
        AutomationTrigger.Manual -> JSONObject().put("kind", KIND_MANUAL)
        AutomationTrigger.Webhook -> JSONObject().put("kind", KIND_WEBHOOK)
    }

    private fun actionJson(action: AutomationAction): JSONObject = when (action) {
        is AutomationAction.Notify -> JSONObject()
            .put("kind", ACTION_NOTIFY)
            .put("title", action.title)
            .put("body", action.body)
        is AutomationAction.Prompt -> JSONObject()
            .put("kind", ACTION_PROMPT)
            .put("prompt", action.prompt)
        is AutomationAction.Phone -> JSONObject()
            .put("kind", ACTION_PHONE)
            .put("tool", action.tool)
            .put("args", action.argsJson)
    }

    private fun fromJson(json: JSONObject): Automation {
        val trigger = json.optJSONObject("trigger")?.let(::triggerFrom) ?: AutomationTrigger.Manual
        val action = json.optJSONObject("action")?.let(::actionFrom)
            ?: AutomationAction.Notify("", "")
        return Automation(
            id = json.optLong("id"),
            title = json.optString("title"),
            enabled = json.optBoolean("enabled", true),
            trigger = trigger,
            action = action,
            // Fields below were added after the first format; a partial entry keeps sane defaults.
            lastRunAt = json.optLong("lastRunAt", 0L),
            lastStatus = json.optString("lastStatus"),
            consecutiveFailures = json.optInt("consecutiveFailures", 0).coerceAtLeast(0),
            createdAt = json.optLong("createdAt", 0L),
        )
    }

    private fun triggerFrom(json: JSONObject): AutomationTrigger = when (json.optString("kind")) {
        KIND_TIME -> AutomationTrigger.Time(
            repeat = repeat(json.optString("repeat")),
            at = json.optLong("at", 0L),
            hour = json.optInt("hour", 0).coerceIn(0, 23),
            minute = json.optInt("minute", 0).coerceIn(0, 59),
            days = ints(json.optJSONArray("days")),
        )
        KIND_NOTIFICATION -> AutomationTrigger.NotificationMatch(
            packageName = json.optString("package"),
            text = json.optString("text"),
        )
        KIND_POWER -> AutomationTrigger.Power(
            plugged = json.optBoolean("plugged", true),
            percentAtMost = json.optInt("percentAtMost", 0).coerceIn(0, 100),
        )
        KIND_WIFI -> AutomationTrigger.Wifi(
            ssid = json.optString("ssid"),
            connected = json.optBoolean("connected", true),
        )
        KIND_CALENDAR -> AutomationTrigger.CalendarEvent(
            // A calendar row written before this kind existed cannot exist, but every field still
            // has a default so a hand-edited or truncated entry loads instead of failing the list.
            leadMinutes = json.optInt("leadMinutes", AutomationValidation.DEFAULT_LEAD_MINUTES)
                .coerceIn(AutomationValidation.MIN_LEAD_MINUTES, AutomationValidation.MAX_LEAD_MINUTES),
            text = json.optString("text"),
        )
        KIND_GEOFENCE -> geofenceFrom(json)
        KIND_WEBHOOK -> AutomationTrigger.Webhook
        else -> AutomationTrigger.Manual
    }

    /**
     * Every location field has a default, so a hand-edited or truncated row still loads as a
     * fence. The scalars use `get*` with a fallback because the pattern gate allows no new `opt*`
     * reads outside ToolPayloads.
     */
    private fun geofenceFrom(json: JSONObject): AutomationTrigger.Geofence =
        AutomationTrigger.Geofence(
            latitude = clamped(json.optDouble("latitude", 0.0), -90.0, 90.0),
            longitude = clamped(json.optDouble("longitude", 0.0), -180.0, 180.0),
            radiusMeters = runCatching { json.getInt("radiusMeters") }
                .getOrDefault(AutomationValidation.DEFAULT_RADIUS_METERS)
                .coerceIn(AutomationValidation.MIN_RADIUS_METERS, AutomationValidation.MAX_RADIUS_METERS),
            enter = runCatching { json.getBoolean("enter") }.getOrDefault(true),
            label = runCatching { json.getString("label") }.getOrDefault(""),
        )

    private fun actionFrom(json: JSONObject): AutomationAction = when (json.optString("kind")) {
        ACTION_PROMPT -> AutomationAction.Prompt(json.optString("prompt"))
        ACTION_PHONE -> AutomationAction.Phone(
            tool = json.optString("tool"),
            argsJson = json.optString("args"),
        )
        else -> AutomationAction.Notify(
            title = json.optString("title"),
            body = json.optString("body"),
        )
    }

    private fun repeat(raw: String): AutomationRepeat =
        runCatching { AutomationRepeat.valueOf(raw.trim().uppercase(Locale.US)) }
            .getOrDefault(AutomationRepeat.ONCE)

    /** A finite coordinate inside the degree range; a broken entry falls back to the equator. */
    private fun clamped(raw: Double, min: Double, max: Double): Double =
        if (raw.isNaN() || raw.isInfinite()) 0.0 else raw.coerceIn(min, max)

    private fun ints(array: JSONArray?): List<Int> {
        if (array == null) return emptyList()
        return (0 until array.length()).map { array.optInt(it) }.filter { it in 1..7 }
    }

    const val KIND_TIME = "time"
    const val KIND_NOTIFICATION = "notification"
    const val KIND_POWER = "power"
    const val KIND_WIFI = "wifi"
    const val KIND_CALENDAR = "calendar"
    const val KIND_GEOFENCE = "geofence"
    const val KIND_MANUAL = "manual"
    const val KIND_WEBHOOK = "webhook"

    const val ACTION_NOTIFY = "notify"
    const val ACTION_PROMPT = "prompt"
    const val ACTION_PHONE = "phone"
}

/**
 * Automations in SharedPreferences (file `jude_automations`), plus the two small pieces of state the
 * engine needs: today's run count per automation and the last Wi-Fi SSID it saw.
 */
class AutomationStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("jude_automations", Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<Automation> {
        val raw = prefs.getString(KEY_AUTOMATIONS, null) ?: return emptyList()
        return try {
            AutomationJson.decode(raw).sortedBy { it.title.lowercase(Locale.US) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun get(id: Long): Automation? = all().firstOrNull { it.id == id }

    /**
     * Appends one automation. False when the store already holds [AutomationValidation.MAX_LIST]:
     * the cap keeps a scripted tool caller from filling the prefs file, and the caller reports it.
     */
    @Synchronized
    fun add(automation: Automation): Boolean {
        val current = all()
        if (current.size >= AutomationValidation.MAX_LIST) return false
        save(current + automation)
        return true
    }

    @Synchronized
    fun update(automation: Automation) {
        save(all().map { if (it.id == automation.id) automation else it })
    }

    @Synchronized
    fun remove(id: Long) {
        save(all().filterNot { it.id == id })
        val runs = readRuns().toMutableMap()
        if (runs.remove(id.toString()) != null) writeRuns(runs)
    }

    /**
     * Field-level outcome update. A prompt turn finishes long after it started, so it must not
     * overwrite a title or trigger the user edited while the reply was on its way.
     */
    @Synchronized
    fun setOutcome(
        id: Long,
        status: String,
        at: Long = 0L,
        failures: Int? = null,
        enabled: Boolean? = null,
    ) {
        val current = get(id) ?: return
        update(
            current.copy(
                lastStatus = status,
                lastRunAt = if (at > 0L) at else current.lastRunAt,
                consecutiveFailures = failures ?: current.consecutiveFailures,
                enabled = enabled ?: current.enabled,
            ),
        )
    }

    fun nextId(): Long =
        System.currentTimeMillis() * 1000L + Random.nextInt(1000)

    // ------------------------------------------------------------ daily cap

    @Synchronized
    fun runsToday(id: Long, now: Long, zone: ZoneId): Int {
        val today = AutomationPolicy.dayKey(now, zone)
        val entry = readRuns()[id.toString()] ?: return 0
        return if (entry.day == today) entry.count else 0
    }

    @Synchronized
    fun recordRun(id: Long, now: Long, zone: ZoneId) {
        val today = AutomationPolicy.dayKey(now, zone)
        val runs = readRuns()
            .filterValues { it.day == today }
            .toMutableMap()
        val previous = runs[id.toString()]?.count ?: 0
        runs[id.toString()] = RunCount(today, previous + 1)
        writeRuns(runs)
    }

    // ------------------------------------------------------------- wi-fi

    /** Null when the phone has no usable SSID (no Wi-Fi, or location access is missing). */
    fun lastSsid(): String? = prefs.getString(KEY_LAST_SSID, null)?.takeIf { it.isNotBlank() }

    fun setLastSsid(ssid: String?) {
        prefs.edit().apply {
            if (ssid.isNullOrBlank()) remove(KEY_LAST_SSID) else putString(KEY_LAST_SSID, ssid)
        }.apply()
    }

    // ------------------------------------------------------------- storage

    private fun save(automations: List<Automation>) {
        prefs.edit().putString(KEY_AUTOMATIONS, AutomationJson.encode(automations)).apply()
    }

    private fun readRuns(): Map<String, RunCount> {
        val raw = prefs.getString(KEY_RUNS, null) ?: return emptyMap()
        return try {
            val json = JSONObject(raw)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = json.optJSONObject(key) ?: continue
                    put(key, RunCount(item.optString("day"), item.optInt("count", 0)))
                }
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun writeRuns(runs: Map<String, RunCount>) {
        val json = JSONObject()
        for ((id, run) in runs) {
            if (run.count <= 0) continue
            json.put(id, JSONObject().put("day", run.day).put("count", run.count))
        }
        prefs.edit().putString(KEY_RUNS, json.toString()).apply()
    }

    private data class RunCount(val day: String, val count: Int)

    private companion object {
        const val KEY_AUTOMATIONS = "automations"
        const val KEY_RUNS = "runs"
        const val KEY_LAST_SSID = "last_ssid"
    }
}
