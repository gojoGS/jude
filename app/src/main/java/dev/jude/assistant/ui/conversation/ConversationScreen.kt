package dev.jude.assistant.ui.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.LocalJudeTheme
import dev.jude.assistant.ui.theme.judeBackdrop
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * The product screen: transcript, orb or composer, status chrome, and the confirmation sheet.
 *
 * Stateless on purpose. Everything it draws comes from [ConversationScreenState] and every gesture
 * goes through [ConversationActions], so a JVM test can drive the whole screen without a session.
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
    if (state.readScreenConfirm) {
        JudeDialog(
            title = stringResource(R.string.conversation_screen_confirm_title),
            text = stringResource(R.string.conversation_screen_confirm_message),
            confirmLabel = stringResource(R.string.conversation_screen_confirm_read),
            onConfirm = actions::confirmReadScreen,
            onDismiss = actions::dismissReadScreen,
            dismissLabel = stringResource(R.string.confirmation_cancel),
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

@Composable
private fun ConversationHeader(actions: ConversationActions) {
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
private fun BottomBar(state: ConversationScreenState, actions: ConversationActions) {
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

@Composable
private fun OrbArea(state: ConversationScreenState, actions: ConversationActions) {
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

            else -> RoundAction(
                painter = R.drawable.ic_plus,
                description = stringResource(R.string.conversation_add_attachment),
                onClick = actions::chooseAttachment,
                modifier = Modifier.align(Alignment.CenterStart),
            )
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
        Text(
            text = stringResource(R.string.conversation_edit_as_text),
            style = theme.type.meta,
            color = theme.colors.link,
            modifier = Modifier
                .clickable(onClick = actions::editAsText)
                .padding(
                    horizontal = dimensionResource(R.dimen.space_12),
                    vertical = dimensionResource(R.dimen.space_8),
                ),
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
    val theme = LocalJudeTheme.current
    Box(
        modifier = modifier
            .padding(horizontal = dimensionResource(R.dimen.space_8))
            .size(dimensionResource(R.dimen.touch_target))
            .clip(CircleShape)
            .background(theme.colors.surfaceHigh)
            .border(BorderStroke(1.dp, theme.colors.stroke), CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(painter),
            contentDescription = null,
            tint = theme.colors.textPrimary,
        )
    }
}

@Composable
private fun DevTestsDialog(actions: ConversationActions) {
    val theme = LocalJudeTheme.current
    val shortPhrase = stringResource(R.string.conversation_dev_speak_short)
    val longPhrase = stringResource(R.string.conversation_dev_speak_long)
    val englishPhrase = stringResource(R.string.conversation_dev_loopback_en)
    val hungarianPhrase = stringResource(R.string.conversation_dev_loopback_hu)
    AlertDialog(
        onDismissRequest = actions::dismissDevPanel,
        title = { Text(stringResource(R.string.settings_developer_tests), style = theme.type.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.space_4))) {
                DevOption(stringResource(R.string.dev_tests_speak)) {
                    actions.devSpeak(shortPhrase, DEV_LANGUAGE_EN)
                    actions.dismissDevPanel()
                }
                DevOption(stringResource(R.string.dev_tests_speak_long)) {
                    actions.devSpeak(longPhrase, DEV_LANGUAGE_EN)
                    actions.dismissDevPanel()
                }
                DevOption(stringResource(R.string.dev_tests_loopback_en)) {
                    actions.devLoopback(englishPhrase, DEV_LANGUAGE_EN)
                    actions.dismissDevPanel()
                }
                DevOption(stringResource(R.string.dev_tests_loopback_hu)) {
                    actions.devLoopback(hungarianPhrase, DEV_LANGUAGE_HU)
                    actions.dismissDevPanel()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions::dismissDevPanel) {
                Text(stringResource(R.string.close), style = theme.type.ui)
            }
        },
    )
}

@Composable
private fun DevOption(text: String, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    Text(
        text = text,
        style = theme.type.ui,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = dimensionResource(R.dimen.space_12)),
    )
}

/**
 * Upward swipe on the bottom bar swaps the orb and the composer, exactly like the old gesture.
 * Only the result is used, and the pointer stream is observed on the final pass so children keep
 * their taps and scrolling.
 */
private fun Modifier.verticalSwipeUp(onSwipe: () -> Boolean): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { VERTICAL_SWIPE_DP.dp.toPx() }
    pointerInput(threshold) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val trace = trackDrag(down)
            if (isUpSwipe(trace, threshold)) {
                if (onSwipe()) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }
}

/** Sideways swipes over the content start a new conversation or open the list. */
private fun Modifier.horizontalSwipes(
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val trace = trackDrag(down)
            val direction = horizontalDirection(trace, size.width.toFloat()) ?: return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (direction < 0) onSwipeLeft() else onSwipeRight()
        }
    }
}

/** The pointer path from press to release, observed without consuming the event stream. */
private data class DragTrace(
    val start: Offset,
    val end: Offset,
    val began: Long,
    val ended: Long,
)

private suspend fun AwaitPointerEventScope.trackDrag(down: PointerInputChange): DragTrace {
    var end = down.position
    var ended = down.uptimeMillis
    var finished = false
    while (!finished) {
        val event = awaitPointerEvent(PointerEventPass.Final)
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change == null) {
            finished = true
        } else {
            end = change.position
            ended = change.uptimeMillis
            finished = !change.pressed
        }
    }
    return DragTrace(start = down.position, end = end, began = down.uptimeMillis, ended = ended)
}

private fun isUpSwipe(trace: DragTrace, threshold: Float): Boolean {
    val dx = trace.end.x - trace.start.x
    val up = trace.start.y - trace.end.y
    return trace.ended - trace.began < SWIPE_MS &&
        up >= threshold &&
        up > 1.2f * abs(dx)
}

private fun horizontalDirection(trace: DragTrace, width: Float): Int? {
    if (width <= 0f) return null
    val dx = trace.end.x - trace.start.x
    val dy = trace.end.y - trace.start.y
    if (trace.ended - trace.began >= SWIPE_MS) return null
    if (abs(dx) < width * HORIZONTAL_SWIPE_FRACTION) return null
    if (abs(dx) <= 1.6f * abs(dy)) return null
    return if (dx < 0f) -1 else 1
}

internal const val ORB_TAG = "conversation_orb"

/** Test tag of the Read screen action. */
internal const val READ_SCREEN_TAG = "conversation_read_screen"

private const val DEV_LANGUAGE_EN = "en"

private const val DEV_LANGUAGE_HU = "hu"

private const val SWIPE_MS = 800L

private const val VERTICAL_SWIPE_DP = 56

private const val HORIZONTAL_SWIPE_FRACTION = 0.22f
