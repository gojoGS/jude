package dev.jude.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActionHistoryScreen(
    state: HistoryUiState,
    onBack: () -> Unit,
    onClear: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    val time = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    JudeScreen(title = stringResource(R.string.action_history_title), onBack = onBack) {
        if (state.entries.isEmpty()) {
            InfoRow(
                title = stringResource(R.string.action_history_empty_title),
                subtitle = stringResource(R.string.action_history_empty_subtitle),
            )
        } else {
            SectionLabel(stringResource(R.string.section_recent))
            state.entries.forEach { entry ->
                HistoryRow(entry = entry, time = time)
            }
            SectionLabel(stringResource(R.string.section_history))
            ClearRow(count = state.entries.size, onClick = { confirmClear = true })
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.action_history_clear_title)) },
            text = { Text(stringResource(R.string.action_history_clear_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClear()
                    },
                ) {
                    Text(stringResource(R.string.action_history_clear_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.confirmation_cancel))
                }
            },
        )
    }
}

@Composable
private fun HistoryRow(entry: HistoryItem, time: SimpleDateFormat) {
    val theme = LocalJudeTheme.current
    val fallbackSummary = stringResource(
        if (entry.ok) R.string.action_detail_completed else R.string.action_detail_failed,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.space_13)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.label,
                style = theme.type.bodyStrong,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = time.format(Date(entry.at)),
                style = theme.type.bodySmall,
                color = theme.colors.textMuted,
            )
        }
        Row(
            modifier = Modifier.padding(top = dimensionResource(R.dimen.space_4)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(
                modifier = Modifier
                    .size(dimensionResource(R.dimen.space_5))
                    .background(
                        color = if (entry.ok) theme.colors.accentAlt else theme.colors.danger,
                        shape = CircleShape,
                    ),
            )
            Spacer(Modifier.width(dimensionResource(R.dimen.space_8)))
            Text(
                text = entry.summary.ifBlank {
                    fallbackSummary
                },
                style = theme.type.bodySmall,
                color = if (entry.ok) theme.colors.textSecondary else theme.colors.danger,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    HorizontalDivider(color = theme.colors.stroke, thickness = 1.dp)
}

@Composable
private fun ClearRow(count: Int, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    Text(
        text = pluralStringResource(
            R.plurals.action_history_clear_summary,
            count,
            count,
        ),
        style = theme.type.bodySmall,
        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_2)),
    )
    ActionButton(
        label = stringResource(R.string.action_history_clear),
        onClick = onClick,
        emphasis = ActionEmphasis.Danger,
    )
}

@Preview(showBackground = true)
@Composable
internal fun ActionHistoryScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ActionHistoryScreen(
        state = HistoryUiState(
            entries = listOf(
                HistoryItem(
                    label = "Call Anna",
                    at = System.currentTimeMillis() - 60_000L,
                    ok = true,
                    summary = "Called Anna on her mobile",
                ),
                HistoryItem(
                    label = "Turn on the kitchen lights",
                    at = System.currentTimeMillis() - 120_000L,
                    ok = false,
                    summary = "Device unreachable",
                ),
            ),
        ),
        onBack = {},
        onClear = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun HistoryRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    HistoryRow(
        entry = HistoryItem(
            label = "Send the weekly summary",
            at = System.currentTimeMillis(),
            ok = false,
            summary = "Backend timed out after 30 seconds",
        ),
        time = SimpleDateFormat("MMM d, HH:mm", Locale.US),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ClearRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ClearRow(count = 3, onClick = {})
}
