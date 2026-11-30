package dev.jude.assistant.ui.briefings

import dev.jude.assistant.briefing.Briefing
import dev.jude.assistant.briefing.BriefingRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BriefingsViewModelTest {

    private class FakeRepository : BriefingRepository {
        val items = mutableListOf<Briefing>()
        val runs = mutableMapOf<Long, BriefingRun>()
        var master = false
        var quietStart = 22 * 60
        var quietEnd = 7 * 60
        var nextId = 100L
        var rename: Triple<Long, String, String>? = null

        override fun all(): List<Briefing> =
            items.sortedWith(compareBy({ it.hour }, { it.minute }, { it.name }))

        override fun get(id: Long): Briefing? = items.firstOrNull { it.id == id }

        override fun add(briefing: Briefing) {
            items.add(briefing)
        }

        override fun update(briefing: Briefing) {
            val index = items.indexOfFirst { it.id == briefing.id }
            if (index >= 0) items[index] = briefing
        }

        override fun remove(id: Long) {
            items.removeAll { it.id == id }
            runs.remove(id)
        }

        override fun nextId(): Long = nextId

        override fun enabled(): Boolean = master

        override fun setEnabled(enabled: Boolean) {
            master = enabled
        }

        override fun quietStartMinutes(): Int = quietStart

        override fun quietEndMinutes(): Int = quietEnd

        override fun setQuietHours(startMinutes: Int, endMinutes: Int) {
            quietStart = startMinutes
            quietEnd = endMinutes
        }

        override fun run(id: Long): BriefingRun? = runs[id]

        override suspend fun renamePinnedConversation(id: Long, oldName: String, newName: String) {
            rename = Triple(id, oldName, newName)
        }
    }

    private class FakeAlarms : BriefingAlarms {
        val scheduled = mutableListOf<Briefing>()
        val cancelled = mutableListOf<Long>()
        var rescheduled = 0
        var cancelledAll = 0

        override fun scheduleNext(briefing: Briefing) {
            scheduled.add(briefing)
        }

        override fun cancel(id: Long) {
            cancelled.add(id)
        }

        override fun rescheduleAll() {
            rescheduled++
        }

        override fun cancelAll() {
            cancelledAll++
        }
    }

    private class FakeCapabilities(
        var notifications: Boolean = true,
        var permission: Boolean = false,
        var exact: Boolean = true,
    ) : BriefingCapabilities {
        override fun notificationsEnabled(): Boolean = notifications

        override fun notificationsPermissionGranted(): Boolean = permission

        override fun exactAlarmsAllowed(): Boolean = exact
    }

    private val repository = FakeRepository()
    private val alarms = FakeAlarms()
    private val capabilities = FakeCapabilities()

    private fun viewModel() = BriefingsViewModel(repository, alarms, capabilities)

    @Test
    fun `rows map the schedule, interrupt flag, and capped last run`() {
        repository.items.add(
            Briefing(
                id = 1,
                name = "Morning",
                hour = 7,
                minute = 5,
                days = listOf(1, 2, 3, 4, 5),
                enabled = true,
                interrupt = true,
            ),
        )
        repository.runs[1] = BriefingRun(at = 123L, outcome = BriefingRun.FAILED, detail = "x".repeat(80))

        val row = viewModel().state.value.briefings.single()

        assertEquals("Morning", row.name)
        assertEquals("07:05", row.timeLabel)
        assertEquals("Mon–Fri", row.daysLabel)
        assertTrue(row.enabled)
        assertTrue(row.interrupt)
        assertEquals(BriefingRunOutcome.FAILED, row.lastRun?.outcome)
        assertEquals(60, row.lastRun?.detail?.length)
    }

    @Test
    fun `saving the first briefing enables the feature, arms an alarm, and asks for notifications`() {
        val model = viewModel()
        model.addBriefing()
        model.setEditorName("Morning")
        model.setEditorPrompt("Brief me")
        model.saveEditor()

        assertEquals(1, repository.items.size)
        assertTrue(repository.master)
        assertEquals(listOf(100L), alarms.scheduled.map { it.id })
        assertTrue(model.state.value.pendingNotificationPermission)
        assertNull(model.state.value.editor)
    }

    @Test
    fun `saving a disabled briefing cancels instead of arming`() {
        val model = viewModel()
        model.addBriefing()
        model.setEditorName("Morning")
        model.setEditorPrompt("Brief me")
        model.setEditorEnabled(false)
        model.saveEditor()

        assertEquals(listOf(100L), alarms.cancelled)
        assertTrue(alarms.scheduled.isEmpty())
    }

    @Test
    fun `deleting a briefing cancels its alarm and removes it`() {
        repository.items.add(Briefing(id = 7, name = "Old", prompt = "p"))
        val model = viewModel()

        model.requestDelete(7)
        model.confirmDelete()

        assertEquals(listOf(7L), alarms.cancelled)
        assertTrue(repository.items.isEmpty())
    }

    @Test
    fun `master switch off cancels every alarm`() {
        viewModel().setMasterEnabled(false)
        assertEquals(1, alarms.cancelledAll)
    }

    @Test
    fun `an out-of-range time is rejected before any write`() {
        val model = viewModel()
        model.addBriefing()
        model.setEditorName("Morning")
        model.setEditorPrompt("Brief me")
        model.setEditorTime(25, 61)
        model.saveEditor()

        assertEquals(BriefingEditorError.TIME_INVALID, model.state.value.editor?.error)
        assertTrue(repository.items.isEmpty())
        assertTrue(alarms.scheduled.isEmpty())
    }

    @Test
    fun `renaming a briefing updates the pinned conversation`() {
        repository.items.add(Briefing(id = 5, name = "Old", prompt = "p"))
        val model = viewModel()
        model.editBriefing(5)
        model.setEditorName("New")
        model.saveEditor()

        assertEquals(Triple(5L, "Old", "New"), repository.rename)
    }

    @Test
    fun `quiet hour edits keep the other bound`() {
        val model = viewModel()
        model.setQuietStart(21 * 60)
        model.setQuietEnd(6 * 60)

        assertEquals(21 * 60, repository.quietStart)
        assertEquals(6 * 60, repository.quietEnd)
        assertFalse(model.state.value.enabled)
    }
}
