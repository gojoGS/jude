package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jude.assistant.R
import dev.jude.assistant.capture.AttachmentCache
import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.LocalJudeTheme
import dev.jude.contracts.Card
import dev.jude.contracts.CardItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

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

/** Action badge row: the chip plus its optional expanded detail. */
@Composable
internal fun ChipRow(
    row: TranscriptRow.Chip,
    expanded: Boolean,
    actions: ConversationActions,
) {
    val detail = row.detail?.takeIf { !it.isEmpty() }
    val link = row.conversationId?.takeIf { it.isNotBlank() }
    val expandable = detail != null && link == null
    val onClick: (() -> Unit)? = when {
        link != null -> ({ actions.openConversation(link) })
        expandable -> ({ actions.toggleChip(row.id) })
        else -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.space_4)),
        horizontalAlignment = Alignment.Start,
    ) {
        ActionChip(text = row.text, ok = row.ok, onClick = onClick)
        if (expanded && expandable && detail != null) {
            ChipDetail(detail = detail)
        }
    }
}

/**
 * The old chip used `Jude.Meta`, whose letter spacing is zero. The shared [JudeChip] carries the
 * Compose meta style (0.08em tracking), so this row draws the same shape with normal spacing.
 */
@Composable
private fun ActionChip(
    text: String,
    ok: Boolean,
    onClick: (() -> Unit)? = null,
) {
    val theme = LocalJudeTheme.current
    val shape = theme.shapes.chip
    val status = stringResource(if (ok) R.string.jude_ui_chip_ok else R.string.jude_ui_chip_failed)
    Row(
        modifier = Modifier
            .testTag(if (ok) CHIP_OK_TAG else CHIP_FAIL_TAG)
            .clip(shape)
            .background(theme.colors.surfaceHigh)
            .border(
                border = BorderStroke(
                    dimensionResource(R.dimen.ui_chip_stroke),
                    theme.colors.stroke,
                ),
                shape = shape,
            )
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        onClick = onClick,
                    )
                },
            )
            .semantics(mergeDescendants = true) {
                stateDescription = status
                if (onClick != null) role = Role.Button
            }
            .padding(
                start = dimensionResource(R.dimen.space_11),
                top = dimensionResource(R.dimen.space_6),
                end = dimensionResource(R.dimen.space_10),
                bottom = dimensionResource(R.dimen.space_6),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(dimensionResource(R.dimen.ui_chip_dot))
                .background(
                    color = if (ok) theme.colors.accentAlt else theme.colors.danger,
                    shape = CircleShape,
                ),
        )
        Spacer(Modifier.size(dimensionResource(R.dimen.space_8)))
        Text(
            text = text,
            modifier = Modifier.widthIn(max = dimensionResource(R.dimen.chip_text_max_width)),
            style = theme.type.meta.copy(
                fontSize = textSizeResource(R.dimen.text_small),
                letterSpacing = 0.sp,
            ),
            color = theme.colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChipDetail(detail: ActionDetail) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.space_6))
            .clip(RoundedCornerShape(12.dp))
            .background(theme.colors.surface)
            .border(BorderStroke(1.dp, theme.colors.stroke), RoundedCornerShape(12.dp))
            .padding(dimensionResource(R.dimen.space_12)),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.space_4)),
    ) {
        if (detail.kind.isNotBlank()) {
            Text(
                text = detail.kind.uppercase(LocalConfiguration.current.locales[0]),
                style = theme.type.meta,
                color = theme.colors.textMuted,
            )
        }
        if (detail.summary.isNotBlank()) {
            Text(text = detail.summary, style = theme.type.bodySmall, color = theme.colors.textSecondary)
        }
        detail.fields.forEach { field ->
            Row(Modifier.fillMaxWidth()) {
                Text(
                    text = field.label,
                    style = theme.type.meta,
                    color = theme.colors.link,
                    modifier = Modifier.widthIn(min = 96.dp),
                )
                Text(
                    text = field.value,
                    style = theme.type.bodySmall,
                    color = theme.colors.textPrimary,
                )
            }
        }
        if (detail.note.isNotBlank()) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    painter = painterResource(R.drawable.ic_info),
                    contentDescription = null,
                    tint = theme.colors.textMuted,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.size(dimensionResource(R.dimen.space_8)))
                Text(
                    text = detail.note,
                    style = theme.type.bodySmall,
                    color = theme.colors.textMuted,
                )
            }
        }
    }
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

