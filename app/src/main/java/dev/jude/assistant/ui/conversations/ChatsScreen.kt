package dev.jude.assistant.ui.conversations

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jude.assistant.R
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The chats pane: a fixed search field over a lazy history list.
 *
 * The first row always starts a new thread, then the section label ("RECENT", or "RESULTS" while
 * searching) opens the rows, matching the activity's order.
 */
@Composable
internal fun ChatsScreen(
    state: ChatsUiState,
    actions: ChatsActions,
    modifier: Modifier = Modifier,
    onSearchBounds: (Rect?) -> Unit = {},
) {
    val theme = LocalJudeTheme.current
    Column(modifier = modifier.fillMaxSize()) {
        ConversationSearchBar(
            query = state.query,
            onQueryChange = actions.changeQuery,
            onClear = actions.clearQuery,
            onBounds = onSearchBounds,
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(
                start = dimensionResource(R.dimen.space_24),
                end = dimensionResource(R.dimen.space_24),
                bottom = dimensionResource(R.dimen.ui_screen_bottom),
            ),
        ) {
            item(key = "new") {
                NewConversationRow(onClick = actions.newConversation)
            }
            item(key = "new-divider") {
                HorizontalDivider(color = theme.colors.stroke, thickness = dimensionResource(R.dimen.space_1))
            }
            item(key = "section") {
                SectionLabel(
                    stringResource(
                        if (state.query.isBlank()) R.string.section_recent else R.string.section_results,
                    ),
                )
            }
            if (state.rows.isEmpty()) {
                item(key = "empty") {
                    ChatsEmpty(query = state.query, onClear = actions.clearQuery)
                }
            } else {
                itemsIndexed(items = state.rows, key = { _, row -> "conversation:${row.id}" }) { index, row ->
                    ConversationRow(
                        row = row,
                        onClick = { actions.openConversation(row.id) },
                        onLongClick = { actions.openActions(row) },
                    )
                    if (index < state.rows.lastIndex) {
                        HorizontalDivider(
                            color = theme.colors.stroke,
                            thickness = dimensionResource(R.dimen.space_1),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    onBounds: (Rect?) -> Unit,
) {
    val theme = LocalJudeTheme.current
    val shape = theme.shapes.input
    val hint = stringResource(R.string.conversations_search_hint)
    val clearLabel = stringResource(R.string.conversations_search_clear)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = dimensionResource(R.dimen.space_20),
                top = dimensionResource(R.dimen.space_2),
                end = dimensionResource(R.dimen.space_20),
                bottom = dimensionResource(R.dimen.space_6),
            )
            .height(dimensionResource(R.dimen.touch_target))
            .clip(shape)
            .background(color = theme.colors.surfaceHigh, shape = shape)
            .border(width = dimensionResource(R.dimen.space_1), color = theme.colors.stroke, shape = shape)
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .padding(start = dimensionResource(R.dimen.space_16), end = dimensionResource(R.dimen.space_4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = theme.type.body.copy(color = theme.colors.textPrimary),
            cursorBrush = SolidColor(theme.colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorationBox = { innerTextField ->
                if (query.isEmpty()) {
                    Text(text = hint, style = theme.type.body, color = theme.colors.textMuted)
                }
                innerTextField()
            },
        )
        if (query.isNotEmpty()) {
            IconButton(
                onClick = onClear,
                modifier = Modifier.size(dimensionResource(R.dimen.icon_button_small)),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = clearLabel,
                    tint = theme.colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun NewConversationRow(onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) { role = Role.Button }
            .padding(vertical = dimensionResource(R.dimen.space_13)),
    ) {
        Text(
            text = stringResource(R.string.conversations_new),
            style = theme.type.bodyStrong.copy(fontSize = 16.sp, color = theme.colors.link),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(dimensionResource(R.dimen.space_2)))
        Text(
            text = stringResource(R.string.conversations_new_subtitle),
            style = theme.type.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChatsEmpty(query: String, onClear: () -> Unit) {
    val theme = LocalJudeTheme.current
    if (query.isBlank()) {
        InfoRow(
            title = stringResource(R.string.conversations_empty_title),
            subtitle = stringResource(R.string.conversations_empty_body),
        )
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                top = dimensionResource(R.dimen.space_24),
                bottom = dimensionResource(R.dimen.space_14),
            ),
    ) {
        Text(
            text = stringResource(R.string.conversations_no_matches_title, query),
            style = theme.type.bodyStrong,
        )
        Text(
            text = stringResource(R.string.conversations_no_matches_body),
            modifier = Modifier.padding(top = dimensionResource(R.dimen.space_6)),
            style = theme.type.bodySmall,
        )
        TextButton(
            onClick = onClear,
            contentPadding = PaddingValues(horizontal = 0.dp),
        ) {
            Text(
                text = stringResource(R.string.conversations_clear_search),
                style = theme.type.ui,
                color = theme.colors.link,
            )
        }
    }
}
