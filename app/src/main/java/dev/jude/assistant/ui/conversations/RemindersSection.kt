package dev.jude.assistant.ui.conversations

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The local rows the Knowledge tab keeps on the phone: reminders, tasks, and running timers.
 *
 * They render in the same section grammar as the backend lists and stay visible while the
 * knowledge read is loading or failed, the way the activity drew them from the store directly.
 */
internal fun LazyListScope.remindersSection(
    state: RemindersUiState,
    actions: RemindersActions,
) {
    item(key = "reminders:header") {
        KnowledgeSectionHeader(
            title = stringResource(R.string.reminder_section),
            summary = remindersSummary(state),
            actionLabel = stringResource(R.string.reminder_add),
            onAction = actions.add,
        )
    }
    if (state.total == 0) {
        item(key = "reminders:empty") {
            KnowledgeEmptyRow(stringResource(R.string.reminder_empty))
        }
    } else {
        ReminderBucket.entries.forEach { bucket ->
            val rows = state.rows.filter { it.bucket == bucket }
            if (rows.isNotEmpty()) {
                item(key = "reminders:${bucket.name}:header") {
                    ReminderSubheading(bucketLabel(bucket))
                }
                rows.forEach { row ->
                    item(key = "reminder:${row.id}") {
                        ReminderRowView(row = row, actions = actions)
                    }
                }
            }
        }
    }

    item(key = "timers:header") {
        KnowledgeSectionHeader(
            title = stringResource(R.string.reminder_section_timers),
            summary = timersSummary(state.timers.size),
        )
    }
    if (state.timers.isEmpty()) {
        item(key = "timers:empty") {
            KnowledgeEmptyRow(stringResource(R.string.reminder_empty_timers))
        }
    } else {
        state.timers.forEach { timer ->
            item(key = "timer:${timer.id}") {
                KnowledgeRow(
                    title = timer.title,
                    subtitle = timer.subtitle,
                    actionLabel = stringResource(R.string.card_cancel),
                    destructive = true,
                    onAction = { actions.cancelTimer(timer) },
                )
            }
        }
    }
}

@Composable
private fun remindersSummary(state: RemindersUiState): String = when {
    state.total == 0 -> stringResource(R.string.reminder_summary_zero)
    state.open == 0 -> pluralStringResource(R.plurals.reminder_summary_done, state.total, state.total)
    else -> pluralStringResource(R.plurals.reminder_summary_open, state.open, state.open)
}

@Composable
private fun timersSummary(running: Int): String = if (running == 0) {
    stringResource(R.string.reminder_timers_zero)
} else {
    pluralStringResource(R.plurals.reminder_timers_running, running, running)
}

@Composable
private fun bucketLabel(bucket: ReminderBucket): String = stringResource(
    when (bucket) {
        ReminderBucket.Today -> R.string.reminder_bucket_today
        ReminderBucket.Upcoming -> R.string.reminder_bucket_upcoming
        ReminderBucket.Overdue -> R.string.reminder_bucket_overdue
        ReminderBucket.Done -> R.string.reminder_bucket_done
    },
)

@Composable
private fun ReminderSubheading(text: String) {
    val theme = LocalJudeTheme.current
    Text(
        text = text,
        modifier = Modifier.padding(
            top = dimensionResource(R.dimen.space_10),
            bottom = dimensionResource(R.dimen.space_1),
        ),
        style = theme.type.meta,
        color = theme.colors.onSurfaceMuted,
    )
}

@Composable
private fun ReminderRowView(row: ReminderRow, actions: RemindersActions) {
    val theme = LocalJudeTheme.current
    val markLabel = stringResource(
        if (row.done) R.string.knowledge_mark_undone else R.string.knowledge_mark_done,
        row.title,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(
            checked = row.done,
            onCheckedChange = { checked -> actions.toggle(row, checked) },
            modifier = Modifier.semantics { contentDescription = markLabel },
            colors = CheckboxDefaults.colors(
                checkedColor = theme.colors.primary,
                uncheckedColor = theme.colors.onSurfaceMuted,
                checkmarkColor = theme.colors.onPrimary,
            ),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable { actions.edit(row) }
                .padding(
                    top = dimensionResource(R.dimen.space_6),
                    end = dimensionResource(R.dimen.space_8),
                    bottom = dimensionResource(R.dimen.space_6),
                ),
        ) {
            Text(
                text = row.title,
                style = theme.type.bodyStrong.copy(
                    color = if (row.done) theme.colors.onSurfaceMuted else theme.colors.onSurface,
                    textDecoration = if (row.done) TextDecoration.LineThrough else null,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = row.subtitle,
                modifier = Modifier.padding(top = dimensionResource(R.dimen.space_2)),
                style = theme.type.bodySmall,
                color = theme.colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LinkText(stringResource(R.string.knowledge_delete), theme.colors.error) {
            actions.delete(row)
        }
    }
}

@Preview(showBackground = true)
@Composable
internal fun ReminderSubheadingPreview() = JudeTheme(JudeThemeKind.PAPER) {
    ReminderSubheading(text = "TODAY")
}

@Preview(showBackground = true)
@Composable
internal fun ReminderRowViewPreview() = JudeTheme(JudeThemeKind.PAPER) {
    ReminderRowView(
        row = ReminderRow(
            id = 1L,
            title = "Call Anna",
            subtitle = "Today, 09:00",
            done = false,
            bucket = ReminderBucket.Today,
        ),
        actions = RemindersActions(),
    )
}
