package dev.jude.assistant.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenAwarenessViewModelTest {

    private class FakeStore(
        var allowRead: Boolean = false,
        var ask: Boolean = true,
        var granted: Boolean = true,
        var connected: Boolean = true,
        var blocked: Set<String> = emptySet(),
    ) : ScreenAwarenessStore {
        override fun enabled(): Boolean = allowRead
        override fun askEveryTime(): Boolean = ask
        override fun accessibilityGranted(): Boolean = granted
        override fun serviceConnected(): Boolean = connected
        override fun blockedPackages(): Set<String> = blocked

        override fun setEnabled(enabled: Boolean) {
            allowRead = enabled
        }

        override fun setAskEveryTime(ask: Boolean) {
            this.ask = ask
        }

        override fun setBlockedPackages(packages: Set<String>) {
            blocked = packages
        }
    }

    @Test
    fun `access and blocked summaries follow the stored state`() {
        val store = FakeStore(blocked = setOf("com.example.one", "com.example.two"))
        val viewModel = ScreenAwarenessViewModel(store)

        assertEquals(ScreenAwarenessAccess.GRANTED, viewModel.state.value.access)
        assertEquals(2, viewModel.state.value.blockedCount)

        store.connected = false
        viewModel.refresh()
        assertEquals(ScreenAwarenessAccess.DISCONNECTED, viewModel.state.value.access)

        store.granted = false
        viewModel.refresh()
        assertEquals(ScreenAwarenessAccess.MISSING, viewModel.state.value.access)
    }

    @Test
    fun `enabling without the grant asks for access`() {
        val store = FakeStore(granted = false)
        val viewModel = ScreenAwarenessViewModel(store)

        viewModel.setEnabled(true)

        assertTrue(viewModel.state.value.enabled)
        assertTrue(viewModel.state.value.permissionPrompt)

        viewModel.dismissPermissionPrompt()

        assertTrue(viewModel.state.value.enabled)
        assertFalse(viewModel.state.value.permissionPrompt)
    }

    @Test
    fun `ask toggle and blocked package writes are reflected`() {
        val store = FakeStore()
        val viewModel = ScreenAwarenessViewModel(store)

        viewModel.setAskEveryTime(false)
        viewModel.setBlockedPackages(setOf("com.example.blocked"))

        assertFalse(viewModel.state.value.askEveryTime)
        assertFalse(store.ask)
        assertEquals(1, viewModel.state.value.blockedCount)
        assertEquals(setOf("com.example.blocked"), viewModel.blockedPackages())
    }
}
