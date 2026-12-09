package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.capture.AttachmentCache
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import java.util.Locale

/**
 * One transcript row: a user turn, an assistant bubble, and the delivery line under a queued turn.
 *
 * The other two row shapes live beside this file: action chips in `ActionChip.kt` and structured
 * cards in `CardView.kt`. Cards belong to the backend contract and are reused outside a transcript;
 * chips have their own expand/collapse state. This file is only the message chrome.
 */

/** One user turn: the gradient bubble, its attachment badge, and its delivery line. */
@Composable
internal fun UserBubble(
    row: TranscriptRow.User,
    attachmentExpanded: Boolean,
    actions: ConversationActions,
) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.space_3)),
        horizontalAlignment = Alignment.End,
    ) {
        if (row.text.isNotBlank()) {
            SelectionContainer {
                Text(
                    text = row.text,
                    style = theme.type.bodyStrong.copy(color = theme.colors.userText),
                    modifier = Modifier
                        .widthIn(max = dimensionResource(R.dimen.bubble_max_width))
                        .clip(theme.shapes.bubbleUser)
                        .background(
                            Brush.horizontalGradient(
                                listOf(theme.colors.userA, theme.colors.userB),
                            ),
                        )
                        .padding(
                            horizontal = dimensionResource(R.dimen.space_17),
                            vertical = dimensionResource(R.dimen.space_12),
                        ),
                )
            }
        }
        row.attachment?.let { attachment ->
            AttachmentBadge(
                messageId = row.id,
                attachment = attachment,
                expanded = attachmentExpanded,
                actions = actions,
            )
        }
        if (row.delivery != null) DeliveryLine(row = row, actions = actions)
    }
}

/** The assistant bubble: surface, hairline, and type.body. Empty text draws nothing. */
@Composable
internal fun AssistantBubble(
    text: String,
    messageId: Long?,
    actions: ConversationActions,
) {
    val theme = LocalJudeTheme.current
    val regenerateLabel = stringResource(R.string.conversation_regenerate)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.space_3))
            .regenerateOnLongPress(messageId, regenerateLabel, actions),
        horizontalAlignment = Alignment.Start,
    ) {
        if (text.isNotBlank()) {
            SelectionContainer {
                Text(
                    text = text,
                    style = theme.type.bodyStrong.copy(color = theme.colors.textPrimary),
                    modifier = Modifier
                        .widthIn(max = dimensionResource(R.dimen.bubble_max_width))
                        .clip(theme.shapes.bubbleAssistant)
                        .background(theme.colors.surface)
                        .border(
                            border = BorderStroke(1.dp, theme.colors.stroke),
                            shape = theme.shapes.bubbleAssistant,
                        )
                        .padding(
                            horizontal = dimensionResource(R.dimen.space_17),
                            vertical = dimensionResource(R.dimen.space_12),
                        ),
                )
            }
        }
    }
}

/** Long-press on an assistant bubble asks the session to rewrite it. */
private fun Modifier.regenerateOnLongPress(
    messageId: Long?,
    label: String,
    actions: ConversationActions,
): Modifier = if (messageId == null) {
    this
} else {
    this.combinedClickable(
        onClick = {},
        onLongClick = { actions.regenerate(messageId) },
        onLongClickLabel = label,
    )
}

/** The attach pill under a user turn: tap expands its facts, then Open file when stored. */
@Composable
private fun AttachmentBadge(
    messageId: Long,
    attachment: AttachmentMeta,
    expanded: Boolean,
    actions: ConversationActions,
) {
    val theme = LocalJudeTheme.current
    val hasStoredCopy = AttachmentCache.isValidId(attachment.id)
    Column(horizontalAlignment = Alignment.End) {
        Row(
            modifier = Modifier
                .padding(top = dimensionResource(R.dimen.space_4))
                .clip(theme.shapes.chip)
                .background(theme.colors.surfaceHigh)
                .border(BorderStroke(1.dp, theme.colors.stroke), theme.shapes.chip)
                .clickable { actions.toggleAttachment(messageId) }
                .padding(
                    horizontal = dimensionResource(R.dimen.space_11),
                    vertical = dimensionResource(R.dimen.space_6),
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.attachment_badge, attachment.name),
                style = theme.type.meta,
                color = theme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = dimensionResource(R.dimen.attachment_text_max_width)),
            )
            Icon(
                painter = painterResource(R.drawable.ic_chevron_down),
                contentDescription = stringResource(R.string.attachment_show_details),
                tint = theme.colors.textMuted,
                modifier = Modifier
                    .padding(start = dimensionResource(R.dimen.space_6))
                    .size(12.dp),
            )
        }
        if (expanded) {
            Text(
                text = attachmentFacts(attachment, hasStoredCopy),
                style = theme.type.meta,
                color = theme.colors.textSecondary,
                modifier = Modifier.padding(top = dimensionResource(R.dimen.space_4)),
            )
            if (hasStoredCopy) {
                Text(
                    text = stringResource(R.string.attachment_open_file),
                    style = theme.type.meta.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.link,
                    modifier = Modifier
                        .clickable { actions.openAttachment(attachment) }
                        .padding(top = dimensionResource(R.dimen.space_4)),
                )
            }
        }
    }
}

