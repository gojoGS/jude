package dev.jude.assistant

import dev.jude.assistant.diagnostics.EventLogEntry
import dev.jude.assistant.diagnostics.ReliabilityItem
import dev.jude.assistant.diagnostics.ReliabilityState
import dev.jude.assistant.diagnostics.SelfTestRecord
import dev.jude.assistant.diagnostics.SelfTestState
import dev.jude.assistant.diagnostics.autostartGuide
import dev.jude.assistant.diagnostics.reliabilityReadyCount
import dev.jude.assistant.diagnostics.reliabilityState
import dev.jude.assistant.diagnostics.reminderFiredEvent
import dev.jude.assistant.diagnostics.selfTestDeliveredAt
import dev.jude.assistant.diagnostics.selfTestState
import dev.jude.assistant.diagnostics.selfTestText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReliabilityChecklistTest {

    // ------------------------------------------------------------ checklist state

    @Test
    fun `granted checks are ready`() {
        assertEquals(
            ReliabilityState.READY,
            reliabilityState(ReliabilityItem.BATTERY, granted = true),
        )
        assertEquals(
            ReliabilityState.READY,
            reliabilityState(ReliabilityItem.NOTIFICATIONS, granted = true),
        )
        assertEquals(
            ReliabilityState.READY,
            reliabilityState(ReliabilityItem.EXACT_ALARMS, granted = true),
        )
    }

    @Test
    fun `denied checks need action`() {
        assertEquals(
            ReliabilityState.NEEDS_ACTION,
            reliabilityState(ReliabilityItem.BATTERY, granted = false),
        )
        assertEquals(
            ReliabilityState.NEEDS_ACTION,
            reliabilityState(ReliabilityItem.NOTIFICATIONS, granted = false),
        )
        assertEquals(
            ReliabilityState.NEEDS_ACTION,
            reliabilityState(ReliabilityItem.EXACT_ALARMS, granted = false),
        )
    }

    @Test
    fun `autostart is manual on xiaomi and on other manufacturers`() {
        assertEquals(
            ReliabilityState.MANUAL,
            reliabilityState(ReliabilityItem.AUTOSTART, granted = false),
        )
        // Even a caller that claims it passed cannot turn autostart into a green row: Android has
        // no readable state for it.
        assertEquals(
            ReliabilityState.MANUAL,
            reliabilityState(ReliabilityItem.AUTOSTART, granted = true),
        )
    }

    @Test
    fun `ready count ignores manual rows`() {
        assertEquals(
            2,
            reliabilityReadyCount(
                listOf(
                    ReliabilityState.READY,
                    ReliabilityState.NEEDS_ACTION,
                    ReliabilityState.MANUAL,
                    ReliabilityState.READY,
                ),
            ),
        )
        assertEquals(0, reliabilityReadyCount(emptyList()))
    }

    // --------------------------------------------------------------- autostart

    @Test
    fun `xiaomi and redmi point at the MIUI autostart screen`() {
        val xiaomi = autostartGuide("Xiaomi")
        val redmi = autostartGuide("Redmi")

        assertEquals("MIUI", xiaomi.label)
        assertEquals(
            "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
            xiaomi.component,
        )
        assertEquals(xiaomi, redmi)
        assertTrue(xiaomi.steps.any { it.contains("Autostart") })
    }

    @Test
    fun `other manufacturers get steps and no vendor intent`() {
        val guide = autostartGuide("Samsung")

        assertEquals("Android", guide.label)
        assertNull(guide.component)
        assertEquals(2, guide.steps.size)
        assertTrue(guide.steps.first().contains("Battery"))
    }

    @Test
    fun `manufacturer matching ignores case and whitespace`() {
        assertEquals("MIUI", autostartGuide("  xiaomi ").label)
        assertEquals("MIUI", autostartGuide("POCO").label)
    }

    // ---------------------------------------------------------------- self-test

    private val record = SelfTestRecord(reminderId = 99L, scheduledAt = 1_000_000L)

    @Test
    fun `no record means no test`() {
        assertEquals(
            SelfTestState.NONE,
            selfTestState(record = null, deliveredAt = null, now = 2_000_000L),
        )
        assertEquals(
            "No self-test has run.",
            selfTestText(SelfTestState.NONE, null, null) { "07:00" },
        )
    }

    @Test
    fun `a fresh reminder is waiting`() {
        assertEquals(
            SelfTestState.WAITING,
            selfTestState(record, deliveredAt = null, now = record.scheduledAt + 30_000L),
        )
        assertEquals(
            "Waiting for the reminder. Lock the phone and come back after it fires.",
            selfTestText(SelfTestState.WAITING, record.scheduledAt, null) { "07:00" },
        )
    }

    @Test
    fun `a fired reminder is delivered even during the grace window`() {
        assertEquals(
            SelfTestState.DELIVERED,
            selfTestState(record, deliveredAt = record.scheduledAt + 1_000L, now = record.scheduledAt + 2_000L),
        )
        assertEquals(
            "Delivered at 07:01. Background reminders work on this phone.",
            selfTestText(SelfTestState.DELIVERED, record.scheduledAt, record.scheduledAt + 60_000L) { "07:01" },
        )
    }

    @Test
    fun `a silent reminder past the grace window is missed`() {
        assertEquals(
            SelfTestState.MISSED,
            selfTestState(record, deliveredAt = null, now = record.scheduledAt + 3 * 60_000L),
        )
        assertEquals(
            "Not delivered. It was due at 07:00. Check battery, autostart, and notifications.",
            selfTestText(SelfTestState.MISSED, record.scheduledAt, null) { "07:00" },
        )
    }

    @Test
    fun `the event line matches only the scheduled reminder id`() {
        val message = reminderFiredEvent(99L)

        assertEquals("Reminder fired: id=99", message)
        assertTrue("$message (timer)".startsWith("$message "))
        assertTrue(!"Reminder fired: id=990 (timer)".startsWith("$message "))
    }

    @Test
    fun `delivery lookup ignores a longer id`() {
        val events = listOf(
            EventLogEntry(at = 2_000L, message = "Reminder fired: id=990 (timer)"),
            EventLogEntry(at = 3_000L, message = "Reminder fired: id=99 (timer)"),
        )

        assertEquals(3_000L, selfTestDeliveredAt(SelfTestRecord(99L, 1_000L), events))
        assertNull(selfTestDeliveredAt(SelfTestRecord(991L, 1_000L), events))
    }
}
