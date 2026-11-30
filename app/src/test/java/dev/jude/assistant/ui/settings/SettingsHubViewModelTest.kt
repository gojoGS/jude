package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsHubViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        for (name in listOf("jude_appearance", "jude_voice", "jude_actions", "jude_events")) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        repository = SettingsRepository(context)
    }

    @Test
    fun `state combines repository values with the store snapshot`() {
        val snapshot = HubSnapshot(
            devices = HubDevices(paired = true, loaded = true, count = 3, lastSeenAt = 5L),
            briefings = HubBriefings(total = 2, enabledCount = 1, masterEnabled = true),
            automations = HubAutomations(total = 4, enabledCount = 0),
            spotify = HubSpotify(configured = true, connected = false),
            access = HubAccess(missing = 2, enabledTools = 7),
            screen = HubScreen(enabled = true, access = false, askEveryTime = true),
            maintenance = HubMaintenance(
                historyCount = 9,
                notificationRulesCount = 5,
                reliabilityReady = 3,
                roleAvailable = true,
                roleHeld = false,
            ),
        )
        val viewModel = SettingsHubViewModel(
            repository,
            object : SettingsHubData {
                override fun snapshot(): HubSnapshot = snapshot
            },
        )

        val state = viewModel.state.value
        assertEquals(JudeTheme.defaultValue, state.theme)
        assertEquals(3, state.devices.count)
        assertEquals(4, state.proactive.automations.total)
        assertEquals(7, state.actions.enabledTools)
        assertEquals(9, state.maintenance.historyCount)
        assertEquals(5, state.maintenance.notificationRulesCount)
        assertTrue(state.maintenance.roleAvailable)
    }
}
