package dev.jude.assistant.ui.conversations

import androidx.compose.runtime.Immutable
import dev.jude.contracts.ListDto
import dev.jude.contracts.ListItemDto
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionDto
import dev.jude.contracts.NoteDto

/** The two panes the history screen switches between. */
internal enum class ConversationsTab { Chats, Knowledge }

/** Everything the stateless screen needs, including which pane is showing. */
@Immutable
internal data class ConversationsScreenState(
    val tab: ConversationsTab = ConversationsTab.Chats,
    val chats: ChatsUiState = ChatsUiState(),
    val knowledge: KnowledgeUiState = KnowledgeUiState.Loading,
    val reminders: RemindersUiState = RemindersUiState(),
)

/** Chat rows, search, and the row menu/dialogs. */
@Immutable
internal data class ChatsActions(
    val changeQuery: (String) -> Unit = {},
    val clearQuery: () -> Unit = {},
    val openConversation: (String) -> Unit = {},
    val newConversation: () -> Unit = {},
    val openActions: (ChatsRow) -> Unit = {},
    val dismissActions: () -> Unit = {},
    val requestRename: (ChatsActionTarget) -> Unit = {},
    val changeRename: (String) -> Unit = {},
    val confirmRename: () -> Unit = {},
    val cancelRename: () -> Unit = {},
    val requestDelete: (ChatsActionTarget) -> Unit = {},
    val confirmDelete: () -> Unit = {},
    val cancelDelete: () -> Unit = {},
    val togglePin: (ChatsActionTarget) -> Unit = {},
    val share: (ChatsActionTarget) -> Unit = {},
)

/** Knowledge rows, suggestions, checkboxes, and the editor dialogs. */
@Immutable
internal data class KnowledgeActions(
    val retry: () -> Unit = {},
    val acceptSuggestion: (MemorySuggestionDto) -> Unit = {},
    val editSuggestion: (MemorySuggestionDto) -> Unit = {},
    val dismissSuggestion: (MemorySuggestionDto) -> Unit = {},
    val editMemory: (MemoryDto) -> Unit = {},
    val deleteMemory: (MemoryDto) -> Unit = {},
    val addNote: () -> Unit = {},
    val editNote: (NoteDto) -> Unit = {},
    val deleteNote: (NoteDto) -> Unit = {},
    val addListItem: (ListDto) -> Unit = {},
    val toggleItem: (ListDto, ListItemDto, Boolean) -> Unit = { _, _, _ -> },
    val deleteItem: (ListDto, ListItemDto) -> Unit = { _, _ -> },
    val changeDialogText: (String) -> Unit = {},
    val changeDialogBody: (String) -> Unit = {},
    val confirmDialog: () -> Unit = {},
    val dismissDialog: () -> Unit = {},
)

/** Local reminders and timers: row actions plus the editor and picker state changes. */
@Immutable
internal data class RemindersActions(
    val add: () -> Unit = {},
    val edit: (ReminderRow) -> Unit = {},
    val toggle: (ReminderRow, Boolean) -> Unit = { _, _ -> },
    val delete: (ReminderRow) -> Unit = {},
    val cancelTimer: (TimerRow) -> Unit = {},
    val changeTitle: (String) -> Unit = {},
    val changeNote: (String) -> Unit = {},
    val openPicker: (ReminderPicker) -> Unit = {},
    val closePicker: () -> Unit = {},
    val setDate: (Int, Int, Int) -> Unit = { _, _, _ -> },
    val setTime: (Int, Int) -> Unit = { _, _ -> },
    val setRepeatDay: (Int, Boolean) -> Unit = { _, _ -> },
    val confirmRepeat: () -> Unit = {},
    val save: () -> Unit = {},
    val dismissEditor: () -> Unit = {},
    val confirmDelete: () -> Unit = {},
    val dismissDelete: () -> Unit = {},
)

/** Screen-level actions: tab selection, back, and the two panes' own callbacks. */
@Immutable
internal data class ConversationsActions(
    val selectTab: (ConversationsTab) -> Unit = {},
    val back: () -> Unit = {},
    val chats: ChatsActions = ChatsActions(),
    val knowledge: KnowledgeActions = KnowledgeActions(),
    val reminders: RemindersActions = RemindersActions(),
)
