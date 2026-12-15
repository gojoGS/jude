package dev.jude.assistant.theme

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/**
 * One orb silhouette. [JudeSkin] picks it once in its constructor, so the legacy view can draw any
 * theme without knowing that themes exist.
 */
internal interface OrbBody {
    fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float)
}

internal object PaperSunOrb : OrbBody {
    override fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) =
        painter.paperSun(canvas, cx, cy, radius)
}

internal object PennySunOrb : OrbBody {
    override fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) =
        painter.pennySun(canvas, cx, cy, radius)
}

internal object PortholeOrb : OrbBody {
    override fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) =
        painter.porthole(canvas, cx, cy, radius)
}

/** Flat paint set for the orb bodies. Owned by the skin, not by the view that animates them. */
internal class OrbPainter(
    private val palette: JudePalette,
    private val density: Float,
) {
    private val core = palette.orbCoreA
    private val rim = palette.orbRim
    private val ink = palette.orbInk

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val micPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(ink, 242)
    }
    private val micArc = Path()

    fun paperSun(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        fillPaint.color = core
        canvas.drawCircle(cx, cy, r, fillPaint)

        ringPaint.strokeWidth = dp(1.5f)
        ringPaint.color = rim
        canvas.drawCircle(cx, cy, r, ringPaint)

        drawMic(canvas, cx, cy, r * 0.56f)
    }

    fun pennySun(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        fillPaint.color = core
        canvas.drawCircle(cx, cy, r, fillPaint)

        ringPaint.strokeWidth = dp(1.5f)
        ringPaint.color = rim
        canvas.drawCircle(cx, cy, r, ringPaint)
        ringPaint.strokeWidth = dp(1f)
        canvas.drawCircle(cx, cy, r + dp(5f), ringPaint)

        drawMic(canvas, cx, cy, r * 0.54f)
    }

    fun porthole(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        fillPaint.color = palette.primaryContainer
        canvas.drawCircle(cx, cy, r, fillPaint)

        val glass = r * 0.70f
        fillPaint.color = core
        canvas.drawCircle(cx, cy, glass, fillPaint)

        ringPaint.strokeWidth = dp(2f)
        ringPaint.color = rim
        canvas.drawCircle(cx, cy, glass, ringPaint)
        canvas.drawCircle(cx, cy, r, ringPaint)

        drawMic(canvas, cx, cy, glass * 0.62f)
    }

    private fun drawMic(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        // The glyph's visual bounds run from -0.855s to +0.575s around its origin. Shift that
        // origin down so the whole microphone, not just the capsule, is centered in the orb.
        val offsetY = cy + s * 0.14f
        val bodyWidth = s * 0.46f
        val bodyHeight = s * 1.02f
        val radius = bodyWidth / 2f
        micPaint.style = Paint.Style.FILL
        micPaint.strokeCap = Paint.Cap.ROUND
        micPaint.color = withAlpha(ink, 242)
        canvas.drawRoundRect(
            cx - bodyWidth / 2f,
            offsetY - bodyHeight * 0.74f - s * 0.10f,
            cx + bodyWidth / 2f,
            offsetY + bodyHeight * 0.10f - s * 0.10f,
            radius,
            radius,
            micPaint,
        )

        micPaint.style = Paint.Style.STROKE
        micPaint.strokeWidth = s * 0.11f
        val arc = micArc
        arc.reset()
        arc.moveTo(cx - s * 0.34f, offsetY - s * 0.14f)
        arc.cubicTo(
            cx - s * 0.34f, offsetY + s * 0.40f,
            cx + s * 0.34f, offsetY + s * 0.40f,
            cx + s * 0.34f, offsetY - s * 0.14f,
        )
        canvas.drawPath(arc, micPaint)
        canvas.drawLine(cx, offsetY + s * 0.27f, cx, offsetY + s * 0.52f, micPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Float): Float = value * density
}
