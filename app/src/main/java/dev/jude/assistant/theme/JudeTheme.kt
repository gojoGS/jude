package dev.jude.assistant.theme

import android.content.Context
import android.content.res.TypedArray
import android.graphics.Color
import androidx.annotation.StyleRes
import androidx.core.content.edit
import dev.jude.assistant.R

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
    enum class OrbBody { PAPER_SUN, PENNY_SUN, PORTHOLE, CANDLE, RECORD }

    companion object {
        fun of(theme: JudeTheme): SkinSpec = when (theme) {
            JudeTheme.PAPER -> SkinSpec(23f, 0.66f, OrbBody.PAPER_SUN, false)
            JudeTheme.SUBMARINE -> SkinSpec(27f, 0.85f, OrbBody.PORTHOLE, true)
            JudeTheme.LET_IT_BE -> SkinSpec(23f, 0.62f, OrbBody.CANDLE, false)
            JudeTheme.PENNY_LANE -> SkinSpec(23f, 0.70f, OrbBody.PENNY_SUN, false)
            JudeTheme.SEVEN_INCH -> SkinSpec(25f, 0.90f, OrbBody.RECORD, false)
        }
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
            .edit {
                putString(KEY_THEME, theme.id)
            }
    }
}

/** Semantic colors resolved from the installed theme. */
class JudePalette(context: Context) {

    private val attrs: TypedArray = context.obtainStyledAttributes(R.styleable.JudePalette)

    val bg: Int = attrs.getColor(R.styleable.JudePalette_judeBg, Color.BLACK)
    val bgGlow: Int = attrs.getColor(R.styleable.JudePalette_judeBgGlow, bg)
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
