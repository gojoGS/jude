package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.IconAction
import dev.jude.assistant.ui.components.IconEmphasis
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.JudeTheme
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
            AttachmentMenuButton(actions = actions)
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
        IconAction(
            painter = painterResource(R.drawable.ic_close),
            contentDescription = stringResource(R.string.conversation_remove_attachment),
            onClick = onRemove,
            emphasis = IconEmphasis.Secondary,
            compact = true,
        )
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
            IconAction(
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
                onClick = {
                    if (state.dictationActive) actions.stopDictation() else actions.startDictation()
                },
                emphasis = IconEmphasis.Secondary,
                compact = true,
            )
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
    IconAction(
        painter = painterResource(R.drawable.ic_send),
        contentDescription = stringResource(R.string.conversation_send),
        onClick = onClick,
        modifier = Modifier
            .padding(start = dimensionResource(R.dimen.space_8))
            .testTag(SEND_TAG),
        emphasis = IconEmphasis.Primary,
        enabled = enabled,
    )
}

/** Test tag of the transcript input; the route and tests use the same handle. */
internal const val INPUT_TAG = "conversation_input"

internal const val SEND_TAG = "conversation_send"

@Preview(showBackground = true)
@Composable
internal fun ComposerPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    Composer(
        state = ConversationScreenState(
            composerText = "Remind me to call Anna at nine.",
            attachment = AttachmentMeta(name = "note.txt", mime = "text/plain", size = 1536L),
            textMode = true,
        ),
        actions = PreviewConversationActions,
        modifier = Modifier,
    )
}

@Preview(showBackground = true)
@Composable
internal fun AttachmentPreviewPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AttachmentPreview(name = "note.txt", onRemove = {})
}

@Preview(showBackground = true)
@Composable
internal fun InputFramePreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    InputFrame(
        state = ConversationScreenState(composerText = "What is on my plate today?"),
        actions = PreviewConversationActions,
        modifier = Modifier,
    )
}

@Preview(showBackground = true)
@Composable
internal fun SendButtonPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    SendButton(enabled = true, onClick = {})
}
