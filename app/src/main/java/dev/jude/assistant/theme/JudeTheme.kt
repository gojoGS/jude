package dev.jude.assistant.theme

import android.content.Context
import android.content.res.Configuration
import android.content.res.TypedArray
import android.graphics.Color
import androidx.annotation.StringRes
import androidx.annotation.StyleRes
import androidx.core.content.edit
import dev.jude.assistant.R

/**
 * The selectable looks. A theme owns a Material theme style, which in turn supplies the semantic
 * attributes read by [JudePalette] and [JudeType], plus the per-theme token values in [SkinSpec].
 */
enum class JudeTheme(
    val id: String,
    @StyleRes val lightStyleRes: Int,
    @StyleRes val darkStyleRes: Int,
    @StringRes val labelRes: Int,
) {
    PAPER(
        id = "paper",
        lightStyleRes = R.style.Theme_Jude_Paper,
        darkStyleRes = R.style.Theme_Jude_Paper_Dark,
        labelRes = R.string.settings_theme_paper,
    ),
    SUBMARINE(
        id = "submarine",
        lightStyleRes = R.style.Theme_Jude_Submarine,
        darkStyleRes = R.style.Theme_Jude_Submarine_Dark,
        labelRes = R.string.settings_theme_submarine,
    ),
    PENNY_LANE(
        id = "penny_lane",
        lightStyleRes = R.style.Theme_Jude_PennyLane,
        darkStyleRes = R.style.Theme_Jude_PennyLane_Dark,
        labelRes = R.string.settings_theme_penny_lane,
    ),
    ;

    fun styleRes(isDark: Boolean): Int = if (isDark) darkStyleRes else lightStyleRes

    companion object {
        val defaultValue: JudeTheme = PAPER

        fun fromId(id: String?): JudeTheme =
            entries.firstOrNull { it.id == id } ?: defaultValue
    }
}

/** Whether the active look follows the system, or forces light or dark. */
enum class ThemeMode(
    val id: String,
    @StringRes val labelRes: Int,
) {
    SYSTEM(
        id = "system",
        labelRes = R.string.settings_appearance_mode_system,
    ),
    LIGHT(
        id = "light",
        labelRes = R.string.settings_appearance_mode_light,
    ),
    DARK(
        id = "dark",
        labelRes = R.string.settings_appearance_mode_dark,
    ),
    ;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        val defaultValue: ThemeMode = SYSTEM

        fun fromId(id: String?): ThemeMode =
            entries.firstOrNull { it.id == id } ?: defaultValue
    }
}

/** One size/leading pair in the theme's type scale, in sp. */
internal data class TypeSizeSpec(
    val sizeSp: Float,
    val lineSp: Float,
)

/** The per-theme type scale. Families come from the theme style; sizes are token values here. */
internal data class TypeScaleSpec(
    val title: TypeSizeSpec,
    val display: TypeSizeSpec,
    val body: TypeSizeSpec,
    val bodyStrong: TypeSizeSpec,
    val bodySmall: TypeSizeSpec,
    val meta: TypeSizeSpec,
    val section: TypeSizeSpec,
    val ui: TypeSizeSpec,
)

/** Per-theme corner radii in dp. */
internal data class ShapeSpec(
    val bubbleRoundDp: Float,
    val bubbleTailDp: Float,
    val chipDp: Float,
    val inputDp: Float,
    val sheetDp: Float,
    val iconButtonDp: Float,
)

/** Per-theme screen and row spacing in dp. */
internal data class ScreenSpacingSpec(
    val screenHorizontalDp: Float,
    val screenBottomDp: Float,
    val headerHorizontalDp: Float,
    val rowVerticalDp: Float,
)

/** Per-theme component spacing in dp. */
internal data class ComponentSpacingSpec(
    val buttonHorizontalDp: Float,
    val buttonVerticalDp: Float,
    val chipStartDp: Float,
    val chipEndDp: Float,
    val chipVerticalDp: Float,
    val bubbleHorizontalDp: Float,
    val bubbleVerticalDp: Float,
    val dialogPaddingDp: Float,
)

/** Motion character, mapped to Compose easing in the UI theme layer. */
enum class MotionEasing { EMPHASIZED, SPRING, SNAPPY }

/** Navigation and theme-change motion, in milliseconds. */
internal data class MotionSpec(
    val pushDurationMs: Int,
    val popDurationMs: Int,
    val fadeDurationMs: Int,
    val themeFadeDurationMs: Int,
    val easing: MotionEasing,
)

