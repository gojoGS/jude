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
 * attributes read by [JudePalette] and [JudeType].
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

/**
 * Android-free per-theme intent: the values components ask a [JudeSkin] for. It lives next to the
 * enum so a new theme is one exhaustive `when` here, never an edit in a screen or a view.
 */
internal data class SkinSpec(
    val greetingSizeSp: Float,
    val orbCoreScale: Float,
    val orbBody: OrbBody,
    val statusTextUsesUserColor: Boolean,
) {
    enum class OrbBody { PAPER_SUN, PENNY_SUN, PORTHOLE }

    companion object {
        fun of(theme: JudeTheme): SkinSpec = when (theme) {
            JudeTheme.PAPER -> SkinSpec(23f, 0.66f, OrbBody.PAPER_SUN, false)
            JudeTheme.SUBMARINE -> SkinSpec(27f, 0.85f, OrbBody.PORTHOLE, true)
            JudeTheme.PENNY_LANE -> SkinSpec(23f, 0.70f, OrbBody.PENNY_SUN, false)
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

/** Semantic colors resolved from the installed theme. */
class JudePalette(context: Context) {

    private val attrs: TypedArray = context.obtainStyledAttributes(R.styleable.JudePalette)

    val bg: Int = attrs.getColor(R.styleable.JudePalette_judeBg, Color.BLACK)
    val surface: Int = attrs.getColor(R.styleable.JudePalette_judeSurface, bg)
    val surfaceHigh: Int = attrs.getColor(R.styleable.JudePalette_judeSurfaceHigh, surface)
    val stroke: Int = attrs.getColor(R.styleable.JudePalette_judeStroke, Color.GRAY)
    val textPrimary: Int = attrs.getColor(R.styleable.JudePalette_judeTextPrimary, Color.WHITE)
    val textSecondary: Int = attrs.getColor(R.styleable.JudePalette_judeTextSecondary, textPrimary)
    val textMuted: Int = attrs.getColor(R.styleable.JudePalette_judeTextMuted, textSecondary)
    val accent: Int = attrs.getColor(R.styleable.JudePalette_judeAccent, textPrimary)
    val accentAlt: Int = attrs.getColor(R.styleable.JudePalette_judeAccentAlt, accent)
    val accentSoft: Int = attrs.getColor(R.styleable.JudePalette_judeAccentSoft, surfaceHigh)
    val link: Int = attrs.getColor(R.styleable.JudePalette_judeLink, accentAlt)
    val danger: Int = attrs.getColor(R.styleable.JudePalette_judeDanger, Color.RED)
    val scrim: Int = attrs.getColor(R.styleable.JudePalette_judeScrim, Color.BLACK)
    val userA: Int = attrs.getColor(R.styleable.JudePalette_judeUserA, accent)
    val userB: Int = attrs.getColor(R.styleable.JudePalette_judeUserB, accentAlt)
    val userText: Int = attrs.getColor(R.styleable.JudePalette_judeUserText, Color.WHITE)
    val sendIcon: Int = attrs.getColor(R.styleable.JudePalette_judeSendIcon, Color.WHITE)
    val trackOff: Int = attrs.getColor(R.styleable.JudePalette_judeTrackOff, stroke)
    val ripple: Int = attrs.getColor(R.styleable.JudePalette_judeRipple, accentSoft)
    val orbCoreA: Int = attrs.getColor(R.styleable.JudePalette_judeOrbCoreA, accent)
    val orbCoreB: Int = attrs.getColor(R.styleable.JudePalette_judeOrbCoreB, accentAlt)
    val orbRim: Int = attrs.getColor(R.styleable.JudePalette_judeOrbRim, stroke)
    val orbInk: Int = attrs.getColor(R.styleable.JudePalette_judeOrbInk, textPrimary)

    init {
        attrs.recycle()
    }
}
