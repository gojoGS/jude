package dev.jude.assistant.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createComposeRule
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.JudeThemeSpec
import dev.jude.assistant.ui.theme.LocalJudeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import kotlin.math.pow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `every theme resolves a painted background and readable text`() {
        val specs = mutableMapOf<JudeThemeId, JudeThemeSpec>()
        compose.setContent {
            JudeThemeId.entries.forEach { theme ->
                JudeTheme(theme) { specs[theme] = LocalJudeTheme.current }
            }
        }
        compose.waitForIdle()

        assertEquals(JudeThemeId.entries.size, specs.size)
        assertEquals(
            "every theme should share the same motion tokens",
            1,
            specs.values.map { it.motion }.toSet().size,
        )
        specs.forEach { (theme, spec) ->
            assertEquals(theme, spec.theme)
            assertTrue("${theme.id} background must be opaque", spec.colors.background.alpha > 0f)
            assertNotEquals(
                "${theme.id} primary text must differ from the background",
                spec.colors.background,
                spec.colors.onSurface,
            )
        }
    }

    @Test
    fun `every theme resolves readable light and dark variants`() {
        val specs = mutableMapOf<Pair<JudeThemeId, Boolean>, JudeThemeSpec>()
        compose.setContent {
            JudeThemeId.entries.forEach { theme ->
                for (dark in listOf(false, true)) {
                    JudeTheme(theme, dark) { specs[theme to dark] = LocalJudeTheme.current }
                }
            }
        }
        compose.waitForIdle()

        assertEquals(JudeThemeId.entries.size * 2, specs.size)
        specs.forEach { (key, spec) ->
            val (theme, dark) = key
            val label = "${theme.id} ${if (dark) "dark" else "light"}"
            assertEquals(label, dark, spec.isDark)
            assertTrue("$label bg must be opaque", spec.colors.background.alpha == 1f)
            assertTrue(
                "$label text contrast",
                contrast(spec.colors.onSurface, spec.colors.background) >= 4.5f,
            )
            assertTrue(
                "$label secondary text contrast",
                contrast(spec.colors.onSurfaceVariant, spec.colors.background) >= 4.5f,
            )
            assertTrue(
                "$label muted text contrast",
                contrast(spec.colors.onSurfaceMuted, spec.colors.background) >= 3.0f,
            )
            assertTrue(
                "$label primary button contrast",
                contrast(spec.colors.onPrimary, spec.colors.primary) >= 3.0f,
            )
            assertTrue(
                "$label user bubble contrast",
                contrast(spec.components.bubble.userContent, spec.components.bubble.userA) >= 3.0f,
            )
        }
        JudeThemeId.entries.forEach { theme ->
            val light = specs.getValue(theme to false)
            val dark = specs.getValue(theme to true)
            assertTrue(
                "${theme.id} dark background must be darker than light",
                luminance(dark.colors.background) < luminance(light.colors.background),
            )
            assertNotEquals("${theme.id} variants must differ", light.colors.background, dark.colors.background)
        }
    }

    @Test
    fun `two themes resolve different backgrounds`() {
        val specs = mutableMapOf<JudeThemeId, JudeThemeSpec>()
        compose.setContent {
            listOf(JudeThemeId.PAPER, JudeThemeId.PENNY_LANE).forEach { theme ->
                JudeTheme(theme) { specs[theme] = LocalJudeTheme.current }
            }
        }
        compose.waitForIdle()

        assertNotEquals(
            specs.getValue(JudeThemeId.PAPER).colors.background,
            specs.getValue(JudeThemeId.PENNY_LANE).colors.background,
        )
    }

    private fun luminance(color: Color): Float {
        fun channel(value: Float): Float =
            if (value <= 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)
        val argb = color.toArgb()
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return 0.2126f * channel(r) + 0.7152f * channel(g) + 0.0722f * channel(b)
    }

    private fun contrast(foreground: Color, background: Color): Float {
        val a = luminance(foreground)
        val b = luminance(background)
        val lighter = maxOf(a, b)
        val darker = minOf(a, b)
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