/** One shared motion token set for every theme. */
internal val SharedMotionSpec = MotionSpec(
    pushDurationMs = 260,
    popDurationMs = 240,
    fadeDurationMs = 200,
    themeFadeDurationMs = 120,
    easing = MotionEasing.EMPHASIZED,
)

/**
 * Android-free per-theme intent: the values components ask a [JudeSkin] or the Compose theme for.
 * It lives next to the enum so a new theme is one exhaustive `when` here, never an edit in a screen
 * or a view.
 */
internal data class SkinSpec(
    val greetingSizeSp: Float,
    val orbCoreScale: Float,
    val orbBody: OrbBody,
    val statusTextUsesUserColor: Boolean,
    val typeScale: TypeScaleSpec,
    val shapes: ShapeSpec,
    val screenSpacing: ScreenSpacingSpec,
    val componentSpacing: ComponentSpacingSpec,
) {
    enum class OrbBody { PAPER_SUN, PENNY_SUN, PORTHOLE }

    companion object {
        private val paperType = TypeScaleSpec(
            title = TypeSizeSpec(22f, 27f),
            display = TypeSizeSpec(30f, 36f),
            body = TypeSizeSpec(14f, 18f),
            bodyStrong = TypeSizeSpec(15f, 19f),
            bodySmall = TypeSizeSpec(12f, 16f),
            meta = TypeSizeSpec(12f, 16f),
            section = TypeSizeSpec(13f, 17f),
            ui = TypeSizeSpec(13f, 16f),
        )
        private val submarineType = TypeScaleSpec(
            title = TypeSizeSpec(24f, 29f),
            display = TypeSizeSpec(34f, 40f),
            body = TypeSizeSpec(15f, 20f),
            bodyStrong = TypeSizeSpec(16f, 21f),
            bodySmall = TypeSizeSpec(13f, 17f),
            meta = TypeSizeSpec(12f, 16f),
            section = TypeSizeSpec(14f, 18f),
            ui = TypeSizeSpec(14f, 17f),
        )
        private val pennyType = TypeScaleSpec(
            title = TypeSizeSpec(21f, 26f),
            display = TypeSizeSpec(29f, 35f),
            body = TypeSizeSpec(14f, 18f),
            bodyStrong = TypeSizeSpec(15f, 19f),
            bodySmall = TypeSizeSpec(12f, 16f),
            meta = TypeSizeSpec(11f, 15f),
            section = TypeSizeSpec(12f, 16f),
            ui = TypeSizeSpec(13f, 17f),
        )

        fun of(theme: JudeTheme): SkinSpec = when (theme) {
            JudeTheme.PAPER -> SkinSpec(
                greetingSizeSp = 23f,
                orbCoreScale = 0.66f,
                orbBody = OrbBody.PAPER_SUN,
                statusTextUsesUserColor = false,
                typeScale = paperType,
                shapes = ShapeSpec(
                    bubbleRoundDp = 16f,
                    bubbleTailDp = 4f,
                    chipDp = 100f,
                    inputDp = 16f,
                    sheetDp = 20f,
                    iconButtonDp = 50f,
                ),
                screenSpacing = ScreenSpacingSpec(
                    screenHorizontalDp = 24f,
                    screenBottomDp = 32f,
                    headerHorizontalDp = 20f,
                    rowVerticalDp = 12f,
                ),
                componentSpacing = ComponentSpacingSpec(
                    buttonHorizontalDp = 24f,
                    buttonVerticalDp = 12f,
                    chipStartDp = 11f,
                    chipEndDp = 10f,
                    chipVerticalDp = 6f,
                    bubbleHorizontalDp = 17f,
                    bubbleVerticalDp = 12f,
                    dialogPaddingDp = 20f,
                ),
            )
            JudeTheme.SUBMARINE -> SkinSpec(
                greetingSizeSp = 27f,
                orbCoreScale = 0.85f,
                orbBody = OrbBody.PORTHOLE,
                statusTextUsesUserColor = true,
                typeScale = submarineType,
                shapes = ShapeSpec(
                    bubbleRoundDp = 22f,
                    bubbleTailDp = 6f,
                    chipDp = 100f,
                    inputDp = 22f,
                    sheetDp = 26f,
                    iconButtonDp = 50f,
                ),
                screenSpacing = ScreenSpacingSpec(
                    screenHorizontalDp = 24f,
                    screenBottomDp = 36f,
                    headerHorizontalDp = 22f,
                    rowVerticalDp = 14f,
                ),
                componentSpacing = ComponentSpacingSpec(
                    buttonHorizontalDp = 28f,
                    buttonVerticalDp = 13f,
                    chipStartDp = 14f,
                    chipEndDp = 12f,
                    chipVerticalDp = 7f,
                    bubbleHorizontalDp = 20f,
                    bubbleVerticalDp = 14f,
                    dialogPaddingDp = 24f,
                ),
            )
            JudeTheme.PENNY_LANE -> SkinSpec(
                greetingSizeSp = 23f,
                orbCoreScale = 0.70f,
                orbBody = OrbBody.PENNY_SUN,
                statusTextUsesUserColor = false,
                typeScale = pennyType,
                shapes = ShapeSpec(
                    bubbleRoundDp = 12f,
                    bubbleTailDp = 2f,
                    chipDp = 8f,
                    inputDp = 12f,
                    sheetDp = 16f,
                    iconButtonDp = 50f,
                ),
                screenSpacing = ScreenSpacingSpec(
                    screenHorizontalDp = 20f,
                    screenBottomDp = 28f,
                    headerHorizontalDp = 18f,
                    rowVerticalDp = 11f,
                ),
                componentSpacing = ComponentSpacingSpec(
                    buttonHorizontalDp = 22f,
                    buttonVerticalDp = 11f,
                    chipStartDp = 10f,
                    chipEndDp = 9f,
                    chipVerticalDp = 5f,
                    bubbleHorizontalDp = 16f,
                    bubbleVerticalDp = 11f,
                    dialogPaddingDp = 20f,
                ),
            )
        }
    }
}

