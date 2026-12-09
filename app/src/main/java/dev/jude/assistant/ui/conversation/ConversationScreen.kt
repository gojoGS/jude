package dev.jude.assistant.ui.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.DetailFact
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.judeBackdrop

/**
 * The product screen: transcript, orb or composer, status chrome, and the confirmation sheet.
 *
 * Stateless on purpose. Everything it draws comes from [ConversationScreenState] and every gesture
 * goes through [ConversationActions], so a JVM test can drive the whole screen without a session.
 *
 * This file is only the assembly. The header and bottom bar live in `ConversationChrome.kt`, the orb
 * and its hints in `ConversationOrbArea.kt`, the developer panel in `ConversationDevPanel.kt`, and
 * the swipe modifiers in `ConversationGestures.kt`.
 */
@Composable
internal fun ConversationScreen(
    state: ConversationScreenState,
    actions: ConversationActions,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = state.busy) { onBackPressed(state, actions) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .judeBackdrop(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            ConversationHeader(actions = actions)
            TranscriptList(
                state = state,
                actions = actions,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .horizontalSwipes(
                        onSwipeLeft = actions::newConversation,
                        onSwipeRight = actions::openList,
                    ),
            )
            BottomBar(state = state, actions = actions)
        }
    }
    state.confirmation?.let { request ->
        ConfirmationSheet(
            request = request,
            onResult = actions::confirm,
            onDismiss = actions::dismissConfirmation,
        )
    }
    if (state.devPanel) DevTestsDialog(actions = actions)
}

/** Mirrors the old back order: mic, voice turn, dictation, then the whole turn. */
private fun onBackPressed(state: ConversationScreenState, actions: ConversationActions) {
    when {
        state.assistantState == AssistantState.LISTENING -> actions.stopListening()
        state.assistantState == AssistantState.ARMED ||
            state.assistantState == AssistantState.CONNECTING -> actions.cancelTurn()

        state.dictationActive -> actions.stopDictation()
        state.busy -> actions.stop()
    }
}

internal const val ORB_TAG = "conversation_orb"

/** Test tag of the plus that opens the attach menu. */
internal const val ATTACH_MENU_TAG = "conversation_attach_menu"

/** Test tag of the screenshot read item in the attach menu. */
internal const val ATTACH_READ_SCREEN_TAG = "conversation_attach_read_screen"

/** Test tag of the camera item in the attach menu. */
internal const val ATTACH_PHOTO_TAG = "conversation_attach_photo"

/** Test tag of the file picker item in the attach menu. */
internal const val ATTACH_FILE_TAG = "conversation_attach_file"

@Preview(showBackground = true, heightDp = 780)
@Composable
internal fun ConversationScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ConversationScreen(
        state = ConversationScreenState(
            rows = listOf(
                TranscriptRow.User(id = 0L, text = "Remind me to call Anna tomorrow at nine."),
                TranscriptRow.Assistant(
                    id = 1L,
                    text = "Added it to your reminders for tomorrow morning.",
                ),
                TranscriptRow.Chip(
                    id = 2L,
                    text = "Reminder saved",
                    ok = true,
                    detail = ActionDetail(
                        kind = "reminders",
                        summary = "The reminder lives on the phone.",
                        fields = listOf(DetailFact(label = "When", value = "Tomorrow 09:00")),
                    ),
                ),
            ),
            textMode = true,
            composerText = "Thanks!",
            greeting = Greeting.EVENING,
        ),
        actions = PreviewConversationActions,
        modifier = Modifier,
    )
}
