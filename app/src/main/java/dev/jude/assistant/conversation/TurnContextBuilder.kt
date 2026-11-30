package dev.jude.assistant.conversation

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import dev.jude.assistant.actions.LocationReport
import dev.jude.assistant.calendar.CalendarEvents
import dev.jude.assistant.calendar.CalendarReader
import dev.jude.assistant.platform.CapabilityState
import dev.jude.contracts.ScreenLimits
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt
import org.json.JSONObject



/**
 * Builds the small context sent with every chat turn: the phone's clock, zone, locale, device
 * state, cached coarse location, and next calendar event.
 *
 * Permission-gated or unknown values are omitted, never sent as placeholders, so the backend can
 * tell "not granted" from "zero". The calendar and location providers are read only from their
 * cached values; no fresh fix and no new permission. The builder blocks on a provider query, so
 * [JudeBackend] runs it off the main thread.
 */
internal object TurnContextBuilder {

    /** A "next event" horizon wide enough to survive a quiet day without reading months of rows. */
    private const val NEXT_EVENT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

    private const val MAX_TITLE_CHARS = 200

    /** Mirrors contracts' ScreenLimits; ContractLinkTest pins the two together. */
    internal const val MAX_SCREEN_CHARS = ScreenLimits.MAX_TEXT_CHARS
    internal const val MAX_SCREEN_LABEL_CHARS = ScreenLimits.MAX_LABEL_CHARS
    internal const val MAX_SCREEN_PACKAGE_CHARS = ScreenLimits.MAX_PACKAGE_CHARS

    private val WHITESPACE = Regex("\\s+")

    /**
     * [screen] is present only on the turn the user asked Jude to read a screen. It is read from
     * memory here and never persisted, so the same call with no screen is byte-for-byte the old
     * context.
     */
    fun build(context: Context, screen: ScreenValues? = null): JSONObject {
        val now = System.currentTimeMillis()
        val battery = battery(context)
        val location = cachedLocation(context)
        return assemble(
            now = now,
            timeZoneId = TimeZone.getDefault()?.id,
            locale = Locale.getDefault().toLanguageTag(),
            batteryPercent = battery?.first,
            charging = battery?.second,
            screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive,
            network = network(context),
            latitude = location?.first,
            longitude = location?.second,
            nextEvent = nextEvent(context, now),
            screen = screen,
        )
    }

    /**
     * Pure mapping from already-read values to the wire object. Null means "not known or not
     * granted" and produces no key at all.
     */
    // The parameters are the environment the turn reports; a wrapper would only rename them.
    @Suppress("LongParameterList")
    fun assemble(
        now: Long,
        timeZoneId: String?,
        locale: String?,
        batteryPercent: Int?,
        charging: Boolean?,
        screenOn: Boolean?,
        network: String?,
        latitude: Double?,
        longitude: Double?,
        nextEvent: NextEventValues?,
        screen: ScreenValues? = null,
    ): JSONObject {
        val json = JSONObject().put("epochMillis", now)
        timeZoneId?.trim()?.takeIf { it.isNotEmpty() }?.let { json.put("timeZoneId", it) }
        locale?.trim()?.takeIf { it.isNotEmpty() }?.let { json.put("locale", it) }
        batteryPercent?.takeIf { it in 0..100 }?.let { json.put("batteryPercent", it) }
        charging?.let { json.put("charging", it) }
        screenOn?.let { json.put("screenOn", it) }
        network?.trim()?.takeIf { it.isNotEmpty() }?.let { json.put("network", it) }
        if (latitude != null && longitude != null && usableCoordinate(latitude, longitude)) {
            json.put("latitude", LocationReport.roundedCoordinate(latitude))
            json.put("longitude", LocationReport.roundedCoordinate(longitude))
        }
        nextEvent?.sanitized()?.let { event ->
            json.put(
                "nextEvent",
                JSONObject()
                    .put("title", event.title)
                    .put("startMillis", event.startMillis)
                    .put("endMillis", event.endMillis)
                    .put("allDay", event.allDay),
            )
        }
        screen?.sanitized()?.let { captured ->
            json.put(
                "screen",
                JSONObject()
                    .put("appLabel", captured.appLabel)
                    .put("packageName", captured.packageName)
                    .put("text", captured.text),
            )
        }
        return json
    }