@Composable
private fun DeliveryLine(row: TranscriptRow.User, actions: ConversationActions) {
    val theme = LocalJudeTheme.current
    val delivery = row.delivery ?: return
    val requestId = row.requestId
    Row(
        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = when (delivery) {
                MessageDelivery.WAITING -> stringResource(R.string.outbox_waiting)
                MessageDelivery.FAILED -> stringResource(
                    R.string.outbox_failed,
                    row.deliveryError?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.outbox_failed_reason),
                )

                MessageDelivery.NOT_SENT -> stringResource(R.string.outbox_not_sent)
            },
            style = theme.type.meta,
            color = if (delivery == MessageDelivery.FAILED) {
                theme.colors.danger
            } else {
                theme.colors.textMuted
            },
        )
        if (!requestId.isNullOrBlank()) {
            if (delivery == MessageDelivery.FAILED) {
                Text(
                    text = stringResource(R.string.outbox_retry),
                    style = theme.type.meta.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.link,
                    modifier = Modifier
                        .clickable { actions.retryQueued(requestId) }
                        .padding(start = dimensionResource(R.dimen.space_11)),
                )
            }
            if (delivery != MessageDelivery.NOT_SENT) {
                Text(
                    text = stringResource(R.string.outbox_cancel),
                    style = theme.type.meta.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.link,
                    modifier = Modifier
                        .clickable { actions.cancelQueued(requestId) }
                        .padding(start = dimensionResource(R.dimen.space_11)),
                )
            }
        }
    }
}

@Composable
private fun attachmentFacts(attachment: AttachmentMeta, hasStoredCopy: Boolean): String {
    val facts = mutableListOf(stringResource(R.string.attachment_fact_file, attachment.name))
    attachment.mime?.takeIf { it.isNotBlank() }?.let { mime ->
        facts += stringResource(R.string.attachment_fact_type, mime)
    }
    if (attachment.size > 0L) {
        facts += stringResource(R.string.attachment_fact_size, fileSize(attachment.size))
    }
    facts += stringResource(
        if (hasStoredCopy) R.string.attachment_stored_note else R.string.attachment_missing_note,
    )
    return facts.joinToString("\n")
}

@Composable
private fun fileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> stringResource(
        R.string.file_size_mb,
        String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0)),
    )

    bytes >= 1024L -> stringResource(R.string.file_size_kb, bytes / 1024)
    else -> stringResource(R.string.file_size_b, bytes)
}

@Preview(showBackground = true)
@Composable
internal fun UserBubblePreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    UserBubble(
        row = TranscriptRow.User(
            id = 1L,
            text = "Remind me to call Anna tomorrow at nine.",
            attachment = AttachmentMeta(name = "note.txt", mime = "text/plain", size = 1536L),
            delivery = MessageDelivery.WAITING,
            requestId = "req-1",
        ),
        attachmentExpanded = true,
        actions = PreviewConversationActions,
    )
}

@Preview(showBackground = true)
@Composable
internal fun AssistantBubblePreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AssistantBubble(
        text = "Added it to your reminders for tomorrow morning.",
        messageId = 2L,
        actions = PreviewConversationActions,
    )
}

@Preview(showBackground = true)
@Composable
internal fun AttachmentBadgePreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AttachmentBadge(
        messageId = 1L,
        attachment = AttachmentMeta(name = "photo.jpg", mime = "image/jpeg", size = 204800L),
        expanded = true,
        actions = PreviewConversationActions,
    )
}

@Preview(showBackground = true)
@Composable
internal fun DeliveryLinePreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeliveryLine(
        row = TranscriptRow.User(
            id = 1L,
            text = "Draft",
            delivery = MessageDelivery.FAILED,
            deliveryError = "Connection refused",
            requestId = "req-2",
        ),
        actions = PreviewConversationActions,
    )
}
