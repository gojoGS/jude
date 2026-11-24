package dev.jude.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderAlarmModeTest {

    @Test
    fun `exact alarms are used only when the platform grants them`() {
        assertEquals(ReminderAlarmMode.EXACT, reminderAlarmMode(canScheduleExactAlarms = true))
        assertEquals(ReminderAlarmMode.INEXACT, reminderAlarmMode(canScheduleExactAlarms = false))
    }
}
