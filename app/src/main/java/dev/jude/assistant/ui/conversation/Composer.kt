package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The text composer: the pending attachment pill, the input frame with dictation, and Send.
 *
 * Swipe-up handling and mode switching live in the screen; this file draws and dispatches only.
 */
@Composable
internal fun Composer(
    state: ConversationScreenState,
    actions: ConversationActions,
    modifier: Modifier = Modifier,
) {
    val theme = LocalJudeTheme.current
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        state.attachment?.let { attachment ->
            AttachmentPreview(name = attachment.name, onRemove = actions::clearAttachment)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = dimensionResource(R.dimen.space_12)),
            verticalAlignment = Alignment.Bottom,
        ) {
            IconButton(onClick = actions::chooseAttachment) {
                Icon(
                    painter = painterResource(R.drawable.ic_plus),
                    contentDescription = stringResource(R.string.conversation_add_attachment),
                    tint = theme.colors.textPrimary,
                )
            }
            Spacer(Modifier.width(dimensionResource(R.dimen.space_6)))
            InputFrame(state = state, actions = actions, modifier = Modifier.weight(1f))
            SendButton(enabled = state.canSend, onClick = { actions.send(state.composerText) })
        }
    }
}

/** The live voice transcript, shown above the composer until the turn ends. */
@Composable
private fun AttachmentPreview(name: String, onRemove: () -> Unit) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .padding(bottom = dimensionResource(R.dimen.space_10))
            .clip(RoundedCornerShape(18.dp))
            .background(theme.colors.surfaceHigh)
            .border(1.dp, theme.colors.stroke, RoundedCornerShape(18.dp))
            .padding(start = dimensionResource(R.dimen.space_14)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_attachment),
            contentDescription = null,
            tint = theme.colors.textSecondary,
            modifier = Modifier.size(dimensionResource(R.dimen.space_18)),
        )
        Spacer(Modifier.width(dimensionResource(R.dimen.space_8)))
        Text(
            text = name,
            style = theme.type.meta,
            color = theme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = dimensionResource(R.dimen.pending_attachment_name_max_width)),
        )
        IconButton(onClick = onRemove) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.conversation_remove_attachment),
                tint = theme.colors.textMuted,
            )
        }
    }
}

@Composable
private fun InputFrame(
    state: ConversationScreenState,
    actions: ConversationActions,
    modifier: Modifier = Modifier,
) {
    val theme = LocalJudeTheme.current
    val hint = stringResource(
        if (state.dictationActive) R.string.conversation_dictation_hint else R.string.conversation_input_hint,
    )
    val description = when {
        state.dictationFinishing -> stringResource(R.string.conversation_dictation_finishing)
        state.dictationActive -> stringResource(R.string.conversation_dictation_input_description)
        else -> stringResource(R.string.conversation_input_hint)
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusRequester) { focusRequester.requestFocus() }
    OutlinedTextField(
        value = state.composerText,
        onValueChange = actions::setComposer,
        modifier = modifier
            .focusRequester(focusRequester)
            .testTag(INPUT_TAG)
            .semantics { contentDescription = description },
        textStyle = theme.type.body.copy(
            fontSize = textSizeResource(R.dimen.text_body_large),
            color = theme.colors.textPrimary,
        ),
        placeholder = {
            Text(
                text = hint,
                style = theme.type.body.copy(
                    fontSize = textSizeResource(R.dimen.text_body_large),
                    color = theme.colors.textMuted,
                ),
            )
        },
        minLines = 1,
        maxLines = 4,
        shape = theme.shapes.input,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        trailingIcon = {
            IconButton(onClick = {
                if (state.dictationActive) actions.stopDictation() else actions.startDictation()
            }) {
                Icon(
                    painter = painterResource(
                        if (state.dictationActive) R.drawable.ic_stop else R.drawable.ic_mic,
                    ),
                    contentDescription = stringResource(
                        if (state.dictationActive) {
                            R.string.conversation_dictation_stop
                        } else {
                            R.string.conversation_dictate
                        },
                    ),
                    tint = theme.colors.textSecondary,
                )
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = theme.colors.textPrimary,
            unfocusedTextColor = theme.colors.textPrimary,
            focusedContainerColor = theme.colors.surfaceHigh,
            unfocusedContainerColor = theme.colors.surfaceHigh,
            focusedBorderColor = theme.colors.stroke,
            unfocusedBorderColor = theme.colors.stroke,
            cursorColor = theme.colors.accent,
            focusedPlaceholderColor = theme.colors.textMuted,
            unfocusedPlaceholderColor = theme.colors.textMuted,
        ),
    )
}

@Composable
private fun SendButton(enabled: Boolean, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    val description = stringResource(R.string.conversation_send)
    Box(
        modifier = Modifier
            .padding(start = dimensionResource(R.dimen.space_8))
            .size(dimensionResource(R.dimen.control_height))
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(theme.colors.accent)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(SEND_TAG)
            .semantics {
                role = Role.Button
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_send),
            contentDescription = null,
            tint = theme.colors.sendIcon,
        )
    }
}

/** Test tag of the transcript input; the route and tests use the same handle. */
internal const val INPUT_TAG = "conversation_input"

internal const val SEND_TAG = "conversation_send"
