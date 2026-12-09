package dev.jude.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/** A letterspaced, muted caption that opens a group of rows. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val theme = LocalJudeTheme.current
    Text(
        text = text,
        modifier = modifier.padding(
            top = dimensionResource(R.dimen.space_24),
            bottom = dimensionResource(R.dimen.space_6),
        ),
        style = theme.type.section,
    )
}

/** A short explanatory run of secondary body text. */
@Composable
fun Paragraph(text: String, modifier: Modifier = Modifier) {
    val theme = LocalJudeTheme.current
    Text(
        text = text,
        modifier = modifier.padding(top = dimensionResource(R.dimen.space_6)),
        style = theme.type.bodySmall,
    )
}

/** A static title over a muted subtitle, with the settings screens' vertical rhythm. */
@Composable
fun InfoRow(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.ui_row_vertical)),
    ) {
        RowTexts(title = title, subtitle = subtitle)
    }
}

/** How an [ActionRow] signals what a tap does. */
enum class ActionRowKind {
    /** No trailing indicator. */
    None,

    /** Opens another screen, menu or dialog. */
    Navigation,
}

/** How much weight an [ActionButton] carries. */
enum class ActionEmphasis {
    /** The one forward action in a screen. */
    Primary,

    /** A normal in-place action. */
    Secondary,

    /** A destructive action such as disconnect or unpair. */
    Danger,
}

/** A tappable row covering its full width, with a ripple and button semantics. */
@Composable
fun ActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ActionRowKind = ActionRowKind.None,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = dimensionResource(R.dimen.ui_row_min_height))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) { role = Role.Button }
            .padding(vertical = dimensionResource(R.dimen.ui_row_vertical)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title = title, subtitle = subtitle, modifier = Modifier.weight(1f))
        RowIndicator(kind)
    }
}

@Composable
private fun RowIndicator(kind: ActionRowKind) {
    if (kind == ActionRowKind.None) return
    Spacer(Modifier.width(dimensionResource(R.dimen.space_12)))
    NavigationChevron()
}

/** The trailing affordance shared by every row that opens another screen or dialog. */
@Composable
fun NavigationChevron(modifier: Modifier = Modifier) {
    val theme = LocalJudeTheme.current
    Icon(
        painter = painterResource(R.drawable.ic_chevron_right),
        contentDescription = null,
        tint = theme.colors.textMuted,
        modifier = modifier
            .testTag(ACTION_ROW_NAVIGATION_TAG)
            .size(dimensionResource(R.dimen.ui_row_trailing_icon)),
    )
}

/** How much weight an icon-only action carries. */
enum class IconEmphasis {
    /** The one main action on a screen. */
    Primary,

    /** A normal in-place action. */
    Secondary,

    /** Opens another screen or menu; stays quiet so it does not compete with the main action. */
    Navigation,
}

/** A circular icon-only control, using the same three weights as [ActionButton]. */
@Composable
fun IconAction(
    painter: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasis: IconEmphasis = IconEmphasis.Secondary,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val theme = LocalJudeTheme.current
    val container = when (emphasis) {
        IconEmphasis.Primary -> theme.colors.accent
        IconEmphasis.Secondary, IconEmphasis.Navigation -> theme.colors.surfaceHigh
    }
    val tint = when (emphasis) {
        IconEmphasis.Primary -> theme.colors.sendIcon
        IconEmphasis.Secondary -> theme.colors.accent
        IconEmphasis.Navigation -> theme.colors.textPrimary
    }
    val border = when (emphasis) {
        IconEmphasis.Primary -> Color.Transparent
        IconEmphasis.Secondary -> theme.colors.stroke
        IconEmphasis.Navigation -> theme.colors.textMuted.copy(alpha = NAVIGATION_HAIRLINE_ALPHA)
    }
    val targetSize = if (compact) {
        dimensionResource(R.dimen.icon_button_small)
    } else {
        dimensionResource(R.dimen.control_height)
    }
    val iconSize = if (compact) {
        dimensionResource(R.dimen.space_18)
    } else {
        dimensionResource(R.dimen.space_24)
    }
    Box(
        modifier = modifier
            .size(targetSize)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(container, CircleShape)
            .border(BorderStroke(dimensionResource(R.dimen.ui_chip_stroke), border), CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painter,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * A content-width pill for an in-place action. The label is the action itself, so no row title,
 * subtitle or chevron sits beside it.
 */
@Composable
fun ActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasis: ActionEmphasis = ActionEmphasis.Secondary,
) {
    val theme = LocalJudeTheme.current
    val container = if (emphasis == ActionEmphasis.Primary) theme.colors.accent else Color.Transparent
    val content = when (emphasis) {
        ActionEmphasis.Primary -> theme.colors.sendIcon
        ActionEmphasis.Secondary -> theme.colors.accent
        ActionEmphasis.Danger -> theme.colors.danger
    }
    val border = if (emphasis == ActionEmphasis.Danger) theme.colors.danger else theme.colors.accent
    Row(
        modifier = modifier
            .padding(vertical = dimensionResource(R.dimen.space_4))
            .defaultMinSize(minHeight = dimensionResource(R.dimen.ui_row_min_height))
            .clip(theme.shapes.chip)
            .background(container)
            .border(
                BorderStroke(dimensionResource(R.dimen.ui_chip_stroke), border),
                theme.shapes.chip,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) { role = Role.Button }
            .padding(
                horizontal = dimensionResource(R.dimen.space_24),
                vertical = dimensionResource(R.dimen.space_12),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = theme.type.bodyStrong, color = content)
    }
}

/** A title and subtitle with a Material switch that inherits the Jude palette. */
@Composable
fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = dimensionResource(R.dimen.ui_row_min_height))
            .padding(vertical = dimensionResource(R.dimen.ui_switch_row_vertical)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title = title, subtitle = subtitle, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(dimensionResource(R.dimen.space_12)))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = theme.colors.accentAlt,
                checkedTrackColor = theme.colors.accent,
                checkedBorderColor = theme.colors.stroke,
                uncheckedThumbColor = theme.colors.textMuted,
                uncheckedTrackColor = theme.colors.trackOff,
                uncheckedBorderColor = theme.colors.stroke,
            ),
        )
    }
}

