package dev.jude.assistant

import dev.jude.assistant.automation.AutomationMatch
import dev.jude.assistant.automation.AutomationText
import dev.jude.assistant.automation.AutomationTrigger
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Location trigger behavior that runs without Android: the transition direction a delivered alert
 * stands for, and the one-line row summary. The circle itself belongs to the platform.
 */
class AutomationGeofenceTest {

    private val berlin = AutomationTrigger.Geofence(
        latitude = 52.5200,
        longitude = 13.4050,
        radiusMeters = 200,
        enter = true,
        label = "Gym",
    )

    @Test
    fun `only the configured direction matches`() {
        assertTrue(AutomationMatch.geofence(berlin, entering = true))
        assertFalse(AutomationMatch.geofence(berlin, entering = false))
        assertFalse(AutomationMatch.geofence(berlin.copy(enter = false), entering = true))
        assertTrue(AutomationMatch.geofence(berlin.copy(enter = false), entering = false))
        // A broadcast without the extra cannot be trusted to mean either direction.
        assertFalse(AutomationMatch.geofence(berlin, entering = null))
    }

    @Test
    fun `the row summary names the place or falls back to coordinates`() {
        val now = 1_800_000_000_000L
        val zone = ZoneId.of("UTC")

        assertEquals(
            "When I arrive at \"Gym\"",
            AutomationText.trigger(berlin, now, zone),
        )
        assertEquals(
            "When I leave \"Gym\"",
            AutomationText.trigger(berlin.copy(enter = false), now, zone),
        )
        assertEquals(
            "When I arrive at 52.5200, 13.4050",
            AutomationText.trigger(berlin.copy(label = ""), now, zone),
        )
        assertEquals(
            "When I leave 52.5200, 13.4050",
            AutomationText.trigger(berlin.copy(label = "", enter = false), now, zone),
        )
    }
}
