package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The transcript list.
 *
 * Reverse layout keeps the newest row at the bottom and holds the reader's position when they
 * scrolled up, which is the same "follow only while pinned to the bottom" rule the RecyclerView
 * used. The streaming bubble is its own item, placed where its target turn sits.
 */
@Composable
internal fun TranscriptList(
    state: ConversationScreenState,
    actions: ConversationActions,
    modifier: Modifier = Modifier,
) {
    val transcript = state.transcriptItems()
    if (transcript.isEmpty()) {
        EmptyGreeting(greeting = state.greeting, modifier = modifier)
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        reverseLayout = true,
        contentPadding = PaddingValues(
            start = dimensionResource(R.dimen.space_20),
            end = dimensionResource(R.dimen.space_20),
            top = dimensionResource(R.dimen.space_8),
            bottom = dimensionResource(R.dimen.space_8),
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        items(items = transcript.asReversed(), key = { it.key }) { item ->
            when (item) {
                is TranscriptItem.Stored -> StoredRow(item.row, state, actions)
                is TranscriptItem.Live -> StreamingBubble(item.reply, actions)
            }
        }
    }
}

@Composable
private fun StoredRow(
    row: TranscriptRow,
    state: ConversationScreenState,
    actions: ConversationActions,
) {
    when (row) {
        is TranscriptRow.User -> UserBubble(
            row = row,
            attachmentExpanded = row.id in state.expandedAttachments,
            actions = actions,
        )

        is TranscriptRow.Assistant -> Column(Modifier.fillMaxWidth()) {
            row.cards.forEach { card ->
                CardView(
                    card = card,
                    onCancelTimer = actions::cancelTimer,
                    onSaveAttachment = actions::saveAttachment,
                )
            }
            AssistantBubble(
                text = row.text,
                messageId = row.id,
                actions = actions,
            )
        }

        is TranscriptRow.Chip -> ChipRow(
            row = row,
            expanded = row.id in state.expandedChips,
            actions = actions,
        )
    }
}

/** The live reply: its cards sit above the accumulating text. */
@Composable
private fun StreamingBubble(reply: StreamingReply, actions: ConversationActions) {
    Column(Modifier.fillMaxWidth()) {
        reply.cards.forEach { card ->
            CardView(
                card = card,
                onCancelTimer = actions::cancelTimer,
                onSaveAttachment = actions::saveAttachment,
            )
        }
        AssistantBubble(text = reply.text, messageId = null, actions = actions)
    }
}

/** The greeting shows while the conversation has no turns. */
@Composable
private fun EmptyGreeting(greeting: Greeting, modifier: Modifier = Modifier) {
    val theme = LocalJudeTheme.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = dimensionResource(R.dimen.space_36)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(
                    when (greeting) {
                        Greeting.MORNING -> R.string.conversation_greeting_morning
                        Greeting.AFTERNOON -> R.string.conversation_greeting_afternoon
                        Greeting.EVENING -> R.string.conversation_greeting_evening
                    },
                ),
                style = theme.type.display.copy(fontSize = textSizeResource(R.dimen.text_hero)),
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.conversation_empty_subtitle),
                style = theme.type.body.copy(
                    fontSize = textSizeResource(R.dimen.text_body_large),
                    color = theme.colors.textSecondary,
                ),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = dimensionResource(R.dimen.space_8)),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
internal fun TranscriptListPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    TranscriptList(
        state = ConversationScreenState(
            rows = listOf(
                TranscriptRow.User(id = 0L, text = "What is on my plate today?"),
                TranscriptRow.Assistant(
                    id = 1L,
                    text = "Two reminders and one event after lunch.",
                ),
            ),
        ),
        actions = PreviewConversationActions,
        modifier = Modifier,
    )
}

@Preview(showBackground = true)
@Composable
internal fun StoredRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    StoredRow(
        row = TranscriptRow.Assistant(id = 1L, text = "Added it to your reminders."),
        state = ConversationScreenState(),
        actions = PreviewConversationActions,
    )
}

@Preview(showBackground = true)
@Composable
internal fun StreamingBubblePreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    StreamingBubble(
        reply = StreamingReply(text = "Checking your calendar", cards = emptyList()),
        actions = PreviewConversationActions,
    )
}

@Preview(showBackground = true)
@Composable
internal fun EmptyGreetingPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    EmptyGreeting(greeting = Greeting.MORNING, modifier = Modifier)
}
