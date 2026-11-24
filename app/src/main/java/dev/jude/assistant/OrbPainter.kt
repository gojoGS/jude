package dev.jude.assistant

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.sin

/**
 * One orb silhouette. [JudeSkin] picks it once in its constructor, so [MicOrbView] can draw any
 * theme without knowing that themes exist.
 */
internal interface OrbBody {
    fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float)
}

internal object RecordOrb : OrbBody {
    override fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) =
        painter.record(canvas, cx, cy, radius)
}

internal object PortholeOrb : OrbBody {
    override fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) =
        painter.porthole(canvas, cx, cy, radius)
}

internal object CandleOrb : OrbBody {
    override fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) =
        painter.candle(canvas, cx, cy, radius)
}

internal object PaperSunOrb : OrbBody {
    override fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) =
        painter.paperSun(canvas, cx, cy, radius, t, rays = false)
}

internal object PennySunOrb : OrbBody {
    override fun draw(painter: OrbPainter, canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) =
        painter.paperSun(canvas, cx, cy, radius, t, rays = true)
}

/** Paint set for the orb bodies. Owned by the skin, not by the view that animates them. */
internal class OrbPainter(
    private val palette: JudePalette,
    private val density: Float,
) {
    private val accentA = palette.orbCoreA
    private val accentB = palette.orbCoreB
    private val rim = palette.orbRim
    private val ink = palette.orbInk

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val micPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(ink, 242)
    }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    /**
     * Every body gradient is built once in unit-radius coordinates: the centre offsets are
     * fractions of the orb radius and the radii are multiples of it, which are exactly the
     * numbers the inline constructors used to compute from (cx, cy, r) on every frame. Colours
     * and stops never depend on geometry or on the animation, so breathing, pressing, and state
     * changes only move the gradient through [placeAt]. A theme switch recreates the skin (and
     * therefore this painter), so the palette read here stays correct for the instance's life.
     */
    private val shaderMatrix = Matrix()

    private fun Shader.placeAt(cx: Float, cy: Float, r: Float): Shader {
        // M = T(cx, cy) * S(r, r): scale the canonical gradient to the orb radius, then move it to
        // the orb centre. postTranslate concatenates on the left (M' = T * M), so it comes second.
        shaderMatrix.setScale(r, r)
        shaderMatrix.postTranslate(cx, cy)
        setLocalMatrix(shaderMatrix)
        return this
    }

    private val paperCoreShader = RadialGradient(
        -0.28f,
        -0.34f,
        1.08f,
        intArrayOf(accentA, accentB),
        null,
        Shader.TileMode.CLAMP,
    )
    private val paperHighlightShader = RadialGradient(
        -0.3f,
        -0.45f,
        0.95f,
        withAlpha(Color.WHITE, 48),
        withAlpha(Color.WHITE, 0),
        Shader.TileMode.CLAMP,
    )

    // The porthole's glass disc is 0.70 of the orb radius (the old per-frame `glass`).
    private val portholeCoreShader = RadialGradient(
        -0.2f,
        -0.25f,
        1f,
        intArrayOf(rim, Color.rgb(214, 158, 46)),
        null,
        Shader.TileMode.CLAMP,
    )
    private val portholeGlassShader = RadialGradient(
        -0.70f * 0.28f,
        -0.70f * 0.32f,
        0.70f * 1.1f,
        intArrayOf(accentA, accentB),
        null,
        Shader.TileMode.CLAMP,
    )
    private val portholeHighlightShader = RadialGradient(
        -0.70f * 0.3f,
        -0.70f * 0.4f,
        0.70f,
        withAlpha(Color.WHITE, 70),
        withAlpha(Color.WHITE, 0),
        Shader.TileMode.CLAMP,
    )

    private val candleCoreShader = RadialGradient(
        -0.25f,
        -0.3f,
        1.1f,
        intArrayOf(accentA, accentB),
        null,
        Shader.TileMode.CLAMP,
    )
    private val candleHighlightShader = RadialGradient(
        -0.2f,
        -0.3f,
        1f,
        withAlpha(Color.WHITE, 120),
        withAlpha(Color.WHITE, 0),
        Shader.TileMode.CLAMP,
    )

    private val recordCoreShader = RadialGradient(
        -0.25f,
        -0.3f,
        1f,
        intArrayOf(Color.rgb(28, 23, 18), Color.rgb(12, 9, 7)),
        null,
        Shader.TileMode.CLAMP,
    )
    private val recordHighlightShader = RadialGradient(
        -0.34f * 0.3f,
        -0.34f * 0.35f,
        0.34f,
        withAlpha(Color.WHITE, 70),
        withAlpha(Color.WHITE, 0),
        Shader.TileMode.CLAMP,
    )

    private val paperDash = DashPathEffect(floatArrayOf(dp(4f), dp(3.5f)), 0f)
    private val micArc = Path()

    fun paperSun(canvas: Canvas, cx: Float, cy: Float, r: Float, t: Float, rays: Boolean) {
        detailPaint.strokeWidth = dp(1.2f)
        detailPaint.color = withAlpha(rim, 150)
        detailPaint.pathEffect = paperDash
        canvas.drawCircle(cx, cy, r + dp(5f), detailPaint)
        detailPaint.pathEffect = null

        if (rays) {
            detailPaint.strokeWidth = dp(1.3f)
            detailPaint.color = withAlpha(rim, 150)
            for (i in 0 until 10) {
                val angle = Math.toRadians((i * 36 + t * 2).toDouble())
                val inner = r + dp(11f)
                val outer = r + dp(18f)
                canvas.drawLine(
                    cx + (inner * cos(angle)).toFloat(),
                    cy + (inner * sin(angle)).toFloat(),
                    cx + (outer * cos(angle)).toFloat(),
                    cy + (outer * sin(angle)).toFloat(),
                    detailPaint,
                )
            }
        }

        corePaint.shader = paperCoreShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, r, corePaint)
        corePaint.shader = null

        highlightPaint.shader = paperHighlightShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, r, highlightPaint)
        highlightPaint.shader = null

        ringPaint.strokeWidth = dp(1f)
        ringPaint.color = withAlpha(rim, 90)
        canvas.drawCircle(cx, cy, r + dp(1.5f), ringPaint)

        drawMic(canvas, cx, cy, r * 0.60f)
    }

    fun porthole(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        corePaint.shader = portholeCoreShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, r, corePaint)
        corePaint.shader = null

        // Rivets around the brass rim.
        detailPaint.style = Paint.Style.FILL
        detailPaint.color = withAlpha(palette.stroke, 150)
        for (i in 0 until 8) {
            val angle = Math.toRadians((i * 45).toDouble())
            canvas.drawCircle(
                cx + (r * 0.88f * cos(angle)).toFloat(),
                cy + (r * 0.88f * sin(angle)).toFloat(),
                dp(1.4f),
                detailPaint,
            )
        }
        detailPaint.style = Paint.Style.STROKE

        val glass = r * 0.70f
        corePaint.shader = portholeGlassShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, glass, corePaint)
        corePaint.shader = null

        detailPaint.strokeWidth = dp(2f)
        detailPaint.color = palette.stroke
        canvas.drawCircle(cx, cy, glass, detailPaint)

        highlightPaint.shader = portholeHighlightShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, glass, highlightPaint)
        highlightPaint.shader = null

        drawMic(canvas, cx, cy, glass * 0.62f)
    }

    fun candle(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        corePaint.shader = candleCoreShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, r, corePaint)
        corePaint.shader = null

        ringPaint.strokeWidth = dp(1f)
        ringPaint.color = withAlpha(rim, 80)
        canvas.drawCircle(cx, cy, r + dp(6f), ringPaint)
        ringPaint.color = withAlpha(rim, 36)
        canvas.drawCircle(cx, cy, r + dp(13f), ringPaint)

        highlightPaint.shader = candleHighlightShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, r, highlightPaint)
        highlightPaint.shader = null

        drawMic(canvas, cx, cy, r * 0.54f)
    }

    fun record(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        corePaint.shader = recordCoreShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, r, corePaint)
        corePaint.shader = null

        detailPaint.strokeWidth = dp(1f)
        detailPaint.color = withAlpha(ink, 28)
        var groove = r * 0.38f
        while (groove < r * 0.97f) {
            canvas.drawCircle(cx, cy, groove, detailPaint)
            groove += dp(2.6f)
        }

        detailPaint.strokeWidth = dp(1f)
        detailPaint.color = withAlpha(rim, 210)
        canvas.drawCircle(cx, cy, r, detailPaint)

        val label = r * 0.34f
        corePaint.color = accentA
        canvas.drawCircle(cx, cy, label, corePaint)
        detailPaint.strokeWidth = dp(1.2f)
        detailPaint.color = withAlpha(rim, 220)
        canvas.drawCircle(cx, cy, label, detailPaint)

        highlightPaint.shader = recordHighlightShader.placeAt(cx, cy, r)
        canvas.drawCircle(cx, cy, label, highlightPaint)
        highlightPaint.shader = null

        drawMic(canvas, cx, cy, label * 0.92f)
    }

    private fun drawMic(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val bodyWidth = s * 0.46f
        val bodyHeight = s * 1.02f
        val radius = bodyWidth / 2f
        micPaint.style = Paint.Style.FILL
        micPaint.strokeCap = Paint.Cap.ROUND
        micPaint.color = withAlpha(ink, 242)
        canvas.drawRoundRect(
            cx - bodyWidth / 2f,
            cy - bodyHeight * 0.74f - s * 0.10f,
            cx + bodyWidth / 2f,
            cy + bodyHeight * 0.10f - s * 0.10f,
            radius,
            radius,
            micPaint,
        )

        micPaint.style = Paint.Style.STROKE
        micPaint.strokeWidth = s * 0.11f
        val arc = micArc
        arc.reset()
        arc.moveTo(cx - s * 0.34f, cy - s * 0.14f)
        arc.cubicTo(
            cx - s * 0.34f, cy + s * 0.40f,
            cx + s * 0.34f, cy + s * 0.40f,
            cx + s * 0.34f, cy - s * 0.14f,
        )
        canvas.drawPath(arc, micPaint)
        canvas.drawLine(cx, cy + s * 0.27f, cx, cy + s * 0.52f, micPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Float): Float = value * density
}
