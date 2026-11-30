package dev.jude.assistant.ui.conversations

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderLogic
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RemindersViewModelTest {

    private lateinit var context: Context
    private lateinit var gateway: FakeRemindersGateway
    private lateinit var viewModel: RemindersViewModel

    private val now = Instant.parse("2026-11-30T10:00:00Z").toEpochMilli()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        gateway = FakeRemindersGateway(now)
        viewModel = RemindersViewModel(gateway, context)
    }

    @Test
    fun `refresh maps tasks into buckets and timers into running rows`() {
        gateway.items = mutableListOf(
            reminder(id = 1, triggerAt = at("2026-11-30T12:00:00Z"), label = "Call landlord"),
            reminder(
                id = 2,
                triggerAt = at("2026-11-29T09:00:00Z"),
                label = "Old task",
                done = true,
                completedAt = at("2026-11-29T10:00:00Z"),
            ),
            reminder(
                id = 3,
                kind = ReminderLogic.KIND_TIMER,
                triggerAt = at("2026-11-30T11:00:00Z"),
                label = "Focus",
            ),
        )

        viewModel.refresh()

        val state = viewModel.state.value
        assertEquals(listOf("Call landlord", "Old task"), state.rows.map { it.title })
        assertEquals(
            listOf(ReminderBucket.Today, ReminderBucket.Done),
            state.rows.map { it.bucket },
        )
        assertTrue(state.rows.first().subtitle.contains("Task"))
        assertTrue(state.rows.first().subtitle.contains("today 12:00"))
        assertEquals(2, state.total)
        assertEquals(1, state.open)
        assertEquals("Focus", state.timers.single().title)
        assertEquals("Timer · 11:00", state.timers.single().subtitle)
    }

    @Test
    fun `creating a reminder stores it and arms its alarm`() {
        viewModel.add()
        viewModel.changeTitle("Pay rent")
        viewModel.changeNote("Before the first")

        viewModel.save()

        val saved = gateway.added.single()
        assertEquals("Pay rent", saved.label)
        assertEquals("Before the first", saved.note)
        assertEquals(ReminderLogic.KIND_TASK, saved.kind)
        assertTrue(saved.triggerAt > now)
        assertEquals(saved.id, gateway.scheduled.single().id)
        assertNull(viewModel.state.value.editor)
        assertEquals(1, viewModel.state.value.total)
    }

    @Test
    fun `editing a reminder cancels the old alarm and arms the new time`() {
        gateway.items = mutableListOf(reminder(id = 1, triggerAt = at("2026-11-30T12:00:00Z")))
        viewModel.refresh()

        viewModel.edit(viewModel.state.value.rows.single())
        viewModel.changeTitle("Renamed")
        viewModel.setTime(hour = 13, minute = 30)
        viewModel.save()

        assertTrue(gateway.added.isEmpty())
        assertEquals("Renamed", gateway.updated.last().label)
        assertEquals(listOf(1L), gateway.cancelled)
        assertEquals(at("2026-11-30T13:30:00Z"), gateway.scheduled.single().triggerAt)
    }

    @Test
    fun `deleting a reminder cancels its alarm and removes the row`() {
        gateway.items = mutableListOf(reminder(id = 1, triggerAt = at("2026-11-30T12:00:00Z")))
        viewModel.refresh()

        viewModel.requestDelete(viewModel.state.value.rows.single())
        viewModel.confirmDelete()

        assertEquals(listOf(1L), gateway.cancelled)
        assertEquals(listOf(1L), gateway.removed)
        assertNull(viewModel.state.value.delete)
        assertEquals(0, viewModel.state.value.total)
    }

    @Test
    fun `completing a reminder cancels the alarm and un-completing arms it again`() {
        gateway.items = mutableListOf(reminder(id = 1, triggerAt = at("2026-11-30T12:00:00Z")))
        viewModel.refresh()

        viewModel.toggle(viewModel.state.value.rows.single(), done = true)

        assertTrue(gateway.updated.last().done)
        assertEquals(listOf(1L), gateway.cancelled)
        assertTrue(gateway.scheduled.isEmpty())

        viewModel.toggle(viewModel.state.value.rows.first { it.done }, done = false)

        assertTrue(!gateway.updated.last().done)
        assertEquals(1L, gateway.scheduled.single().id)
    }

    @Test
    fun `a blank title keeps the editor open with its message`() {
        viewModel.add()
        viewModel.changeTitle("   ")

        viewModel.save()

        assertEquals(ReminderProblem.TitleMissing, viewModel.state.value.editor?.problem)
        assertTrue(gateway.added.isEmpty())
    }

    @Test
    fun `a note over the limit keeps the editor open with its message`() {
        viewModel.add()
        viewModel.changeTitle("Long note")
        viewModel.changeNote("x".repeat(ReminderLogic.MAX_NOTE + 1))

        viewModel.save()

        assertEquals(ReminderProblem.NoteTooLong, viewModel.state.value.editor?.problem)
        assertTrue(gateway.added.isEmpty())
    }

    private fun at(value: String): Long = Instant.parse(value).toEpochMilli()

    private fun reminder(
        id: Long,
        triggerAt: Long,
        kind: String = ReminderLogic.KIND_TASK,
        label: String = "",
        done: Boolean = false,
        completedAt: Long = 0L,
    ): Reminder = Reminder(
        id = id,
        kind = kind,
        triggerAt = triggerAt,
        label = label,
        done = done,
        completedAt = completedAt,
        createdAt = now,
    )

    private class FakeRemindersGateway(private val fixedNow: Long) : RemindersGateway {
        var items: MutableList<Reminder> = mutableListOf()
        val added = mutableListOf<Reminder>()
        val updated = mutableListOf<Reminder>()
        val removed = mutableListOf<Long>()
        val scheduled = mutableListOf<Reminder>()
        val cancelled = mutableListOf<Long>()

        override fun all(): List<Reminder> = items.sortedBy { it.triggerAt }

        override fun nextId(): Long = 500L

        override fun add(reminder: Reminder) {
            added += reminder
            items += reminder
        }

        override fun update(reminder: Reminder) {
            updated += reminder
            items = items.map { if (it.id == reminder.id) reminder else it }.toMutableList()
        }

        override fun remove(id: Long) {
            removed += id
            items.removeAll { it.id == id }
        }

        override fun schedule(reminder: Reminder) {
            scheduled += reminder
        }

        override fun cancel(id: Long) {
            cancelled += id
        }

        override fun now(): Long = fixedNow

        override fun zone(): ZoneId = ZoneId.of("UTC")
    }
}
