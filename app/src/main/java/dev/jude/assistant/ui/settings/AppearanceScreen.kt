package dev.jude.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

@Composable
fun AppearanceScreen(
    selected: JudeThemeId,
    onBack: () -> Unit,
    onSelect: (JudeThemeId) -> Unit,
) {
    JudeScreen(title = stringResource(R.string.settings_theme_title), onBack = onBack) {
        Paragraph(stringResource(R.string.settings_theme_intro))
        JudeThemeId.entries.forEach { theme ->
            ThemeCard(
                theme = theme,
                selected = theme == selected,
                onSelect = { onSelect(theme) },
            )
        }
    }
}

@Composable
private fun ThemeCard(theme: JudeThemeId, selected: Boolean, onSelect: () -> Unit) {
    JudeTheme(theme) {
        val spec = LocalJudeTheme.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = dimensionResource(R.dimen.space_12))
                .clip(spec.shapes.sheet)
                .background(spec.colors.bg)
                .border(1.dp, spec.colors.stroke, spec.shapes.sheet)
                .clickable(onClick = onSelect)
                .semantics(mergeDescendants = true) { role = Role.Button }
                .padding(dimensionResource(R.dimen.space_12)),
        ) {
            ThemePreviewBody()
            Spacer(Modifier.height(dimensionResource(R.dimen.space_12)))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = theme.label,
                    style = spec.type.title.copy(fontSize = 19.sp),
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Text(
                        text = stringResource(R.string.settings_theme_in_use),
                        style = spec.type.meta,
                        color = spec.colors.link,
                    )
                }
            }
            Text(
                text = theme.tagline,
                style = spec.type.bodySmall,
                modifier = Modifier.padding(top = dimensionResource(R.dimen.space_3)),
            )
            Row(
                modifier = Modifier.padding(top = dimensionResource(R.dimen.space_10)),
                horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.space_5)),
            ) {
                listOf(
                    spec.colors.bg,
                    spec.colors.accent,
                    spec.colors.accentAlt,
                    spec.colors.accentSoft,
                    spec.colors.textPrimary,
                ).forEach { color ->
                    Box(
                        modifier = Modifier
                            .size(dimensionResource(R.dimen.space_13))
                            .background(color, CircleShape)
                            .border(1.dp, spec.colors.stroke, CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewBody() {
    val spec = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(dimensionResource(R.dimen.theme_preview_height))
            .background(spec.colors.bg)
            .padding(dimensionResource(R.dimen.space_12)),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = spec.type.title.copy(fontSize = 15.sp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(24.dp)
                    .background(spec.colors.accentSoft, spec.shapes.bubbleAssistant),
            )
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(
                        brush = Brush.radialGradient(
                            listOf(spec.colors.orbCoreA, spec.colors.orbCoreB),
                        ),
                        shape = CircleShape,
                    )
                    .border(1.dp, spec.colors.orbRim, CircleShape),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .width(90.dp)
                    .height(22.dp)
                    .background(spec.colors.userA, spec.shapes.bubbleUser),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
internal fun AppearanceScreenPreview() = JudeTheme(JudeThemeId.SEVEN_INCH) {
    AppearanceScreen(selected = JudeThemeId.PAPER, onBack = {}, onSelect = {})
}

@Preview(showBackground = true)
@Composable
internal fun ThemeCardPreview() = JudeTheme(JudeThemeId.SEVEN_INCH) {
    ThemeCard(theme = JudeThemeId.PENNY_LANE, selected = true, onSelect = {})
}

@Preview(showBackground = true)
@Composable
internal fun ThemePreviewBodyPreview() = JudeTheme(JudeThemeId.SEVEN_INCH) {
    ThemePreviewBody()
}
