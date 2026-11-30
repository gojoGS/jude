package dev.jude.assistant

import dev.jude.assistant.diagnostics.ReliabilityGrants
import dev.jude.assistant.diagnostics.ReliabilityItem
import dev.jude.assistant.diagnostics.ReliabilityPrompt
import dev.jude.assistant.diagnostics.acknowledgeReliabilityWatch
import dev.jude.assistant.diagnostics.bootCheckReliabilityWatch
import dev.jude.assistant.diagnostics.observeReliabilityGrants
import dev.jude.assistant.diagnostics.openReliabilityRegressions
import dev.jude.assistant.diagnostics.reliabilityPrompt
import dev.jude.assistant.diagnostics.startReliabilityWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReliabilityWatchTest {

    private val all = ReliabilityGrants(
        batteryOptimizationIgnored = true,
        notificationsEnabled = true,
        exactAlarmsAllowed = true,
    )
    private val none = ReliabilityGrants()

    // ------------------------------------------------------------------ first run

    @Test
    fun `first run asks for the checklist until it is acknowledged`() {
        assertEquals(ReliabilityPrompt.FirstRun, reliabilityPrompt(watch = null, current = none))
        // Acknowledging records the watch, so the same install never sees the first run twice.
        val acknowledged = acknowledgeReliabilityWatch(none)
        assertNull(reliabilityPrompt(acknowledged, none))
    }

    @Test
    fun `a grant that was never present is missing, not regressed`() {
        val after = bootCheckReliabilityWatch(startReliabilityWatch(none), none)

        assertTrue(after.pending.isEmpty())
        assertNull(reliabilityPrompt(after, none))
    }

    // ------------------------------------------------------------------ boot check

    @Test
    fun `a reboot flags only grants that were verified before`() {
        val before = startReliabilityWatch(ReliabilityGrants(notificationsEnabled = true))

        val after = bootCheckReliabilityWatch(before, none)

        assertEquals(listOf(ReliabilityItem.NOTIFICATIONS), after.pending)
        assertEquals(
            ReliabilityPrompt.Regressed(listOf(ReliabilityItem.NOTIFICATIONS)),
            reliabilityPrompt(after, none),
        )
    }

    @Test
    fun `autostart is never reported as a regression`() {
        val after = bootCheckReliabilityWatch(startReliabilityWatch(all), none)

        assertEquals(
            listOf(
                ReliabilityItem.BATTERY,
                ReliabilityItem.NOTIFICATIONS,
                ReliabilityItem.EXACT_ALARMS,
            ),
            after.pending,
        )
    }

    @Test
    fun `a grant the app has seen is protected on the next boot`() {
        val watched = observeReliabilityGrants(
            startReliabilityWatch(none),
            ReliabilityGrants(exactAlarmsAllowed = true),
        )

        val after = bootCheckReliabilityWatch(watched, none)

        assertEquals(listOf(ReliabilityItem.EXACT_ALARMS), after.pending)
    }

    @Test
    fun `observing a grant leaves the pending prompt alone`() {
        val regressed = bootCheckReliabilityWatch(startReliabilityWatch(all), none)

        val observed = observeReliabilityGrants(regressed, none)

        assertEquals(regressed.pending, observed.pending)
    }

    // ---------------------------------------------------------------- acknowledge

    @Test
    fun `acknowledging clears the prompt and drops the lost grant`() {
        val regressed = bootCheckReliabilityWatch(startReliabilityWatch(all), none)

        val acknowledged = acknowledgeReliabilityWatch(none)

        assertTrue(acknowledged.pending.isEmpty())
        assertTrue(openReliabilityRegressions(acknowledged, none).isEmpty())
        // Still missing, but it is no longer sold as something the user had and lost.
        assertTrue(bootCheckReliabilityWatch(acknowledged, none).pending.isEmpty())
    }

    @Test
    fun `acknowledging keeps protecting a grant that is still on`() {
        val stillOn = ReliabilityGrants(notificationsEnabled = true)
        val acknowledged = acknowledgeReliabilityWatch(stillOn)

        assertEquals(
            listOf(ReliabilityItem.NOTIFICATIONS),
            bootCheckReliabilityWatch(acknowledged, none).pending,
        )
    }

    @Test
    fun `a regression fixed before the prompt opens drops out`() {
        val regressed = bootCheckReliabilityWatch(startReliabilityWatch(all), none)

        val fixed = ReliabilityGrants(
            batteryOptimizationIgnored = true,
            notificationsEnabled = true,
            exactAlarmsAllowed = true,
        )

        assertTrue(openReliabilityRegressions(regressed, fixed).isEmpty())
        assertNull(reliabilityPrompt(regressed, fixed))
    }

    @Test
    fun `a partially fixed regression still lists the remaining grant`() {
        val regressed = bootCheckReliabilityWatch(startReliabilityWatch(all), none)

        val partiallyFixed = ReliabilityGrants(batteryOptimizationIgnored = true)

        assertEquals(
            listOf(ReliabilityItem.NOTIFICATIONS, ReliabilityItem.EXACT_ALARMS),
            openReliabilityRegressions(regressed, partiallyFixed),
        )
    }
}
