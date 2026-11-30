package dev.jude.assistant.automation

import android.content.Context
import androidx.core.content.edit
import dev.jude.assistant.data.LocalJson
import java.time.ZoneId
import java.util.Locale
import kotlin.random.Random
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** How a time trigger repeats. A one-shot keeps its instant in [AutomationTrigger.Time.at]. */
@Serializable(with = AutomationRepeatSerializer::class)
enum class AutomationRepeat { ONCE, DAILY, WEEKDAYS, WEEKLY }

/** Stores the repeat as the lowercase id the file has always used; an unknown id loads as [ONCE]. */
internal object AutomationRepeatSerializer : KSerializer<AutomationRepeat> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("dev.jude.assistant.automation.AutomationRepeat", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: AutomationRepeat) {
        encoder.encodeString(value.name.lowercase(Locale.US))
    }

    override fun deserialize(decoder: Decoder): AutomationRepeat {
        val raw = decoder.decodeString().trim()
        return AutomationRepeat.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            ?: AutomationRepeat.ONCE
    }
}

/**
 * What starts an automation. Every trigger is a device event, because the engine runs on the phone:
 * a clock time, a notification, a power change, a Wi-Fi network, a calendar event, an inbound
 * webhook, or a manual/agent run.
 *
 * [AutomationTrigger] stays sealed so adding a kind is a compile-checked change; the engine asks
 * [AutomationMatch] rather than branching on a fixed list, so a new kind only adds one branch there.
 */
@Serializable(with = AutomationTriggerSerializer::class)
sealed interface AutomationTrigger {
    /** [days] are 2=Monday … 7=Saturday, 1=Sunday (Calendar constants, like reminders). */
    @Serializable
    data class Time(
        val repeat: AutomationRepeat = AutomationRepeat.ONCE,
        val at: Long = 0L,
        val hour: Int = 0,
        val minute: Int = 0,
        val days: List<Int> = emptyList(),
    ) : AutomationTrigger

    /** [text] is optional and matches the title or body, ignoring case. */
    @Serializable
    data class NotificationMatch(
        val packageName: String = "",
        val text: String = "",
    ) : AutomationTrigger

    /** [percentAtMost] is 0 when there is no battery threshold. */
    @Serializable
    data class Power(
        val plugged: Boolean = true,
        val percentAtMost: Int = 0,
    ) : AutomationTrigger

    @Serializable
    data class Wifi(
        val ssid: String = "",
        val connected: Boolean = true,
    ) : AutomationTrigger

    /**
     * Fires [leadMinutes] before the next timed calendar event whose title contains [text],
     * ignoring case. An empty [text] matches any timed event; all-day and canceled events never
     * match. [leadMinutes] is 1..1440 so an event cannot be watched more than a day ahead.
     */
    @Serializable
    data class CalendarEvent(
        val leadMinutes: Int = AutomationValidation.DEFAULT_LEAD_MINUTES,
        val text: String = "",
    ) : AutomationTrigger

    /**
     * A circle on the map. Fires on the transition into it, or out of it when [enter] is false;
     * [radiusMeters] is 50..5000 and [label] is an optional place name for the row. The platform
     * proximity alert enforces the circle, so no location fix is read here.
     */
    @Serializable
    data class Geofence(
        val latitude: Double = 0.0,
        val longitude: Double = 0.0,
        val radiusMeters: Int = AutomationValidation.DEFAULT_RADIUS_METERS,
        val enter: Boolean = true,
        val label: String = "",
    ) : AutomationTrigger

    @Serializable
    data object Manual : AutomationTrigger

    /**
     * Fires when a host script POSTs `/automations/hooks` with this automation's id. There is no
     * filter: the id, the endpoint's bearer token, and the enabled switch are the whole guard.
     */
    @Serializable
    data object Webhook : AutomationTrigger
}

/** What a firing does. Exactly one action runs per firing. */
@Serializable(with = AutomationActionSerializer::class)
sealed interface AutomationAction {
    @Serializable
    data class Notify(val title: String = "", val body: String = "") : AutomationAction

    /** A chat turn to the user's own backend; needs the laptop awake. */
    @Serializable
    data class Prompt(val prompt: String = "") : AutomationAction

    /** One existing phone action, identified by its [PhoneAction.id] and its JSON arguments. */
    @Serializable
    data class Phone(val tool: String = "", val argsJson: String = "") : AutomationAction
}

/**
 * One automation owned by the phone, so triggers keep working with the backend down.
 *
 * [lastRunAt] and [lastStatus] are the row's last-run line; [consecutiveFailures] counts prompt
 * failures only, and the engine pauses the automation after [AutomationPolicy.MAX_CONSECUTIVE_FAILURES].
 * Daily counters are kept separately by [AutomationStore] so this record stays a plain list entry.
 */
