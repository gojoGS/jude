package dev.jude.assistant.ui.conversations

import androidx.compose.runtime.Immutable
import dev.jude.assistant.backend.KnowledgeSnapshot

/** Why the Knowledge tab could not show the backend's content. */
internal enum class KnowledgeError { Unpaired, Unreachable }

/** A validation problem shown inside the open knowledge dialog. */
internal enum class DialogProblem { Required, NoteNeedsBoth }

/** The knowledge editor or confirmation that is open over the tab. */
internal sealed interface KnowledgeDialog {

    data class EditMemory(
        val key: String,
        val value: String,
    ) : KnowledgeDialog

    data class EditSuggestion(
        val id: Long,
        val key: String,
        val value: String,
    ) : KnowledgeDialog

    /** A note; [originalTitle] is null when the note is new. */
    data class Note(
        val originalTitle: String?,
        val title: String,
        val body: String,
    ) : KnowledgeDialog

    data class AddItem(
        val list: String,
        val text: String,
    ) : KnowledgeDialog

    data class ConfirmDeleteMemory(val key: String) : KnowledgeDialog

    data class ConfirmDeleteNote(val title: String) : KnowledgeDialog
}

/** A write that failed after the dialog or row action closed. */
internal sealed interface KnowledgeNotice {
    data class SaveFailed(val reason: String?) : KnowledgeNotice
}

/**
 * The Knowledge tab state. [Loading] is only the first read; a refresh keeps the snapshot on
 * screen and reports its failure beside the content, the way the activity did.
 */
internal sealed interface KnowledgeUiState {

    data object Loading : KnowledgeUiState

    @Immutable
    data class Ready(
        val snapshot: KnowledgeSnapshot,
        val error: KnowledgeError? = null,
        val dialog: KnowledgeDialog? = null,
        val dialogProblem: DialogProblem? = null,
        val notice: KnowledgeNotice? = null,
    ) : KnowledgeUiState

    @Immutable
    data class Failed(val error: KnowledgeError) : KnowledgeUiState
}
