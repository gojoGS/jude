package dev.jude.assistant.ui.theme

import android.content.Context
import android.view.ContextThemeWrapper
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.jude.assistant.theme.JudePalette
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.JudeType

/** Semantic colors of the installed Jude theme, as Compose colors. */
@Immutable
data class JudeColors(
    val bg: Color,
    val bgGlow: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val stroke: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentAlt: Color,
    val accentSoft: Color,
    val link: Color,
    val danger: Color,
    val scrim: Color,
    val userA: Color,
    val userB: Color,
    val userText: Color,
    val sendIcon: Color,
    val trackOff: Color,
    val ripple: Color,
    val orbCoreA: Color,
    val orbCoreB: Color,
    val orbRim: Color,
    val orbInk: Color,
) {
    companion object {
        internal fun of(palette: JudePalette): JudeColors = JudeColors(
            bg = Color(palette.bg),
            bgGlow = Color(palette.bgGlow),
            surface = Color(palette.surface),
            surfaceHigh = Color(palette.surfaceHigh),
            stroke = Color(palette.stroke),
            textPrimary = Color(palette.textPrimary),
            textSecondary = Color(palette.textSecondary),
            textMuted = Color(palette.textMuted),
            accent = Color(palette.accent),
            accentAlt = Color(palette.accentAlt),
            accentSoft = Color(palette.accentSoft),
            link = Color(palette.link),
            danger = Color(palette.danger),
            scrim = Color(palette.scrim),
            userA = Color(palette.userA),
            userB = Color(palette.userB),
            userText = Color(palette.userText),
            sendIcon = Color(palette.sendIcon),
            trackOff = Color(palette.trackOff),
            ripple = Color(palette.ripple),
            orbCoreA = Color(palette.orbCoreA),
            orbCoreB = Color(palette.orbCoreB),
            orbRim = Color(palette.orbRim),
            orbInk = Color(palette.orbInk),
        )
    }
}

/** The theme's text styles, loaded from the real font resources behind [JudeType]. */
@Immutable
data class JudeTypeScale(
    val title: TextStyle,
    val display: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val bodySmall: TextStyle,
    val meta: TextStyle,
    val section: TextStyle,
    val ui: TextStyle,
) {
    companion object {
        internal fun of(type: JudeType, colors: JudeColors): JudeTypeScale {
            val titleFamily = FontFamily(type.title)
            val displayFamily = FontFamily(type.display)
            val bodyFamily = FontFamily(type.body)
            val bodyStrongFamily = FontFamily(type.bodyStrong)
            val uiFamily = FontFamily(type.ui)
            // Sizes mirror dimens.xml: title/text_screen_title, display/(none), body/text_body,
            // bodyStrong/text_body_large, bodySmall/text_body_small, meta/text_small,
            // section/text_tiny, ui/text_secondary.
            return JudeTypeScale(
                title = TextStyle(
                    fontFamily = titleFamily,
                    fontSize = 22.sp,
                    lineHeight = 27.sp,
                    letterSpacing = (-0.01).em,
                    color = colors.textPrimary,
                ),
                display = TextStyle(
                    fontFamily = displayFamily,
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    letterSpacing = (-0.01).em,
                    color = colors.textPrimary,
                ),
                body = TextStyle(
                    fontFamily = bodyFamily,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    color = colors.textSecondary,
                ),
                bodyStrong = TextStyle(
                    fontFamily = bodyStrongFamily,
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    color = colors.textPrimary,
                ),
                bodySmall = TextStyle(
                    fontFamily = bodyFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = colors.textSecondary,
                ),
                meta = TextStyle(
                    fontFamily = uiFamily,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    letterSpacing = 0.08.em,
                    color = colors.textMuted,
                ),
                section = TextStyle(
                    fontFamily = uiFamily,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    letterSpacing = 0.16.em,
                    color = colors.textMuted,
                ),
                ui = TextStyle(
                    fontFamily = uiFamily,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.08.em,
                    color = colors.textPrimary,
                ),
            )
        }
    }
}

