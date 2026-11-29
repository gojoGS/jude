package dev.jude.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import kotlin.math.min

/**
 * A tiny, honest preview of a theme: paper, two bubbles, and the orb. It draws with the candidate
 * theme's own attributes instead of applying it, so five previews can sit on one screen.
 */
class ThemePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var candidate: JudeTheme = JudeTheme.defaultValue
    private var palette = JudePalette(context)
    private var titleTypeface: Typeface = Typeface.SERIF
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val clipRect = RectF()
    private val shaderMatrix = Matrix()
    private var glow: Shader? = null

    /**
     * The orb's body gradient is theme-dependent, not size-dependent, so it is built on first
     * draw and rebuilt only when [setTheme] swaps the palette. It is positioned by scaling the
     * unit-radius canonical gradient to the preview radius and translating it to the orb centre.
     */
    private var orbShader: RadialGradient? = null

    fun setTheme(theme: JudeTheme) {
        candidate = theme
        val themed = ContextThemeWrapper(context, theme.styleRes)
        palette = JudePalette(themed)
        titleTypeface = JudeType(themed).display
        glow = null
        orbShader = null
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val radius = w * 0.9f
        glow = RadialGradient(
            w * 0.86f,
            0f,
            radius,
            intArrayOf(withAlpha(palette.bgGlow, 190), withAlpha(palette.bgGlow, 0)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val corner = context.dp(13f)
        clipRect.set(0f, 0f, w, h)
        path.reset()
        path.addRoundRect(clipRect, corner, corner, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)

        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = palette.bg
        canvas.drawRect(0f, 0f, w, h, paint)

        glow?.let {
            paint.shader = it
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        paint.shader = null

        // Texture hint.
        paint.color = withAlpha(palette.textMuted, 22)
        when (candidate) {
            JudeTheme.SUBMARINE, JudeTheme.PENNY_LANE -> {
                var y = context.dp(16f)
                while (y < h) {
                    var x = context.dp(18f)
                    while (x < w) {
                        canvas.drawCircle(x, y, context.dp(0.9f), paint)
                        x += context.dp(24f)
                    }
                    y += context.dp(24f)
                }
            }
            JudeTheme.SEVEN_INCH -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = context.dp(1f)
                var r = context.dp(22f)
                while (r < w) {
                    canvas.drawCircle(w * 0.85f, 0f, r, paint)
                    r += context.dp(20f)
                }
                paint.style = Paint.Style.FILL
            }
            JudeTheme.PAPER, JudeTheme.LET_IT_BE -> {
                paint.strokeWidth = context.dp(1f)
                var y = context.dp(22f)
                while (y < h) {
                    canvas.drawLine(0f, y, w, y, paint)
                    y += context.dp(24f)
                }
            }
        }

        // Wordmark.
        paint.reset()
        paint.isAntiAlias = true
        paint.color = palette.textPrimary
        paint.typeface = titleTypeface
        paint.textSize = context.dp(13f)
        canvas.drawText("Jude", context.dp(13f), context.dp(21f), paint)

        // Assistant and user scraps.
        rect.set(context.dp(13f), context.dp(31f), min(w - context.dp(70f), context.dp(132f)), context.dp(55f))
        drawBubble(canvas, rect, assistant = true)
        val userWidth = min(context.dp(86f), w * 0.4f)
        rect.set(w - context.dp(13f) - userWidth, context.dp(61f), w - context.dp(13f), context.dp(83f))
        drawBubble(canvas, rect, assistant = false)

        drawOrb(canvas, w - context.dp(31f), context.dp(43f), context.dp(18f))

        canvas.restore()

        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(1f)
        paint.color = withAlpha(palette.stroke, 140)
        canvas.drawPath(path, paint)
    }

    private fun drawBubble(canvas: Canvas, r: RectF, assistant: Boolean) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = if (assistant) palette.accentSoft else palette.userA
        val radius = context.dp(6f)
        canvas.drawRoundRect(r, radius, radius, paint)
        if (candidate == JudeTheme.LET_IT_BE && assistant) {
            paint.color = palette.accentAlt
            canvas.drawRect(r.left, r.top, r.left + context.dp(1f), r.bottom, paint)
        }
        if (candidate == JudeTheme.SUBMARINE || candidate == JudeTheme.PENNY_LANE) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (candidate == JudeTheme.SUBMARINE) context.dp(1.6f) else context.dp(1f)
            paint.color = palette.stroke
            canvas.drawRoundRect(r, radius, radius, paint)
        }

        // Two tiny lines so the preview reads as speech rather than an empty block.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(1.1f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = if (assistant) {
            withAlpha(palette.textPrimary, 120)
        } else {
            withAlpha(palette.userText, 150)
        }
        val inset = context.dp(6f)
        canvas.drawLine(r.left + inset, r.top + context.dp(7f), r.right - context.dp(18f), r.top + context.dp(7f), paint)
        canvas.drawLine(r.left + inset, r.top + context.dp(13f), r.right - context.dp(34f), r.top + context.dp(13f), paint)
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = Paint.Style.FILL
    }

    /**
     * Built once per theme and positioned per draw. The palette only changes through [setTheme],
     * so this is the one gradient that is rebuilt instead of moved; the other preview gradients
     * (the backdrop glow) are built in [onSizeChanged].
     */
    private fun orbGradient(): RadialGradient {
        var shader = orbShader
        if (shader == null) {
            // Unit-radius canonical form of the old per-draw gradient at
            // (cx - r * 0.25, cy - r * 0.3, r).
            shader = RadialGradient(
                -0.25f,
                -0.3f,
                1f,
                intArrayOf(palette.orbCoreA, palette.orbCoreB),
                null,
                Shader.TileMode.CLAMP,
            )
            orbShader = shader
        }
        return shader
    }

    private fun drawOrb(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        when (candidate) {
            JudeTheme.SEVEN_INCH -> {
                paint.color = Color.rgb(20, 16, 12)
                canvas.drawCircle(cx, cy, r, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = context.dp(0.7f)
                paint.color = withAlpha(palette.accent, 160)
                var rr = r * 0.35f
                while (rr < r) {
                    canvas.drawCircle(cx, cy, rr, paint)
                    rr += context.dp(3f)
                }
                paint.style = Paint.Style.FILL
                paint.color = palette.accent
                canvas.drawCircle(cx, cy, r * 0.32f, paint)
                paint.color = palette.userA
                canvas.drawCircle(cx, cy, r * 0.22f, paint)
            }
            JudeTheme.SUBMARINE -> {
                paint.color = palette.orbRim
                canvas.drawCircle(cx, cy, r, paint)
                paint.color = palette.orbCoreA
                canvas.drawCircle(cx, cy, r * 0.7f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = context.dp(1f)
                paint.color = palette.stroke
                canvas.drawCircle(cx, cy, r * 0.7f, paint)
            }
            JudeTheme.PENNY_LANE -> {
                paint.color = palette.orbCoreA
                canvas.drawCircle(cx, cy, r * 0.82f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = context.dp(1f)
                paint.color = palette.stroke
                canvas.drawCircle(cx, cy, r * 0.82f, paint)
                var i = 0
                while (i < 8) {
                    val angle = Math.toRadians(i * 45.0)
                    val x1 = cx + (r * 0.92f * Math.cos(angle)).toFloat()
                    val y1 = cy + (r * 0.92f * Math.sin(angle)).toFloat()
                    val x2 = cx + (r * 1.05f * Math.cos(angle)).toFloat()
                    val y2 = cy + (r * 1.05f * Math.sin(angle)).toFloat()
                    canvas.drawLine(x1, y1, x2, y2, paint)
                    i++
                }
            }
            else -> {
                val shader = orbGradient()
                shaderMatrix.setScale(r, r)
                shaderMatrix.postTranslate(cx, cy)
                shader.setLocalMatrix(shaderMatrix)
                paint.shader = shader
                canvas.drawCircle(cx, cy, r, paint)
                paint.shader = null
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = context.dp(1f)
                paint.color = withAlpha(palette.orbRim, 190)
                canvas.drawCircle(cx, cy, r, paint)
            }
        }
        paint.style = Paint.Style.FILL
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
}