@Serializable
data class Automation(
    val id: Long = 0L,
    val title: String = "",
    val enabled: Boolean = true,
    val trigger: AutomationTrigger = AutomationTrigger.Manual,
    val action: AutomationAction = AutomationAction.Notify(),
    val lastRunAt: Long = 0L,
    val lastStatus: String = "",
    val consecutiveFailures: Int = 0,
    val createdAt: Long = 0L,
)

/**
 * JSON for the `jude_automations` prefs file. Kept free of Android types so the round trip and the
 * old-format fixture run as JVM tests; the store only supplies SharedPreferences.
 *
 * Every field has a default: a file written by an older build, or by a later one with a trigger
 * this build does not know, still loads as an automation instead of failing the whole list. The
 * unknown-kind fallback lives in [AutomationTriggerSerializer], not in the generated code, because
 * a sealed hierarchy alone would throw.
 */
internal object AutomationJson {

    const val PREFS = "jude_automations"

    /** Bump when the stored row changes shape; the store stamps it once. */
    const val SCHEMA_VERSION = 1

    fun encode(automations: List<Automation>): String =
        LocalJson.encodeEach(Automation.serializer(), automations)

    fun decode(raw: String?): List<Automation> =
        LocalJson.decodeEach(raw, Automation.serializer())
            .map { it.copy(consecutiveFailures = it.consecutiveFailures.coerceAtLeast(0)) }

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
 * Writes each trigger with its `kind` and reads it back through the variant's generated serializer.
 * A kind this build does not know becomes [AutomationTrigger.Manual], the same fallback the old
 * hand-written parser had.
 */
internal object AutomationTriggerSerializer : KSerializer<AutomationTrigger> {

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("dev.jude.assistant.automation.AutomationTrigger")

    override fun serialize(encoder: Encoder, value: AutomationTrigger) {
        val json = (encoder as? JsonEncoder)?.json
            ?: throw SerializationException("Automation triggers are stored as JSON.")
        val (kind, element) = when (value) {
            is AutomationTrigger.Time ->
                AutomationJson.KIND_TIME to json.encodeToJsonElement(AutomationTrigger.Time.serializer(), value)
            is AutomationTrigger.NotificationMatch ->
                AutomationJson.KIND_NOTIFICATION to
                    json.encodeToJsonElement(AutomationTrigger.NotificationMatch.serializer(), value)
            is AutomationTrigger.Power ->
                AutomationJson.KIND_POWER to json.encodeToJsonElement(AutomationTrigger.Power.serializer(), value)
            is AutomationTrigger.Wifi ->
                AutomationJson.KIND_WIFI to json.encodeToJsonElement(AutomationTrigger.Wifi.serializer(), value)
            is AutomationTrigger.CalendarEvent ->
                AutomationJson.KIND_CALENDAR to
                    json.encodeToJsonElement(AutomationTrigger.CalendarEvent.serializer(), value)
            is AutomationTrigger.Geofence ->
                AutomationJson.KIND_GEOFENCE to
                    json.encodeToJsonElement(AutomationTrigger.Geofence.serializer(), value)
            is AutomationTrigger.Manual ->
                AutomationJson.KIND_MANUAL to json.encodeToJsonElement(AutomationTrigger.Manual.serializer(), value)
            is AutomationTrigger.Webhook ->
                AutomationJson.KIND_WEBHOOK to json.encodeToJsonElement(AutomationTrigger.Webhook.serializer(), value)
        }
        encoder.encodeJsonElement(
            JsonObject(element.jsonObject + ("kind" to JsonPrimitive(kind))),
        )
    }

    override fun deserialize(decoder: Decoder): AutomationTrigger {
        val json = (decoder as? JsonDecoder)?.json
            ?: throw SerializationException("Automation triggers are stored as JSON.")
        val element = decoder.decodeJsonElement().jsonObject
        return when (element["kind"]?.jsonPrimitive?.contentOrNull) {
            AutomationJson.KIND_TIME ->
                json.decodeFromJsonElement(AutomationTrigger.Time.serializer(), element).sanitized()
            AutomationJson.KIND_NOTIFICATION ->
                json.decodeFromJsonElement(AutomationTrigger.NotificationMatch.serializer(), element)
            AutomationJson.KIND_POWER ->
                json.decodeFromJsonElement(AutomationTrigger.Power.serializer(), element).sanitized()
            AutomationJson.KIND_WIFI ->
                json.decodeFromJsonElement(AutomationTrigger.Wifi.serializer(), element)
            AutomationJson.KIND_CALENDAR ->
                json.decodeFromJsonElement(AutomationTrigger.CalendarEvent.serializer(), element).sanitized()
            AutomationJson.KIND_GEOFENCE ->
                json.decodeFromJsonElement(AutomationTrigger.Geofence.serializer(), element).sanitized()
            AutomationJson.KIND_WEBHOOK -> AutomationTrigger.Webhook
            else -> AutomationTrigger.Manual
        }
    }

