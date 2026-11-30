package dev.jude.server

import dev.jude.contracts.ConversationTools
import dev.jude.contracts.WeatherTools
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WeatherToolsTest {
    private fun args(vararg values: Pair<String, Any>) = buildJsonObject {
        for ((key, value) in values) {
            when (value) {
                is Int -> put(key, value)
                is Double -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    private val geocodingUrl = "https://geocoding-api.open-meteo.com/v1/search"
    private val forecastUrl = "https://api.open-meteo.com/v1/forecast"

    private fun geocodingJson() = """
        {"results":[{"name":"Budapest","latitude":47.49801,"longitude":19.03991,
        "country":"Hungary","admin1":"Budapest"}]}
    """.trimIndent()

    private fun forecastJson(): String {
        val times = (0 until 48).map { hour ->
            val day = 26 + hour / 24
            "\"2026-11-${day}T${(hour % 24).toString().padStart(2, '0')}:00\""
        }.joinToString(",")
        val chances = (0 until 48).map { (it * 2).coerceAtMost(99) }.joinToString(",")
        return """
            {
              "latitude": 47.5,
              "longitude": 19.0,
              "timezone": "Europe/Budapest",
              "current": {
                "time": "2026-11-26T14:00",
                "temperature_2m": 9.4,
                "apparent_temperature": 7.1,
                "relative_humidity_2m": 81,
                "precipitation": 0.2,
                "weather_code": 61,
                "wind_speed_10m": 12.3
              },
              "hourly": {
                "time": [$times],
                "precipitation_probability": [$chances]
              },
              "daily": {
                "time": ["2026-11-26", "2026-11-27", "2026-11-28"],
                "weather_code": [61, 3, 0],
                "temperature_2m_min": [4.2, 3.1, 1.0],
                "temperature_2m_max": [11.6, 9.4, 7.2],
                "precipitation_sum": [2.4, 0.0, 0.0]
              }
            }
        """.trimIndent()
    }

    private fun service(
        calls: MutableList<String> = mutableListOf(),
        geocoding: String = geocodingJson(),
        forecast: String = forecastJson(),
    ) = WeatherService { url ->
        calls += url
        when {
            url.startsWith(geocodingUrl) -> geocoding
            url.startsWith(forecastUrl) -> forecast
            else -> error("unexpected url: $url")
        }
    }

    @Test
    fun `a named city returns current conditions, today rain, and daily outlook`() = runTest {
        val calls = mutableListOf<String>()
        val outcome = service(calls).call("weather", args("city" to "Budapest", "days" to 2))

        assertTrue(outcome.ok, outcome.message)
        assertTrue(outcome.message.startsWith("In Budapest"), outcome.message)
        assertTrue(outcome.message.contains("9°C"), outcome.message)
        assertTrue(outcome.message.contains("light rain"), outcome.message)
        assertTrue(outcome.message.contains("rain most likely"), outcome.message)

        val data = outcome.data!!.jsonObject
        assertEquals("Budapest, Hungary", data["place"]!!.jsonPrimitive.content)
        val current = data["current"]!!.jsonObject
        assertEquals("light rain", current["conditions"]!!.jsonPrimitive.content)
        assertEquals(9.4, current["temperatureC"]!!.jsonPrimitive.content.toDouble())
        assertEquals(81, current["humidityPercent"]!!.jsonPrimitive.content.toInt())
        assertEquals(24, data["rainChanceToday"]!!.jsonArray.size)
        assertEquals("46", data["rainChanceToday"]!!.jsonArray.last().jsonObject["percent"]!!.jsonPrimitive.content)
        assertEquals(2, data["daily"]!!.jsonArray.size)
        assertEquals("light rain", data["daily"]!!.jsonArray.first().jsonObject["conditions"]!!.jsonPrimitive.content)

        assertEquals(2, calls.size)
        assertTrue(calls[0].startsWith(geocodingUrl), calls[0])
        assertTrue(calls[1].contains("forecast_days=2"), calls[1])
    }

    @Test
    fun `coordinates are used without a city or a geocoding call`() = runTest {
        val calls = mutableListOf<String>()
        val outcome = service(calls).call(
            "weather",
            args("latitude" to 47.5, "longitude" to 19.0),
        )

        assertTrue(outcome.ok, outcome.message)
        assertTrue(outcome.message.startsWith("In your current location"), outcome.message)
        assertEquals(1, calls.size)
        assertTrue(calls.single().contains("latitude=47.5000"), calls.single())
        assertTrue(calls.single().contains("forecast_days=3"), calls.single())
        assertEquals("your current location", outcome.data!!.jsonObject["place"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the default forecast is three days and the request asks for three`() = runTest {
        assertEquals(3, WeatherTools.DEFAULT_DAYS)
        val calls = mutableListOf<String>()
        val outcome = service(calls).call("weather", args("city" to "Budapest"))

        assertTrue(outcome.ok, outcome.message)
        assertTrue(calls.last().contains("forecast_days=3"), calls.last())
        assertEquals(3, outcome.data!!.jsonObject["daily"]!!.jsonArray.size)
    }

    @Test
    fun `a follow-up without a location reuses the last named city and says so`() = runTest {
        val calls = mutableListOf<String>()
        val weather = service(calls)
        assertTrue(weather.call("weather", args("city" to "Budapest")).ok)

        val followUp = weather.call("weather", JsonObject(emptyMap()))

        assertTrue(followUp.ok, followUp.message)
        assertTrue(followUp.message.startsWith("Using your last location, Budapest"), followUp.message)
        assertEquals(1, calls.count { it.startsWith(geocodingUrl) })
        assertEquals(3, calls.size)
    }

    @Test
    fun `a follow-up after coordinates reuses them without a geocoding call`() = runTest {
        val calls = mutableListOf<String>()
        val weather = service(calls)
        assertTrue(weather.call("weather", args("latitude" to 47.5, "longitude" to 19.0)).ok)

        val followUp = weather.call("weather", JsonObject(emptyMap()))

        assertTrue(followUp.ok, followUp.message)
        assertTrue(followUp.message.startsWith("Using your last location:"), followUp.message)
        assertEquals(2, calls.size)
    }

    @Test
    fun `explicit out-of-range coordinates are still rejected when a place is remembered`() = runTest {
        val weather = service()
        assertTrue(weather.call("weather", args("city" to "Budapest")).ok)

        val rejected = weather.call("weather", args("latitude" to 120.0, "longitude" to 19.0))

        assertFalse(rejected.ok)
        assertTrue(rejected.message.contains("latitude"), rejected.message)
    }

    @Test
    fun `no remembered place and no location gives the guidance error without a request`() = runTest {
        var calls = 0
        val outcome = WeatherService {
            calls++
            forecastJson()
        }.call("weather", JsonObject(emptyMap()))

        assertFalse(outcome.ok)
        assertTrue(outcome.message.contains("give a city name"), outcome.message)
        assertEquals(0, calls)
    }

    @Test
    fun `wmo codes map to plain english`() {
        assertEquals("clear sky", wmoDescription(0))
        assertEquals("partly cloudy", wmoDescription(2))
        assertEquals("fog", wmoDescription(48))
        assertEquals("drizzle", wmoDescription(53))
        assertEquals("heavy rain", wmoDescription(65))
        assertEquals("freezing rain", wmoDescription(67))
        assertEquals("heavy snow", wmoDescription(75))
        assertEquals("rain showers", wmoDescription(81))
        assertEquals("thunderstorm with hail", wmoDescription(99))
        assertEquals("unknown conditions", wmoDescription(null))
        assertEquals("changeable weather", wmoDescription(1234))
    }

    @Test
    fun `arguments are validated before any request`() = runTest {
        var calls = 0
        val busy = WeatherService {
            calls++
            forecastJson()
        }

        val missing = busy.call("weather", JsonObject(emptyMap()))
        assertFalse(missing.ok)
        assertTrue(missing.message.contains("city name"), missing.message)

        val half = busy.call("weather", args("latitude" to 47.5))
        assertFalse(half.ok)
        assertTrue(half.message.contains("both latitude and longitude"), half.message)

        val outOfRange = busy.call("weather", args("latitude" to 120.0, "longitude" to 19.0))
        assertFalse(outOfRange.ok)
        assertTrue(outOfRange.message.contains("latitude"), outOfRange.message)

        for (days in listOf(0, 8)) {
            val bad = busy.call("weather", args("latitude" to 47.5, "longitude" to 19.0, "days" to days))
            assertFalse(bad.ok)
            assertTrue(bad.message.contains("days"), bad.message)
        }

        val blankCity = busy.call("weather", args("city" to "   "))
        assertFalse(blankCity.ok)

        assertEquals(0, calls)
    }

    @Test
    fun `an unknown city fails with a plain sentence and no forecast call`() = runTest {
        val calls = mutableListOf<String>()
        val outcome = service(calls, geocoding = """{"generationtime_ms":0.1}""").call(
            "weather",
            args("city" to "Nowhereville"),
        )

        assertFalse(outcome.ok)
        assertTrue(outcome.message.contains("couldn't find a place called"), outcome.message)
        assertEquals(1, calls.size)
    }

    @Test
    fun `a transport failure is retried once and then becomes one plain sentence`() = runTest {
        var calls = 0
        val recovered = WeatherService { url ->
            calls++
            if (calls == 1) error("connection reset") else forecastJson()
        }
        val ok = recovered.call("weather", args("latitude" to 47.5, "longitude" to 19.0))
        assertTrue(ok.ok, ok.message)
        assertEquals(2, calls)

        var failedCalls = 0
        val failed = WeatherService {
            failedCalls++
            throw java.io.IOException("connection reset by peer")
        }.call("weather", args("latitude" to 47.5, "longitude" to 19.0))

        assertFalse(failed.ok)
        assertEquals(2, failedCalls)
        assertEquals("I couldn't reach the weather service. Please try again in a moment.", failed.message)
        assertFalse(failed.message.contains("Exception"), failed.message)
    }

    @Test
    fun `recall and weather names route away from the phone relay`() = runTest {
        val phoneCalls = mutableListOf<String>()
        val router = AssistantToolRouter(
            phone = { name, _ ->
                phoneCalls += name
                dev.jude.contracts.ToolOutcome(true, "phone")
            },
            memory = { _, _ -> dev.jude.contracts.ToolOutcome(true, "memory") },
            notes = { _, _ -> dev.jude.contracts.ToolOutcome(true, "notes") },
            conversations = { _, _ -> dev.jude.contracts.ToolOutcome(true, "conversation") },
            weather = { _, _ -> dev.jude.contracts.ToolOutcome(true, "weather") },
        )

        assertEquals("conversation", router.call("conversation_search", JsonObject(emptyMap())).message)
        assertEquals("weather", router.call("weather", JsonObject(emptyMap())).message)
        assertEquals("phone", router.call("conversation", JsonObject(emptyMap())).message)
        assertEquals("phone", router.call("weather_now", JsonObject(emptyMap())).message)
        assertEquals(listOf("conversation", "weather_now"), phoneCalls)
    }

    @Test
    fun `the server exposes the weather and recall catalogs and the workspace allows them`() {
        val server = phoneToolServer { _, _ ->
            dev.jude.contracts.ToolOutcome(true, "unused")
        }.server
        val names = server.tools.keys

        assertTrue(names.contains("weather"))
        assertTrue(names.contains("conversation_search"))
        assertTrue(phoneServerInstructions.contains(WeatherTools.instructions))
        assertTrue(phoneServerInstructions.contains(ConversationTools.instructions))

        val template = Workspace.template()
        val permissions = template["agents"]!!.jsonObject["jude"]!!.jsonObject["permissions"]!!.jsonArray
        val allowed = permissions.map { it.jsonObject }
            .filter { it["effect"]!!.jsonPrimitive.content == "allow" }
            .map { it["action"]!!.jsonPrimitive.content }
            .toSet()

        assertTrue("weather" in allowed, "weather must be allowed: $allowed")
        assertTrue("conversation_*" in allowed, "conversation_* must be allowed: $allowed")
    }
}