    /**
     * One on-demand screen read. [text] is already collapsed and capped by capture; this only
     * trims and enforces the shared bounds again before it reaches the wire.
     */
    data class ScreenValues(
        val appLabel: String,
        val packageName: String,
        val text: String,
    ) {
        fun sanitized(): ScreenValues? {
            val pkg = packageName.replace(WHITESPACE, " ").trim()
                .take(MAX_SCREEN_PACKAGE_CHARS)
            if (pkg.isEmpty()) return null
            val label = appLabel.replace(WHITESPACE, " ").trim()
                .take(MAX_SCREEN_LABEL_CHARS)
                .ifEmpty { pkg.take(MAX_SCREEN_LABEL_CHARS) }
            val body = text.trim().take(MAX_SCREEN_CHARS)
            if (body.isEmpty()) return null
            return ScreenValues(label, pkg, body)
        }
    }

    /** One event reduced to what the turn needs; the title is already plain text. */
    data class NextEventValues(
        val title: String,
        val startMillis: Long,
        val endMillis: Long,
        val allDay: Boolean = false,
    ) {
        fun sanitized(): NextEventValues? {
            val clean = title.replace(WHITESPACE, " ").trim().take(MAX_TITLE_CHARS)
            if (clean.isEmpty() || endMillis <= startMillis) return null
            return copy(title = clean)
        }
    }

    private fun battery(context: Context): Pair<Int?, Boolean?>? {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val percent = if (level >= 0 && scale > 0) (level * 100f / scale).roundToInt() else null
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return (percent?.takeIf { it in 0..100 }) to charging
    }

    private fun network(context: Context): String? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return "offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
    }

    /** The freshest last-known fix; a missing grant or no cached fix omits both coordinates. */
    private fun cachedLocation(context: Context): Pair<Double, Double>? {
        if (!CapabilityState.locationGranted(context)) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val candidates = try {
            manager.getProviders(true).mapNotNull { provider ->
                try {
                    manager.getLastKnownLocation(provider)
                } catch (_: SecurityException) {
                    null
                } catch (_: Exception) {
                    null
                }?.takeIf { it.time > 0L }?.let { location ->
                    LocationReport.Candidate(
                        latitude = location.latitude,
                        longitude = location.longitude,
                        accuracyMetres = if (location.hasAccuracy()) location.accuracy else 0f,
                        timeMs = location.time,
                        provider = location.provider?.takeIf { it.isNotBlank() } ?: provider,
                    )
                }
            }
        } catch (_: SecurityException) {
            return null
        } catch (_: Exception) {
            return null
        }
        val fix = LocationReport.chooseLastKnown(candidates, highAccuracy = false) ?: return null
        if (!usableCoordinate(fix.latitude, fix.longitude)) return null
        return fix.latitude to fix.longitude
    }

    private fun usableCoordinate(latitude: Double, longitude: Double): Boolean =
        latitude in -90.0..90.0 && longitude in -180.0..180.0

    /** The first instance that has not ended, from the cached provider query. */
    private fun nextEvent(context: Context, now: Long): NextEventValues? {
        if (!CapabilityState.calendarGranted(context)) return null
        val rows = try {
            CalendarReader.events(context, now, now + NEXT_EVENT_WINDOW_MS)
        } catch (_: SecurityException) {
            return null
        } catch (_: Exception) {
            return null
        }
        val selection = CalendarEvents.select(
            rows = rows,
            query = null,
            includeDeclined = false,
            limit = CalendarEvents.MAX_LIMIT,
        )
        val event = selection.events.firstOrNull { it.end > now } ?: return null
        return NextEventValues(
            title = event.title,
            startMillis = event.begin,
            endMillis = event.end,
            allDay = event.allDay,
        ).sanitized()
    }
}
