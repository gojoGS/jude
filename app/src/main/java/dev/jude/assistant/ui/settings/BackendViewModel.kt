package dev.jude.assistant.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.backend.BackendSaveResult
import dev.jude.assistant.backend.BackendSource
import dev.jude.assistant.backend.BackendUrl
import dev.jude.assistant.backend.BackendUrlProblem
import dev.jude.assistant.backend.BackendUrlResult
import dev.jude.assistant.data.SettingsRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface BackendNotice {
    data object Saved : BackendNotice
    data class InvalidUrl(val problem: BackendUrlProblem) : BackendNotice
    data object MissingToken : BackendNotice
    data object Testing : BackendNotice
    data object TestOk : BackendNotice
    data object TestFailed : BackendNotice
}

data class BackendUiState(
    val url: String,
    val token: String,
    val source: BackendSource,
    val configured: Boolean,
    val notice: BackendNotice?,
)

@HiltViewModel
class BackendViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val prober: BackendProber,
) : ViewModel() {

    private val _state = MutableStateFlow(
        repository.connection().let { connection ->
            BackendUiState(
                url = connection.url,
                token = connection.token,
                source = connection.source,
                configured = connection.isConfigured,
                notice = null,
            )
        },
    )

    val state: StateFlow<BackendUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeConnection().collect { connection ->
                _state.update {
                    it.copy(
                        url = connection.url,
                        token = connection.token,
                        source = connection.source,
                        configured = connection.isConfigured,
                    )
                }
            }
        }
    }

    fun setUrl(url: String) {
        _state.update { it.copy(url = url) }
    }

    fun setToken(token: String) {
        _state.update { it.copy(token = token) }
    }

    fun save() {
        val current = _state.value
        viewModelScope.launch {
            val notice = when (val result = repository.saveConnection(current.url, current.token)) {
                is BackendSaveResult.Saved -> BackendNotice.Saved
                is BackendSaveResult.InvalidUrl -> BackendNotice.InvalidUrl(result.problem)
                BackendSaveResult.MissingToken -> BackendNotice.MissingToken
            }
            _state.update { it.copy(notice = notice) }
        }
    }

    fun test() {
        val current = _state.value
        when (val url = BackendUrl.normalize(current.url, allowHttp = BuildConfig.DEBUG)) {
            is BackendUrlResult.Invalid -> {
                _state.update { it.copy(notice = BackendNotice.InvalidUrl(url.problem)) }
            }
            is BackendUrlResult.Valid -> {
                if (current.token.trim().isEmpty()) {
                    _state.update { it.copy(notice = BackendNotice.MissingToken) }
                    return
                }
                _state.update { it.copy(notice = BackendNotice.Testing) }
                prober.probe(url.url, current.token.trim()) { reachable ->
                    _state.update {
                        it.copy(
                            notice = if (reachable) {
                                BackendNotice.TestOk
                            } else {
                                BackendNotice.TestFailed
                            },
                        )
                    }
                }
            }
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(notice = null) }
    }
}
