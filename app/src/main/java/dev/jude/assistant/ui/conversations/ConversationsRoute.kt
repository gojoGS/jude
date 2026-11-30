package dev.jude.assistant.ui.conversations

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.R
import kotlinx.coroutines.launch

/**
 * The history destination: wires the three ViewModels, the tab selection, the resume refresh, and
 * the host-side share chooser. Navigation stays in the graph; the screen only reports a
 * conversation id.
 */
@Composable
internal fun ConversationsRoute(
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    chatsViewModel: ChatsViewModel = hiltViewModel(),
    knowledgeViewModel: KnowledgeViewModel = hiltViewModel(),
    remindersViewModel: RemindersViewModel = hiltViewModel(),
) {
    val chats by chatsViewModel.state.collectAsStateWithLifecycle()
    val knowledge by knowledgeViewModel.state.collectAsStateWithLifecycle()
    val reminders by remindersViewModel.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(ConversationsTab.Chats) }
    val context = LocalContext.current

    val currentTab by rememberUpdatedState(tab)
    LifecycleResumeEffect(Unit) {
        // Back from a conversation or settings: prune and re-pull, and reload knowledge if shown.
        chatsViewModel.refresh()
        if (currentTab == ConversationsTab.Knowledge) {
            knowledgeViewModel.refresh()
            remindersViewModel.refresh()
        }
        onPauseOrDispose { }
    }

    LaunchedEffect(chats.openConversationId) {
        val id = chats.openConversationId ?: return@LaunchedEffect
        chatsViewModel.navigationHandled()
        onOpenConversation(id)
    }

    val shareScope = rememberCoroutineScope()
    val share = remember(chatsViewModel, context, shareScope) {
        { target: ChatsActionTarget ->
            // The row carries no transcript; share reads the conversation on demand.
            shareScope.launch {
                chatsViewModel.sharePayload(target.id)?.let { payload ->
                    shareConversation(context, payload)
                }
            }
            Unit
        }
    }
    val chatsActions = remember(chatsViewModel, onOpenConversation, share) {
        ChatsActions(
            changeQuery = chatsViewModel::setQuery,
            clearQuery = chatsViewModel::clearQuery,
            openConversation = { id ->
                chatsViewModel.openConversation(id)
                onOpenConversation(id)
            },
            newConversation = chatsViewModel::newConversation,
            openActions = chatsViewModel::openActions,
            dismissActions = chatsViewModel::dismissActions,
            requestRename = chatsViewModel::requestRename,
            changeRename = chatsViewModel::changeRename,
            confirmRename = chatsViewModel::confirmRename,
            cancelRename = chatsViewModel::cancelRename,
            requestDelete = chatsViewModel::requestDelete,
            confirmDelete = chatsViewModel::confirmDelete,
            cancelDelete = chatsViewModel::cancelDelete,
            togglePin = chatsViewModel::togglePin,
            share = share,
        )
    }
    val knowledgeActions = remember(knowledgeViewModel) {
        KnowledgeActions(
            retry = knowledgeViewModel::retry,
            acceptSuggestion = knowledgeViewModel::acceptSuggestion,
            editSuggestion = knowledgeViewModel::editSuggestion,
            dismissSuggestion = knowledgeViewModel::dismissSuggestion,
            editMemory = knowledgeViewModel::editMemory,
            deleteMemory = knowledgeViewModel::deleteMemory,
            addNote = knowledgeViewModel::addNote,
            editNote = knowledgeViewModel::editNote,
            deleteNote = knowledgeViewModel::deleteNote,
            addListItem = knowledgeViewModel::addListItem,
            toggleItem = knowledgeViewModel::toggleItem,
            deleteItem = knowledgeViewModel::deleteItem,
            changeDialogText = knowledgeViewModel::changeDialogText,
            changeDialogBody = knowledgeViewModel::changeDialogBody,
            confirmDialog = knowledgeViewModel::confirmDialog,
            dismissDialog = knowledgeViewModel::dismissDialog,
        )
    }
    val remindersActions = remember(remindersViewModel) {
        RemindersActions(
            add = remindersViewModel::add,
            edit = remindersViewModel::edit,
            toggle = remindersViewModel::toggle,
            delete = remindersViewModel::requestDelete,
            cancelTimer = remindersViewModel::cancelTimer,
            changeTitle = remindersViewModel::changeTitle,
            changeNote = remindersViewModel::changeNote,
            openPicker = remindersViewModel::openPicker,
            closePicker = remindersViewModel::closePicker,
            setDate = remindersViewModel::setDate,
            setTime = remindersViewModel::setTime,
            setRepeatDay = remindersViewModel::setRepeatDay,
            confirmRepeat = remindersViewModel::confirmRepeat,
            save = remindersViewModel::save,
            dismissEditor = remindersViewModel::dismissEditor,
            confirmDelete = remindersViewModel::confirmDelete,
            dismissDelete = remindersViewModel::dismissDelete,
        )
    }
    val actions = remember(tab, chatsActions, knowledgeActions, remindersActions, onBack) {
        ConversationsActions(
            selectTab = { next ->
                tab = next
                if (next == ConversationsTab.Knowledge) {
                    knowledgeViewModel.refresh()
                    remindersViewModel.refresh()
                }
            },
            back = onBack,
            chats = chatsActions,
            knowledge = knowledgeActions,
            reminders = remindersActions,
        )
    }
    ConversationsScreen(
        state = ConversationsScreenState(
            tab = tab,
            chats = chats,
            knowledge = knowledge,
            reminders = reminders,
        ),
        actions = actions,
    )
}

private fun shareConversation(context: Context, payload: ConversationShare?) {
    if (payload == null) {
        Toast.makeText(context, R.string.conversation_share_failed, Toast.LENGTH_SHORT).show()
        return
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, payload.title)
        putExtra(Intent.EXTRA_TEXT, payload.text)
    }
    val chooser = Intent.createChooser(send, context.getString(R.string.conversation_share))
    runCatching { context.startActivity(chooser) }
        .onFailure {
            Toast.makeText(context, R.string.conversation_share_failed, Toast.LENGTH_SHORT).show()
        }
}
