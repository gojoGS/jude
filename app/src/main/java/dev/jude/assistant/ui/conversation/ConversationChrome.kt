package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jude.assistant.R
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.LocalJudeTheme
import kotlinx.coroutines.delay

/**
 * The fixed chrome around the transcript: the top bar, and the bottom stack of partial transcript,
 * capture banner, Read screen action, status pill, and either the composer or the orb.
 */

@Composable
internal fun ConversationHeader(actions: ConversationActions) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = dimensionResource(R.dimen.space_24),
                top = dimensionResource(R.dimen.space_10),
                end = dimensionResource(R.dimen.space_12),
                bottom = dimensionResource(R.dimen.space_10),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions::openList) {
            Icon(
                painter = painterResource(R.drawable.ic_menu),
                contentDescription = stringResource(R.string.conversations_title),
                tint = theme.colors.textPrimary,
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = stringResource(R.string.app_name),
            style = theme.type.display.copy(fontSize = textSizeResource(R.dimen.text_hero)),
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        IconButton(onClick = actions::shareTranscript) {
            Icon(
                painter = painterResource(R.drawable.ic_share),
                contentDescription = stringResource(R.string.conversation_share),
                tint = theme.colors.textPrimary,
                modifier = Modifier.size(dimensionResource(R.dimen.space_24)),
            )
        }
        IconButton(onClick = actions::openSettings) {
            Icon(
                painter = painterResource(R.drawable.ic_settings),
                contentDescription = stringResource(R.string.settings_title),
                tint = theme.colors.textPrimary,
            )
        }
    }
}

@Composable
internal fun BottomBar(state: ConversationScreenState, actions: ConversationActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalSwipeUp(onSwipe = actions::toggleTextMode)
            .padding(
                start = dimensionResource(R.dimen.space_20),
                end = dimensionResource(R.dimen.space_20),
                bottom = dimensionResource(R.dimen.space_24),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.partial.isNotBlank()) PartialBubble(text = state.partial.trim())
        state.screenLabel?.let { label ->
            ScreenBanner(label = label, onStop = actions::clearScreen)
        }
        if (state.readScreenAvailable) ReadScreenAction(onClick = actions::readScreen)
        StatusPill(state = state)
        if (state.textMode) {
            Composer(state = state, actions = actions)
        } else {
            OrbArea(state = state, actions = actions)
        }
    }
}

/** The live voice transcript, shown above the composer or the orb. */
@Composable
private fun PartialBubble(text: String) {
    val theme = LocalJudeTheme.current
    Text(
        text = text,
        style = theme.type.body.copy(color = theme.colors.textSecondary),
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = dimensionResource(R.dimen.partial_max_width))
            .padding(bottom = dimensionResource(R.dimen.space_12))
            .clip(RoundedCornerShape(18.dp))
            .background(theme.colors.surfaceHigh)
            .border(1.dp, theme.colors.stroke, RoundedCornerShape(18.dp))
            .padding(
                horizontal = dimensionResource(R.dimen.space_16),
                vertical = dimensionResource(R.dimen.space_11),
            ),
    )
}

/**
 * The old capture banner: a status dot, the app name, and a dismiss button. It sits above the
 * composer while screen text is attached to the next turn.
 */
@Composable
private fun ScreenBanner(label: String, onStop: () -> Unit) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = dimensionResource(R.dimen.space_10))
            .clip(theme.shapes.chip)
            .background(theme.colors.surfaceHigh)
            .padding(
                start = dimensionResource(R.dimen.space_14),
                end = dimensionResource(R.dimen.space_4),
                top = dimensionResource(R.dimen.space_6),
                bottom = dimensionResource(R.dimen.space_6),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(dimensionResource(R.dimen.space_7))
                .background(theme.colors.accentAlt, CircleShape),
        )
        Spacer(Modifier.size(dimensionResource(R.dimen.space_9)))
        Text(
            text = stringResource(R.string.conversation_screen_attached, label),
            style = theme.type.meta.copy(
                fontSize = textSizeResource(R.dimen.text_secondary),
                letterSpacing = 0.sp,
            ),
            color = theme.colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onStop,
            modifier = Modifier.size(dimensionResource(R.dimen.icon_button_small)),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.conversation_screen_stop),
                tint = theme.colors.textMuted,
                modifier = Modifier.size(dimensionResource(R.dimen.space_16)),
            )
        }
    }
}

/**
 * The old `binding.readScreen` text action: a link-colored, 48dp-tall control above the status
 * pill. Visibility comes from precomputed state, never from settings reads in composition.
 */
@Composable
private fun ReadScreenAction(onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    val label = stringResource(R.string.conversation_read_screen)
    Text(
        text = label,
        style = theme.type.meta.copy(
            fontSize = textSizeResource(R.dimen.text_secondary),
            letterSpacing = 0.sp,
        ),
        color = theme.colors.link,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(
                horizontal = dimensionResource(R.dimen.space_12),
                vertical = dimensionResource(R.dimen.space_8),
            )
            .testTag(READ_SCREEN_TAG)
            .semantics {
                role = Role.Button
                contentDescription = label
            },
    )
}

/** Sending, thinking, connecting, and speaking each get one short pill. */
@Composable
private fun StatusPill(state: ConversationScreenState) {
    if (!state.showsBusyPill) return
    val theme = LocalJudeTheme.current
    val thinking = stringResource(R.string.conversation_status_thinking)
    val label = when (state.assistantState) {
        AssistantState.SENDING, AssistantState.THINKING ->
            state.busyLabel.ifBlank { thinking }

        AssistantState.CONNECTING -> stringResource(R.string.conversation_status_connecting)
        else -> stringResource(R.string.conversation_status_speaking)
    }
    val animated = state.assistantState == AssistantState.SENDING ||
        state.assistantState == AssistantState.THINKING
    var dots by remember(label) { mutableIntStateOf(0) }
    LaunchedEffect(label, animated) {
        if (!animated) return@LaunchedEffect
        while (true) {
            delay(340L)
            dots = (dots + 1) % 4
        }
    }
    Row(
        modifier = Modifier
            .padding(bottom = dimensionResource(R.dimen.space_14))
            .clip(theme.shapes.chip)
            .background(theme.colors.surfaceHigh)
            .border(BorderStroke(1.dp, theme.colors.stroke), theme.shapes.chip)
            .padding(
                start = dimensionResource(R.dimen.space_13),
                end = dimensionResource(R.dimen.space_15),
                top = dimensionResource(R.dimen.space_8),
                bottom = dimensionResource(R.dimen.space_8),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(theme.colors.accentAlt, CircleShape),
        )
        Spacer(Modifier.size(dimensionResource(R.dimen.space_9)))
        Text(
            text = if (animated) label + ".".repeat(dots) else label,
            style = theme.type.meta,
            color = theme.colors.textSecondary,
        )
    }
}
