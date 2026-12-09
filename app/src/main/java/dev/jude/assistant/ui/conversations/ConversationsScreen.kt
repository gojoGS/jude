package dev.jude.assistant.ui.conversations

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.JudeScaffold
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import kotlin.math.abs

/** The list sits one step left of the conversation: a left swipe closes it, as the activity did. */
private const val SWIPE_FRACTION = 0.22f
private const val SWIPE_MAX_MS = 700L

/**
 * The history screen frame: title, the two-tab row, and whichever pane is selected.
 *
 * All content comes from [state]; every tap, search keystroke, and dialog action leaves through
 * [actions]. A swipe starting outside the search field closes the screen, matching the activity's
 * touch tracking.
 */
@Composable
internal fun ConversationsScreen(
    state: ConversationsScreenState,
    actions: ConversationsActions,
) {
    val searchBounds = remember { mutableStateOf<Rect?>(null) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .swipeLeftToClose(excluded = { searchBounds.value }, onClose = actions.back),
    ) {
        JudeScaffold(
            title = stringResource(
                if (state.tab == ConversationsTab.Chats) {
                    R.string.conversations_title
                } else {
                    R.string.knowledge_title
                },
            ),
            onBack = actions.back,
        ) {
            ConversationsTabRow(selected = state.tab, onSelect = actions.selectTab)
            when (state.tab) {
                ConversationsTab.Chats -> ChatsScreen(
                    state = state.chats,
                    actions = actions.chats,
                    modifier = Modifier.weight(1f),
                    onSearchBounds = { searchBounds.value = it },
                )

                ConversationsTab.Knowledge -> KnowledgeScreen(
                    state = state.knowledge,
                    actions = actions.knowledge,
                    reminders = state.reminders,
                    reminderActions = actions.reminders,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    ChatsDialogs(state = state.chats, actions = actions.chats)
    KnowledgeDialogs(state = state.knowledge, actions = actions.knowledge)
    RemindersDialogs(state = state.reminders, actions = actions.reminders)
}

@Composable
private fun ConversationsTabRow(
    selected: ConversationsTab,
    onSelect: (ConversationsTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = dimensionResource(R.dimen.space_20),
                vertical = dimensionResource(R.dimen.space_4),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TabLabel(
            text = stringResource(R.string.conversations_tab_chats),
            selected = selected == ConversationsTab.Chats,
            onClick = { onSelect(ConversationsTab.Chats) },
        )
        Spacer(Modifier.width(dimensionResource(R.dimen.space_18)))
        TabLabel(
            text = stringResource(R.string.conversations_tab_knowledge),
            selected = selected == ConversationsTab.Knowledge,
            onClick = { onSelect(ConversationsTab.Knowledge) },
        )
    }
}

@Composable
private fun TabLabel(text: String, selected: Boolean, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .selectable(
                selected = selected,
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(vertical = dimensionResource(R.dimen.space_4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = if (selected) theme.type.bodyStrong else theme.type.body,
            color = if (selected) theme.colors.textPrimary else theme.colors.textMuted,
        )
        if (selected) {
            Spacer(Modifier.width(dimensionResource(R.dimen.space_8)))
            Box(
                modifier = Modifier
                    .size(dimensionResource(R.dimen.space_6))
                    .background(color = theme.colors.accentAlt, shape = CircleShape),
            )
        }
    }
}

@Composable
private fun Modifier.swipeLeftToClose(
    excluded: () -> Rect?,
    onClose: () -> Unit,
): Modifier {
    val currentExcluded by rememberUpdatedState(excluded)
    val currentClose by rememberUpdatedState(onClose)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (currentExcluded()?.contains(down.position) == true) return@awaitEachGesture
            var released: PointerInputChange? = null
            while (released == null) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) released = change
            }
            val up = released ?: return@awaitEachGesture
            val dx = up.position.x - down.position.x
            val dy = up.position.y - down.position.y
            val elapsed = up.uptimeMillis - down.uptimeMillis
            if (isDismissSwipe(size.width, dx, dy, elapsed)) currentClose()
        }
    }
}

/**
 * The activity's rule: a fast, mostly horizontal drag of at least 22% of the width, leftwards.
 */
private fun isDismissSwipe(width: Int, dx: Float, dy: Float, elapsed: Long): Boolean {
    if (width <= 0) return false
    if (elapsed >= SWIPE_MAX_MS) return false
    if (dx > -width * SWIPE_FRACTION) return false
    return abs(dx) > 1.6f * abs(dy)
}

@Preview(showBackground = true)
@Composable
internal fun ConversationsScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ConversationsScreen(
        state = ConversationsScreenState(
            chats = ChatsUiState(
                rows = listOf(
                    ChatsRow(
                        id = "conv-1",
                        title = "Dentist booking",
                        subtitle = "6 messages",
                        active = true,
                        pinned = false,
                    ),
                ),
            ),
        ),
        actions = ConversationsActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ConversationsTabRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ConversationsTabRow(selected = ConversationsTab.Chats, onSelect = {})
}

@Preview(showBackground = true)
@Composable
internal fun TabLabelPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    TabLabel(text = "Chats", selected = true, onClick = {})
}
