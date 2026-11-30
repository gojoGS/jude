package dev.jude.server

import dev.jude.contracts.JudeJson
import dev.jude.contracts.ToolOutcome
import dev.jude.contracts.WeatherTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Locale
import kotlin.math.roundToInt

/** A plain failure the model can repeat; never carries a stack trace. */
class WeatherUnavailable(message: String) : Exception(message)

internal data class Place(val name: String, val latitude: Double, val longitude: Double)

internal data class RainHour(val time: String, val chancePercent: Int)

internal data class WeatherDay(
    val date: String,
    val minC: Double?,
    val maxC: Double?,
    val precipitationMm: Double?,
    val code: Int?,
)

internal data class WeatherNow(
    val time: String?,
    val temperatureC: Double?,
    val feelsLikeC: Double?,
    val humidityPercent: Int?,
    val windKph: Double?,
    val precipitationMm: Double?,
    val code: Int?,
)

internal data class Forecast(val current: WeatherNow, val rain: List<RainHour>, val days: List<WeatherDay>)

/**
 * Open-Meteo lookups: geocoding a named city, then one forecast request for current conditions,
 * today's rain chance, and the default three-day outlook. No API key.
 *
 * The last successfully resolved place is kept in one volatile slot. This backend serves a single
 * user, so the most recent city or coordinate lookup is the right default when a follow-up turn
 * omits location; an explicit city or coordinate pair always overrides it.
 */
