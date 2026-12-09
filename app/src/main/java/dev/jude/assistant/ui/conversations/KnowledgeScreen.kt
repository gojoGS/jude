package dev.jude.assistant.ui.conversations

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.backend.KnowledgeSnapshot
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ErrorState
import dev.jude.assistant.ui.components.LoadingState
import dev.jude.assistant.ui.components.NavigationChevron
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import dev.jude.contracts.ListDto
import dev.jude.contracts.ListItemDto
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionDto
import dev.jude.contracts.NoteDto

/**
 * The Knowledge pane: suggestions, memories, notes, and lists in the settings row grammar.
 *
 * The list is lazy with stable keys per entry, so a refreshed snapshot does not rebuild rows that
 * stayed the same. An error keeps the content visible and adds one retry box above it.
 */
@Composable
internal fun KnowledgeScreen(
    state: KnowledgeUiState,
    actions: KnowledgeActions,
    modifier: Modifier = Modifier,
    reminders: RemindersUiState = RemindersUiState(),
    reminderActions: RemindersActions = RemindersActions(),
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = dimensionResource(R.dimen.space_24),
            end = dimensionResource(R.dimen.space_24),
            bottom = dimensionResource(R.dimen.ui_screen_bottom),
        ),
    ) {
        when (state) {
            KnowledgeUiState.Loading -> item(key = "loading") {
                LoadingState(stringResource(R.string.knowledge_loading))
            }

            is KnowledgeUiState.Failed -> item(key = "failed") {
                ErrorState(
                    title = stringResource(R.string.knowledge_failed_title),
                    subtitle = knowledgeErrorText(state.error),
                    retryLabel = stringResource(R.string.knowledge_retry),
                    onRetry = actions.retry,
                )
            }

            is KnowledgeUiState.Ready -> {
                state.error?.let { error ->
                    item(key = "error") {
                        KnowledgeErrorBox(text = knowledgeErrorText(error), onRetry = actions.retry)
                    }
                }
                state.notice?.let { notice ->
                    item(key = "notice") { KnowledgeNoticeText(notice) }
                }
                suggestionsSection(state.snapshot.suggestions, actions)
                memoriesSection(state.snapshot.memories, actions)
                notesSection(state.snapshot.notes, actions)
                listsSection(state.snapshot.lists, actions)
            }
        }
        // Local reminders and timers stay visible even when the backend read fails.
        remindersSection(reminders, reminderActions)
    }
}

@Composable
private fun knowledgeErrorText(error: KnowledgeError): String = stringResource(
    when (error) {
        KnowledgeError.Unpaired -> R.string.knowledge_unpaired
        KnowledgeError.Unreachable -> R.string.knowledge_unreachable
    },
)

// ------------------------------------------------------------------- sections

private fun LazyListScope.suggestionsSection(
    suggestions: List<MemorySuggestionDto>,
    actions: KnowledgeActions,
) {
    item(key = "suggested:header") {
        KnowledgeSectionHeader(
            title = stringResource(R.string.knowledge_section_suggested),
            summary = pluralStringResource(R.plurals.knowledge_summary_pending, suggestions.size, suggestions.size),
        )
    }
    if (suggestions.isEmpty()) {
        item(key = "suggested:empty") {
            KnowledgeEmptyRow(stringResource(R.string.knowledge_empty_suggestions))
        }
        return
    }
    suggestions.forEach { suggestion ->
        item(key = "suggested:${suggestion.id}") {
            SuggestionRow(suggestion, actions)
        }
    }
}

private fun LazyListScope.memoriesSection(
    memories: List<MemoryDto>,
    actions: KnowledgeActions,
) {
    item(key = "memories:header") {
        KnowledgeSectionHeader(
            title = stringResource(R.string.knowledge_section_memories),
            summary = pluralStringResource(R.plurals.knowledge_summary_saved, memories.size, memories.size),
        )
    }
    if (memories.isEmpty()) {
        item(key = "memories:empty") {
            KnowledgeEmptyRow(stringResource(R.string.knowledge_empty_memories))
        }
        return
    }
    memories.forEach { memory ->
        item(key = "memory:${memory.key}") {
            KnowledgeRow(
                title = memory.key,
                subtitle = memory.value,
                actionLabel = stringResource(R.string.knowledge_delete),
                destructive = true,
                onAction = { actions.deleteMemory(memory) },
                onClick = { actions.editMemory(memory) },
            )
        }
    }
}

private fun LazyListScope.notesSection(
    notes: List<NoteDto>,
    actions: KnowledgeActions,
) {
    item(key = "notes:header") {
        KnowledgeSectionHeader(
            title = stringResource(R.string.knowledge_section_notes),
            summary = pluralStringResource(R.plurals.knowledge_note_count, notes.size, notes.size),
            actionLabel = stringResource(R.string.knowledge_add_note),
            onAction = actions.addNote,
        )
    }
    if (notes.isEmpty()) {
        item(key = "notes:empty") {
            KnowledgeEmptyRow(stringResource(R.string.knowledge_empty_notes))
        }
        return
    }
    notes.forEach { note ->
        item(key = "note:${note.title}") {
            KnowledgeRow(
                title = note.title,
                subtitle = note.body,
                actionLabel = stringResource(R.string.knowledge_delete),
                destructive = true,
                onAction = { actions.deleteNote(note) },
                onClick = { actions.editNote(note) },
            )
        }
    }
}

