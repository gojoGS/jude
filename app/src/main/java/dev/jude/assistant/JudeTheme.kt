package dev.jude.assistant

import android.content.Context
import android.content.res.TypedArray
import android.graphics.Color
import androidx.annotation.StyleRes

/**
 * The five selectable looks from the visual explorations. A theme owns a Material theme style,
 * which in turn supplies the semantic attributes read by [JudePalette] and [JudeType].
 */
enum class JudeTheme(
    val id: String,
    @StyleRes val styleRes: Int,
    val label: String,
    val tagline: String,
    val isDark: Boolean,
) {
    PAPER(
        id = "paper",
        styleRes = R.style.Theme_Jude_Paper,
        label = "Paper & Piano",
        tagline = "Cream paper, denim ink, a little gold.",
        isDark = false,
    ),
    SUBMARINE(
        id = "submarine",
        styleRes = R.style.Theme_Jude_Submarine,
        label = "Yellow Submarine",
        tagline = "Ink outlines, jelly beans, porthole glass.",
        isDark = false,
    ),
    LET_IT_BE(
        id = "let_it_be",
        styleRes = R.style.Theme_Jude_LetItBe,
        label = "Let It Be",
        tagline = "Bare paper, candlelight, long pauses.",
        isDark = false,
    ),
    PENNY_LANE(
        id = "penny_lane",
        styleRes = R.style.Theme_Jude_PennyLane,
        label = "Penny Lane",
        tagline = "Cut paper, tape, sky-blue scraps.",
        isDark = false,
    ),
    SEVEN_INCH(
        id = "seven_inch",
        styleRes = R.style.Theme_Jude_SevenInch,
        label = "Seven-Inch",
        tagline = "Shellac, cream print, brass foil.",
        isDark = true,
    ),
    ;

    companion object {
        val defaultValue: JudeTheme = SEVEN_INCH

        fun fromId(id: String?): JudeTheme =
            entries.firstOrNull { it.id == id } ?: defaultValue
    }
}

/** Persisted theme choice. Read before the activity theme is installed. */
object ThemeStore {
    private const val PREFS = "jude_appearance"
    private const val KEY_THEME = "theme"

    fun current(context: Context): JudeTheme {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return JudeTheme.fromId(prefs.getString(KEY_THEME, null))
    }

    fun set(context: Context, theme: JudeTheme) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, theme.id)
            .apply()
    }
}

/** Semantic colors resolved from the installed theme. */
class JudePalette(context: Context) {

    private val attrs: TypedArray = context.obtainStyledAttributes(
        intArrayOf(
            R.attr.judeBg,
            R.attr.judeBgGlow,
            R.attr.judeSurface,
            R.attr.judeSurfaceHigh,
            R.attr.judeStroke,
            R.attr.judeTextPrimary,
            R.attr.judeTextSecondary,
            R.attr.judeTextMuted,
            R.attr.judeAccent,
            R.attr.judeAccentAlt,
            R.attr.judeAccentSoft,
            R.attr.judeLink,
            R.attr.judeDanger,
            R.attr.judeScrim,
            R.attr.judeUserA,
            R.attr.judeUserB,
            R.attr.judeUserText,
            R.attr.judeSendIcon,
            R.attr.judeTrackOff,
            R.attr.judeRipple,
            R.attr.judeOrbCoreA,
            R.attr.judeOrbCoreB,
            R.attr.judeOrbRim,
            R.attr.judeOrbInk,
        ),
    )

    val bg: Int = attrs.getColor(0, Color.BLACK)
    val bgGlow: Int = attrs.getColor(1, bg)
    val surface: Int = attrs.getColor(2, bg)
    val surfaceHigh: Int = attrs.getColor(3, surface)
    val stroke: Int = attrs.getColor(4, Color.GRAY)
    val textPrimary: Int = attrs.getColor(5, Color.WHITE)
    val textSecondary: Int = attrs.getColor(6, textPrimary)
    val textMuted: Int = attrs.getColor(7, textSecondary)
    val accent: Int = attrs.getColor(8, textPrimary)
    val accentAlt: Int = attrs.getColor(9, accent)
    val accentSoft: Int = attrs.getColor(10, surfaceHigh)
    val link: Int = attrs.getColor(11, accentAlt)
    val danger: Int = attrs.getColor(12, Color.RED)
    val scrim: Int = attrs.getColor(13, Color.BLACK)
    val userA: Int = attrs.getColor(14, accent)
    val userB: Int = attrs.getColor(15, accentAlt)
    val userText: Int = attrs.getColor(16, Color.WHITE)
    val sendIcon: Int = attrs.getColor(17, Color.WHITE)
    val trackOff: Int = attrs.getColor(18, stroke)
    val ripple: Int = attrs.getColor(19, accentSoft)
    val orbCoreA: Int = attrs.getColor(20, accent)
    val orbCoreB: Int = attrs.getColor(21, accentAlt)
    val orbRim: Int = attrs.getColor(22, stroke)
    val orbInk: Int = attrs.getColor(23, textPrimary)

    init {
        attrs.recycle()
    }
}
