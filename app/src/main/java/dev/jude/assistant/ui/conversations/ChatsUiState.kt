package dev.jude.assistant.ui.conversations

import androidx.compose.runtime.Immutable

/** One conversation prepared for the chats list, with its effective title and row subtitle. */
@Immutable
internal data class ChatsRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val active: Boolean,
    val pinned: Boolean,
)

/** The row whose long-press menu is open. */
@Immutable
internal data class ChatsActionTarget(
    val id: String,
    val title: String,
    val pinned: Boolean,
    val active: Boolean,
)

/** The rename editor, prefilled with the effective title. */
@Immutable
internal data class ChatsRename(val id: String, val input: String)

/** The delete confirmation for one conversation. */
@Immutable
internal data class ChatsDeleteTarget(val id: String, val title: String)

/** Plain text for the ACTION_SEND chooser; the route turns it into an intent. */
@Immutable
internal data class ConversationShare(val title: String, val text: String)

/**
 * Everything the chats pane renders: the already-filtered rows plus the query that produced them.
 *
 * The query is kept even while the debounced filter has not run yet, so the field never drops a
 * keystroke. [openConversationId] is set by "New conversation" and consumed by the route once it
 * has navigated, because the ViewModel has no business knowing about the back stack.
 */
@Immutable
internal data class ChatsUiState(
    val rows: List<ChatsRow> = emptyList(),
    val query: String = "",
    val actionSheet: ChatsActionTarget? = null,
    val rename: ChatsRename? = null,
    val delete: ChatsDeleteTarget? = null,
    val openConversationId: String? = null,
)
