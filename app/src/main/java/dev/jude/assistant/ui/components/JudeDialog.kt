package dev.jude.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/** The hard shadow offset the legacy skinned dialogs used; `JudeSurfaceDrawable` never blurs. */
private val shadowOffset = 3.dp

/**
 * The shared confirmation surface: a skinned dialog with a serif title, optional body and custom
 * content, and a dismiss/confirm pair that matches the theme's hard-shadow card language.
 *
 * [content] is drawn between the text and the buttons; [dismissLabel] null makes it single-action.
 * Back and an outside tap call [onDismiss].
 */
@Suppress("LongParameterList") // The eight-argument shape is the shared dialog contract.
@Composable
fun JudeDialog(
    title: String,
    text: String? = null,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String? = null,
    destructive: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val theme = LocalJudeTheme.current
    val shape = theme.shapes.input
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(modifier = Modifier.fillMaxWidth().widthIn(max = 320.dp)) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .offset(x = shadowOffset, y = shadowOffset)
                        .background(theme.colors.stroke.copy(alpha = SHADOW_ALPHA), shape),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(theme.colors.surface)
                        .border(width = 1.dp, color = theme.colors.stroke, shape = shape)
                        .padding(20.dp),
                ) {
                    Text(text = title, style = theme.type.title)
                    text?.let { body ->
                        Text(
                            text = body,
                            modifier = Modifier.padding(top = 10.dp),
                            style = theme.type.body,
                        )
                    }
                    content?.invoke(this)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (dismissLabel != null) {
                            DialogButton(
                                label = dismissLabel,
                                color = theme.colors.textSecondary,
                                onClick = onDismiss,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        DialogButton(
                            label = confirmLabel,
                            color = if (destructive) theme.colors.danger else theme.colors.link,
                            onClick = onConfirm,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogButton(label: String, color: Color, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = color),
    ) {
        Text(text = label, style = theme.type.ui, color = color)
    }
}

private const val SHADOW_ALPHA = 0.45f

@Preview(showBackground = true)
@Composable
internal fun JudeDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    JudeDialog(
        title = "Delete automation?",
        text = "This cannot be undone.",
        confirmLabel = "Delete",
        onConfirm = {},
        onDismiss = {},
        dismissLabel = "Cancel",
        destructive = true,
    )
}

@Preview(showBackground = true)
@Composable
internal fun DialogButtonPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DialogButton(label = "Confirm", color = LocalJudeTheme.current.colors.link, onClick = {})
}
