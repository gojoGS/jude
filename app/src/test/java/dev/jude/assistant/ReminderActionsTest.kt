package dev.jude.assistant

import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderActions
import dev.jude.assistant.reminders.ReminderScheduler
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderActionsTest {

    private fun reminder(
        id: Long = 42L,
        kind: String = "alarm",
        triggerAt: Long = 1_700_000_000_000L,
        days: List<Int> = listOf(2, 3, 4, 5, 6),
    ) = Reminder(
        id = id,
        kind = kind,
        triggerAt = triggerAt,
        label = "Wake up",
        days = days,
        hour = 7,
        minute = 0,
    )

    @Test
    fun `snooze is exactly ten minutes from now`() {
        assertEquals(600_000L, ReminderActions.SNOOZE_MINUTES * 60_000L)
        assertEquals(1_000_000L, ReminderActions.snoozeAt(400_000L))
    }

    @Test
    fun `snoozing keeps the repeat fields so the next firing advances normally`() {
        val original = reminder()
        val snoozed = ReminderActions.snoozed(original, now = 1_700_000_500_000L)

        assertEquals(original.id, snoozed.id)
        assertEquals(original.kind, snoozed.kind)
        assertEquals(original.days, snoozed.days)
        assertEquals(original.hour, snoozed.hour)
        assertEquals(original.minute, snoozed.minute)
        assertEquals(1_700_000_500_000L + 600_000L, snoozed.triggerAt)
        assertNotEquals(original.triggerAt, snoozed.triggerAt)
    }

    @Test
    fun `a snoozed repeating alarm still advances to its next scheduled day`() {
        val firedAt = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 7)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val days = setOf(Calendar.MONDAY)

        // What the receiver computes immediately after the alarm fires.
        val afterFiring = ReminderScheduler.nextAlarmTime(7, 0, days, firedAt + 1_000L)

        // The fired record is snoozed ten minutes, then fires and advances again.
        val snoozed = ReminderActions.snoozed(
            reminder(days = listOf(Calendar.MONDAY), triggerAt = firedAt),
            now = firedAt + 2_000L,
        )
        val afterSnooze = ReminderScheduler.nextAlarmTime(7, 0, days, snoozed.triggerAt + 1_000L)

        assertEquals(afterFiring, afterSnooze)
    }

    @Test
    fun `notification actions parse and old Dismiss keeps working as Done`() {
        assertEquals(
            ReminderActions.Action.DONE,
            ReminderActions.parse(ReminderActions.ACTION_DONE),
        )
        assertEquals(
            ReminderActions.Action.DONE,
            ReminderActions.parse(ReminderActions.ACTION_DISMISS),
        )
        assertEquals(
            ReminderActions.Action.SNOOZE,
            ReminderActions.parse(ReminderActions.ACTION_SNOOZE),
        )
        assertNull(ReminderActions.parse(null))
        assertNull(ReminderActions.parse(""))
        assertNull(ReminderActions.parse("android.intent.action.TIME_SET"))
    }

    @Test
    fun `dismiss snooze and activity request codes never collide for real ids`() {
        val ids = (0 until 1_000).map { index ->
            1_700_000_000_000L + index * 1_000L + (index % 1_000)
        }
        val codes = ids.flatMap { id ->
            listOf(
                ReminderActions.Action.DONE.requestCode(id),
                ReminderActions.Action.SNOOZE.requestCode(id),
                ReminderActions.activityRequestCode(id),
            )
        }

        assertEquals(codes.size, codes.toSet().size)
    }

    @Test
    fun `the two notification actions use different request codes for one reminder`() {
        assertNotEquals(
            ReminderActions.Action.DONE.requestCode(42L),
            ReminderActions.Action.SNOOZE.requestCode(42L),
        )
    }

    @Test
    fun `Done on a one-shot completes it and Done on a repeating reminder skips one firing`() {
        val now = 1_700_000_500_000L
        val oneShot = reminder(kind = "task", days = emptyList(), triggerAt = 1_700_000_000_000L)
        val completed = ReminderActions.notificationDone(oneShot, now)
        assertTrue(completed.done)
        assertEquals(now, completed.completedAt)
        assertEquals(now, completed.lastFiredAt)

        val repeating = reminder()
        val skipped = ReminderActions.notificationDone(repeating, now)
        assertEquals(false, skipped.done)
        assertEquals(repeating.triggerAt, skipped.triggerAt)
        assertEquals(now, skipped.lastFiredAt)
    }
}
