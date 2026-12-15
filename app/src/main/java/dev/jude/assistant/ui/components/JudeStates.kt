package dev.jude.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/** A compact action result chip: a short label, optionally tappable. */
@Composable
fun JudeChip(
    text: String,
    ok: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val theme = LocalJudeTheme.current
    val tokens = theme.components.chip
    val shape = theme.shapes.chip
    val status = stringResource(if (ok) R.string.jude_ui_chip_ok else R.string.jude_ui_chip_failed)
    val tag = if (ok) "jude_chip_ok" else "jude_chip_fail"
    Row(
        modifier = modifier
            .testTag(tag)
            .clip(shape)
            .background(tokens.container)
            .border(
                border = BorderStroke(
                    dimensionResource(R.dimen.ui_chip_stroke),
                    tokens.border,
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
                stateDescription = status
                if (onClick != null) role = Role.Button
            }
            .padding(
                start = theme.componentSpacing.chipStart,
                top = theme.componentSpacing.chipVertical,
                end = theme.componentSpacing.chipEnd,
                bottom = theme.componentSpacing.chipVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.widthIn(max = dimensionResource(R.dimen.chip_text_max_width)),
            style = theme.type.meta,
            color = if (ok) tokens.content else tokens.failedContent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An indeterminate progress indicator with a muted label. */
@Composable
fun LoadingState(label: String, modifier: Modifier = Modifier) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.ui_state_top)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            color = theme.colors.primary,
            strokeWidth = dimensionResource(R.dimen.space_2),
            modifier = Modifier.size(dimensionResource(R.dimen.space_24)),
        )
        Spacer(Modifier.height(dimensionResource(R.dimen.space_12)))
        Text(text = label, style = theme.type.meta)
    }
}

/** A failure headline, explanation, and retry action. */
@Composable
fun ErrorState(
    title: String,
    subtitle: String,
    retryLabel: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.ui_state_top)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = theme.type.title,
            color = theme.colors.error,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(dimensionResource(R.dimen.space_8)))
        Text(
            text = subtitle,
            style = theme.type.body.copy(fontSize = textSizeResource(R.dimen.text_secondary)),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(dimensionResource(R.dimen.space_8)))
        TextButton(
            onClick = onRetry,
            colors = ButtonDefaults.textButtonColors(contentColor = theme.colors.tertiary),
        ) {
            Text(text = retryLabel, style = theme.type.ui)
        }
    }
}

@Preview(showBackground = true)
@Composable
internal fun JudeChipPreview() = JudeTheme(JudeThemeKind.PAPER) {
    JudeChip(text = "Timer set", ok = true, onClick = {})
}

@Preview(showBackground = true)
@Composable
internal fun LoadingStatePreview() = JudeTheme(JudeThemeKind.PAPER) {
    LoadingState(label = "Thinking")
}

@Preview(showBackground = true)
@Composable
internal fun ErrorStatePreview() = JudeTheme(JudeThemeKind.PAPER) {
    ErrorState(
        title = "Backend unreachable",
        subtitle = "Check the server address and try again.",
        retryLabel = "Retry",
        onRetry = {},
    )
}
