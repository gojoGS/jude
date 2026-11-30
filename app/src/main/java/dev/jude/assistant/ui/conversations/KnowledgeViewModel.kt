package dev.jude.assistant.ui.conversations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.backend.KnowledgeSnapshot
import dev.jude.contracts.ListDto
import dev.jude.contracts.ListItemDto
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionDto
import dev.jude.contracts.NoteDto
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The Knowledge tab: one backend read for suggestions, memories, notes, and lists, then the
 * mutations the tab exposes. A failed refresh keeps the last snapshot visible beside its error;
 * only a first load that fails replaces the tab with the retry state.
 */
@HiltViewModel
internal class KnowledgeViewModel @Inject constructor(
    private val gateway: KnowledgeGateway,
) : ViewModel() {

    private val _state = MutableStateFlow<KnowledgeUiState>(KnowledgeUiState.Loading)
    val state: StateFlow<KnowledgeUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    /** Tab selection and resume both land here; a load already in flight is left alone. */
    fun refresh() {
        if (loadJob?.isActive == true) return
        if (!gateway.isConfigured()) {
            markUnpaired()
            return
        }
        val current = _state.value as? KnowledgeUiState.Ready
        _state.value = current?.copy(error = null) ?: KnowledgeUiState.Loading
        loadJob = viewModelScope.launch {
            val result = runCatching { gateway.load() }.getOrElse { Result.failure(it) }
            result.fold(
                onSuccess = { snapshot -> _state.value = loaded(snapshot) },
                onFailure = { _state.value = failed() },
            )
        }
    }

    fun retry() {
        refresh()
    }

    // ------------------------------------------------------------------ dialogs

    fun editMemory(memory: MemoryDto) {
        openDialog(KnowledgeDialog.EditMemory(key = memory.key, value = memory.value))
    }

    fun editSuggestion(suggestion: MemorySuggestionDto) {
        openDialog(
            KnowledgeDialog.EditSuggestion(
                id = suggestion.id,
                key = suggestion.key,
                value = suggestion.value,
            ),
        )
    }

    fun addNote() {
        openDialog(KnowledgeDialog.Note(originalTitle = null, title = "", body = ""))
    }

    fun editNote(note: NoteDto) {
        openDialog(KnowledgeDialog.Note(originalTitle = note.title, title = note.title, body = note.body))
    }

    fun addListItem(list: ListDto) {
        openDialog(KnowledgeDialog.AddItem(list = list.name, text = ""))
    }

    fun deleteMemory(memory: MemoryDto) {
        openDialog(KnowledgeDialog.ConfirmDeleteMemory(memory.key))
    }

    fun deleteNote(note: NoteDto) {
        openDialog(KnowledgeDialog.ConfirmDeleteNote(note.title))
    }

    fun dismissDialog() {
        closeDialog()
    }

    fun changeDialogText(value: String) {
        updateDialog { dialog ->
            when (dialog) {
                is KnowledgeDialog.EditMemory -> dialog.copy(value = value)
                is KnowledgeDialog.EditSuggestion -> dialog.copy(value = value)
                is KnowledgeDialog.Note -> dialog.copy(title = value)
                is KnowledgeDialog.AddItem -> dialog.copy(text = value)
                is KnowledgeDialog.ConfirmDeleteMemory,
                is KnowledgeDialog.ConfirmDeleteNote,
                -> dialog
            }
        }
    }

    fun changeDialogBody(value: String) {
        updateDialog { dialog ->
            if (dialog is KnowledgeDialog.Note) dialog.copy(body = value) else dialog
        }
    }

    fun confirmDialog() {
        val ready = _state.value as? KnowledgeUiState.Ready ?: return
        when (val dialog = ready.dialog) {
            null -> Unit
            is KnowledgeDialog.EditMemory ->
                submitEdit(dialog.value) { value -> gateway.updateMemory(dialog.key, value) }

            is KnowledgeDialog.EditSuggestion ->
                submitEdit(dialog.value) { value -> gateway.acceptSuggestion(dialog.id, value) }

            is KnowledgeDialog.AddItem ->
                submitEdit(dialog.text) { value -> gateway.addListItem(dialog.list, value) }

            is KnowledgeDialog.Note -> submitNote(dialog)
            is KnowledgeDialog.ConfirmDeleteMemory -> {
                closeDialog()
                mutate { gateway.deleteMemory(dialog.key) }
            }

            is KnowledgeDialog.ConfirmDeleteNote -> {
                closeDialog()
                mutate { gateway.deleteNote(dialog.title) }
            }
        }
    }

    // ------------------------------------------------------------- row actions

    fun acceptSuggestion(suggestion: MemorySuggestionDto) {
        mutate { gateway.acceptSuggestion(suggestion.id, null) }
    }

    fun dismissSuggestion(suggestion: MemorySuggestionDto) {
        mutate { gateway.dismissSuggestion(suggestion.id) }
    }

    fun toggleItem(list: ListDto, item: ListItemDto, done: Boolean) {
        mutate { gateway.setItemDone(list.name, item.id, done) }
    }

    fun deleteItem(list: ListDto, item: ListItemDto) {
        mutate { gateway.deleteItem(list.name, item.id) }
    }

    // ------------------------------------------------------------------- state

    private fun loaded(snapshot: KnowledgeSnapshot): KnowledgeUiState {
        val current = _state.value as? KnowledgeUiState.Ready
            ?: return KnowledgeUiState.Ready(snapshot = snapshot)
        return current.copy(snapshot = snapshot, error = null, notice = null)
    }

    private fun failed(): KnowledgeUiState {
        val current = _state.value as? KnowledgeUiState.Ready
            ?: return KnowledgeUiState.Failed(KnowledgeError.Unreachable)
        return current.copy(error = KnowledgeError.Unreachable)
    }

    private fun markUnpaired() {
        val current = _state.value as? KnowledgeUiState.Ready
        _state.value = current?.copy(error = KnowledgeError.Unpaired)
            ?: KnowledgeUiState.Failed(KnowledgeError.Unpaired)
    }

    private fun openDialog(dialog: KnowledgeDialog) {
        updateReady { it.copy(dialog = dialog, dialogProblem = null, notice = null) }
    }

    private fun closeDialog() {
        updateReady { it.copy(dialog = null, dialogProblem = null) }
    }

    private fun updateDialog(block: (KnowledgeDialog) -> KnowledgeDialog) {
        updateReady { ready ->
            val dialog = ready.dialog ?: return@updateReady ready
            ready.copy(dialog = block(dialog), dialogProblem = null)
        }
    }

    private fun submitEdit(value: String, save: suspend (String) -> Result<Unit>) {
        val clean = value.trim()
        if (clean.isEmpty()) {
            problem(DialogProblem.Required)
            return
        }
        closeDialog()
        mutate { save(clean) }
    }

    private fun submitNote(dialog: KnowledgeDialog.Note) {
        val title = dialog.title.trim()
        val body = dialog.body.trim()
        if (title.isEmpty() || body.isEmpty()) {
            problem(DialogProblem.NoteNeedsBoth)
            return
        }
        closeDialog()
        viewModelScope.launch {
            val saved = runCatching { gateway.saveNote(title, body) }
                .getOrElse { Result.failure(it) }
            if (saved.isFailure) {
                showFailure(saved.exceptionOrNull())
                return@launch
            }
            val original = dialog.originalTitle
            if (original != null && original != title) {
                // Notes are keyed by title: save the renamed copy, then drop the old title.
                val removed = runCatching { gateway.deleteNote(original) }
                    .getOrElse { Result.failure(it) }
                if (removed.isFailure) {
                    showFailure(removed.exceptionOrNull())
                    return@launch
                }
            }
            refresh()
        }
    }

    private fun problem(problem: DialogProblem) {
        updateReady { it.copy(dialogProblem = problem) }
    }

    private fun mutate(block: suspend () -> Result<Unit>) {
        viewModelScope.launch {
            val result = runCatching { block() }.getOrElse { Result.failure(it) }
            result.fold(
                onSuccess = { refresh() },
                onFailure = { failure -> showFailure(failure) },
            )
        }
    }

    private fun showFailure(error: Throwable?) {
        updateReady { it.copy(notice = KnowledgeNotice.SaveFailed(error?.message)) }
    }

    private fun updateReady(block: (KnowledgeUiState.Ready) -> KnowledgeUiState.Ready) {
        val ready = _state.value as? KnowledgeUiState.Ready ?: return
        _state.value = block(ready)
    }
}