private fun LazyListScope.listsSection(
    lists: List<ListDto>,
    actions: KnowledgeActions,
) {
    item(key = "lists:header") {
        KnowledgeSectionHeader(
            title = stringResource(R.string.knowledge_section_lists),
            summary = listsSummary(lists),
        )
    }
    if (lists.isEmpty()) {
        item(key = "lists:empty") {
            KnowledgeEmptyRow(stringResource(R.string.knowledge_empty_lists))
        }
        return
    }
    lists.forEach { list ->
        item(key = "list:${list.name}") {
            ListHeaderRow(list, actions)
        }
        if (list.items.isEmpty()) {
            item(key = "list:${list.name}:empty") {
                KnowledgeEmptyRow(stringResource(R.string.knowledge_empty_list_items))
            }
        } else {
            list.items.forEach { item ->
                item(key = "list:${list.name}:item:${item.id}") {
                    ListItemRow(list, item, actions)
                }
            }
        }
    }
}

@Composable
private fun listsSummary(lists: List<ListDto>): String {
    val countText = pluralStringResource(R.plurals.knowledge_list_count, lists.size, lists.size)
    if (lists.isEmpty()) return countText
    val remaining = lists.sumOf { list -> list.items.count { !it.done } }
    val detail = if (remaining == 0) {
        stringResource(R.string.knowledge_lists_all_done)
    } else {
        pluralStringResource(R.plurals.knowledge_lists_left, remaining, remaining)
    }
    return countText + stringResource(R.string.knowledge_summary_separator) + detail
}

// ---------------------------------------------------------------------- rows

@Composable
private fun SuggestionRow(suggestion: MemorySuggestionDto, actions: KnowledgeActions) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.space_10)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = suggestion.value,
                modifier = Modifier.weight(1f),
                style = theme.type.bodyStrong,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            LinkText(stringResource(R.string.knowledge_accept), theme.colors.link) {
                actions.acceptSuggestion(suggestion)
            }
            LinkText(stringResource(R.string.knowledge_edit), theme.colors.link) {
                actions.editSuggestion(suggestion)
            }
            LinkText(stringResource(R.string.knowledge_dismiss), theme.colors.danger) {
                actions.dismissSuggestion(suggestion)
            }
        }
        Text(
            text = suggestion.key,
            modifier = Modifier.padding(
                top = dimensionResource(R.dimen.space_2),
                end = dimensionResource(R.dimen.space_12),
            ),
            style = theme.type.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun KnowledgeRow(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    destructive: Boolean = false,
    onAction: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val theme = LocalJudeTheme.current
    val click = if (onClick == null) {
        Modifier
    } else {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = LocalIndication.current,
            onClick = onClick,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(click)
            .padding(vertical = dimensionResource(R.dimen.space_10)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = theme.type.bodyStrong,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (actionLabel != null && onAction != null) {
                LinkText(
                    label = actionLabel,
                    color = if (destructive) theme.colors.danger else theme.colors.link,
                    onClick = onAction,
                )
            }
            if (onClick != null) {
                NavigationChevron()
            }
        }
        Text(
            text = subtitle,
            modifier = Modifier.padding(
                top = dimensionResource(R.dimen.space_2),
                end = dimensionResource(R.dimen.space_12),
            ),
            style = theme.type.bodySmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ListHeaderRow(list: ListDto, actions: KnowledgeActions) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                top = dimensionResource(R.dimen.space_16),
                bottom = dimensionResource(R.dimen.space_2),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = list.name,
            modifier = Modifier.weight(1f),
            style = theme.type.bodyStrong,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (list.items.isNotEmpty()) {
            val left = list.items.count { !it.done }
            Text(
                text = pluralStringResource(R.plurals.knowledge_lists_left, left, left),
                modifier = Modifier.padding(start = dimensionResource(R.dimen.space_8)),
                style = theme.type.meta,
                color = theme.colors.textMuted,
            )
        }
        LinkText(stringResource(R.string.knowledge_add_item), theme.colors.link) {
            actions.addListItem(list)
        }
    }
}

@Composable
private fun ListItemRow(list: ListDto, item: ListItemDto, actions: KnowledgeActions) {
    val theme = LocalJudeTheme.current
    val markLabel = stringResource(
        if (item.done) R.string.knowledge_mark_undone else R.string.knowledge_mark_done,
        item.text,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.space_4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = item.done,
            onCheckedChange = { checked -> actions.toggleItem(list, item, checked) },
            modifier = Modifier.semantics { contentDescription = markLabel },
            colors = CheckboxDefaults.colors(
                checkedColor = theme.colors.accent,
                uncheckedColor = theme.colors.textMuted,
                checkmarkColor = theme.colors.sendIcon,
            ),
        )
        Text(
            text = item.text,
            modifier = Modifier.weight(1f),
            style = theme.type.body.copy(
                color = if (item.done) theme.colors.textMuted else theme.colors.textPrimary,
                textDecoration = if (item.done) TextDecoration.LineThrough else null,
            ),
        )
        LinkText(stringResource(R.string.knowledge_remove), theme.colors.danger) {
            actions.deleteItem(list, item)
        }
    }
}

// -------------------------------------------------------------------- pieces

@Composable
internal fun KnowledgeSectionHeader(
    title: String,
    summary: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.space_24), bottom = dimensionResource(R.dimen.space_2)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = title, style = theme.type.section)
        Text(
            text = summary,
            modifier = Modifier.weight(1f),
            style = theme.type.section,
            textAlign = TextAlign.End,
        )
        if (actionLabel != null && onAction != null) {
            LinkText(label = actionLabel, color = theme.colors.link, onClick = onAction)
        }
    }
}