class WeatherService(
    private val fetch: suspend (String) -> String = ::fetchWeatherUrl,
) {
    /** Bounded by construction: only the latest place is kept, and writes are atomic. */
    @Volatile
    private var lastPlace: Place? = null

    suspend fun call(name: String, args: JsonObject): ToolOutcome = when (name) {
        "weather" -> weather(args)
        else -> ToolOutcome(false, "unknown weather tool: $name")
    }

    // Each validation or upstream failure returns its own message; the happy path is the last return.
    @Suppress("ReturnCount")
    private suspend fun weather(args: JsonObject): ToolOutcome {
        val days = when (val raw = args["days"]) {
            null, is JsonNull -> WeatherTools.DEFAULT_DAYS
            is JsonPrimitive -> raw.intOrNull
                ?: return ToolOutcome(false, "days must be a whole number from ${WeatherTools.MIN_DAYS} to ${WeatherTools.MAX_DAYS}")
            else -> return ToolOutcome(false, "days must be a whole number from ${WeatherTools.MIN_DAYS} to ${WeatherTools.MAX_DAYS}")
        }
        if (days !in WeatherTools.MIN_DAYS..WeatherTools.MAX_DAYS) {
            return ToolOutcome(false, "days must be between ${WeatherTools.MIN_DAYS} and ${WeatherTools.MAX_DAYS}")
        }

        val city = text(args, "city").trim()
        if (city.length > WeatherTools.MAX_CITY_LENGTH) {
            return ToolOutcome(false, "city must be at most ${WeatherTools.MAX_CITY_LENGTH} characters")
        }
        val latitude = number(args, "latitude")
        val longitude = number(args, "longitude")

        var reused = false
        val place = when {
            city.isNotEmpty() -> try {
                geocode(city)
            } catch (unavailable: WeatherUnavailable) {
                return ToolOutcome(false, unavailable.message ?: "I couldn't find that place.")
            }
            latitude != null && longitude != null -> {
                if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
                    return ToolOutcome(false, "latitude must be between -90 and 90 and longitude between -180 and 180")
                }
                Place(CURRENT_LOCATION, latitude, longitude)
            }
            else -> {
                val remembered = lastPlace
                    ?: return ToolOutcome(
                        false,
                        "give a city name, or both latitude and longitude from the current location",
                    )
                reused = true
                remembered
            }
        }
        lastPlace = place

        val forecast = try {
            val body = request(forecastUrl(place, days))
            parseForecast(body, days)
                ?: throw WeatherUnavailable("The weather service returned an unreadable answer.")
        } catch (unavailable: WeatherUnavailable) {
            return ToolOutcome(false, unavailable.message ?: "I couldn't get the weather right now.")
        }

        return ToolOutcome(
            ok = true,
            message = describe(place, forecast, reused),
            data = reportData(place, forecast),
        )
    }

    private suspend fun geocode(city: String): Place {
        val body = request(
            "$GEOCODING_URL?name=${encode(city)}&count=1&language=en&format=json",
        )
        return parseGeocoding(body, city)
            ?: throw WeatherUnavailable("I couldn't find a place called \"$city\". Try a nearby larger town.")
    }

    /** One retry, short timeouts in the default transport, and a plain sentence on failure. */
    private suspend fun request(url: String): String {
        repeat(2) {
            try {
                return fetch(url)
            } catch (_: Exception) {
                // Retry once; the next failure becomes the plain sentence below.
            }
        }
        throw WeatherUnavailable("I couldn't reach the weather service. Please try again in a moment.")
    }

    private fun forecastUrl(place: Place, days: Int): String {
        val latitude = String.format(Locale.ROOT, "%.4f", place.latitude)
        val longitude = String.format(Locale.ROOT, "%.4f", place.longitude)
        return "$FORECAST_URL?latitude=$latitude&longitude=$longitude" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m" +
            "&hourly=precipitation_probability" +
            "&daily=weather_code,temperature_2m_min,temperature_2m_max,precipitation_sum" +
            "&forecast_days=$days&timezone=auto"
    }

    private fun describe(place: Place, forecast: Forecast, reused: Boolean): String {
        val current = forecast.current
        val today = forecast.days.firstOrNull()
        val peak = forecast.rain.maxByOrNull { it.chancePercent }
        val opening = listOfNotNull(
            current.temperatureC?.let { "${round(it)}°C now" },
            wmoDescription(current.code),
        ).joinToString(", ")
        val lead = when {
            !reused -> "In ${place.name}"
            place.name == CURRENT_LOCATION -> "Using your last location"
            else -> "Using your last location, ${place.name}"
        }
        val parts = mutableListOf("$lead: $opening")
        if (today?.minC != null && today.maxC != null) {
            parts += "today ${round(today.minC)}–${round(today.maxC)}°C"
        }
        if (peak != null && peak.chancePercent > 0) {
            parts += "rain most likely around ${peak.time} (${peak.chancePercent}%)"
        }
        return parts.joinToString("; ") + "."
    }

    private fun reportData(place: Place, forecast: Forecast): JsonObject = buildJsonObject {
        put("place", place.name)
        put("latitude", place.latitude)
        put("longitude", place.longitude)
        putJsonObject("current") {
            put("time", forecast.current.time)
            put("temperatureC", forecast.current.temperatureC)
            put("feelsLikeC", forecast.current.feelsLikeC)
            put("humidityPercent", forecast.current.humidityPercent)
            put("windKph", forecast.current.windKph)
            put("precipitationMm", forecast.current.precipitationMm)
            put("conditions", wmoDescription(forecast.current.code))
        }
        put("rainChanceToday", buildJsonArray {
            for (hour in forecast.rain) {
                add(
                    buildJsonObject {
                        put("time", hour.time)
                        put("percent", hour.chancePercent)
                    },
                )
            }
        })
        put("daily", buildJsonArray {
            for (day in forecast.days) {
                add(
                    buildJsonObject {
                        put("date", day.date)
                        put("minC", day.minC)
                        put("maxC", day.maxC)
                        put("precipitationMm", day.precipitationMm)
                        put("conditions", wmoDescription(day.code))
                    },
                )
            }
        })
    }

    private fun text(args: JsonObject, name: String): String =
        (args[name] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun number(args: JsonObject, name: String): Double? =
        (args[name] as? JsonPrimitive)?.doubleOrNull

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    private fun round(value: Double): Int = value.roundToInt()

    private companion object {
        const val GEOCODING_URL = "https://geocoding-api.open-meteo.com/v1/search"
        const val FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
        const val CURRENT_LOCATION = "your current location"
    }
}

