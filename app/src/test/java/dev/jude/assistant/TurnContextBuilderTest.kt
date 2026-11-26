package dev.jude.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnContextBuilderTest {

    private fun assemble(
        batteryPercent: Int? = null,
        charging: Boolean? = null,
        screenOn: Boolean? = null,
        network: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        nextEvent: TurnContextBuilder.NextEventValues? = null,
    ): JSONObject = TurnContextBuilder.assemble(
        now = 1_796_000_000_000,
        timeZoneId = "Europe/Budapest",
        locale = "hu-HU",
        batteryPercent = batteryPercent,
        charging = charging,
        screenOn = screenOn,
        network = network,
        latitude = latitude,
        longitude = longitude,
        nextEvent = nextEvent,
    )

    @Test
    fun `known values are written with the wire names`() {
        val json = assemble(
            batteryPercent = 82,
            charging = true,
            screenOn = true,
            network = "wifi",
            latitude = 47.49791234,
            longitude = 19.04024999,
            nextEvent = TurnContextBuilder.NextEventValues(
                title = "  Dentist \n 16:00 ",
                startMillis = 1_796_003_600_000,
                endMillis = 1_796_006_300_000,
            ),
        )

        assertEquals(1_796_000_000_000, json.getLong("epochMillis"))
        assertEquals("Europe/Budapest", json.getString("timeZoneId"))
        assertEquals("hu-HU", json.getString("locale"))
        assertEquals(82, json.getInt("batteryPercent"))
        assertTrue(json.getBoolean("charging"))
        assertTrue(json.getBoolean("screenOn"))
        assertEquals("wifi", json.getString("network"))
        assertEquals(47.49791, json.getDouble("latitude"), 1e-9)
        assertEquals(19.04025, json.getDouble("longitude"), 1e-9)
        val event = json.getJSONObject("nextEvent")
        assertEquals("Dentist 16:00", event.getString("title"))
        assertFalse(event.getBoolean("allDay"))
    }

    @Test
    fun `missing permission or unknown value omits its field`() {
        val json = assemble()

        assertTrue(json.has("epochMillis"))
        assertTrue(json.has("timeZoneId"))
        assertFalse(json.has("batteryPercent"))
        assertFalse(json.has("charging"))
        assertFalse(json.has("screenOn"))
        assertFalse(json.has("network"))
        assertFalse(json.has("latitude"))
        assertFalse(json.has("longitude"))
        assertFalse(json.has("nextEvent"))
    }

    @Test
    fun `one coordinate without the other is omitted`() {
        val json = assemble(latitude = 47.5)

        assertFalse(json.has("latitude"))
        assertFalse(json.has("longitude"))
    }

    @Test
    fun `out of range values are omitted`() {
        val json = assemble(
            batteryPercent = 120,
            latitude = 200.0,
            longitude = 19.0,
            nextEvent = TurnContextBuilder.NextEventValues(
                title = "Backwards",
                startMillis = 10,
                endMillis = 5,
            ),
        )

        assertFalse(json.has("batteryPercent"))
        assertFalse(json.has("latitude"))
        assertFalse(json.has("nextEvent"))
    }

    @Test
    fun `blank event title is omitted`() {
        val json = assemble(
            nextEvent = TurnContextBuilder.NextEventValues(
                title = "   ",
                startMillis = 10,
                endMillis = 20,
            ),
        )

        assertFalse(json.has("nextEvent"))
    }
}
