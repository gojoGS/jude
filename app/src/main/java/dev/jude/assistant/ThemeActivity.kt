package dev.jude.assistant

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.content.ContextCompat
import dev.jude.assistant.databinding.ActivitySettingsBinding

/** The chooser for the five visual directions. Selection applies immediately. */
class ThemeActivity : JudeActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var views: SettingsViews

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
        binding.title.text = "Appearance"
        buildContent()
    }

    private fun buildContent() {
        val content = binding.content
        content.removeAllViews()

        content.addView(
            TextView(this).apply {
                text = "Five rooms for Jude. Colors, type, bubbles, and the orb change; the flows stay the same."
                setTextColor(judePalette.textSecondary)
                typeface = judeType.body
                textSize = 13.5f
                setLineSpacing(dp(3).toFloat(), 1.15f)
                setPadding(0, dp(4), 0, dp(18))
            },
        )

        JudeTheme.entries.forEach { theme -> addThemeCard(content, theme) }
    }

    private fun addThemeCard(content: LinearLayout, theme: JudeTheme) {
        val selected = ThemeStore.current(this) == theme
        val themedContext = ContextThemeWrapper(this, theme.styleRes)
        val candidate = JudePalette(themedContext)
        val candidateType = JudeType(themedContext)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(14))
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(judePalette.ripple),
                judeSkin.card(selected),
                null,
            )
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                ThemeStore.set(this@ThemeActivity, theme)
                recreate()
            }
        }

        val preview = ThemePreviewView(this).apply {
            setTheme(theme)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(92),
            )
        }
        card.addView(preview)

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        titleRow.addView(
            TextView(this).apply {
                text = theme.label
                typeface = candidateType.title
                setTextColor(judePalette.textPrimary)
                textSize = 19f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        if (selected) {
            titleRow.addView(
                TextView(this).apply {
                    text = "IN USE"
                    typeface = judeType.ui
                    setTextColor(judePalette.link)
                    textSize = 9f
                    letterSpacing = 0.14f
                    setPadding(dp(8), dp(3), 0, dp(3))
                },
            )
        }
        card.addView(titleRow)

        card.addView(
            TextView(this).apply {
                text = theme.tagline
                typeface = judeType.body
                setTextColor(judePalette.textSecondary)
                textSize = 12.5f
                setPadding(0, dp(3), 0, 0)
            },
        )

        val dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        listOf(
            candidate.bg,
            candidate.accent,
            candidate.accentAlt,
            candidate.accentSoft,
            candidate.textPrimary,
        ).forEach { color ->
            dots.addView(
                View(this).apply {
                    background = judeSkin.dot(color)
                    layoutParams = LinearLayout.LayoutParams(dp(13), dp(13)).apply {
                        marginEnd = dp(5)
                    }
                },
            )
        }
        card.addView(dots)

        content.addView(card)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
