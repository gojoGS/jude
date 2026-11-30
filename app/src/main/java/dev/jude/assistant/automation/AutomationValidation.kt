package dev.jude.assistant.automation


import dev.jude.assistant.actions.PhoneAction
import dev.jude.contracts.AutomationLimits
import dev.jude.contracts.JudeJson
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/**
 * Validation and normalization for automations, shared by the editor and the agent tools so a tool
 * call and a hand-typed form go through the same rules. Pure Kotlin: the phone's [PhoneAction]
 * catalog is a plain enum, and JSON goes through the shared kotlinx serializers, so every branch
 * runs as a JVM test.
 */
object AutomationValidation {

    const val MAX_TITLE = AutomationLimits.TITLE_MAX
    const val MAX_NOTIFY_BODY = AutomationLimits.NOTIFY_BODY_MAX
    const val MAX_PROMPT = AutomationLimits.PROMPT_MAX
    const val MAX_TEXT_MATCH = AutomationLimits.TEXT_MATCH_MAX
    const val MAX_PACKAGE = AutomationLimits.PACKAGE_MAX
    const val MAX_SSID = AutomationLimits.SSID_MAX
    const val MAX_PHONE_ARGS = AutomationLimits.PHONE_ARGS_MAX
    const val MAX_LIST = AutomationLimits.LIST_LIMIT_MAX

    /** Optional payload of one inbound webhook firing; mirrored by AutomationLimits. */
    const val MAX_HOOK_TEXT = AutomationLimits.HOOK_TEXT_MAX

    /** Calendar lead time: 1 minute to one day, and the editor and the tool share this default. */
    const val MIN_LEAD_MINUTES = AutomationLimits.CALENDAR_LEAD_MIN
    const val MAX_LEAD_MINUTES = AutomationLimits.CALENDAR_LEAD_MAX
    const val DEFAULT_LEAD_MINUTES = AutomationLimits.CALENDAR_LEAD_DEFAULT

    /** Geofence radius in metres: tight enough to be a place, wide enough to survive a fix. */
    const val MIN_RADIUS_METERS = AutomationLimits.GEOFENCE_RADIUS_MIN
    const val MAX_RADIUS_METERS = AutomationLimits.GEOFENCE_RADIUS_MAX
    const val DEFAULT_RADIUS_METERS = AutomationLimits.GEOFENCE_RADIUS_DEFAULT

    /** Free-text place name on a geofence row; same shape as the other text filters. */
    const val MAX_GEOFENCE_LABEL = AutomationLimits.GEOFENCE_LABEL_MAX

    const val MIN_LATITUDE = AutomationLimits.GEOFENCE_LATITUDE_MIN
    const val MAX_LATITUDE = AutomationLimits.GEOFENCE_LATITUDE_MAX
    const val MIN_LONGITUDE = AutomationLimits.GEOFENCE_LONGITUDE_MIN
    const val MAX_LONGITUDE = AutomationLimits.GEOFENCE_LONGITUDE_MAX

    /**
     * Phone tools an automation may not invoke: tools that normally show an Allow / Cancel sheet or
     * need a person in front of the phone, and the automation tools themselves (which would let an
     * automation rewrite its own engine).
     */
    private val EXCLUDED_TOOLS = setOf(
        "request_confirmation",
        "call_contact",
        "set_dnd",
        "take_photo",
        "screenshot",
        // A quick reply sends a message and has no person to approve it in an automation.
        "reply_notification",
        // Calendar edits and deletes ask for an Allow / Cancel sheet, which needs a person.
        "update_event",
        "delete_event",
    )

    /** Trimmed title in 1..80 characters, otherwise null. */
    fun title(raw: String): String? =
        raw.trim().takeIf { it.isNotEmpty() && it.length <= MAX_TITLE }

