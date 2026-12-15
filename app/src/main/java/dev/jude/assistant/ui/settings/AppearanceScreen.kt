package dev.jude.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.theme.ThemeMode
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

@Composable
fun AppearanceScreen(
    selected: JudeThemeId,
    onBack: () -> Unit,
    onSelect: (JudeThemeId) -> Unit,
    mode: ThemeMode = ThemeMode.defaultValue,
    onSelectMode: (ThemeMode) -> Unit = {},
) {
    JudeScreen(title = stringResource(R.string.settings_theme_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.settings_appearance_mode))
        ModeSwitch(mode = mode, onSelect = onSelectMode)
        SectionLabel(stringResource(R.string.settings_theme_row))
        val dark = LocalJudeTheme.current.isDark
        JudeThemeId.entries.forEach { theme ->
            ThemeRow(
                theme = theme,
                selected = theme == selected,
                dark = dark,
                onSelect = { onSelect(theme) },
            )
        }
    }
}

@Composable
private fun ModeSwitch(mode: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(theme.shapes.input)
            .background(theme.colors.surface)
            .border(
                width = 1.dp,
                color = theme.colors.outline,
                shape = theme.shapes.input,
            ),
    ) {
        ThemeMode.entries.forEach { option ->
            val selected = option == mode
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(dimensionResource(R.dimen.ui_row_min_height))
                    .background(if (selected) theme.colors.primary else Color.Transparent)
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(option.labelRes),
                    style = theme.type.ui,
                    color = if (selected) theme.colors.onPrimary else theme.colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ThemeRow(
    theme: JudeThemeId,
    selected: Boolean,
    dark: Boolean,
    onSelect: () -> Unit,
) {
    JudeTheme(theme, dark) {
        val spec = LocalJudeTheme.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = dimensionResource(R.dimen.space_12))
                .clip(spec.shapes.input)
                .background(spec.colors.surface)
                .border(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) spec.colors.primary else spec.colors.outline,
                    shape = spec.shapes.input,
                )
                .clickable(onClick = onSelect)
                .semantics(mergeDescendants = true) { role = Role.Button }
                .padding(
                    horizontal = dimensionResource(R.dimen.space_16),
                    vertical = dimensionResource(R.dimen.space_14),
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(theme.labelRes),
                    style = spec.type.title.copy(fontSize = 19.sp),
                )
                if (selected) {
                    Text(
                        text = stringResource(R.string.settings_theme_in_use),
                        style = spec.type.bodySmall,
                        color = spec.colors.tertiary,
                        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_2)),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.space_5)),
            ) {
                listOf(
                    spec.colors.background,
                    spec.colors.primary,
                    spec.colors.secondary,
                    spec.colors.surface,
                ).forEach { color ->
                    Box(
                        modifier = Modifier
                            .size(dimensionResource(R.dimen.space_13))
                            .background(color, CircleShape)
                            .border(1.dp, spec.colors.outline, CircleShape),
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
internal fun AppearanceScreenPreview() = JudeTheme(JudeThemeId.PAPER) {
    AppearanceScreen(selected = JudeThemeId.PAPER, onBack = {}, onSelect = {})
}

@Preview(showBackground = true)
@Composable
internal fun AppearanceScreenDarkPreview() = JudeTheme(JudeThemeId.PAPER, dark = true) {
    AppearanceScreen(
        selected = JudeThemeId.PAPER,
        onBack = {},
        onSelect = {},
        mode = ThemeMode.DARK,
    )
}

@Preview(showBackground = true)
@Composable
internal fun ThemeRowPreview() = JudeTheme(JudeThemeId.PAPER) {
    ThemeRow(theme = JudeThemeId.PENNY_LANE, selected = true, dark = false, onSelect = {})
}
