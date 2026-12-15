package dev.jude.assistant.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The shared confirmation surface: a dialog with a title, optional body and custom content, and a
 * dismiss/confirm pair.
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
    val tokens = theme.components.dialog
    val shape = theme.shapes.input
    val inspection = LocalInspectionMode.current
    var shown by remember { mutableStateOf(inspection) }
    LaunchedEffect(Unit) { shown = true }
    val transition = updateTransition(targetState = shown, label = "judeDialog")
    val alpha by transition.animateFloat(
        transitionSpec = { tween(180, easing = FastOutSlowInEasing) },
        label = "dialogAlpha",
    ) { visible -> if (visible) 1f else 0f }
    val scale by transition.animateFloat(
        transitionSpec = { tween(180, easing = FastOutSlowInEasing) },
        label = "dialogScale",
    ) { visible -> if (visible) 1f else 0.94f }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = theme.screenSpacing.screenHorizontal),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 320.dp)
                    .graphicsLayer {
                        this.alpha = alpha
                        scaleX = scale
                        scaleY = scale
                    },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(tokens.container)
                        .border(width = 1.dp, color = tokens.border, shape = shape)
                        .padding(theme.componentSpacing.dialogPadding),
                ) {
                    Text(text = title, style = theme.type.title, color = tokens.title)
                    text?.let { body ->
                        Text(
                            text = body,
                            modifier = Modifier.padding(top = 10.dp),
                            style = theme.type.body,
                            color = tokens.body,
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
                                color = tokens.dismiss,
                                onClick = onDismiss,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        DialogButton(
                            label = confirmLabel,
                            color = if (destructive) tokens.destructive else tokens.confirm,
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

@Preview(showBackground = true)
@Composable
internal fun JudeDialogPreview() = JudeTheme(JudeThemeKind.PAPER) {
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
internal fun DialogButtonPreview() = JudeTheme(JudeThemeKind.PAPER) {
    DialogButton(label = "Confirm", color = LocalJudeTheme.current.colors.tertiary, onClick = {})
}
