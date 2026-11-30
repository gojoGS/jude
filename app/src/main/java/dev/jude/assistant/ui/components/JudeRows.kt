package dev.jude.assistant.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import dev.jude.assistant.R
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

/** A tappable row covering its full width, with a ripple and button semantics. */
@Composable
fun ActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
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
    ) {
        RowTexts(title = title, subtitle = subtitle)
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