@Composable
internal fun KnowledgeEmptyRow(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(vertical = dimensionResource(R.dimen.space_6)),
        style = LocalJudeTheme.current.type.bodySmall,
    )
}

@Composable
private fun KnowledgeErrorBox(text: String, onRetry: () -> Unit) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.space_8))
            .background(color = theme.colors.surfaceHigh, shape = theme.shapes.input)
            .border(
                width = dimensionResource(R.dimen.space_1),
                color = theme.colors.stroke,
                shape = theme.shapes.input,
            )
            .padding(
                horizontal = dimensionResource(R.dimen.space_14),
                vertical = dimensionResource(R.dimen.space_12),
            ),
    ) {
        Text(text = text, style = theme.type.body, color = theme.colors.textPrimary)
        TextButton(
            onClick = onRetry,
            contentPadding = PaddingValues(horizontal = 0.dp),
        ) {
            Text(
                text = stringResource(R.string.knowledge_retry),
                style = theme.type.ui,
                color = theme.colors.link,
            )
        }
    }
}

@Composable
private fun KnowledgeNoticeText(notice: KnowledgeNotice) {
    val theme = LocalJudeTheme.current
    val text = when (notice) {
        is KnowledgeNotice.SaveFailed -> stringResource(
            R.string.knowledge_save_failed,
            notice.reason ?: stringResource(R.string.knowledge_save_failed_unknown),
        )
    }
    Text(
        text = text,
        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_8)),
        style = theme.type.bodySmall,
        color = theme.colors.danger,
    )
}

/** A small inline action at the end of a row, the settings link style. */
@Composable
internal fun LinkText(label: String, color: Color, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    Text(
        text = label,
        modifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .semantics { role = Role.Button }
            .padding(
                start = dimensionResource(R.dimen.space_10),
                top = dimensionResource(R.dimen.space_6),
                bottom = dimensionResource(R.dimen.space_6),
            ),
        style = theme.type.ui,
        color = color,
        maxLines = 1,
    )
}

@Preview(showBackground = true)
@Composable
internal fun KnowledgeScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    KnowledgeScreen(state = KnowledgeUiState.Ready(KnowledgeSnapshot()), actions = KnowledgeActions())
}

@Preview(showBackground = true)
@Composable
internal fun SuggestionRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    SuggestionRow(MemorySuggestionDto(1L, "home", "Lives in Budapest"), KnowledgeActions())
}

@Preview(showBackground = true)
@Composable
internal fun KnowledgeRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    KnowledgeRow(title = "Home", subtitle = "Lives in Budapest", actionLabel = "Delete", destructive = true, onAction = {}, onClick = {})
}

@Preview(showBackground = true)
@Composable
internal fun ListHeaderRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ListHeaderRow(ListDto("Groceries", listOf(ListItemDto(1L, "Milk"))), KnowledgeActions())
}

@Preview(showBackground = true)
@Composable
internal fun ListItemRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ListItemRow(ListDto("Groceries"), ListItemDto(1L, "Milk", true), KnowledgeActions())
}

@Preview(showBackground = true)
@Composable
internal fun KnowledgeSectionHeaderPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    KnowledgeSectionHeader(title = "Memories", summary = "3 saved", actionLabel = "Add note", onAction = {})
}

@Preview(showBackground = true)
@Composable
internal fun KnowledgeEmptyRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    KnowledgeEmptyRow("No notes yet")
}

@Preview(showBackground = true)
@Composable
internal fun KnowledgeErrorBoxPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    KnowledgeErrorBox(text = "Backend unreachable.", onRetry = {})
}

@Preview(showBackground = true)
@Composable
internal fun KnowledgeNoticeTextPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    KnowledgeNoticeText(KnowledgeNotice.SaveFailed("Timeout"))
}

@Preview(showBackground = true)
@Composable
internal fun LinkTextPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    LinkText(label = "Delete", color = Color.White, onClick = {})
}