/** A labeled single-line text field for settings values. */
@Composable
fun TextFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.ui_row_vertical)),
    ) {
        Text(text = label, style = theme.type.bodyStrong)
        Spacer(Modifier.height(dimensionResource(R.dimen.ui_field_gap)))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            textStyle = theme.type.body.copy(color = theme.colors.textPrimary),
            placeholder = {
                Text(
                    text = hint,
                    style = theme.type.body,
                    color = theme.colors.textMuted,
                )
            },
            singleLine = true,
            shape = theme.shapes.input,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = theme.colors.textPrimary,
                unfocusedTextColor = theme.colors.textPrimary,
                focusedContainerColor = theme.colors.surfaceHigh,
                unfocusedContainerColor = theme.colors.surfaceHigh,
                focusedBorderColor = theme.colors.accent,
                unfocusedBorderColor = theme.colors.stroke,
                cursorColor = theme.colors.accent,
                focusedPlaceholderColor = theme.colors.textMuted,
                unfocusedPlaceholderColor = theme.colors.textMuted,
            ),
        )
    }
}

@Composable
private fun RowTexts(title: String, subtitle: String, modifier: Modifier = Modifier) {
    val theme = LocalJudeTheme.current
    Column(modifier = modifier) {
        Text(text = title, style = theme.type.bodyStrong)
        Spacer(Modifier.height(dimensionResource(R.dimen.space_2)))
        Text(text = subtitle, style = theme.type.bodySmall)
    }
}

/** The quiet border of a navigation [IconAction]. */
private const val NAVIGATION_HAIRLINE_ALPHA = 0.22f

/** Test tag of the chevron on a navigation [ActionRow]. */
internal const val ACTION_ROW_NAVIGATION_TAG = "action_row_navigation"

@Preview(showBackground = true)
@Composable
internal fun SectionLabelPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    SectionLabel(text = "Permissions")
}

@Preview(showBackground = true)
@Composable
internal fun ParagraphPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    Paragraph(text = "Jude only reads the screen when you ask it to.")
}

@Preview(showBackground = true)
@Composable
internal fun InfoRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    InfoRow(title = "Connected", subtitle = "Pixel 8, 12 minutes ago")
}

@Preview(showBackground = true)
@Composable
internal fun ActionRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ActionRow(
        title = "Appearance",
        subtitle = "Pick one of five looks",
        kind = ActionRowKind.Navigation,
        onClick = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun RowIndicatorPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    RowIndicator(kind = ActionRowKind.Navigation)
}

@Preview(showBackground = true)
@Composable
internal fun NavigationChevronPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) { NavigationChevron() }

@Preview(showBackground = true)
@Composable
internal fun IconActionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    IconAction(
        painter = painterResource(R.drawable.ic_settings),
        contentDescription = "Settings",
        onClick = {},
        emphasis = IconEmphasis.Primary,
    )
}

@Preview(showBackground = true)
@Composable
internal fun ActionButtonPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ActionButton(label = "Disconnect", onClick = {}, emphasis = ActionEmphasis.Danger)
}

@Preview(showBackground = true)
@Composable
internal fun SwitchRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    SwitchRow(
        title = "Auto-start",
        subtitle = "Listen for the wake phrase at boot",
        checked = true,
        onCheckedChange = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun TextFieldRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    TextFieldRow(
        label = "Server address",
        value = "http://jude.local:8080",
        onValueChange = {},
        hint = "Hostname or IP",
    )
}

@Preview(showBackground = true)
@Composable
internal fun RowTextsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    RowTexts(title = "Version", subtitle = "1.4.2 (build 88)")
}
