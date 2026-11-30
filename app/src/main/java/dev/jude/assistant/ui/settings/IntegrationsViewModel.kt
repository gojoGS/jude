package dev.jude.assistant.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.backend.BackendSource
import dev.jude.assistant.data.SettingsRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class IntegrationsUiState(
    val spotifyConfigured: Boolean,
    val spotifyConnected: Boolean,
    val backendUrl: String,
    val backendSource: BackendSource,
    val backendConfigured: Boolean,
)

@HiltViewModel
class IntegrationsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val spotify: SpotifyIntegration,
) : ViewModel() {

    private val refreshSignal = MutableStateFlow(0)

    val state: StateFlow<IntegrationsUiState> = combine(
        repository.observeConnection(),
        refreshSignal,
    ) { connection, _ ->
        IntegrationsUiState(
            spotifyConfigured = spotify.configured(),
            spotifyConnected = spotify.connected(),
            backendUrl = connection.url,
            backendSource = connection.source,
            backendConfigured = connection.isConfigured,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = IntegrationsUiState(
            spotifyConfigured = spotify.configured(),
            spotifyConnected = spotify.connected(),
            backendUrl = repository.connection().url,
            backendSource = repository.connection().source,
            backendConfigured = repository.connection().isConfigured,
        ),
    )

    fun refresh() {
        refreshSignal.update { it + 1 }
    }

    fun disconnectSpotify() {
        spotify.disconnect()
        refresh()
    }
}
