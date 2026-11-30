package dev.jude.assistant

import dev.jude.assistant.actions.PhoneAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the reminder tool ids to the contracts catalog. ContractLinkTest checks the whole surface;
 * this keeps the reminder ids and their read-only flag from drifting silently.
 */
class ToolCatalogTest {

    @Test
    fun `the reminder and task tools keep their ids`() {
        assertEquals(
            setOf("reminder_add", "reminder_list", "reminder_update", "reminder_done"),
            PhoneAction.entries
                .filter { it.id.startsWith("reminder_") }
                .map { it.id }
                .toSet(),
        )
    }

    @Test
    fun `only reminder_list is read only`() {
        assertTrue(PhoneAction.REMINDER_LIST.readOnly)
        assertFalse(PhoneAction.REMINDER_ADD.readOnly)
        assertFalse(PhoneAction.REMINDER_UPDATE.readOnly)
        assertFalse(PhoneAction.REMINDER_DONE.readOnly)
    }

    @Test
    fun `the existing reminder tools are unchanged`() {
        assertTrue(PhoneAction.SET_TIMER.id == "set_timer")
        assertTrue(PhoneAction.SET_ALARM.id == "set_alarm")
        assertTrue(PhoneAction.CANCEL_REMINDER.id == "cancel_reminder")
        assertTrue(PhoneAction.LIST_REMINDERS.readOnly)
    }
}
