package dev.jude.assistant

import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderSyncPlan
import dev.jude.assistant.reminders.planSync
import dev.jude.assistant.reminders.tasksOnly
import dev.jude.assistant.reminders.toRecord
import dev.jude.assistant.reminders.toReminder
import dev.jude.contracts.ReminderRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The restore decision after a reinstall and the record mapping behind the backend mirror.
 * A dirty local store must win even when it is empty, or a deliberate delete would come back.
 */
class ReminderSyncTest {

    private val task = Reminder(
        id = 41L,
        kind = "task",
        triggerAt = 1_786_000_000_000L,
        label = "Renew the passport",
        note = "Reference 1234",
        createdAt = 1_767_000_000_000L,
    )

    @Test
    fun `a reinstall with an empty store pulls the server tasks`() {
        val plan = planSync(emptyList(), listOf(task.toRecord()), dirty = false)

        assertTrue(plan is ReminderSyncPlan.Pull)
        assertEquals(listOf(task), (plan as ReminderSyncPlan.Pull).reminders)
    }

    @Test
    fun `the first launch after an upgrade pushes the local tasks`() {
        assertEquals(ReminderSyncPlan.Push, planSync(listOf(task), emptyList(), dirty = false))
    }

    @Test
    fun `a dirty empty store pushes the delete instead of pulling old rows`() {
        assertEquals(ReminderSyncPlan.Push, planSync(emptyList(), listOf(task.toRecord()), dirty = true))
    }

    @Test
    fun `nothing happens when both sides are empty`() {
        assertEquals(ReminderSyncPlan.None, planSync(emptyList(), emptyList(), dirty = false))
    }

    @Test
    fun `timers and alarms never take part in the mirror`() {
        val timer = task.copy(id = 42L, kind = "timer")
        val alarm = task.copy(id = 43L, kind = "alarm")

        assertEquals(listOf(task), tasksOnly(listOf(task, timer, alarm)))
    }

    @Test
    fun `only tasks are restored from a server list that still holds a timer`() {
        val plan = planSync(
            emptyList(),
            listOf(task.toRecord(), task.copy(id = 42L, kind = "timer").toRecord()),
            dirty = false,
        )

        assertEquals(listOf(task), (plan as ReminderSyncPlan.Pull).reminders)
    }

    @Test
    fun `every stored field survives the record round trip`() {
        val repeating = task.copy(
            days = listOf(2, 4),
            hour = 9,
            minute = 30,
            done = true,
            completedAt = 1_785_000_000_000L,
            lastFiredAt = 1_784_000_000_000L,
        )

        val record: ReminderRecord = repeating.toRecord()

        assertEquals(repeating, record.toReminder())
    }
}
