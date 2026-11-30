package dev.jude.assistant

import dev.jude.assistant.actions.LocationReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationReportTest {

    private fun candidate(
        provider: String,
        timeMs: Long,
        latitude: Double = 47.497913,
        longitude: Double = 19.040236,
        accuracyMetres: Float = 12.4f,
    ) = LocationReport.Candidate(
        latitude = latitude,
        longitude = longitude,
        accuracyMetres = accuracyMetres,
        timeMs = timeMs,
        provider = provider,
    )

    private fun fix(
        address: String? = "1 Main St, Budapest",
        ageMs: Long = 125_000L,
        accuracyMetres: Float = 12.4f,
        provider: String = "gps",
    ) = LocationReport.Fix(
        latitude = 47.497913,
        longitude = 19.040236,
        accuracyMetres = accuracyMetres,
        provider = provider,
        ageMs = ageMs,
        address = address,
    )

    @Test
    fun `coordinates round to five decimals without a locale decimal mark`() {
        assertEquals("47.49791", LocationReport.formatCoordinate(47.497913))
        assertEquals("0.00000", LocationReport.formatCoordinate(-0.000001))
        assertEquals("19.04024", LocationReport.formatCoordinate(19.040236))
        assertEquals("47.49791, 19.04024", LocationReport.coordinates(47.497913, 19.040236))
    }

    @Test
    fun `rounded coordinates stay numeric for structured output`() {
        assertEquals(47.49791, LocationReport.roundedCoordinate(47.497913), 0.0)
        assertEquals(19.04024, LocationReport.roundedCoordinate(19.040236), 0.0)
    }

    @Test
    fun `fix age wording moves from seconds to minutes to hours and days`() {
        assertEquals("just now", LocationReport.ageWording(0L))
        assertEquals("just now", LocationReport.ageWording(9_000L))
        assertEquals("45 seconds ago", LocationReport.ageWording(45_000L))
        assertEquals("about a minute ago", LocationReport.ageWording(90_000L))
        assertEquals("2 minutes ago", LocationReport.ageWording(125_000L))
        assertEquals("about an hour ago", LocationReport.ageWording(3_600_000L))
        assertEquals("2 hours ago", LocationReport.ageWording(7_200_000L))
        assertEquals("3 days ago", LocationReport.ageWording(3 * 86_400_000L))
    }

    @Test
    fun `accuracy wording handles unknown very close and normal values`() {
        assertEquals("accuracy unknown", LocationReport.accuracyWording(0f))
        assertEquals("accuracy unknown", LocationReport.accuracyWording(Float.NaN))
        assertEquals("accurate to within 1 m", LocationReport.accuracyWording(0.5f))
        assertEquals("accurate to about 12 m", LocationReport.accuracyWording(12.4f))
    }

    @Test
    fun `default provider order prefers the cheaper network fix`() {
        assertEquals(
            listOf("network", "fused", "gps", "passive"),
            LocationReport.orderedProviders(
                listOf("gps", "network", "passive", "fused"),
                highAccuracy = false,
            ),
        )
    }

    @Test
    fun `high accuracy order starts with GPS and unknown providers stay last`() {
        assertEquals(
            listOf("gps", "network", "passive", "cell"),
            LocationReport.orderedProviders(
                listOf("cell", "passive", "network", "gps"),
                highAccuracy = true,
            ),
        )
    }

    @Test
    fun `provider order normalizes case and drops duplicates`() {
        assertEquals(
            listOf("network", "gps"),
            LocationReport.orderedProviders(listOf("GPS", "network", "gps"), highAccuracy = false),
        )
    }

    @Test
    fun `newest last known fix wins regardless of provider`() {
        val olderGps = candidate("gps", timeMs = 1_000L)
        val newerNetwork = candidate("network", timeMs = 2_000L)

        assertEquals(
            newerNetwork,
            LocationReport.chooseLastKnown(listOf(olderGps, newerNetwork), highAccuracy = true),
        )
    }

    @Test
    fun `equal timestamps fall back to the provider order for the request`() {
        val gps = candidate("gps", timeMs = 1_000L)
        val network = candidate("network", timeMs = 1_000L)
        val candidates = listOf(gps, network)

        assertEquals(gps, LocationReport.chooseLastKnown(candidates, highAccuracy = true))
        assertEquals(network, LocationReport.chooseLastKnown(candidates, highAccuracy = false))
    }

    @Test
    fun `fix age is clamped and stale only after three minutes`() {
        assertEquals(0L, LocationReport.fixAgeMs(2_000L, 1_000L))
        assertEquals(300_000L, LocationReport.fixAgeMs(1_000L, 301_000L))
        assertTrue(LocationReport.needsFreshFix(LocationReport.STALE_AFTER_MS + 1L))
        assertFalse(LocationReport.needsFreshFix(LocationReport.STALE_AFTER_MS))
        assertTrue(LocationReport.isFresh(LocationReport.STALE_AFTER_MS))
        assertFalse(LocationReport.isFresh(LocationReport.STALE_AFTER_MS + 1L))
    }

    @Test
    fun `describe includes the address when geocoding succeeded`() {
        assertEquals(
            "You are at 1 Main St, Budapest (47.49791, 19.04024). " +
                "Accurate to about 12 m, GPS fix from 2 minutes ago.",
            LocationReport.describe(fix()),
        )
    }

    @Test
    fun `describe states that the address is unavailable instead of guessing`() {
        assertEquals(
            "You are at 47.49791, 19.04024; the street address is unavailable. " +
                "Accurate to about 12 m, GPS fix from 2 minutes ago.",
            LocationReport.describe(fix(address = null)),
        )
        assertEquals(
            "You are at 47.49791, 19.04024; the street address is unavailable. " +
                "Accurate to about 12 m, GPS fix from 2 minutes ago.",
            LocationReport.describe(fix(address = "   ")),
        )
    }

    @Test
    fun `describe reports an unknown accuracy and a network fix`() {
        assertEquals(
            "You are at 1 Main St, Budapest (47.49791, 19.04024). " +
                "Accuracy unknown, network fix from just now.",
            LocationReport.describe(fix(ageMs = 2_000L, accuracyMetres = 0f, provider = "network")),
        )
    }

    @Test
    fun `provider label is blank-safe`() {
        assertEquals("GPS", LocationReport.providerLabel("gps"))
        assertEquals("network", LocationReport.providerLabel("NETWORK"))
        assertEquals("unknown provider", LocationReport.providerLabel(""))
        assertEquals("cell", LocationReport.providerLabel("cell"))
    }

    @Test
    fun `empty candidates choose nothing`() {
        assertNull(LocationReport.chooseLastKnown(emptyList(), highAccuracy = false))
    }
}
