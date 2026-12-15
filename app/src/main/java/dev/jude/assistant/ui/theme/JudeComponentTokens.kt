package dev.jude.assistant.ui.theme

import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import dev.jude.assistant.theme.JudePalette

/** Component-only color values that are not part of the global role set. */
@Immutable
data class JudeComponentColors(
    val bubbleUserA: Color,
    val bubbleUserB: Color,
    val onBubbleUser: Color,
) {
    companion object {
        internal fun of(palette: JudePalette): JudeComponentColors = JudeComponentColors(
            bubbleUserA = Color(palette.bubbleUserA),
            bubbleUserB = Color(palette.bubbleUserB),
            onBubbleUser = Color(palette.onBubbleUser),
        )
    }
}

/** Component tokens for solid, outlined, and text buttons. */
@Immutable
data class ButtonTokens(
    val primaryContainer: Color,
    val primaryContent: Color,
    val primaryBorder: Color,
    val secondaryContent: Color,
    val secondaryBorder: Color,
    val dangerContent: Color,
    val dangerBorder: Color,
    val disabledContainer: Color,
    val disabledContent: Color,
)

/** Component tokens for icon-only actions. */
@Immutable
data class IconTokens(
    val primaryContainer: Color,
    val primaryContent: Color,
    val secondaryContainer: Color,
    val secondaryContent: Color,
    val secondaryBorder: Color,
    val navigationContainer: Color,
    val navigationContent: Color,
    val navigationBorder: Color,
)

/** Component tokens for text fields. */
@Immutable
data class FieldTokens(
    val container: Color,
    val focusedContainer: Color,
    val text: Color,
    val placeholder: Color,
    val focusedBorder: Color,
    val unfocusedBorder: Color,
    val cursor: Color,
    val disabledContent: Color,
    val disabledContainer: Color,
    val errorBorder: Color,
)

/** Component tokens for status and action chips. */
@Immutable
data class ChipTokens(
    val container: Color,
    val content: Color,
    val failedContent: Color,
    val border: Color,
    val disabledContent: Color,
    val disabledContainer: Color,
)

/** Component tokens for user and assistant message bubbles. */
@Immutable
data class BubbleTokens(
    val assistantContainer: Color,
    val assistantContent: Color,
    val assistantBorder: Color,
    val userA: Color,
    val userB: Color,
    val userContent: Color,
)

/** Component tokens for switches. */
@Immutable
data class SwitchTokens(
    val checkedThumb: Color,
    val checkedTrack: Color,
    val checkedBorder: Color,
    val uncheckedThumb: Color,
    val uncheckedTrack: Color,
    val uncheckedBorder: Color,
)

/** Component tokens for dialogs and confirmation sheets. */
@Immutable
data class DialogTokens(
    val container: Color,
    val border: Color,
    val title: Color,
    val body: Color,
    val confirm: Color,
    val dismiss: Color,
    val destructive: Color,
)

/** The component token layer. Screens and shared components read these instead of raw roles. */
@Immutable
data class JudeComponents(
    val button: ButtonTokens,
    val icon: IconTokens,
    val field: FieldTokens,
    val chip: ChipTokens,
    val bubble: BubbleTokens,
    val switch: SwitchTokens,
    val dialog: DialogTokens,
) {
    companion object {
        internal fun of(colors: JudeColors, componentColors: JudeComponentColors): JudeComponents =
            JudeComponents(
                button = ButtonTokens(
                    primaryContainer = colors.primary,
                    primaryContent = colors.onPrimary,
                    primaryBorder = colors.primary,
                    secondaryContent = colors.primary,
                    secondaryBorder = colors.primary,
                    dangerContent = colors.error,
                    dangerBorder = colors.error,
                    disabledContainer = colors.disabledContainer,
                    disabledContent = colors.onDisabled,
                ),
                icon = IconTokens(
                    primaryContainer = colors.primary,
                    primaryContent = colors.onPrimary,
                    secondaryContainer = colors.surfaceContainerHigh,
                    secondaryContent = colors.primary,
                    secondaryBorder = colors.outline,
                    navigationContainer = colors.surfaceContainerHigh,
                    navigationContent = colors.onSurface,
                    navigationBorder = colors.outlineVariant,
                ),
                field = FieldTokens(
                    container = colors.surfaceContainerHigh,
                    focusedContainer = colors.surfaceContainerHigh,
                    text = colors.onSurface,
                    placeholder = colors.onSurfaceMuted,
                    focusedBorder = colors.focusRing,
                    unfocusedBorder = colors.outline,
                    cursor = colors.focusRing,
                    disabledContent = colors.onDisabled,
                    disabledContainer = colors.disabledContainer,
                    errorBorder = colors.error,
                ),
                chip = ChipTokens(
                    container = colors.surfaceContainerHigh,
                    content = colors.onSurfaceVariant,
                    failedContent = colors.error,
                    border = colors.outline,
                    disabledContent = colors.onDisabled,
                    disabledContainer = colors.disabledContainer,
                ),
                bubble = BubbleTokens(
                    assistantContainer = colors.surface,
                    assistantContent = colors.onSurface,
                    assistantBorder = colors.outline,
                    userA = componentColors.bubbleUserA,
                    userB = componentColors.bubbleUserB,
                    userContent = componentColors.onBubbleUser,
                ),
                switch = SwitchTokens(
                    checkedThumb = colors.onPrimary,
                    checkedTrack = colors.primary,
                    checkedBorder = colors.outline,
                    uncheckedThumb = colors.onSurfaceVariant,
                    uncheckedTrack = colors.surfaceContainerHigh,
                    uncheckedBorder = colors.outline,
                ),
                dialog = DialogTokens(
                    container = colors.surface,
                    border = colors.outline,
                    title = colors.onSurface,
                    body = colors.onSurfaceVariant,
                    confirm = colors.tertiary,
                    dismiss = colors.onSurfaceVariant,
                    destructive = colors.error,
                ),
            )
    }
}

/** Material text-field colors built from the active theme's field component tokens. */
@Composable
fun FieldTokens.textFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = text,
    unfocusedTextColor = text,
    focusedContainerColor = focusedContainer,
    unfocusedContainerColor = container,
    focusedBorderColor = focusedBorder,
    unfocusedBorderColor = unfocusedBorder,
    cursorColor = cursor,
    focusedPlaceholderColor = placeholder,
    unfocusedPlaceholderColor = placeholder,
    disabledTextColor = disabledContent,
    disabledContainerColor = disabledContainer,
    disabledBorderColor = disabledContent,
    disabledPlaceholderColor = disabledContent,
    errorBorderColor = errorBorder,
)