/** Plain English for every WMO weather code group Open-Meteo can return. */
private val WMO_DESCRIPTIONS: Map<Int, String> = mapOf(
    0 to "clear sky",
    1 to "mainly clear",
    2 to "partly cloudy",
    3 to "overcast",
    45 to "fog",
    48 to "fog",
    51 to "drizzle",
    53 to "drizzle",
    55 to "drizzle",
    56 to "freezing drizzle",
    57 to "freezing drizzle",
    61 to "light rain",
    63 to "rain",
    65 to "heavy rain",
    66 to "freezing rain",
    67 to "freezing rain",
    71 to "light snow",
    73 to "snow",
    75 to "heavy snow",
    77 to "snow grains",
    80 to "rain showers",
    81 to "rain showers",
    82 to "heavy rain showers",
    85 to "snow showers",
    86 to "snow showers",
    95 to "thunderstorm",
    96 to "thunderstorm with hail",
    99 to "thunderstorm with hail",
)

internal fun wmoDescription(code: Int?): String =
    if (code == null) "unknown conditions" else WMO_DESCRIPTIONS[code] ?: "changeable weather"

internal fun parseGeocoding(json: String, fallbackName: String): Place? {
    val root = decodeObject(json) ?: return null
    val result = (root["results"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
    val latitude = result.decimal("latitude") ?: return null
    val longitude = result.decimal("longitude") ?: return null
    val name = result.text("name") ?: fallbackName
    val parts = buildList {
        add(name)
        val admin = result.text("admin1")
        if (!admin.isNullOrBlank() && !admin.equals(name, ignoreCase = true)) add(admin)
        result.text("country")?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    return Place(parts.joinToString(", "), latitude, longitude)
}

internal fun parseForecast(json: String, days: Int): Forecast? {
    val root = decodeObject(json) ?: return null
    val current = root["current"] as? JsonObject
    val now = WeatherNow(
        time = current?.text("time"),
        temperatureC = current?.decimal("temperature_2m"),
        feelsLikeC = current?.decimal("apparent_temperature"),
        humidityPercent = current?.whole("relative_humidity_2m"),
        windKph = current?.decimal("wind_speed_10m"),
        precipitationMm = current?.decimal("precipitation"),
        code = current?.whole("weather_code"),
    )

    val hourly = root["hourly"] as? JsonObject
    val times = hourly?.texts("time").orEmpty().filterNotNull()
    val chances = hourly?.numbers("precipitation_probability").orEmpty()
    val rain = times.zip(chances)
        .take(24)
        .mapNotNull { (time, chance) ->
            chance?.let { RainHour(time.substringAfter('T', time).take(5), it) }
        }

    val daily = root["daily"] as? JsonObject
    val dates = daily?.texts("time").orEmpty().filterNotNull()
    val mins = daily?.decimals("temperature_2m_min").orEmpty()
    val maxes = daily?.decimals("temperature_2m_max").orEmpty()
    val sums = daily?.decimals("precipitation_sum").orEmpty()
    val codes = daily?.numbers("weather_code").orEmpty()
    val forecastDays = dates.take(days).mapIndexed { index, date ->
        WeatherDay(
            date = date,
            minC = mins.getOrNull(index),
            maxC = maxes.getOrNull(index),
            precipitationMm = sums.getOrNull(index),
            code = codes.getOrNull(index),
        )
    }

    if (now.temperatureC == null && forecastDays.isEmpty()) return null
    return Forecast(now, rain, forecastDays)
}

private fun decodeObject(json: String): JsonObject? =
    runCatching { JudeJson.decodeFromString<JsonObject>(json) }.getOrNull()

private fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.decimal(name: String): Double? =
    (this[name] as? JsonPrimitive)?.doubleOrNull

private fun JsonObject.whole(name: String): Int? =
    (this[name] as? JsonPrimitive)?.intOrNull

private fun JsonObject.texts(name: String): List<String?> =
    (this[name] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

private fun JsonObject.decimals(name: String): List<Double?> =
    (this[name] as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull }.orEmpty()

private fun JsonObject.numbers(name: String): List<Int?> =
    (this[name] as? JsonArray)?.map { (it as? JsonPrimitive)?.intOrNull }.orEmpty()

private val httpClient: HttpClient =
    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

private suspend fun fetchWeatherUrl(url: String): String = withContext(Dispatchers.IO) {
    val request = HttpRequest.newBuilder(URI.create(url))
        .timeout(Duration.ofSeconds(8))
        .header("accept", "application/json")
        .GET()
        .build()
    val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    if (response.statusCode() !in 200..299) {
        throw WeatherUnavailable("The weather service answered ${response.statusCode()}.")
    }
    response.body()
}
