package dev.jude.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Pins the parsed DTO fields, not just the rendered sentence. Mutation testing showed the getters
 * and the null branches of both parsers were exercised but never asserted.
 */
class WeatherParseTest {

    private fun forecastJson() = """
        {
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
            "time": ["2026-11-26T14:00", "2026-11-26T15:00"],
            "precipitation_probability": [46, 12]
          },
          "daily": {
            "time": ["2026-11-26", "2026-11-27"],
            "weather_code": [61, 3],
            "temperature_2m_min": [4.2, 3.1],
            "temperature_2m_max": [11.6, 9.4],
            "precipitation_sum": [2.4, 0.0]
          }
        }
    """.trimIndent()

    @Test
    fun `forecast exposes every current, hourly, and daily field`() {
        val forecast = assertNotNull(parseForecast(forecastJson(), days = 2))

        val now = forecast.current
        assertEquals("2026-11-26T14:00", now.time)
        assertEquals(9.4, now.temperatureC)
        assertEquals(7.1, now.feelsLikeC)
        assertEquals(81, now.humidityPercent)
        assertEquals(12.3, now.windKph)
        assertEquals(0.2, now.precipitationMm)
        assertEquals(61, now.code)

        assertEquals(listOf(RainHour("14:00", 46), RainHour("15:00", 12)), forecast.rain)

        val first = forecast.days[0]
        assertEquals("2026-11-26", first.date)
        assertEquals(4.2, first.minC)
        assertEquals(11.6, first.maxC)
        assertEquals(2.4, first.precipitationMm)
        assertEquals(61, first.code)

        val second = forecast.days[1]
        assertEquals("2026-11-27", second.date)
        assertEquals(3.1, second.minC)
        assertEquals(9.4, second.maxC)
        assertEquals(0.0, second.precipitationMm)
        assertEquals(3, second.code)
    }

    @Test
    fun `forecast requires at least a temperature or a day`() {
        val dailyOnly = """
            {"daily":{"time":["2026-11-28"],"weather_code":[0],
            "temperature_2m_min":[1.0],"temperature_2m_max":[7.2],"precipitation_sum":[0.0]}}
        """.trimIndent()
        assertEquals("2026-11-28", assertNotNull(parseForecast(dailyOnly, days = 1)).days.single().date)

        val currentOnly = """{"current":{"temperature_2m":9.4}}"""
        val only = assertNotNull(parseForecast(currentOnly, days = 1))
        assertEquals(9.4, only.current.temperatureC)
        assertEquals(emptyList(), only.days)

        assertNull(parseForecast("{}", days = 1))
        assertNull(parseForecast("not json", days = 1))
    }

    @Test
    fun `geocoding falls back to the requested name and dedupes the region`() {
        val nameless = """{"results":[{"latitude":47.5,"longitude":19.0,"admin1":"Budapest","country":"Hungary"}]}"""
        assertEquals(
            Place("Budapest, Hungary", 47.5, 19.0),
            parseGeocoding(nameless, fallbackName = "Budapest"),
        )

        val different = """{"results":[{"latitude":1.0,"longitude":2.0,"name":"Buda","admin1":"Budapest"}]}"""
        assertEquals("Buda, Budapest", parseGeocoding(different, fallbackName = "ignored")?.name)

        assertNull(parseGeocoding("""{"results":[]}""", fallbackName = "Budapest"))
        assertNull(parseGeocoding("{}", fallbackName = "Budapest"))
    }
}
