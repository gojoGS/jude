package dev.jude.assistant.ui.car

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import dev.jude.assistant.ui.theme.judeBackdrop

/**
 * The car destination: one status word and two thumb-sized targets in the lower half.
 *
 * There is no transcript and no paragraph: the status is the only reading, and every target is a
 * labelled box rather than an icon. Portrait stacks the targets, landscape puts them side by side;
 * both keep them reachable with one hand.
 */
@Composable
internal fun CarModeScreen(
    phase: CarPhase,
    action: CarAction,
    onPrimary: () -> Unit,
    onSilence: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalJudeTheme.current
    BoxWithConstraints(modifier = modifier.fillMaxSize().judeBackdrop()) {
        val landscape = maxWidth > maxHeight
        val gap = dimensionResource(R.dimen.car_target_gap)
        val primaryLabel = stringResource(
            if (action == CarAction.TALK) R.string.car_mode_talk else R.string.car_mode_stop,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                .padding(
                    horizontal = dimensionResource(R.dimen.ui_screen_horizontal),
                    vertical = dimensionResource(R.dimen.car_screen_vertical),
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusLabel(phase),
                    style = theme.type.display.copy(
                        fontSize = textSizeResource(R.dimen.car_status_text),
                    ),
                    color = if (phase == CarPhase.ERROR) {
                        theme.colors.danger
                    } else {
                        theme.colors.textPrimary
                    },
                    maxLines = 1,
                )
                ExitTarget(onExit = onExit)
            }
            Spacer(Modifier.weight(1f))
            if (landscape) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1.4f),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    CarTarget(
                        label = primaryLabel,
                        emphasized = true,
                        onClick = onPrimary,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    CarTarget(
                        label = stringResource(R.string.car_mode_silence),
                        emphasized = false,
                        onClick = onSilence,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(2f),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    CarTarget(
                        label = primaryLabel,
                        emphasized = true,
                        onClick = onPrimary,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                    CarTarget(
                        label = stringResource(R.string.car_mode_silence),
                        emphasized = false,
                        onClick = onSilence,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun CarTarget(
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalJudeTheme.current
    val shape = RoundedCornerShape(dimensionResource(R.dimen.car_button_corner))
    val background = if (emphasized) theme.colors.accent else theme.colors.surfaceHigh
    val labelColor = if (emphasized) theme.colors.userText else theme.colors.textPrimary
    Box(
        modifier = modifier
            .heightIn(min = dimensionResource(R.dimen.car_target_min_height))
            .clip(shape)
            .background(background, shape)
            .border(dimensionResource(R.dimen.car_button_stroke), theme.colors.stroke, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .semantics { role = Role.Button }
            .padding(dimensionResource(R.dimen.car_target_padding)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = theme.type.display.copy(
                fontSize = textSizeResource(R.dimen.car_action_text),
                color = labelColor,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun ExitTarget(onExit: () -> Unit) {
    val theme = LocalJudeTheme.current
    val shape = RoundedCornerShape(dimensionResource(R.dimen.car_button_corner))
    Box(
        modifier = Modifier
            .defaultMinSize(
                minWidth = dimensionResource(R.dimen.car_exit_min_width),
                minHeight = dimensionResource(R.dimen.car_exit_min_height),
            )
            .clip(shape)
            .background(theme.colors.surfaceHigh, shape)
            .border(dimensionResource(R.dimen.car_button_stroke), theme.colors.stroke, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onExit,
            )
            .semantics { role = Role.Button }
            .padding(horizontal = dimensionResource(R.dimen.car_exit_padding_horizontal)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.car_mode_exit),
            style = theme.type.ui.copy(
                fontSize = textSizeResource(R.dimen.car_exit_text),
                color = theme.colors.textPrimary,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun statusLabel(phase: CarPhase): String = stringResource(
    when (phase) {
        CarPhase.IDLE -> R.string.car_mode_status_idle
        CarPhase.LISTENING -> R.string.car_mode_status_listening
        CarPhase.THINKING -> R.string.car_mode_status_thinking
        CarPhase.SPEAKING -> R.string.car_mode_status_speaking
        CarPhase.ERROR -> R.string.car_mode_status_error
    },
)

@Preview(showBackground = true)
@Composable
internal fun CarModeScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    CarModeScreen(
        phase = CarPhase.LISTENING,
        action = CarAction.STOP,
        onPrimary = {},
        onSilence = {},
        onExit = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun CarTargetPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    CarTarget(label = "Talk", emphasized = true, onClick = {})
}

@Preview(showBackground = true)
@Composable
internal fun ExitTargetPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ExitTarget(onExit = {})
}
