package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jude.assistant.R
import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.DetailFact
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The action chip a turn can carry: one line for the tool name, and the expanded detail sheet the
 * chip opens. A chip either links to the conversation the action produced or expands in place, so
 * the two cases stay visibly different.
 */

/** Action badge row: the chip plus its optional expanded detail. */
@Composable
internal fun ChipRow(
    row: TranscriptRow.Chip,
    expanded: Boolean,
    actions: ConversationActions,
) {
    val suggestion = row.suggestion
    if (suggestion != null) {
        SuggestionChipRow(chip = suggestion, onAccept = actions::acceptMemorySuggestion)
        return
    }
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
 * The one-tap offer to remember a fact. It is a button until it is remembered; after that it is a
 * plain status chip. Its text and state description come from resources, and the remembered text
 * passed to the action is what the transcript keeps for a later reload.
 */
@Composable
private fun SuggestionChipRow(
    chip: SuggestionChip,
    onAccept: (Long, String) -> Unit,
) {
    val subject = if (chip.value.isBlank()) chip.key else "${chip.key}: ${chip.value}"
    val remembered = stringResource(R.string.conversation_memory_remembered, subject)
    val text = when (chip.phase) {
        SuggestionPhase.PENDING -> stringResource(R.string.conversation_memory_suggestion, subject)
        SuggestionPhase.SAVING -> stringResource(R.string.conversation_memory_saving, subject)
        SuggestionPhase.REMEMBERED -> remembered
        SuggestionPhase.FAILED -> stringResource(R.string.conversation_memory_failed, subject)
    }
    val status = when (chip.phase) {
        SuggestionPhase.PENDING -> stringResource(R.string.conversation_memory_state_pending)
        SuggestionPhase.SAVING -> stringResource(R.string.conversation_memory_state_saving)
        SuggestionPhase.REMEMBERED -> stringResource(R.string.conversation_memory_state_remembered)
        SuggestionPhase.FAILED -> stringResource(R.string.conversation_memory_state_failed)
    }
    val onClick: (() -> Unit)? = when (chip.phase) {
        SuggestionPhase.PENDING, SuggestionPhase.FAILED -> ({ onAccept(chip.id, remembered) })
        SuggestionPhase.SAVING, SuggestionPhase.REMEMBERED -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.space_4)),
        horizontalAlignment = Alignment.Start,
    ) {
        ActionChip(
            text = text,
            ok = chip.phase != SuggestionPhase.FAILED,
            onClick = onClick,
            status = status,
        )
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
    status: String? = null,
) {
    val theme = LocalJudeTheme.current
    val shape = theme.shapes.chip
    val stateText = status ?: stringResource(
        if (ok) R.string.jude_ui_chip_ok else R.string.jude_ui_chip_failed,
    )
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
                stateDescription = stateText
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

private const val CHIP_OK_TAG = "jude_chip_ok"

private const val CHIP_FAIL_TAG = "jude_chip_fail"

@Preview(showBackground = true)
@Composable
internal fun ChipRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ChipRow(
        row = TranscriptRow.Chip(
            id = 1L,
            text = "Timer set for 10 minutes",
            ok = true,
            detail = ActionDetail(
                kind = "timer",
                summary = "The phone owns this timer, so it runs while Jude is closed.",
                fields = listOf(
                    DetailFact(label = "Ends", value = "09:42"),
                    DetailFact(label = "Length", value = "10 minutes"),
                ),
                note = "Cancel it from the card above the reply.",
            ),
        ),
        expanded = true,
        actions = PreviewConversationActions,
    )
}

@Preview(showBackground = true)
@Composable
internal fun SuggestionChipRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    SuggestionChipRow(
        chip = SuggestionChip(id = 2L, key = "sister", value = "Anna"),
        onAccept = { _, _ -> },
    )
}

@Preview(showBackground = true)
@Composable
internal fun ActionChipPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ActionChip(
        text = "Reminder saved",
        ok = true,
        onClick = {},
        status = "Saved",
    )
}

@Preview(showBackground = true)
@Composable
internal fun ChipDetailPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ChipDetail(
        detail = ActionDetail(
            kind = "calendar",
            summary = "Created one event on the phone calendar.",
            fields = listOf(DetailFact(label = "When", value = "Tomorrow 09:00")),
            note = "You can delete it in the calendar app.",
        ),
    )
}
