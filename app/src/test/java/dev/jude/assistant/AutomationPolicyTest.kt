package dev.jude.assistant

import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationAction
import dev.jude.assistant.automation.AutomationPolicy
import dev.jude.assistant.automation.AutomationTrigger
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test


/** Caps, cooldown, and the prompt-failure pause, including the exact boundaries. */
class AutomationPolicyTest {

    private fun promptAutomation(
        lastRunAt: Long = 0L,
        failures: Int = 0,
    ) = Automation(
        id = 1L,
        title = "Morning",
        trigger = AutomationTrigger.Manual,
        action = AutomationAction.Prompt("Give me the weather"),
        lastRunAt = lastRunAt,
        consecutiveFailures = failures,
        createdAt = 1L,
    )

    @Test
    fun `a second firing inside five minutes is on cooldown`() {
        val now = 1_000_000L
        val automation = promptAutomation(lastRunAt = now - AutomationPolicy.COOLDOWN_MS + 1)

        assertEquals(
            AutomationPolicy.Block.COOLDOWN,
            AutomationPolicy.block(automation, now, runsToday = 1),
        )
        assertNull(
            AutomationPolicy.block(
                promptAutomation(lastRunAt = now - AutomationPolicy.COOLDOWN_MS),
                now,
                runsToday = 1,
            ),
        )
    }

    @Test
    fun `the tenth run is allowed and the eleventh is capped`() {
        val automation = promptAutomation()
        assertNull(AutomationPolicy.block(automation, 1_000_000L, runsToday = 9))
        assertEquals(
            AutomationPolicy.Block.DAILY_CAP,
            AutomationPolicy.block(automation, 1_000_000L, runsToday = 10),
        )
        assertEquals(AutomationPolicy.STATUS_SKIPPED_CAP, AutomationPolicy.statusFor(AutomationPolicy.Block.DAILY_CAP))
    }

    @Test
    fun `only prompt actions pause after three failures`() {
        assertEquals(
            AutomationPolicy.Block.FAILURE_PAUSE,
            AutomationPolicy.block(promptAutomation(failures = 3), 1_000_000L, runsToday = 0),
        )
        val notifying = promptAutomation(failures = 3).copy(
            action = AutomationAction.Notify("Hello"),
        )
        assertNull(AutomationPolicy.block(notifying, 1_000_000L, runsToday = 0))
    }

    @Test
    fun `the third prompt failure disables the automation and clears the streak on success`() {
        var automation = promptAutomation()
        automation = AutomationPolicy.promptFailed(automation, 10L)
        assertEquals(1, automation.consecutiveFailures)
        assertTrue(automation.enabled)
        assertEquals(AutomationPolicy.STATUS_FAILED, automation.lastStatus)

        automation = AutomationPolicy.promptFailed(automation, 20L)
        assertEquals(2, automation.consecutiveFailures)
        assertTrue(automation.enabled)

        automation = AutomationPolicy.promptFailed(automation, 30L)
        assertEquals(3, automation.consecutiveFailures)
        assertFalse(automation.enabled)
        assertEquals(AutomationPolicy.STATUS_PAUSED, automation.lastStatus)

        val recovered = AutomationPolicy.promptSucceeded(automation, 40L)
        assertEquals(0, recovered.consecutiveFailures)
        assertEquals(AutomationPolicy.STATUS_RAN, recovered.lastStatus)
        assertEquals(40L, recovered.lastRunAt)
    }

    @Test
    fun `the daily counter keys on the phone's local date`() {
        val at = 1_700_000_000_000L
        assertEquals(
            AutomationPolicy.dayKey(at, ZoneId.of("Europe/Budapest")),
            AutomationPolicy.dayKey(at, ZoneId.of("Europe/Budapest")),
        )
        assertEquals(
            "2026-11-29",
            AutomationPolicy.dayKey(
                java.time.ZonedDateTime.of(
                    2026,
                    11,
                    29,
                    12,
                    0,
                    0,
                    0,
                    ZoneId.of("Europe/Budapest"),
                ).toInstant().toEpochMilli(),
                ZoneId.of("Europe/Budapest"),
            ),
        )
    }

    @Test
    fun `conversation ids and request codes are stable and distinct`() {
        assertEquals("automation-42", AutomationPolicy.conversationId(42L))
        val id = 42L
        assertEquals(AutomationPolicy.alarmRequestCode(id), AutomationPolicy.alarmRequestCode(id))
        assertTrue(AutomationPolicy.alarmRequestCode(id) != AutomationPolicy.notificationId(id))
        assertTrue(AutomationPolicy.activityRequestCode(id) != AutomationPolicy.notificationId(id))
    }
}