/** Persisted theme and brightness-mode choices. Read before the activity theme is installed. */
object ThemeStore {
    private const val PREFS = "jude_appearance"
    private const val KEY_THEME = "theme"
    private const val KEY_THEME_MODE = "theme_mode"

    fun current(context: Context): JudeTheme {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return JudeTheme.fromId(prefs.getString(KEY_THEME, null))
    }

    fun mode(context: Context): ThemeMode {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return ThemeMode.fromId(prefs.getString(KEY_THEME_MODE, null))
    }

    fun set(context: Context, theme: JudeTheme) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit {
                putString(KEY_THEME, theme.id)
            }
    }

    fun setMode(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit {
                putString(KEY_THEME_MODE, mode.id)
            }
    }

    fun isDark(context: Context): Boolean {
        val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return mode(context).isDark(systemDark)
    }

    fun styleRes(context: Context): Int = current(context).styleRes(isDark(context))
}

/** Semantic color roles resolved from the installed theme. */
class JudePalette(context: Context) {

    private val attrs: TypedArray = context.obtainStyledAttributes(R.styleable.JudePalette)

    val background: Int = attrs.getColor(R.styleable.JudePalette_judeBackground, Color.BLACK)
    val onBackground: Int = attrs.getColor(R.styleable.JudePalette_judeOnBackground, Color.WHITE)
    val surface: Int = attrs.getColor(R.styleable.JudePalette_judeSurface, background)
    val surfaceContainerHigh: Int = attrs.getColor(R.styleable.JudePalette_judeSurfaceContainerHigh, surface)
    val onSurface: Int = attrs.getColor(R.styleable.JudePalette_judeOnSurface, Color.WHITE)
    val onSurfaceVariant: Int = attrs.getColor(R.styleable.JudePalette_judeOnSurfaceVariant, onSurface)
    val onSurfaceMuted: Int = attrs.getColor(R.styleable.JudePalette_judeOnSurfaceMuted, onSurfaceVariant)
    val outline: Int = attrs.getColor(R.styleable.JudePalette_judeOutline, Color.GRAY)
    val outlineStrong: Int = attrs.getColor(R.styleable.JudePalette_judeOutlineStrong, onSurfaceVariant)
    val outlineVariant: Int = attrs.getColor(R.styleable.JudePalette_judeOutlineVariant, surfaceContainerHigh)
    val scrim: Int = attrs.getColor(R.styleable.JudePalette_judeScrim, Color.BLACK)
    val primary: Int = attrs.getColor(R.styleable.JudePalette_judePrimary, onSurface)
    val onPrimary: Int = attrs.getColor(R.styleable.JudePalette_judeOnPrimary, Color.WHITE)
    val primaryContainer: Int = attrs.getColor(R.styleable.JudePalette_judePrimaryContainer, surfaceContainerHigh)
    val onPrimaryContainer: Int = attrs.getColor(R.styleable.JudePalette_judeOnPrimaryContainer, onSurface)
    val secondary: Int = attrs.getColor(R.styleable.JudePalette_judeSecondary, primary)
    val onSecondary: Int = attrs.getColor(R.styleable.JudePalette_judeOnSecondary, onPrimary)
    val secondaryContainer: Int = attrs.getColor(R.styleable.JudePalette_judeSecondaryContainer, primaryContainer)
    val onSecondaryContainer: Int = attrs.getColor(R.styleable.JudePalette_judeOnSecondaryContainer, onSurface)
    val tertiary: Int = attrs.getColor(R.styleable.JudePalette_judeTertiary, secondary)
    val onTertiary: Int = attrs.getColor(R.styleable.JudePalette_judeOnTertiary, onPrimary)
    val tertiaryContainer: Int = attrs.getColor(R.styleable.JudePalette_judeTertiaryContainer, secondaryContainer)
    val onTertiaryContainer: Int = attrs.getColor(R.styleable.JudePalette_judeOnTertiaryContainer, onSurface)
    val error: Int = attrs.getColor(R.styleable.JudePalette_judeError, Color.RED)
    val onError: Int = attrs.getColor(R.styleable.JudePalette_judeOnError, onPrimary)
    val errorContainer: Int = attrs.getColor(R.styleable.JudePalette_judeErrorContainer, surfaceContainerHigh)
    val onErrorContainer: Int = attrs.getColor(R.styleable.JudePalette_judeOnErrorContainer, error)
    val success: Int = attrs.getColor(R.styleable.JudePalette_judeSuccess, Color.GREEN)
    val onSuccess: Int = attrs.getColor(R.styleable.JudePalette_judeOnSuccess, onPrimary)
    val successContainer: Int = attrs.getColor(R.styleable.JudePalette_judeSuccessContainer, surfaceContainerHigh)
    val onSuccessContainer: Int = attrs.getColor(R.styleable.JudePalette_judeOnSuccessContainer, onSurface)
    val warning: Int = attrs.getColor(R.styleable.JudePalette_judeWarning, Color.YELLOW)
    val onWarning: Int = attrs.getColor(R.styleable.JudePalette_judeOnWarning, onPrimary)
    val warningContainer: Int = attrs.getColor(R.styleable.JudePalette_judeWarningContainer, surfaceContainerHigh)
    val onWarningContainer: Int = attrs.getColor(R.styleable.JudePalette_judeOnWarningContainer, onSurface)
    val info: Int = attrs.getColor(R.styleable.JudePalette_judeInfo, primary)
    val onInfo: Int = attrs.getColor(R.styleable.JudePalette_judeOnInfo, onPrimary)
    val infoContainer: Int = attrs.getColor(R.styleable.JudePalette_judeInfoContainer, surfaceContainerHigh)
    val onInfoContainer: Int = attrs.getColor(R.styleable.JudePalette_judeOnInfoContainer, onSurface)
    val focusRing: Int = attrs.getColor(R.styleable.JudePalette_judeFocusRing, primary)
    val stateHover: Int = attrs.getColor(R.styleable.JudePalette_judeStateHover, primaryContainer)
    val statePressed: Int = attrs.getColor(R.styleable.JudePalette_judeStatePressed, primaryContainer)
    val onDisabled: Int = attrs.getColor(R.styleable.JudePalette_judeOnDisabled, onSurfaceMuted)
    val disabledContainer: Int = attrs.getColor(R.styleable.JudePalette_judeDisabledContainer, surfaceContainerHigh)
    val bubbleUserA: Int = attrs.getColor(R.styleable.JudePalette_judeBubbleUserA, primary)
    val bubbleUserB: Int = attrs.getColor(R.styleable.JudePalette_judeBubbleUserB, secondary)
    val onBubbleUser: Int = attrs.getColor(R.styleable.JudePalette_judeOnBubbleUser, onPrimary)
    val orbCoreA: Int = attrs.getColor(R.styleable.JudePalette_judeOrbCoreA, primary)
    val orbCoreB: Int = attrs.getColor(R.styleable.JudePalette_judeOrbCoreB, secondary)
    val orbRim: Int = attrs.getColor(R.styleable.JudePalette_judeOrbRim, outline)
    val orbInk: Int = attrs.getColor(R.styleable.JudePalette_judeOrbInk, onSurface)

    init {
        attrs.recycle()
    }
}
