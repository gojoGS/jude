package dev.jude.assistant.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbPainterTest {

    @Test
    fun `the microphone glyph is centered inside every orb body`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val size = 240
        val cx = size / 2f
        val cy = size / 2f
        val radius = 90f

        listOf(
            JudeTheme.PAPER to PaperSunOrb,
            JudeTheme.PENNY_LANE to PennySunOrb,
            JudeTheme.SUBMARINE to PortholeOrb,
        ).forEach { (theme, body) ->
            for (isDark in listOf(false, true)) {
                val palette = JudePalette(ContextThemeWrapper(context, theme.styleRes(isDark)))
                val painter = OrbPainter(palette, density = 1f)
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(palette.background)
                body.draw(painter, canvas, cx, cy, radius, t = 0f)

                val ink = palette.orbInk
                var minX = size
                var maxX = -1
                var minY = size
                var maxY = -1
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        if (isGlyphInk(bitmap.getPixel(x, y), ink)) {
                            if (x < minX) minX = x
                            if (x > maxX) maxX = x
                            if (y < minY) minY = y
                            if (y > maxY) maxY = y
                        }
                    }
                }

                val label = "${theme.id} ${if (isDark) "dark" else "light"}"
                assertTrue("$label: no microphone pixels drawn", maxX >= minX && maxY >= minY)
                val centerX = (minX + maxX) / 2f
                val centerY = (minY + maxY) / 2f
                assertTrue(
                    "$label: microphone horizontal center $centerX should be $cx",
                    abs(centerX - cx) <= 1.5f,
                )
                assertTrue(
                    "$label: microphone vertical center $centerY should be $cy",
                    abs(centerY - cy) <= 1.5f,
                )
            }
        }
    }

    private fun isGlyphInk(pixel: Int, ink: Int): Boolean {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return abs(r - Color.red(ink)) < 40 &&
            abs(g - Color.green(ink)) < 40 &&
            abs(b - Color.blue(ink)) < 40 &&
            Color.alpha(pixel) == 255
    }
}
