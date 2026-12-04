package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import dev.jude.assistant.R
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.IconAction
import dev.jude.assistant.ui.components.IconEmphasis
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The voice surface: the orb with its side actions, and the one-line hint under it.
 *
 * The hint is the screen's single status sentence, so its precedence lives here: a screen-capture
 * message wins over an error, which wins over a notice, which wins over the state hint.
 */

@Composable
internal fun OrbArea(state: ConversationScreenState, actions: ConversationActions) {
    val theme = LocalJudeTheme.current
    val description = stringResource(
        when (state.assistantState) {
            AssistantState.LISTENING -> R.string.conversation_orb_stop_listening
            AssistantState.PAUSED -> R.string.conversation_orb_resume_listening
            AssistantState.ARMED, AssistantState.CONNECTING ->
                R.string.conversation_cancel_voice_turn

            AssistantState.SENDING, AssistantState.THINKING -> R.string.conversation_orb_interrupt
            AssistantState.SPEAKING -> R.string.conversation_orb_talk_to_assistant
            else -> R.string.conversation_orb_talk
        },
    )
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        when {
            state.assistantState == AssistantState.SPEAKING -> RoundAction(
                painter = R.drawable.ic_stop,
                description = stringResource(R.string.conversation_stop_speaking),
                onClick = actions::stop,
                modifier = Modifier.align(Alignment.CenterStart),
            )

            state.voiceTurn -> RoundAction(
                painter = R.drawable.ic_close,
                description = stringResource(R.string.conversation_cancel_voice_turn),
                onClick = actions::cancelTurn,
                modifier = Modifier.align(Alignment.CenterStart),
            )

            else -> AttachmentMenu(
                actions = actions,
                modifier = Modifier.align(Alignment.CenterStart),
            ) { onClick ->
                RoundAction(
                    painter = R.drawable.ic_plus,
                    description = stringResource(R.string.conversation_add_attachment),
                    onClick = onClick,
                )
            }
        }
        JudeOrb(
            state = state.assistantState,
            level = state.level,
            enabled = true,
            onClick = actions::orbTap,
            modifier = Modifier
                .size(dimensionResource(R.dimen.conversation_orb_size))
                .testTag(ORB_TAG)
                .semantics { contentDescription = description },
        )
        if (state.voiceTurn) {
            RoundAction(
                painter = if (state.assistantState == AssistantState.PAUSED) {
                    R.drawable.ic_play
                } else {
                    R.drawable.ic_pause
                },
                description = stringResource(
                    if (state.assistantState == AssistantState.PAUSED) {
                        R.string.conversation_orb_resume_listening
                    } else {
                        R.string.conversation_pause_listening
                    },
                ),
                onClick = actions::pauseResume,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
    Text(
        text = hintText(state),
        style = theme.type.meta,
        color = if (state.error != null) theme.colors.danger else theme.colors.textMuted,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_4)),
    )
    if (state.voiceTurn) {
        ActionButton(
            label = stringResource(R.string.conversation_edit_as_text),
            onClick = actions::editAsText,
            modifier = Modifier.padding(top = dimensionResource(R.dimen.space_4)),
        )
    }
}

@Composable
private fun hintText(state: ConversationScreenState): String {
    state.screenMessage?.let { return screenMessageText(it) }
    state.error?.let { return it }
    state.notice?.let { return it }
    return stringResource(
        when (state.hint()) {
            ConversationHint.IDLE -> R.string.conversation_hint_idle
            ConversationHint.IDLE_OFFLINE -> R.string.conversation_hint_idle_offline
            ConversationHint.SPEAK_CANCEL -> R.string.conversation_hint_speak_cancel
            ConversationHint.TAP_CANCEL -> R.string.conversation_hint_tap_cancel
            ConversationHint.PAUSE_TO_SEND -> R.string.conversation_hint_pause_to_send
            ConversationHint.TAP_TO_SEND -> R.string.conversation_hint_tap_to_send
            ConversationHint.PAUSED -> R.string.conversation_hint_paused
            ConversationHint.TAP_INTERRUPT -> R.string.conversation_hint_tap_interrupt
            ConversationHint.NONE -> R.string.conversation_hint_tap_to_speak
        },
    )
}

/** The Read screen copy, matching every branch of the old `captureScreen` when-block. */
@Composable
private fun screenMessageText(message: ReadScreenMessage): String = when (message.hint) {
    ReadScreenHint.OFF -> stringResource(R.string.screen_awareness_settings_summary_off)
    ReadScreenHint.BUSY -> stringResource(R.string.conversation_screen_busy)
    ReadScreenHint.READING -> stringResource(R.string.conversation_screen_reading)
    ReadScreenHint.ATTACHED -> stringResource(R.string.conversation_screen_attached, message.label)
    ReadScreenHint.BLOCKED -> stringResource(R.string.conversation_screen_blocked, message.label)
    ReadScreenHint.OWN_APP -> stringResource(R.string.conversation_screen_own_app)
    ReadScreenHint.EMPTY -> stringResource(R.string.conversation_screen_empty)
}

/** A 44dp circular action on the orb's side slots, matching `bg_icon_surface`. */
@Composable
private fun RoundAction(
    painter: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconAction(
        painter = painterResource(painter),
        contentDescription = description,
        onClick = onClick,
        modifier = modifier.padding(horizontal = dimensionResource(R.dimen.space_8)),
        emphasis = IconEmphasis.Secondary,
        compact = true,
    )
}
