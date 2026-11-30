package dev.jude.assistant.ui.mcp

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.backend.McpServerRow
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
internal class McpViewModel @Inject constructor(
    private val gateway: McpGateway,
) : ViewModel() {

    private val _state = MutableStateFlow<McpUiState>(McpUiState.Loading)
    val state: StateFlow<McpUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var skipFirstResume = true

    init {
        load()
    }

    fun retry() {
        load()
    }

    /** Reload when the screen is resumed again, but never alongside the initial load. */
    fun onResume() {
        if (skipFirstResume) {
            skipFirstResume = false
            return
        }
        if (loadJob?.isActive == true) return
        load()
    }

    fun addServer() {
        updateReady { it.copy(form = McpForm(), notice = null) }
    }

    fun editServer(server: McpServerRow) {
        updateReady {
            it.copy(
                form = McpForm(
                    serverId = server.id,
                    name = server.name,
                    url = server.url,
                    hadToken = server.hasToken,
                ),
                notice = null,
            )
        }
    }

    fun dismissForm() {
        updateReady { it.copy(form = null) }
    }

    fun updateName(value: String) {
        updateForm { it.copy(name = value) }
    }

    fun updateUrl(value: String) {
        updateForm { it.copy(url = value) }
    }

    fun updateToken(value: String) {
        updateForm { it.copy(token = value) }
    }

    fun submitForm() {
        val form = (_state.value as? McpUiState.Ready)?.form ?: return
        if (form.saving) return
        val name = form.name.trim()
        val url = form.url.trim()
        if (name.isEmpty() || url.isEmpty()) {
            updateForm { it.copy(error = McpFormError.Required) }
            return
        }
        val token = form.token.trim().takeIf { it.isNotEmpty() }
        updateForm { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val result = if (form.serverId == null) {
                gateway.add(name, url, token)
            } else {
                gateway.update(form.serverId, name = name, url = url, token = token)
            }
            result.fold(
                onSuccess = {
                    updateReady { it.copy(form = null) }
                    load(McpNotice.Saved)
                },
                onFailure = { failure ->
                    updateForm {
                        it.copy(
                            saving = false,
                            error = McpFormError.Message(failure.message),
                        )
                    }
                },
            )
        }
    }

    fun requestDelete(server: McpServerRow) {
        updateReady { it.copy(deleting = server, notice = null) }
    }

    fun cancelDelete() {
        updateReady { it.copy(deleting = null) }
    }

    fun confirmDelete() {
        val server = (_state.value as? McpUiState.Ready)?.deleting ?: return
        updateReady { it.copy(deleting = null) }
        viewModelScope.launch {
            gateway.delete(server.id).fold(
                onSuccess = { load(McpNotice.Deleted) },
                onFailure = { failure ->
                    updateReady {
                        it.copy(notice = McpNotice.DeleteFailed(failure.message))
                    }
                },
            )
        }
    }

    fun setEnabled(server: McpServerRow, enabled: Boolean) {
        if (server.enabled == enabled) return
        viewModelScope.launch {
            gateway.update(server.id, enabled = enabled).fold(
                onSuccess = { load() },
                onFailure = { failure ->
                    updateReady {
                        it.copy(notice = McpNotice.ToggleFailed(failure.message))
                    }
                },
            )
        }
    }

    fun restart() {
        viewModelScope.launch {
            gateway.restart().fold(
                onSuccess = { message -> updateReady { it.copy(notice = McpNotice.RestartDone(message)) } },
                onFailure = { failure ->
                    updateReady {
                        it.copy(notice = McpNotice.RestartFailed(failure.message.orEmpty()))
                    }
                },
            )
        }
    }

    private fun load(notice: McpNotice? = null) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (!gateway.isPaired()) {
                _state.value = McpUiState.Ready(paired = false, notice = notice)
                return@launch
            }
            val previous = _state.value as? McpUiState.Ready
            _state.value = McpUiState.Ready(
                paired = true,
                servers = previous?.servers.orEmpty(),
                loading = true,
                notice = notice,
            )
            val result = runCatching { gateway.list() }.getOrElse { Result.failure(it) }
            val ready = _state.value as? McpUiState.Ready ?: return@launch
            _state.value = result.fold(
                onSuccess = {
                    ready.copy(servers = it, loading = false, error = null, notice = notice)
                },
                onFailure = {
                    ready.copy(
                        servers = emptyList(),
                        loading = false,
                        error = it.message ?: "",
                        notice = notice,
                    )
                },
            )
        }
    }

    private fun updateForm(block: (McpForm) -> McpForm) {
        updateReady { ready ->
            val form = ready.form ?: return@updateReady ready
            ready.copy(form = block(form))
        }
    }

    private fun updateReady(block: (McpUiState.Ready) -> McpUiState.Ready) {
        val ready = _state.value as? McpUiState.Ready ?: return
        _state.value = block(ready)
    }
}