/** Bubble, field, and sheet corners, matching the drawables each theme installs. */
@Immutable
data class JudeShapes(
    val bubbleAssistant: RoundedCornerShape,
    val bubbleUser: RoundedCornerShape,
    val chip: RoundedCornerShape,
    val input: RoundedCornerShape,
    val sheet: RoundedCornerShape,
    val iconButton: RoundedCornerShape,
) {
    companion object {
        internal fun of(theme: JudeTheme): JudeShapes = when (theme) {
            JudeTheme.PAPER -> JudeShapes(
                bubbleAssistant = shape(20f, 20f, 20f, 6f),
                bubbleUser = shape(20f, 20f, 6f, 20f),
                chip = shape(100f, 100f, 100f, 100f),
                input = shape(22f, 22f, 22f, 22f),
                sheet = shape(28f, 28f, 0f, 0f),
                iconButton = shape(50f, 50f, 50f, 50f),
            )
            JudeTheme.SUBMARINE -> JudeShapes(
                bubbleAssistant = shape(16f, 16f, 16f, 5f),
                bubbleUser = shape(16f, 16f, 5f, 16f),
                chip = shape(100f, 100f, 100f, 100f),
                input = shape(20f, 20f, 20f, 20f),
                sheet = shape(22f, 22f, 0f, 0f),
                iconButton = shape(50f, 50f, 50f, 50f),
            )
            JudeTheme.LET_IT_BE -> JudeShapes(
                bubbleAssistant = shape(0f, 0f, 0f, 0f),
                bubbleUser = shape(17f, 17f, 5f, 17f),
                chip = shape(100f, 100f, 100f, 100f),
                input = shape(3f, 3f, 3f, 3f),
                sheet = shape(6f, 6f, 0f, 0f),
                iconButton = shape(50f, 50f, 50f, 50f),
            )
            JudeTheme.PENNY_LANE -> JudeShapes(
                bubbleAssistant = shape(16f, 10f, 15f, 8f),
                bubbleUser = shape(14f, 16f, 8f, 15f),
                chip = shape(100f, 100f, 100f, 100f),
                input = shape(13f, 10f, 14f, 11f),
                sheet = shape(20f, 16f, 0f, 0f),
                iconButton = shape(13f, 9f, 14f, 10f),
            )
            JudeTheme.SEVEN_INCH -> JudeShapes(
                bubbleAssistant = shape(4f, 14f, 14f, 14f),
                bubbleUser = shape(14f, 14f, 4f, 14f),
                chip = shape(100f, 100f, 100f, 100f),
                input = shape(3f, 3f, 3f, 3f),
                sheet = shape(6f, 6f, 0f, 0f),
                iconButton = shape(50f, 50f, 50f, 50f),
            )
        }

        private fun shape(
            topStart: Float,
            topEnd: Float,
            bottomEnd: Float,
            bottomStart: Float,
        ) = RoundedCornerShape(
            topStart = topStart.dp,
            topEnd = topEnd.dp,
            bottomEnd = bottomEnd.dp,
            bottomStart = bottomStart.dp,
        )
    }
}

/** Everything a Compose screen needs from the selected theme. */
@Immutable
data class JudeThemeSpec(
    val theme: JudeTheme,
    val colors: JudeColors,
    val type: JudeTypeScale,
    val shapes: JudeShapes,
)

/** The active spec. Screens read colors, type, and shapes from here, never from literals. */
val LocalJudeTheme = staticCompositionLocalOf<JudeThemeSpec> {
    error("JudeTheme missing")
}

/**
 * Installs one of the five Jude looks for a Compose subtree, including a Material theme so
 * Switch, TextField, and Dialog inherit the same colors and type.
 */
@Composable
fun JudeTheme(theme: JudeTheme, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val spec = remember(theme) { resolve(context, theme) }
    val indication: Indication = remember(spec) { ripple(color = spec.colors.ripple) }
    CompositionLocalProvider(
        LocalJudeTheme provides spec,
        LocalIndication provides indication,
    ) {
        MaterialTheme(
            colorScheme = spec.colorScheme(theme.isDark),
            typography = spec.typography(),
            content = content,
        )
    }
}

private fun resolve(context: Context, theme: JudeTheme): JudeThemeSpec {
    val themed = ContextThemeWrapper(context, theme.styleRes)
    val colors = JudeColors.of(JudePalette(themed))
    return JudeThemeSpec(
        theme = theme,
        colors = colors,
        type = JudeTypeScale.of(JudeType(themed), colors),
        shapes = JudeShapes.of(theme),
    )
}

private fun JudeThemeSpec.colorScheme(isDark: Boolean): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = colors.accent,
        onPrimary = colors.sendIcon,
        primaryContainer = colors.accentSoft,
        onPrimaryContainer = colors.textPrimary,
        secondary = colors.accentAlt,
        onSecondary = colors.userText,
        secondaryContainer = colors.accentSoft,
        onSecondaryContainer = colors.textPrimary,
        tertiary = colors.link,
        onTertiary = colors.sendIcon,
        tertiaryContainer = colors.accentSoft,
        onTertiaryContainer = colors.textPrimary,
        background = colors.bg,
        onBackground = colors.textPrimary,
        surface = colors.surface,
        onSurface = colors.textPrimary,
        onSurfaceVariant = colors.textSecondary,
        surfaceTint = colors.accent,
        inverseSurface = colors.textPrimary,
        inverseOnSurface = colors.bg,
        inversePrimary = colors.accentAlt,
        error = colors.danger,
        onError = colors.sendIcon,
        errorContainer = colors.surfaceHigh,
        onErrorContainer = colors.danger,
        outline = colors.stroke,
        outlineVariant = colors.stroke,
        scrim = colors.scrim,
        surfaceBright = colors.surfaceHigh,
        surfaceDim = colors.surface,
        surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surfaceHigh,
        surfaceContainerHighest = colors.surfaceHigh,
        surfaceContainerLow = colors.surface,
        surfaceContainerLowest = colors.bg,
    )
}

private fun JudeThemeSpec.typography(): Typography = Typography(
    displayLarge = type.display,
    displayMedium = type.display,
    displaySmall = type.display,
    headlineLarge = type.title,
    headlineMedium = type.title,
    headlineSmall = type.title,
    titleLarge = type.title,
    titleMedium = type.bodyStrong,
    titleSmall = type.bodyStrong,
    bodyLarge = type.body,
    bodyMedium = type.body,
    bodySmall = type.bodySmall,
    labelLarge = type.ui,
    labelMedium = type.meta,
    labelSmall = type.section,
)
