package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.IconAction
import dev.jude.assistant.ui.components.IconEmphasis
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The single entry point for what goes into a message: screen capture, the camera, or the file
 * picker. [trigger] supplies the button, so the composer's plus and the orb's plus open the same
 * menu. The popup is anchored to the button and opens upward, keeping the draft visible.
 */
@Composable
internal fun AttachmentMenu(
    actions: ConversationActions,
    modifier: Modifier = Modifier,
    trigger: @Composable (onClick: () -> Unit) -> Unit,
) {
    val theme = LocalJudeTheme.current
    val menuDescription = stringResource(R.string.conversation_attach_menu)
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        trigger { expanded = true }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .widthIn(min = dimensionResource(R.dimen.attach_menu_min_width))
                .semantics { contentDescription = menuDescription },
            containerColor = theme.colors.surface,
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 0.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, theme.colors.stroke),
        ) {
            AttachMenuItem(
                icon = R.drawable.ic_screen_read,
                title = stringResource(R.string.conversation_attach_read_screen),
                subtitle = stringResource(R.string.conversation_attach_read_screen_hint),
                tag = ATTACH_READ_SCREEN_TAG,
                onClick = {
                    expanded = false
                    actions.readScreenScreenshot()
                },
            )
            AttachMenuItem(
                icon = R.drawable.ic_camera,
                title = stringResource(R.string.conversation_attach_photo),
                subtitle = stringResource(R.string.conversation_attach_photo_hint),
                tag = ATTACH_PHOTO_TAG,
                onClick = {
                    expanded = false
                    actions.takePhoto()
                },
            )
            AttachMenuItem(
                icon = R.drawable.ic_attachment,
                title = stringResource(R.string.conversation_attach_file),
                subtitle = stringResource(R.string.conversation_attach_file_hint),
                tag = ATTACH_FILE_TAG,
                onClick = {
                    expanded = false
                    actions.chooseAttachment()
                },
            )
        }
    }
}

/** The composer's plus: the default trigger, with the menu anchored to it. */
@Composable
internal fun AttachmentMenuButton(actions: ConversationActions) {
    AttachmentMenu(actions) { onClick ->
        IconAction(
            painter = painterResource(R.drawable.ic_plus),
            contentDescription = stringResource(R.string.conversation_add_attachment),
            onClick = onClick,
            emphasis = IconEmphasis.Secondary,
            modifier = Modifier.testTag(ATTACH_MENU_TAG),
        )
    }
}

/** One row of the attach menu: an accent glyph, a title, and a one-line explanation. */
@Composable
private fun AttachMenuItem(
    icon: Int,
    title: String,
    subtitle: String,
    tag: String,
    onClick: () -> Unit,
) {
    val theme = LocalJudeTheme.current
    DropdownMenuItem(
        modifier = Modifier.testTag(tag),
        onClick = onClick,
        leadingIcon = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = theme.colors.accentAlt,
                modifier = Modifier.size(dimensionResource(R.dimen.space_20)),
            )
        },
        text = {
            Column(modifier = Modifier.padding(vertical = dimensionResource(R.dimen.space_4))) {
                Text(
                    text = title,
                    style = theme.type.ui,
                    color = theme.colors.textPrimary,
                )
                Text(
                    text = subtitle,
                    style = theme.type.meta,
                    color = theme.colors.textMuted,
                )
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
internal fun AttachmentMenuPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AttachmentMenu(
        actions = PreviewConversationActions,
        trigger = { Text("Attach") },
    )
}

@Preview(showBackground = true)
@Composable
internal fun AttachmentMenuButtonPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AttachmentMenuButton(actions = PreviewConversationActions)
}

@Preview(showBackground = true)
@Composable
internal fun AttachMenuItemPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AttachMenuItem(
        icon = R.drawable.ic_camera,
        title = "Take a photo",
        subtitle = "The photo stays in the composer until you send it.",
        tag = ATTACH_PHOTO_TAG,
        onClick = {},
    )
}
