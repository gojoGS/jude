package dev.jude.assistant.ui.automations

import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationAction
import dev.jude.assistant.automation.AutomationRepeat
import dev.jude.assistant.automation.AutomationTrigger
import dev.jude.assistant.ui.settings.MainDispatcherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutomationsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun `the list maps trigger, action, and last run for every row`() {
        val gateway = FakeGateway()
        gateway.records += morning()
        val viewModel = AutomationsViewModel(gateway)

        val row = viewModel.state.value.rows.single()

        assertEquals(1L, row.id)
        assertEquals("Morning", row.title)
        assertTrue(row.summary.contains("Every day at 07:00"))
        assertTrue(row.summary.contains("Notify \"Wake\""))
        assertTrue(row.lastRun.contains("Ran"))
        assertTrue(row.enabled)
    }

    @Test
    fun `disabling writes through the gateway and updates the row`() {
        val gateway = FakeGateway()
        gateway.records += morning()
        val viewModel = AutomationsViewModel(gateway)

        viewModel.toggleEnabled(1L, false)

        assertEquals(listOf(1L to false), gateway.enabledCalls)
        assertTrue(!viewModel.state.value.rows.single().enabled)
    }

    @Test
    fun `a notification trigger without a package is rejected in the draft`() {
        val gateway = FakeGateway()
        val viewModel = AutomationsViewModel(gateway)

        viewModel.openEditor(null)
        viewModel.updateDraft {
            it.copy(title = "Night", triggerKind = TriggerKind.NOTIFICATION)
        }
        viewModel.save()

        val error = viewModel.state.value.editor?.error
        assertTrue(error is AutomationEditorError.Validation)
        assertTrue((error as AutomationEditorError.Validation).message.contains("package name"))
        assertTrue(gateway.added.isEmpty())
    }

    @Test
    fun `a wifi trigger without an ssid is rejected in the draft`() {
        val gateway = FakeGateway()
        val viewModel = AutomationsViewModel(gateway)

        viewModel.openEditor(null)
        viewModel.updateDraft { it.copy(title = "Home", triggerKind = TriggerKind.WIFI) }
        viewModel.save()

        val error = viewModel.state.value.editor?.error
        assertTrue(error is AutomationEditorError.Validation)
        assertTrue((error as AutomationEditorError.Validation).message.contains("SSID"))
    }

    @Test
    fun `a notify action without a title is rejected in the draft`() {
        val gateway = FakeGateway()
        val viewModel = AutomationsViewModel(gateway)

        viewModel.openEditor(null)
        viewModel.updateDraft {
            it.copy(title = "Night", triggerKind = TriggerKind.MANUAL)
        }
        viewModel.save()

        val error = viewModel.state.value.editor?.error
        assertTrue(error is AutomationEditorError.Validation)
        assertTrue((error as AutomationEditorError.Validation).message.contains("notification action"))
    }

    @Test
    fun `saving a valid draft adds and schedules it`() {
        val gateway = FakeGateway()
        val viewModel = AutomationsViewModel(gateway)

        viewModel.openEditor(null)
        viewModel.updateDraft { it.copy(title = "Wake up", notifyTitle = "Wake") }
        viewModel.save()

        assertEquals(1, gateway.added.size)
        assertEquals(1, gateway.scheduled.size)
        assertEquals("Wake up", gateway.scheduled.single().title)
        assertNull(viewModel.state.value.editor)
        assertEquals(1, viewModel.state.value.rows.size)
        assertTrue(viewModel.state.value.requestNotificationPermission)
    }

    @Test
    fun `deleting unschedules through the gateway`() {
        val gateway = FakeGateway()
        gateway.records += morning()
        val viewModel = AutomationsViewModel(gateway)

        viewModel.openEditor(1L)
        assertNotNull(viewModel.state.value.editor)
        viewModel.delete()

        assertEquals(listOf(1L), gateway.deleted)
        assertNull(viewModel.state.value.editor)
        assertTrue(viewModel.state.value.rows.isEmpty())
    }

    private fun morning(): Automation = Automation(
        id = 1L,
        title = "Morning",
        enabled = true,
        trigger = AutomationTrigger.Time(AutomationRepeat.DAILY, hour = 7, minute = 0),
        action = AutomationAction.Notify(title = "Wake", body = "Start the day"),
        lastRunAt = 1_700_000_000_000L,
        lastStatus = "Ran",
        createdAt = 1_600_000_000_000L,
    )

    private class FakeGateway : AutomationsGateway {

        val records = mutableListOf<Automation>()
        val added = mutableListOf<Automation>()
        val updated = mutableListOf<Automation>()
        val scheduled = mutableListOf<Automation>()
        val enabledCalls = mutableListOf<Pair<Long, Boolean>>()
        val deleted = mutableListOf<Long>()
        var capabilities = AutomationsCapabilities(postNotificationsGranted = false)
        var addResult = true

        override fun load(): List<Automation> = records.sortedBy { it.title }

        override fun capabilities(): AutomationsCapabilities = capabilities

        override fun nextId(): Long = 99L

        override fun add(automation: Automation): Boolean {
            if (!addResult) return false
            records += automation
            added += automation
            return true
        }

        override fun update(automation: Automation) {
            records.replaceAll { if (it.id == automation.id) automation else it }
            updated += automation
        }

        override fun applyScheduling(automation: Automation) {
            scheduled += automation
        }

        override fun setEnabled(id: Long, enabled: Boolean) {
            enabledCalls += id to enabled
            records.replaceAll { if (it.id == id) it.copy(enabled = enabled) else it }
        }

        override fun delete(id: Long) {
            deleted += id
            records.removeAll { it.id == id }
        }

        override fun runNow(id: Long): String = "Ran it"

        override fun armStale(onChanged: () -> Unit) = Unit
    }
}