    private fun AutomationTrigger.Time.sanitized(): AutomationTrigger.Time = copy(
        hour = hour.coerceIn(0, 23),
        minute = minute.coerceIn(0, 59),
        days = days.filter { it in 1..7 },
    )

    private fun AutomationTrigger.Power.sanitized(): AutomationTrigger.Power =
        copy(percentAtMost = percentAtMost.coerceIn(0, 100))

    private fun AutomationTrigger.CalendarEvent.sanitized(): AutomationTrigger.CalendarEvent = copy(
        leadMinutes = leadMinutes.coerceIn(
            AutomationValidation.MIN_LEAD_MINUTES,
            AutomationValidation.MAX_LEAD_MINUTES,
        ),
    )

    private fun AutomationTrigger.Geofence.sanitized(): AutomationTrigger.Geofence = copy(
        latitude = clamped(latitude, -90.0, 90.0),
        longitude = clamped(longitude, -180.0, 180.0),
        radiusMeters = radiusMeters.coerceIn(
            AutomationValidation.MIN_RADIUS_METERS,
            AutomationValidation.MAX_RADIUS_METERS,
        ),
    )

    /** A finite coordinate inside the degree range; a broken entry falls back to the equator. */
    private fun clamped(raw: Double, min: Double, max: Double): Double =
        if (raw.isNaN() || raw.isInfinite()) 0.0 else raw.coerceIn(min, max)
}

/** Writes an action with its `kind`; an unknown kind still loads as a notification. */
internal object AutomationActionSerializer : KSerializer<AutomationAction> {

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("dev.jude.assistant.automation.AutomationAction")

    override fun serialize(encoder: Encoder, value: AutomationAction) {
        val json = (encoder as? JsonEncoder)?.json
            ?: throw SerializationException("Automation actions are stored as JSON.")
        val (kind, element) = when (value) {
            is AutomationAction.Notify ->
                AutomationJson.ACTION_NOTIFY to json.encodeToJsonElement(AutomationAction.Notify.serializer(), value)
            is AutomationAction.Prompt ->
                AutomationJson.ACTION_PROMPT to json.encodeToJsonElement(AutomationAction.Prompt.serializer(), value)
            is AutomationAction.Phone ->
                AutomationJson.ACTION_PHONE to json.encodeToJsonElement(AutomationAction.Phone.serializer(), value)
        }
        encoder.encodeJsonElement(
            JsonObject(element.jsonObject + ("kind" to JsonPrimitive(kind))),
        )
    }

    override fun deserialize(decoder: Decoder): AutomationAction {
        val json = (decoder as? JsonDecoder)?.json
            ?: throw SerializationException("Automation actions are stored as JSON.")
        val element = decoder.decodeJsonElement().jsonObject
        return when (element["kind"]?.jsonPrimitive?.contentOrNull) {
            AutomationJson.ACTION_PROMPT ->
                json.decodeFromJsonElement(AutomationAction.Prompt.serializer(), element)
            AutomationJson.ACTION_PHONE ->
                json.decodeFromJsonElement(AutomationAction.Phone.serializer(), element)
            else -> json.decodeFromJsonElement(AutomationAction.Notify.serializer(), element)
        }
    }
}

/**
 * Automations in SharedPreferences (file `jude_automations`), plus the two small pieces of state the
 * engine needs: today's run count per automation and the last Wi-Fi SSID it saw.
 */
class AutomationStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(AutomationJson.PREFS, Context.MODE_PRIVATE)
        .also { LocalJson.ensureVersion(it, AutomationJson.PREFS, AutomationJson.SCHEMA_VERSION) }

    @Synchronized
    fun all(): List<Automation> =
        AutomationJson.decode(prefs.getString(KEY_AUTOMATIONS, null))
            .sortedBy { it.title.lowercase(Locale.US) }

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
        prefs.edit {
            if (ssid.isNullOrBlank()) remove(KEY_LAST_SSID) else putString(KEY_LAST_SSID, ssid)
        }
    }

    // ------------------------------------------------------------- storage

    private fun save(automations: List<Automation>) {
        prefs.edit { putString(KEY_AUTOMATIONS, AutomationJson.encode(automations)) }
    }

    private fun readRuns(): Map<String, RunCount> {
        val raw = prefs.getString(KEY_RUNS, null) ?: return emptyMap()
        return LocalJson.decode(raw, RUNS_SERIALIZER, emptyMap())
    }

    private fun writeRuns(runs: Map<String, RunCount>) {
        val kept = runs.filterValues { it.count > 0 }
        prefs.edit { putString(KEY_RUNS, LocalJson.encode(RUNS_SERIALIZER, kept)) }
    }

    @Serializable
    private data class RunCount(val day: String = "", val count: Int = 0)

    private companion object {
        const val KEY_AUTOMATIONS = "automations"
        const val KEY_RUNS = "runs"
        const val KEY_LAST_SSID = "last_ssid"

        val RUNS_SERIALIZER = MapSerializer(String.serializer(), RunCount.serializer())
    }
}
