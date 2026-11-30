package dev.jude.assistant.ui.rules

import dev.jude.assistant.automation.NotificationRule
import dev.jude.assistant.automation.NotificationRuleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationRulesViewModelTest {

    private class FakeStore : NotificationRuleStore {
        val rules = mutableListOf<NotificationRule>()
        val removed = mutableListOf<Int>()
        var acceptAdds = true

        override fun all(): List<NotificationRule> = rules.toList()

        override fun add(rule: NotificationRule): Boolean {
            if (!acceptAdds) return false
            rules.add(rule)
            return true
        }

        override fun update(index: Int, rule: NotificationRule): Boolean {
            if (index !in rules.indices) return false
            rules[index] = rule
            return true
        }

        override fun remove(index: Int): Boolean {
            if (index !in rules.indices) return false
            rules.removeAt(index)
            removed.add(index)
            return true
        }
    }

    private class FakeApps : RuleAppSource {
        val available = listOf(RuleAppChoice(label = "Alpha", packageName = "com.a"))
        val labels = mapOf("com.a" to "Alpha")

        override fun choices(existingPackages: List<String>): List<RuleAppChoice> = available

        override fun label(packageName: String): String = labels[packageName] ?: packageName
    }

    private class FakeQuietHours : RuleQuietHours {
        override fun startMinutes(): Int = 22 * 60

        override fun endMinutes(): Int = 7 * 60
    }

    private class FakeCapabilities : RuleCapabilities {
        override fun notificationAccess(): Boolean = true
    }

    private val store = FakeStore()
    private val apps = FakeApps()

    private fun viewModel() =
        NotificationRulesViewModel(store, apps, FakeQuietHours(), FakeCapabilities())

    @Test
    fun `rows map the app label, mode, sender, and note`() {
        store.rules.add(
            NotificationRule(
                packageName = "com.a",
                sender = "Ana",
                mode = NotificationRuleMode.MUTE,
                note = "why",
            ),
        )

        val row = viewModel().state.value.rules.single()

        assertEquals(0, row.index)
        assertEquals("Alpha", row.label)
        assertEquals("com.a", row.packageName)
        assertEquals(NotificationRuleMode.MUTE, row.mode)
        assertEquals("Ana", row.senderFilter)
        assertEquals("why", row.note)
    }

    @Test
    fun `the picker keeps its loaded order in the state`() {
        val model = viewModel()
        model.addRule()

        assertEquals(apps.available, model.state.value.picker?.choices)

        model.chooseApp("com.a")

        assertNull(model.state.value.picker)
        assertEquals("com.a", model.state.value.editor?.packageName)
        assertEquals("Alpha", model.state.value.editor?.label)
    }

    @Test
    fun `saving a new rule writes it and reports the notice`() {
        val model = viewModel()
        model.addRule()
        model.chooseApp("com.a")
        model.setEditorSender("Ana")
        model.setEditorNote("why")
        model.saveEditor()

        val saved = store.rules.single()
        assertEquals("com.a", saved.packageName)
        assertEquals("Ana", saved.sender)
        assertEquals("why", saved.note)
        assertEquals(NotificationRuleNotice.SAVED, model.state.value.notice)
        assertNull(model.state.value.editor)
    }

    @Test
    fun `a full list keeps the editor open with the cap error`() {
        store.acceptAdds = false
        val model = viewModel()
        model.addRule()
        model.chooseApp("com.a")
        model.saveEditor()

        assertEquals(RuleEditorError.CAP_REACHED, model.state.value.editor?.error)
        assertNull(model.state.value.notice)
    }

    @Test
    fun `a long sender is rejected before the store is called`() {
        val model = viewModel()
        model.addRule()
        model.chooseApp("com.a")
        model.setEditorSender("x".repeat(81))
        model.saveEditor()

        assertEquals(RuleEditorError.SENDER_TOO_LONG, model.state.value.editor?.error)
        assertTrue(store.rules.isEmpty())
    }

    @Test
    fun `a typed package reaches the editor when the app is not installed`() {
        val model = viewModel()
        model.addRule()
        model.openPackagePrompt()
        model.setPackageInput("com.unknown")
        model.submitPackage()

        assertEquals("com.unknown", model.state.value.editor?.packageName)
        assertEquals("com.unknown", model.state.value.editor?.label)
        assertNull(model.state.value.picker)
    }

    @Test
    fun `deleting a rule removes it by position and reports the notice`() {
        store.rules.add(NotificationRule(packageName = "com.a"))
        val model = viewModel()

        model.requestDelete(0)
        model.confirmDelete()

        assertTrue(store.rules.isEmpty())
        assertEquals(listOf(0), store.removed)
        assertEquals(NotificationRuleNotice.DELETED, model.state.value.notice)
    }

    @Test
    fun `quiet hours and notification access come from their seams`() {
        val state = viewModel().state.value

        assertEquals(22 * 60, state.quietStartMinutes)
        assertEquals(7 * 60, state.quietEndMinutes)
        assertTrue(state.notificationAccess)
    }
}
