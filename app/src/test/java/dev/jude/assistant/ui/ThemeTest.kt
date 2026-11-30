package dev.jude.assistant.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.JudeThemeSpec
import dev.jude.assistant.ui.theme.LocalJudeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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
        specs.forEach { (theme, spec) ->
            assertEquals(theme, spec.theme)
            assertTrue("${theme.id} background must be opaque", spec.colors.bg.alpha > 0f)
            assertNotEquals(
                "${theme.id} primary text must differ from the background",
                spec.colors.bg,
                spec.colors.textPrimary,
            )
        }
    }

    @Test
    fun `two themes resolve different backgrounds`() {
        val specs = mutableMapOf<JudeThemeId, JudeThemeSpec>()
        compose.setContent {
            listOf(JudeThemeId.PAPER, JudeThemeId.SEVEN_INCH).forEach { theme ->
                JudeTheme(theme) { specs[theme] = LocalJudeTheme.current }
            }
        }
        compose.waitForIdle()

        assertNotEquals(
            specs.getValue(JudeThemeId.PAPER).colors.bg,
            specs.getValue(JudeThemeId.SEVEN_INCH).colors.bg,
        )
    }
}