    fun trigger(
        kind: String,
        at: String = "",
        repeat: String = "",
        hour: Int = -1,
        minute: Int = -1,
        days: List<Int> = emptyList(),
        packageName: String = "",
        text: String = "",
        plugged: Boolean? = null,
        percentAtMost: Int? = null,
        ssid: String = "",
        connected: Boolean? = null,
        leadMinutes: Int = 0,
        latitude: Double? = null,
        longitude: Double? = null,
        radiusMeters: Int? = null,
        enter: Boolean? = null,
        label: String = "",
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Result<AutomationTrigger> = when (kind.trim().lowercase(Locale.US)) {
        AutomationJson.KIND_TIME ->
            time(at, repeat, hour, minute, days, now, zone)
        AutomationJson.KIND_NOTIFICATION -> {
            val pkg = packageName.trim()
            when {
                pkg.isEmpty() -> failure("A notification trigger needs the app's package name, e.g. com.bank.app.")
                pkg.length > MAX_PACKAGE -> failure("A package name can be at most $MAX_PACKAGE characters.")
                text.trim().length > MAX_TEXT_MATCH ->
                    failure("The notification text filter can be at most $MAX_TEXT_MATCH characters.")
                else -> Result.success(
                    AutomationTrigger.NotificationMatch(packageName = pkg, text = text.trim()),
                )
            }
        }
        AutomationJson.KIND_POWER -> {
            val percent = percentAtMost ?: 0
            if (percent !in 0..100) {
                failure("A battery threshold must be between 1 and 100, or omitted.")
            } else {
                Result.success(
                    AutomationTrigger.Power(plugged = plugged ?: true, percentAtMost = percent),
                )
            }
        }
        AutomationJson.KIND_WIFI -> {
            val name = ssid.trim()
            when {
                name.isEmpty() -> failure("A Wi-Fi trigger needs the network name (SSID).")
                name.length > MAX_SSID -> failure("A Wi-Fi name can be at most $MAX_SSID characters.")
                else -> Result.success(
                    AutomationTrigger.Wifi(ssid = name, connected = connected ?: true),
                )
            }
        }
        AutomationJson.KIND_MANUAL -> Result.success(AutomationTrigger.Manual)
        // The id, the bearer token, and the enabled switch are the whole guard; no fields.
        AutomationJson.KIND_WEBHOOK -> Result.success(AutomationTrigger.Webhook)
        AutomationJson.KIND_CALENDAR -> {
            val clean = text.trim()
            when {
                leadMinutes !in MIN_LEAD_MINUTES..MAX_LEAD_MINUTES ->
                    failure(
                        "A calendar trigger needs a lead time from $MIN_LEAD_MINUTES to " +
                            "$MAX_LEAD_MINUTES minutes.",
                    )
                clean.length > MAX_TEXT_MATCH ->
                    failure("The calendar text filter can be at most $MAX_TEXT_MATCH characters.")
                else -> Result.success(
                    AutomationTrigger.CalendarEvent(leadMinutes = leadMinutes, text = clean),
                )
            }
        }
        AutomationJson.KIND_GEOFENCE -> geofence(latitude, longitude, radiusMeters, enter, label)
        else -> failure(
            "Trigger must be time, notification, power, wifi, calendar, geofence, webhook, or manual.",
        )
    }

    fun action(
        kind: String,
        title: String = "",
        body: String = "",
        prompt: String = "",
        phoneTool: String = "",
        phoneArgs: String = "",
    ): Result<AutomationAction> = when (kind.trim().lowercase(Locale.US)) {
        AutomationJson.ACTION_NOTIFY -> {
            val cleanTitle = title.trim()
            when {
                cleanTitle.isEmpty() -> failure("A notification action needs a title.")
                cleanTitle.length > MAX_TITLE -> failure("A notification title can be at most $MAX_TITLE characters.")
                body.trim().length > MAX_NOTIFY_BODY ->
                    failure("A notification body can be at most $MAX_NOTIFY_BODY characters.")
                else -> Result.success(
                    AutomationAction.Notify(title = cleanTitle, body = body.trim()),
                )
            }
        }
        AutomationJson.ACTION_PROMPT -> {
            val clean = prompt.trim()
            when {
                clean.isEmpty() -> failure("A prompt action needs the words to send to Jude.")
                clean.length > MAX_PROMPT -> failure("A prompt can be at most $MAX_PROMPT characters.")
                else -> Result.success(AutomationAction.Prompt(clean))
            }
        }
        AutomationJson.ACTION_PHONE -> {
            val tool = phoneTool(phoneTool)
                ?: return failure(
                    "Phone action must be a phone tool id from the catalog, and cannot be an automation tool.",
                )
            phoneArgs(phoneArgs).map { args ->
                AutomationAction.Phone(tool = tool, argsJson = args)
            }
        }
        else -> failure("Action must be notify, prompt, or phone.")
    }

    /** The catalog id in canonical form, or null when this tool may not run from an automation. */
    fun phoneTool(raw: String): String? {
        val id = raw.trim()
        if (id.isEmpty() || id in EXCLUDED_TOOLS) return null
        if (id.startsWith("automation_")) return null
        return PhoneAction.fromId(id)?.id
    }

    /**
     * One hook's optional payload, trimmed. Empty is allowed: a notify action can ignore it, and a
     * prompt action simply gets no extra turn context.
     */
    fun hookText(raw: String): Result<String> {
        val clean = raw.trim()
        return if (clean.length > MAX_HOOK_TEXT) {
            failure("Webhook text can be at most $MAX_HOOK_TEXT characters.")
        } else {
            Result.success(clean)
        }
    }

    /** A normalized JSON object string, or an empty string when there are no arguments. */
    fun phoneArgs(raw: String): Result<String> {
        val clean = raw.trim()
        if (clean.isEmpty()) return Result.success("")
        if (clean.length > MAX_PHONE_ARGS) {
            return failure("Phone action arguments can be at most $MAX_PHONE_ARGS characters.")
        }
        return try {
            // Arrays and scalars are rejected, which is what the bridge expects.
            val element = JudeJson.parseToJsonElement(clean) as? JsonObject
                ?: return failure("Phone action arguments must be a JSON object, e.g. {\"name\":\"Spotify\"}.")
            Result.success(element.toString())
        } catch (e: SerializationException) {
            failure("Phone action arguments must be a JSON object, e.g. {\"name\":\"Spotify\"}.")
        }
    }

    /**
     * Final check before a record is stored. A manually edited record gets the same rules as a
     * tool call, so a bad row cannot reach the engine and fail at 3am.
     */
    fun validate(automation: Automation, now: Long): Result<Automation> {
        if (title(automation.title) == null) {
            return failure("A title of 1 to $MAX_TITLE characters is required.")
        }
        when (val trigger = automation.trigger) {
            is AutomationTrigger.Time -> {
                if (trigger.repeat != AutomationRepeat.ONCE) {
                    if (trigger.hour !in 0..23 || trigger.minute !in 0..59) {
                        return failure("A time trigger needs an hour from 0 to 23 and a minute from 0 to 59.")
                    }
                    if (trigger.repeat == AutomationRepeat.WEEKLY &&
                        trigger.days.none { it in 1..7 }
                    ) {
                        return failure("A weekly trigger needs at least one day (1=Sunday … 7=Saturday).")
                    }
                }
            }
            is AutomationTrigger.NotificationMatch -> {
                if (trigger.packageName.isBlank()) return failure("A notification trigger needs a package name.")
            }
            is AutomationTrigger.Power -> {
                if (trigger.percentAtMost !in 0..100) {
                    return failure("A battery threshold must be between 1 and 100, or 0 for any level.")
                }
            }
            is AutomationTrigger.Wifi -> {
                if (trigger.ssid.isBlank()) return failure("A Wi-Fi trigger needs a network name.")
            }
            is AutomationTrigger.CalendarEvent -> {
                if (trigger.leadMinutes !in MIN_LEAD_MINUTES..MAX_LEAD_MINUTES) {
                    return failure(
                        "A calendar lead time must be from $MIN_LEAD_MINUTES to " +
                            "$MAX_LEAD_MINUTES minutes.",
                    )
                }
                if (trigger.text.trim().length > MAX_TEXT_MATCH) {
                    return failure("The calendar text filter can be at most $MAX_TEXT_MATCH characters.")
                }
            }
            is AutomationTrigger.Geofence -> {
                if (!validLatitude(trigger.latitude) || !validLongitude(trigger.longitude)) {
                    return failure(coordinateMessage())
                }
                if (trigger.radiusMeters !in MIN_RADIUS_METERS..MAX_RADIUS_METERS) {
                    return failure(radiusMessage())
                }
                if (trigger.label.trim().length > MAX_GEOFENCE_LABEL) {
                    return failure(
                        "The location label can be at most $MAX_GEOFENCE_LABEL characters.",
                    )
                }
            }
            AutomationTrigger.Manual -> Unit
            AutomationTrigger.Webhook -> Unit
        }
        when (val action = automation.action) {
            is AutomationAction.Notify -> {
                if (action.title.isBlank() || action.title.length > MAX_TITLE) {
                    return failure("A notification action needs a title of 1 to $MAX_TITLE characters.")
                }
            }
            is AutomationAction.Prompt -> {
                if (action.prompt.isBlank() || action.prompt.length > MAX_PROMPT) {
                    return failure("A prompt action needs 1 to $MAX_PROMPT characters.")
                }
            }
            is AutomationAction.Phone -> {
                if (phoneTool(action.tool) == null) {
                    return failure("The phone action is not in the catalog.")
                }
            }
        }
        return Result.success(automation)
    }

    private fun time(
        at: String,
        repeat: String,
        hour: Int,
        minute: Int,
        days: List<Int>,
        now: Long,
        zone: ZoneId,
    ): Result<AutomationTrigger> {
        val kind = normalizeRepeat(repeat, at.isNotBlank())
            ?: return failure("repeat must be once, daily, weekdays, or weekly.")
        return when (kind) {
            AutomationRepeat.ONCE -> {
                if (at.isBlank()) {
                    return failure("A one-time trigger needs at in RFC3339 with an offset.")
                }
                val parsed = runCatching {
                    OffsetDateTime.parse(at.trim()).toInstant().toEpochMilli()
                }.getOrNull()
                if (parsed == null) {
                    return failure("at must be RFC3339 with an offset, e.g. 2026-11-30T07:00:00+01:00.")
                }
                if (parsed <= now) return failure("A one-time trigger must be in the future.")
                val local = java.time.Instant.ofEpochMilli(parsed).atZone(zone)
                Result.success(
                    AutomationTrigger.Time(
                        repeat = AutomationRepeat.ONCE,
                        at = parsed,
                        hour = local.hour,
                        minute = local.minute,
                    ),
                )
            }
            AutomationRepeat.DAILY, AutomationRepeat.WEEKDAYS -> {
                if (hour !in 0..23 || minute !in 0..59) {
                    return failure("A time trigger needs an hour from 0 to 23 and a minute from 0 to 59.")
                }
                Result.success(
                    AutomationTrigger.Time(repeat = kind, hour = hour, minute = minute),
                )
            }
            AutomationRepeat.WEEKLY -> {
                if (hour !in 0..23 || minute !in 0..59) {
                    return failure("A time trigger needs an hour from 0 to 23 and a minute from 0 to 59.")
                }
                val valid = days.filter { it in 1..7 }.distinct().sorted()
                if (valid.isEmpty()) {
                    return failure("A weekly trigger needs at least one day (1=Sunday … 7=Saturday).")
                }
                Result.success(
                    AutomationTrigger.Time(
                        repeat = AutomationRepeat.WEEKLY,
                        hour = hour,
                        minute = minute,
                        days = valid,
                    ),
                )
            }
        }
    }

    private fun geofence(
        latitude: Double?,
        longitude: Double?,
        radiusMeters: Int?,
        enter: Boolean?,
        label: String,
    ): Result<AutomationTrigger> {
        val lat = latitude ?: Double.NaN
        val lon = longitude ?: Double.NaN
        val radius = radiusMeters ?: DEFAULT_RADIUS_METERS
        val clean = label.trim()
        return when {
            !validLatitude(lat) || !validLongitude(lon) -> failure(coordinateMessage())
            radius !in MIN_RADIUS_METERS..MAX_RADIUS_METERS -> failure(radiusMessage())
            clean.length > MAX_GEOFENCE_LABEL ->
                failure("The location label can be at most $MAX_GEOFENCE_LABEL characters.")
            else -> Result.success(
                AutomationTrigger.Geofence(
                    latitude = lat,
                    longitude = lon,
                    radiusMeters = radius,
                    enter = enter ?: true,
                    label = clean,
                ),
            )
        }
    }

    private fun validLatitude(value: Double): Boolean = value in MIN_LATITUDE..MAX_LATITUDE

    private fun validLongitude(value: Double): Boolean = value in MIN_LONGITUDE..MAX_LONGITUDE

    private fun coordinateMessage(): String =
        "A location trigger needs a latitude from $MIN_LATITUDE to $MAX_LATITUDE and a " +
            "longitude from $MIN_LONGITUDE to $MAX_LONGITUDE."

    private fun radiusMessage(): String =
        "A location radius must be from $MIN_RADIUS_METERS to $MAX_RADIUS_METERS meters."

    private fun normalizeRepeat(raw: String, hasAt: Boolean): AutomationRepeat? {
        val value = raw.trim().lowercase(Locale.US)
        if (value.isEmpty()) return if (hasAt) AutomationRepeat.ONCE else AutomationRepeat.DAILY
        return when (value) {
            "once", "one", "one-shot" -> AutomationRepeat.ONCE
            "daily", "day" -> AutomationRepeat.DAILY
            "weekdays", "weekday" -> AutomationRepeat.WEEKDAYS
            "weekly", "week" -> AutomationRepeat.WEEKLY
            else -> null
        }
    }

    private fun failure(message: String): Result<Nothing> =
        Result.failure(IllegalArgumentException(message))
}
