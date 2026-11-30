package dev.jude.assistant.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.theme.JudeTheme
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class SettingsHubState(
    val theme: JudeTheme,
    val connection: HubConnectionState,
    val devices: HubDevices,
    val voice: HubVoiceState,
    val proactive: HubProactiveState,
    val integrations: HubSpotify,
    val actions: HubAccess,
    val privacy: HubScreen,
    val maintenance: HubMaintenance,
)

data class HubConnectionState(
    val paired: Boolean,
    val serverName: String,
    val baseUrl: String,
)

data class HubVoiceState(val spokenReplies: Boolean, val autoSend: Boolean)

data class HubProactiveState(
    val briefings: HubBriefings,
    val automations: HubAutomations,
)

@HiltViewModel
class SettingsHubViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val data: SettingsHubData,
) : ViewModel() {

    private val refreshSignal = MutableStateFlow(0)

    val state: StateFlow<SettingsHubState> = combine(
        repository.observeTheme(),
        repository.observeConnection(),
        repository.observeSpokenReplies(),
        repository.observeAutoSend(),
        refreshSignal,
    ) { theme, connection, spokenReplies, autoSend, _ ->
        buildState(theme, connection.isConfigured, spokenReplies, autoSend)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = buildState(
            repository.theme(),
            repository.connection().isConfigured,
            repository.spokenReplies(),
            repository.autoSend(),
        ),
    )

    fun refresh() {
        refreshSignal.update { it + 1 }
    }

    private fun buildState(
        theme: JudeTheme,
        connected: Boolean,
        spokenReplies: Boolean,
        autoSend: Boolean,
    ): SettingsHubState {
        val snapshot = data.snapshot()
        val pairing = repository.pairing()
        return SettingsHubState(
            theme = theme,
            connection = HubConnectionState(
                paired = connected && pairing != null,
                serverName = pairing?.serverName.orEmpty(),
                baseUrl = pairing?.baseUrl.orEmpty(),
            ),
            devices = snapshot.devices,
            voice = HubVoiceState(spokenReplies = spokenReplies, autoSend = autoSend),
            proactive = HubProactiveState(
                briefings = snapshot.briefings,
                automations = snapshot.automations,
            ),
            integrations = snapshot.spotify,
            actions = snapshot.access,
            privacy = snapshot.screen,
            maintenance = snapshot.maintenance,
        )
    }
}
