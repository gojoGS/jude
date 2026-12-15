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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jude.assistant.theme.ComponentSpacingSpec
import dev.jude.assistant.theme.JudePalette
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.JudeType
import dev.jude.assistant.theme.MotionEasing
import dev.jude.assistant.theme.MotionSpec
import dev.jude.assistant.theme.ScreenSpacingSpec
import dev.jude.assistant.theme.ShapeSpec
import dev.jude.assistant.theme.SharedMotionSpec
import dev.jude.assistant.theme.SkinSpec
import dev.jude.assistant.theme.TypeScaleSpec

/** Semantic color roles of the installed Jude theme, as Compose colors. */
@Immutable
data class JudeColors(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val surfaceContainerHigh: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val onSurfaceMuted: Color,
    val outline: Color,
    val outlineStrong: Color,
    val outlineVariant: Color,
    val scrim: Color,
    val stateHover: Color,
    val statePressed: Color,
    val focusRing: Color,
    val onDisabled: Color,
    val disabledContainer: Color,
) {
    companion object {
        internal fun of(palette: JudePalette): JudeColors = JudeColors(
            primary = Color(palette.primary),
            onPrimary = Color(palette.onPrimary),
            primaryContainer = Color(palette.primaryContainer),
            onPrimaryContainer = Color(palette.onPrimaryContainer),
            secondary = Color(palette.secondary),
            onSecondary = Color(palette.onSecondary),
            secondaryContainer = Color(palette.secondaryContainer),
            onSecondaryContainer = Color(palette.onSecondaryContainer),
            tertiary = Color(palette.tertiary),
            onTertiary = Color(palette.onTertiary),
            tertiaryContainer = Color(palette.tertiaryContainer),
            onTertiaryContainer = Color(palette.onTertiaryContainer),
            error = Color(palette.error),
            onError = Color(palette.onError),
            errorContainer = Color(palette.errorContainer),
            onErrorContainer = Color(palette.onErrorContainer),
            success = Color(palette.success),
            onSuccess = Color(palette.onSuccess),
            successContainer = Color(palette.successContainer),
            onSuccessContainer = Color(palette.onSuccessContainer),
            warning = Color(palette.warning),
            onWarning = Color(palette.onWarning),
            warningContainer = Color(palette.warningContainer),
            onWarningContainer = Color(palette.onWarningContainer),
            info = Color(palette.info),
            onInfo = Color(palette.onInfo),
            infoContainer = Color(palette.infoContainer),
            onInfoContainer = Color(palette.onInfoContainer),
            background = Color(palette.background),
            onBackground = Color(palette.onBackground),
            surface = Color(palette.surface),
            surfaceContainerHigh = Color(palette.surfaceContainerHigh),
            onSurface = Color(palette.onSurface),
            onSurfaceVariant = Color(palette.onSurfaceVariant),
            onSurfaceMuted = Color(palette.onSurfaceMuted),
            outline = Color(palette.outline),
            outlineStrong = Color(palette.outlineStrong),
            outlineVariant = Color(palette.outlineVariant),
            scrim = Color(palette.scrim),
            stateHover = Color(palette.stateHover),
            statePressed = Color(palette.statePressed),
            focusRing = Color(palette.focusRing),
            onDisabled = Color(palette.onDisabled),
            disabledContainer = Color(palette.disabledContainer),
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
        internal fun of(type: JudeType, colors: JudeColors, sizes: TypeScaleSpec): JudeTypeScale {
            val titleFamily = FontFamily(type.title)
            val displayFamily = FontFamily(type.display)
            val bodyFamily = FontFamily(type.body)
            val bodyStrongFamily = FontFamily(type.bodyStrong)
            val uiFamily = FontFamily(type.ui)
            return JudeTypeScale(
                title = TextStyle(
                    fontFamily = titleFamily,
                    fontSize = sizes.title.sizeSp.sp,
                    lineHeight = sizes.title.lineSp.sp,
                    color = colors.onSurface,
                ),
                display = TextStyle(
                    fontFamily = displayFamily,
                    fontSize = sizes.display.sizeSp.sp,
                    lineHeight = sizes.display.lineSp.sp,
                    color = colors.onSurface,
                ),
                body = TextStyle(
                    fontFamily = bodyFamily,
                    fontSize = sizes.body.sizeSp.sp,
                    lineHeight = sizes.body.lineSp.sp,
                    color = colors.onSurfaceVariant,
                ),
                bodyStrong = TextStyle(
                    fontFamily = bodyStrongFamily,
                    fontSize = sizes.bodyStrong.sizeSp.sp,
                    lineHeight = sizes.bodyStrong.lineSp.sp,
                    color = colors.onSurface,
                ),
                bodySmall = TextStyle(
                    fontFamily = bodyFamily,
                    fontSize = sizes.bodySmall.sizeSp.sp,
                    lineHeight = sizes.bodySmall.lineSp.sp,
                    color = colors.onSurfaceVariant,
                ),
                meta = TextStyle(
                    fontFamily = uiFamily,
                    fontSize = sizes.meta.sizeSp.sp,
                    lineHeight = sizes.meta.lineSp.sp,
                    color = colors.onSurfaceMuted,
                ),
                section = TextStyle(
                    fontFamily = bodyStrongFamily,
                    fontSize = sizes.section.sizeSp.sp,
                    lineHeight = sizes.section.lineSp.sp,
                    color = colors.onSurfaceVariant,
                ),
                ui = TextStyle(
                    fontFamily = uiFamily,
                    fontSize = sizes.ui.sizeSp.sp,
                    lineHeight = sizes.ui.lineSp.sp,
                    color = colors.onSurface,
                ),
            )
        }
    }
}

/** Bubble, field, chip, and sheet corners, resolved from the theme's shape tokens. */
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
        internal fun of(spec: ShapeSpec): JudeShapes = JudeShapes(
            bubbleAssistant = shape(
                spec.bubbleRoundDp,
                spec.bubbleRoundDp,
                spec.bubbleRoundDp,
                spec.bubbleTailDp,
            ),
            bubbleUser = shape(
                spec.bubbleRoundDp,
                spec.bubbleRoundDp,
                spec.bubbleTailDp,
                spec.bubbleRoundDp,
            ),
            chip = shape(spec.chipDp, spec.chipDp, spec.chipDp, spec.chipDp),
            input = shape(spec.inputDp, spec.inputDp, spec.inputDp, spec.inputDp),
            sheet = shape(spec.sheetDp, spec.sheetDp, 0f, 0f),
            iconButton = shape(spec.iconButtonDp, spec.iconButtonDp, spec.iconButtonDp, spec.iconButtonDp),
        )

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

/** Per-theme screen and row spacing tokens. */
@Immutable
data class JudeScreenSpacing(
    val screenHorizontal: Dp,
    val screenBottom: Dp,
    val headerHorizontal: Dp,
    val rowVertical: Dp,
) {
    companion object {
        internal fun of(spec: ScreenSpacingSpec): JudeScreenSpacing = JudeScreenSpacing(
            screenHorizontal = spec.screenHorizontalDp.dp,
            screenBottom = spec.screenBottomDp.dp,
            headerHorizontal = spec.headerHorizontalDp.dp,
            rowVertical = spec.rowVerticalDp.dp,
        )
    }
}

/** Per-theme component spacing tokens. */
@Immutable
data class JudeComponentSpacing(
    val buttonHorizontal: Dp,
    val buttonVertical: Dp,
    val chipStart: Dp,
    val chipEnd: Dp,
    val chipVertical: Dp,
    val bubbleHorizontal: Dp,
    val bubbleVertical: Dp,
    val dialogPadding: Dp,
) {
    companion object {
        internal fun of(spec: ComponentSpacingSpec): JudeComponentSpacing = JudeComponentSpacing(
            buttonHorizontal = spec.buttonHorizontalDp.dp,
            buttonVertical = spec.buttonVerticalDp.dp,
            chipStart = spec.chipStartDp.dp,
            chipEnd = spec.chipEndDp.dp,
            chipVertical = spec.chipVerticalDp.dp,
            bubbleHorizontal = spec.bubbleHorizontalDp.dp,
            bubbleVertical = spec.bubbleVerticalDp.dp,
            dialogPadding = spec.dialogPaddingDp.dp,
        )
    }
}

/** Navigation and theme-change motion, exposed as Compose theme tokens. */
@Immutable
data class JudeMotion(
    val pushDurationMs: Int,
    val popDurationMs: Int,
    val fadeDurationMs: Int,
    val themeFadeDurationMs: Int,
    val easing: MotionEasing,
) {
    companion object {
        internal fun of(spec: MotionSpec): JudeMotion = JudeMotion(
            pushDurationMs = spec.pushDurationMs,
            popDurationMs = spec.popDurationMs,
            fadeDurationMs = spec.fadeDurationMs,
            themeFadeDurationMs = spec.themeFadeDurationMs,
            easing = spec.easing,
        )
    }
}

/** Everything a Compose screen needs from the selected theme. */
@Immutable
data class JudeThemeSpec(
    val theme: JudeTheme,
    val isDark: Boolean,
    val colors: JudeColors,
    val type: JudeTypeScale,
    val shapes: JudeShapes,
    val screenSpacing: JudeScreenSpacing,
    val componentSpacing: JudeComponentSpacing,
    val components: JudeComponents,
    val motion: JudeMotion,
)

/** The active spec. Screens read colors, type, and shapes from here, never from literals. */
val LocalJudeTheme = staticCompositionLocalOf<JudeThemeSpec> {
    error("JudeTheme missing")
}

/**
 * Installs one of the Jude looks for a Compose subtree, including a Material theme so
 * Switch, TextField, and Dialog inherit the same colors and type.
 */
@Composable
fun JudeTheme(theme: JudeTheme, dark: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val spec = remember(theme, dark) { resolve(context, theme, dark) }
    val indication: Indication = remember(spec) { ripple(color = spec.colors.statePressed) }
    CompositionLocalProvider(
        LocalJudeTheme provides spec,
        LocalIndication provides indication,
    ) {
        MaterialTheme(
            colorScheme = spec.colorScheme(dark),
            typography = spec.typography(),
            content = content,
        )
    }
}

private fun resolve(context: Context, theme: JudeTheme, isDark: Boolean): JudeThemeSpec {
    val themed = ContextThemeWrapper(context, theme.styleRes(isDark))
    val skin = SkinSpec.of(theme)
    val palette = JudePalette(themed)
    val colors = JudeColors.of(palette)
    return JudeThemeSpec(
        theme = theme,
        isDark = isDark,
        colors = colors,
        type = JudeTypeScale.of(JudeType(themed), colors, skin.typeScale),
        shapes = JudeShapes.of(skin.shapes),
        screenSpacing = JudeScreenSpacing.of(skin.screenSpacing),
        componentSpacing = JudeComponentSpacing.of(skin.componentSpacing),
        components = JudeComponents.of(colors, JudeComponentColors.of(palette)),
        motion = JudeMotion.of(SharedMotionSpec),
    )
}

private fun JudeThemeSpec.colorScheme(isDark: Boolean): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = colors.primary,
        onPrimary = colors.onPrimary,
        primaryContainer = colors.primaryContainer,
        onPrimaryContainer = colors.onPrimaryContainer,
        secondary = colors.secondary,
        onSecondary = colors.onSecondary,
        secondaryContainer = colors.secondaryContainer,
        onSecondaryContainer = colors.onSecondaryContainer,
        tertiary = colors.tertiary,
        onTertiary = colors.onTertiary,
        tertiaryContainer = colors.tertiaryContainer,
        onTertiaryContainer = colors.onTertiaryContainer,
        background = colors.background,
        onBackground = colors.onBackground,
        surface = colors.surface,
        onSurface = colors.onSurface,
        onSurfaceVariant = colors.onSurfaceVariant,
        surfaceTint = colors.primary,
        inverseSurface = colors.onSurface,
        inverseOnSurface = colors.background,
        inversePrimary = colors.secondary,
        error = colors.error,
        onError = colors.onError,
        errorContainer = colors.errorContainer,
        onErrorContainer = colors.onErrorContainer,
        outline = colors.outline,
        outlineVariant = colors.outlineVariant,
        scrim = colors.scrim,
        surfaceBright = colors.surfaceContainerHigh,
        surfaceDim = colors.surface,
        surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surfaceContainerHigh,
        surfaceContainerHighest = colors.surfaceContainerHigh,
        surfaceContainerLow = colors.surface,
        surfaceContainerLowest = colors.background,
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