/** Structured card drawn above the reply text, with a live countdown for timers. */
@Composable
internal fun CardView(card: Card, onCancelTimer: (Long) -> Unit) {
    if (card.items.isEmpty()) return
    val theme = LocalJudeTheme.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = dimensionResource(R.dimen.space_6))
            .clip(shape)
            .background(theme.colors.surface)
            .border(BorderStroke(1.dp, theme.colors.stroke), shape)
            .padding(
                horizontal = dimensionResource(R.dimen.space_14),
                vertical = dimensionResource(R.dimen.space_10),
            ),
    ) {
        val timerEnd = card.items.firstOrNull()?.endsAt ?: 0L
        val running = card.kind == Card.TIMER && timerEnd > System.currentTimeMillis()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = cardHeading(card),
                style = theme.type.bodySmall,
                color = theme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (running && card.refId > 0) {
                Text(
                    text = stringResource(R.string.card_cancel),
                    style = theme.type.bodySmall,
                    color = theme.colors.accentAlt,
                    modifier = Modifier
                        .clickable { onCancelTimer(card.refId) }
                        .padding(start = dimensionResource(R.dimen.space_10)),
                )
            }
        }
        card.items.forEach { item ->
            CardRow(card = card, item = item)
        }
        if (card.note.isNotBlank()) {
            Text(
                text = card.note,
                style = theme.type.bodySmall,
                color = theme.colors.textMuted,
                modifier = Modifier.padding(top = dimensionResource(R.dimen.space_4)),
            )
        }
    }
}

@Composable
private fun CardRow(card: Card, item: CardItem) {
    val theme = LocalJudeTheme.current
    Column(Modifier.padding(top = dimensionResource(R.dimen.space_6))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = cardItemTitle(card, item),
                style = theme.type.body.copy(
                    textDecoration = if (item.done) TextDecoration.LineThrough else null,
                ),
                color = if (item.done) theme.colors.textMuted else theme.colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = cardItemMeta(card, item),
                style = theme.type.bodySmall,
                color = theme.colors.textSecondary,
                maxLines = 1,
                modifier = Modifier.padding(start = dimensionResource(R.dimen.space_10)),
            )
        }
        if (item.detail.isNotBlank()) {
            Text(
                text = item.detail,
                style = theme.type.bodySmall,
                color = theme.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun cardItemMeta(card: Card, item: CardItem): String {
    if (card.kind == Card.TIMER) {
        val end = item.endsAt
        if (end > 0L) return timerText(end)
    }
    if (item.meta.isNotEmpty()) return item.meta
    return clockRange(card.kind, item)
}

/** One countdown tick per second while a running timer row is composed. */
@Composable
private fun timerText(endAt: Long): String {
    var now by remember(endAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endAt) {
        while (true) {
            delay(1_000L)
            now = System.currentTimeMillis()
        }
    }
    val left = endAt - now
    return if (left <= 0L) {
        stringResource(R.string.card_timer_done)
    } else {
        stringResource(R.string.card_timer_left, remaining(left))
    }
}

@Composable
private fun cardHeading(card: Card): String = when (card.kind) {
    Card.TIMER -> stringResource(R.string.card_timer)
    Card.ALARM -> stringResource(R.string.card_alarm)
    Card.REMINDERS -> stringResource(R.string.card_reminders)
    Card.EVENTS -> stringResource(R.string.card_calendar)
    Card.LIST -> card.title.ifEmpty { stringResource(R.string.card_list) }
    Card.WEATHER -> card.title.ifEmpty { stringResource(R.string.card_weather) }.let { place ->
        if (place == stringResource(R.string.card_weather)) {
            place
        } else {
            stringResource(R.string.card_weather_place, place)
        }
    }

    else -> card.title
}

@Composable
private fun cardItemTitle(card: Card, item: CardItem): String {
    if (card.kind == Card.WEATHER) {
        return shortDate(item.title).ifEmpty { item.title }
    }
    return item.title.ifEmpty {
        when (card.kind) {
            Card.TIMER -> stringResource(R.string.card_timer)
            Card.ALARM -> stringResource(R.string.card_alarm)
            else -> ""
        }
    }
}

private fun clockRange(kind: String, item: CardItem): String {
    val start = item.startsAt
    val end = item.endsAt
    return when (kind) {
        Card.EVENTS -> when {
            start > 0L && end > start -> "${clock(start)}–${clock(end)}"
            start > 0L -> clock(start)
            else -> ""
        }

        Card.ALARM -> if (start > 0L) clock(start) else ""
        else -> ""
    }
}

private fun clock(epochMillis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMillis))

private fun shortDate(iso: String): String = runCatching {
    val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso) ?: return@runCatching ""
    SimpleDateFormat("EEE d", Locale.getDefault()).format(parsed)
}.getOrDefault("")

private fun remaining(ms: Long): String {
    val seconds = ((ms + 999L) / 1000L).coerceAtLeast(0L)
    return if (seconds >= 3600L) {
        String.format(
            Locale.getDefault(),
            "%d:%02d:%02d",
            seconds / 3600L,
            (seconds % 3600L) / 60L,
            seconds % 60L,
        )
    } else {
        String.format(Locale.getDefault(), "%d:%02d", seconds / 60L, seconds % 60L)
    }
}

private const val CHIP_OK_TAG = "jude_chip_ok"

private const val CHIP_FAIL_TAG = "jude_chip_fail"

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
