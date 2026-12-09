package dev.jude.assistant.ui.conversations

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.NavigationChevron
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * One history row: effective title, an active/pinned marker, and the message-count subtitle.
 *
 * A tap opens the thread; a long press opens the rename/pin/share/delete menu, the same pair the
 * activity wired. The whole row is one merged button for accessibility.
 */
@Composable
internal fun ConversationRow(
    row: ChatsRow,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics(mergeDescendants = true) { role = Role.Button }
            .padding(vertical = dimensionResource(R.dimen.space_13)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = row.title,
                modifier = Modifier.weight(1f),
                style = theme.type.bodyStrong.copy(fontSize = 16.sp, color = theme.colors.textPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.active) {
                StatusMarker(
                    label = stringResource(R.string.conversations_active),
                    color = theme.colors.accentAlt,
                )
            }
            if (row.pinned) {
                StatusMarker(
                    label = stringResource(R.string.conversations_pinned),
                    color = theme.colors.textMuted,
                )
            }
            Spacer(Modifier.width(dimensionResource(R.dimen.space_8)))
            NavigationChevron()
        }
        Spacer(Modifier.height(dimensionResource(R.dimen.space_2)))
        Text(
            text = row.subtitle,
            modifier = Modifier.padding(end = dimensionResource(R.dimen.space_12)),
            style = theme.type.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatusMarker(label: String, color: Color) {
    val theme = LocalJudeTheme.current
    Spacer(Modifier.width(dimensionResource(R.dimen.space_10)))
    Spacer(
        Modifier
            .size(dimensionResource(R.dimen.space_6))
            .background(color = color, shape = CircleShape),
    )
    Text(
        text = label,
        modifier = Modifier.padding(start = dimensionResource(R.dimen.space_6)),
        style = theme.type.meta,
        color = color,
    )
}

@Preview(showBackground = true)
@Composable
internal fun ConversationRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ConversationRow(
        row = ChatsRow(
            id = "conv-1",
            title = "Dentist booking",
            subtitle = "6 messages",
            active = true,
            pinned = true,
        ),
        onClick = {},
        onLongClick = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun StatusMarkerPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    StatusMarker(label = "Active", color = Color.White)
}
