package dev.jude.assistant.ui.conversations

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.R
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationDrafts
import dev.jude.assistant.conversation.ConversationExport
import dev.jude.assistant.conversation.ConversationListEntry
import dev.jude.assistant.conversation.ConversationListModel
import dev.jude.assistant.conversation.ConversationSummary
import dev.jude.assistant.data.ConversationPolicy
import dev.jude.assistant.data.ConversationRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How long the search field waits after a keystroke before the rows are filtered. */
private const val SEARCH_DEBOUNCE_MS = 200L

/**
 * The chats pane: local history first, then the backend's newer snapshots and titles.
 *
 * Every entry is pruned and re-read the way the activity did on `onResume`, then the local list is
 * drawn before [ChatsGateway.pull] runs, so an offline phone still shows its history immediately.
 * Search is a filtered projection of the same entries, never a change to them.
 */
@HiltViewModel
internal class ChatsViewModel @Inject constructor(
    private val repository: ConversationRepository,
    private val gateway: ChatsGateway,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatsUiState())
    val state: StateFlow<ChatsUiState> = _state.asStateFlow()

    private var entries: List<ConversationListEntry> = emptyList()
    private var activeId: String = ""
    private var searchJob: Job? = null
    private var refreshJob: Job? = null

    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    private val dateFormat = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())

    /** Entry and resume refresh: prune, draw, pull, then adopt the backend's titles. */
    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            // A thread opened and never used is not history, even the one the user is in.
            repository.pruneEmpty(keepId = null)
            reload()
            if (gateway.pull()) reload()
            if (gateway.syncTitles()) reload()
        }
    }

    // ------------------------------------------------------------------ search

    fun setQuery(value: String) {
        _state.update { it.copy(query = value) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            _state.update { it.copy(rows = visibleRows(it.query)) }
        }
    }

    fun clearQuery() {
        searchJob?.cancel()
        _state.update { it.copy(query = "", rows = visibleRows("")) }
    }

    // ------------------------------------------------------------------- rows

    fun openConversation(id: String) {
        viewModelScope.launch {
            repository.select(id)
            repository.pruneEmpty(keepId = id)
            reload()
        }
    }

    /**
     * Opens a fresh thread unless the active one is still untouched, in which case the user is
     * already in the new conversation and a second stub would be noise.
     */
    fun newConversation() {
        viewModelScope.launch {
            val current = gateway.active()
            if (ConversationPolicy.isUntouchedEmpty(current, gateway.draft(current.id) != null)) {
                _state.update { it.copy(openConversationId = current.id) }
                return@launch
            }
            val created = repository.create()
            _state.update { it.copy(openConversationId = created.id) }
        }
    }

    /** The route has opened [ChatsUiState.openConversationId]; clear it so recomposition is quiet. */
    fun navigationHandled() {
        _state.update { it.copy(openConversationId = null) }
    }

    /**
     * The share text for one conversation. The list row carries no transcript any more, so this
     * reads the stored conversation when the user asks to share it and nothing otherwise.
     */
    suspend fun sharePayload(id: String): ConversationShare? {
        val entry = entries.firstOrNull { it.id == id } ?: return null
        val stored = repository.observe(id).first() ?: return null
        val text = ConversationExport.build(
            title = entry.title,
            updatedAt = entry.updatedAt,
            messages = stored.messages,
        )
        return ConversationShare(entry.title, text)
    }

    // ----------------------------------------------------------------- actions

    fun openActions(row: ChatsRow) {
        _state.update {
            it.copy(actionSheet = ChatsActionTarget(row.id, row.title, row.pinned, row.active))
        }
    }

    fun dismissActions() {
        _state.update { it.copy(actionSheet = null) }
    }

    fun requestRename(target: ChatsActionTarget) {
        _state.update {
            it.copy(actionSheet = null, rename = ChatsRename(target.id, target.title))
        }
    }

    fun changeRename(value: String) {
        _state.update { state ->
            state.rename?.let { state.copy(rename = it.copy(input = value)) } ?: state
        }
    }

    fun confirmRename() {
        val rename = _state.value.rename ?: return
        _state.update { it.copy(rename = null) }
        viewModelScope.launch {
            repository.setTitleOverride(rename.id, rename.input)
            reload()
            // A blank title drops the override, so the synced OpenCode title comes back.
            if (rename.input.isBlank() && gateway.syncTitles()) reload()
        }
    }

    fun cancelRename() {
        _state.update { it.copy(rename = null) }
    }

    fun requestDelete(target: ChatsActionTarget) {
        _state.update {
            it.copy(actionSheet = null, delete = ChatsDeleteTarget(target.id, target.title))
        }
    }

    fun confirmDelete() {
        val target = _state.value.delete ?: return
        _state.update { it.copy(delete = null) }
        viewModelScope.launch {
            gateway.delete(target.id)
            reload()
        }
    }

    fun cancelDelete() {
        _state.update { it.copy(delete = null) }
    }

    fun togglePin(target: ChatsActionTarget) {
        _state.update { it.copy(actionSheet = null) }
        viewModelScope.launch {
            gateway.setPinned(target.id, !target.pinned)
            reload()
        }
    }

    // ------------------------------------------------------------------- state

    private suspend fun reload() {
        activeId = gateway.activeId()
        val summaries = gateway.summaries()
        val drafts = summaries
            .filterNot { it.hasRows }
            .associate { it.id to gateway.draft(it.id) }
        entries = ConversationListModel.entries(
            summaries = summaries,
            subtitle = { summary -> subtitle(summary, drafts[summary.id]) },
        )
        _state.update { it.copy(rows = visibleRows(it.query)) }
    }

    private fun visibleRows(query: String): List<ChatsRow> =
        ConversationListModel.filter(entries, query).map(::toRow)

    private fun toRow(entry: ConversationListEntry): ChatsRow = ChatsRow(
        id = entry.id,
        title = entry.title,
        subtitle = entry.subtitle,
        active = entry.id == activeId,
        pinned = entry.pinned,
    )

    /** "3 messages · 14:05", or the saved draft when the thread has no turns yet. */
    private fun subtitle(summary: ConversationSummary, draft: String?): String {
        val count = summary.turnCount
        val turns = if (count == 0) {
            emptyTurnsLabel(draft)
        } else {
            context.resources.getQuantityString(R.plurals.conversation_message_count, count, count)
        }
        return context.getString(
            R.string.conversations_row_summary,
            turns,
            timestamp(summary.updatedAt),
        )
    }

    private fun emptyTurnsLabel(draft: String?): String {
        if (draft == null) return context.getString(R.string.conversation_no_messages)
        return context.getString(R.string.conversation_draft_preview, ConversationDrafts.preview(draft))
    }

    private fun timestamp(at: Long): String {
        val zone = ZoneId.systemDefault()
        val then = Instant.ofEpochMilli(at).atZone(zone)
        val format = if (then.toLocalDate() == LocalDate.now(zone)) timeFormat else dateFormat
        return format.format(then)
    }
}
