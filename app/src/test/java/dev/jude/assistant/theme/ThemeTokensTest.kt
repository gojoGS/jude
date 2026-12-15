package dev.jude.assistant.theme

import android.content.Context
import android.graphics.Color
import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.ui.theme.JudeColors
import dev.jude.assistant.ui.theme.JudeComponentColors
import dev.jude.assistant.ui.theme.JudeComponents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemeTokensTest {

    @Test
    fun `every theme and mode defines accessible role pairs`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        for (theme in JudeTheme.entries) {
            for (isDark in listOf(false, true)) {
                val palette = JudePalette(ContextThemeWrapper(context, theme.styleRes(isDark)))
                val label = "${theme.id} ${if (isDark) "dark" else "light"}"

                fun assertContrast(fg: Int, bg: Int, minimum: Double, pair: String) {
                    val actual = contrast(fg, bg)
                    assertTrue(
                        "$label: $pair contrast $actual should be at least $minimum",
                        actual >= minimum,
                    )
                }

                val families = listOf(
                    Triple("primary", palette.primary, palette.onPrimary),
                    Triple("secondary", palette.secondary, palette.onSecondary),
                    Triple("tertiary", palette.tertiary, palette.onTertiary),
                    Triple("error", palette.error, palette.onError),
                    Triple("success", palette.success, palette.onSuccess),
                    Triple("warning", palette.warning, palette.onWarning),
                    Triple("info", palette.info, palette.onInfo),
                )
                val containers = listOf(
                    Triple("primaryContainer", palette.primaryContainer, palette.onPrimaryContainer),
                    Triple("secondaryContainer", palette.secondaryContainer, palette.onSecondaryContainer),
                    Triple("tertiaryContainer", palette.tertiaryContainer, palette.onTertiaryContainer),
                    Triple("errorContainer", palette.errorContainer, palette.onErrorContainer),
                    Triple("successContainer", palette.successContainer, palette.onSuccessContainer),
                    Triple("warningContainer", palette.warningContainer, palette.onWarningContainer),
                    Triple("infoContainer", palette.infoContainer, palette.onInfoContainer),
                )

                val surfaces = listOf(
                    "background" to palette.background,
                    "surface" to palette.surface,
                    "surfaceContainerHigh" to palette.surfaceContainerHigh,
                )
                for ((surfaceName, surface) in surfaces) {
                    assertContrast(palette.onSurface, surface, 7.0, "onSurface/$surfaceName")
                    assertContrast(palette.onSurfaceVariant, surface, 4.5, "onSurfaceVariant/$surfaceName")
                    assertContrast(palette.onSurfaceMuted, surface, 4.5, "onSurfaceMuted/$surfaceName")
                    for ((role, color, _) in families) {
                        assertContrast(color, surface, 4.5, "$role/$surfaceName")
                    }
                    assertContrast(palette.outline, surface, 3.0, "outline/$surfaceName")
                    assertContrast(palette.outlineStrong, surface, 3.0, "outlineStrong/$surfaceName")
                    assertContrast(palette.focusRing, surface, 3.0, "focusRing/$surfaceName")
                    assertContrast(palette.onDisabled, surface, 3.0, "onDisabled/$surfaceName")
                    assertContrast(palette.outlineVariant, surface, 1.15, "outlineVariant/$surfaceName")
                }
                assertContrast(palette.onBackground, palette.background, 7.0, "onBackground/background")

                for ((role, color, onColor) in families) {
                    assertContrast(onColor, color, 4.5, "on${role.replaceFirstChar { it.uppercase() }}/$role")
                }
                for ((role, container, onContainer) in containers) {
                    assertContrast(
                        onContainer,
                        container,
                        4.5,
                        "on${role.replaceFirstChar { it.uppercase() }}Container/$role",
                    )
                }
                assertContrast(palette.onBubbleUser, palette.bubbleUserA, 4.5, "onBubbleUser/bubbleUserA")
                assertContrast(palette.onBubbleUser, palette.bubbleUserB, 4.5, "onBubbleUser/bubbleUserB")

                assertTrue("$label: outlineVariant should differ from outline", palette.outlineVariant != palette.outline)
                assertTrue(
                    "$label: outlineStrong should differ from outline",
                    palette.outlineStrong != palette.outline,
                )
                assertTrue("$label: stateHover should be translucent", Color.alpha(palette.stateHover) in 1..254)
                assertTrue("$label: statePressed should be translucent", Color.alpha(palette.statePressed) in 1..254)
                assertTrue(
                    "$label: stateHover and statePressed should differ",
                    palette.stateHover != palette.statePressed,
                )
            }
        }
    }

    @Test
    fun `component tokens resolve from role pairs for every theme`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        for (theme in JudeTheme.entries) {
            for (isDark in listOf(false, true)) {
                val palette = JudePalette(ContextThemeWrapper(context, theme.styleRes(isDark)))
                val colors = JudeColors.of(palette)
                val components = JudeComponents.of(colors, JudeComponentColors.of(palette))
                assertEquals(colors.primary, components.button.primaryContainer)
                assertEquals(colors.onPrimary, components.button.primaryContent)
                assertEquals(colors.onDisabled, components.button.disabledContent)
                assertEquals(colors.focusRing, components.field.focusedBorder)
                assertEquals(colors.outlineVariant, components.icon.navigationBorder)
                assertEquals(colors.error, components.chip.failedContent)
                assertEquals(colors.surface, components.bubble.assistantContainer)
                assertEquals(colors.primary, components.switch.checkedTrack)
                assertEquals(colors.onPrimary, components.switch.checkedThumb)
                assertEquals(colors.surfaceContainerHigh, components.switch.uncheckedTrack)
                assertEquals(colors.onSurfaceVariant, components.switch.uncheckedThumb)
                assertEquals(colors.surface, components.dialog.container)
                assertEquals(colors.tertiary, components.dialog.confirm)
                assertEquals(colors.error, components.dialog.destructive)
            }
        }
    }

    private fun contrast(first: Int, second: Int): Double {
        val a = luminance(first)
        val b = luminance(second)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(value: Int): Double {
            val normalized = value / 255.0
            return if (normalized <= 0.04045) {
                normalized / 12.92
            } else {
                Math.pow((normalized + 0.055) / 1.055, 2.4)
            }
        }
        return 0.2126 * channel(Color.red(color)) +
            0.7152 * channel(Color.green(color)) +
            0.0722 * channel(Color.blue(color))
    }
}
