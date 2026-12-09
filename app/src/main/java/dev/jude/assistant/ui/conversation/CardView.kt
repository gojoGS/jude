package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import dev.jude.contracts.Card
import dev.jude.contracts.CardItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * The structured card a reply can carry: timers, alarms, reminders, events, lists, weather, and
 * the one-row action cards permission-gated tools emit.
 *
 * Card formatting is its own concern, not part of the transcript bubble: the shape comes from the
 * backend contract, the counts-down logic is local, and any screen that shows a card (a reply, a
 * briefing, an automation run) needs the same rendering. [CardView] is the entry point; everything
 * below it is the heading, row, and clock formatting it uses.
 */

/** Structured card drawn above the reply text, with a live countdown for timers. */
@Composable
internal fun CardView(
    card: Card,
    onCancelTimer: (Long) -> Unit,
    onSaveAttachment: (AttachmentMeta) -> Unit,
) {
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
            CardRow(card = card, item = item, onSaveAttachment = onSaveAttachment)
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
private fun CardRow(card: Card, item: CardItem, onSaveAttachment: (AttachmentMeta) -> Unit) {
    val theme = LocalJudeTheme.current
    val open = if (card.kind == Card.FILE && item.attachmentId.isNotBlank()) {
        Modifier.clickable {
            onSaveAttachment(
                AttachmentMeta(
                    name = item.title,
                    mime = item.mime,
                    size = item.size,
                    id = item.attachmentId,
                ),
            )
        }
    } else {
        Modifier
    }
    Column(Modifier.padding(top = dimensionResource(R.dimen.space_6)).then(open)) {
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
    if (card.kind == Card.FILE) return stringResource(R.string.card_download_file)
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
    Card.FILE -> stringResource(R.string.card_file)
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

@Preview(showBackground = true)
@Composable
internal fun CardViewPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    CardView(
        card = Card(
            kind = Card.TIMER,
            items = listOf(
                CardItem(title = "Tea", endsAt = System.currentTimeMillis() + 180_000L),
            ),
            note = "The timer runs even when Jude is closed.",
            refId = 12L,
        ),
        onCancelTimer = {},
        onSaveAttachment = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun CardRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    CardRow(
        card = Card(kind = Card.LIST, title = "Groceries"),
        item = CardItem(title = "Milk", detail = "Two litres", done = true),
        onSaveAttachment = {},
    )
}
