package dev.jude.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The assistant orb. Each theme gives it a different body — paper sun, submarine porthole,
 * candle, cut-paper sun, or vinyl record — while the breathing, listening rings, thinking arc,
 * and speaking pulse stay the same.
 */
class MicOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class Mode { IDLE, CONNECTING, LISTENING, PAUSED, THINKING, SPEAKING }

    private val theme = ThemeStore.current(context)
    private val palette = JudePalette(context)
    private val accentA = palette.orbCoreA
    private val accentB = palette.orbCoreB
    private val rim = palette.orbRim
    private val ink = palette.orbInk

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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

    var mode: Mode = Mode.IDLE
        set(value) {
            field = value
            invalidate()
        }

    private var level = 0f
    private var pressed = false
    private var animating = false

    private val frameAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    init {
        isClickable = true
        isFocusable = true
    }

    fun setLevel(value: Float) {
        level = (level * 0.55f + value.coerceIn(0f, 1f) * 0.45f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animating = true
        frameAnimator.start()
    }

    override fun onDetachedFromWindow() {
        animating = false
        frameAnimator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (!animating) return
        val t = (SystemClock.uptimeMillis() % 600_000L) / 1000f
        val cx = width / 2f
        val cy = height / 2f
        val base = min(width, height) * 0.5f
        val coreR = when (theme) {
            JudeTheme.SEVEN_INCH -> base * 0.90f
            JudeTheme.SUBMARINE -> base * 0.85f
            JudeTheme.PENNY_LANE -> base * 0.70f
            JudeTheme.PAPER -> base * 0.66f
            JudeTheme.LET_IT_BE -> base * 0.62f
        }

        val glow = when (mode) {
            Mode.IDLE -> 0.10f + 0.03f * sin(t * 0.8f)
            Mode.CONNECTING -> 0.16f + 0.07f * sin(t * 2.4f)
            Mode.LISTENING -> 0.16f + 0.30f * level
            Mode.PAUSED -> 0.09f
            Mode.THINKING -> 0.19f + 0.04f * sin(t * 1.2f)
            Mode.SPEAKING -> 0.16f + 0.09f * sin(t * 3.2f)
        }
        val glowRadius = min(width, height) * 0.5f
        glowPaint.shader = RadialGradient(
            cx, cy, glowRadius,
            intArrayOf(withAlpha(accentA, (glow * 255).toInt()), withAlpha(accentA, 0)),
            floatArrayOf(0.15f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        if (mode == Mode.LISTENING) {
            ringPaint.strokeWidth = dp(1.2f)
            for (i in 0 until 3) {
                val p = (t * 0.55f + i / 3f) % 1f
                ringPaint.color = withAlpha(rim, ((1f - p) * 90 * (0.4f + level)).toInt())
                canvas.drawCircle(cx, cy, coreR * (1.04f + p * 0.34f), ringPaint)
            }
        }

        if (mode == Mode.THINKING) {
            arcPaint.strokeWidth = dp(2.2f)
            arcPaint.shader = SweepGradient(
                cx, cy,
                intArrayOf(
                    withAlpha(rim, 0),
                    withAlpha(rim, 220),
                    withAlpha(accentA, 220),
                    withAlpha(rim, 0),
                ),
                floatArrayOf(0f, 0.55f, 0.8f, 1f),
            )
            val start = (t * 220f) % 360f
            val inset = coreR + dp(8f)
            canvas.drawArc(cx - inset, cy - inset, cx + inset, cy + inset, start, 120f, false, arcPaint)
        }

        val scale = 1f + when (mode) {
            Mode.IDLE -> 0.015f * sin(t * 0.9f)
            Mode.CONNECTING -> 0.03f * sin(t * 2.4f)
            Mode.LISTENING -> 0.06f * level
            Mode.PAUSED -> 0f
            Mode.THINKING -> 0f
            Mode.SPEAKING -> 0.02f * sin(t * 3.2f)
        } - if (pressed) 0.02f else 0f

        when (theme) {
            JudeTheme.SEVEN_INCH -> drawRecord(canvas, cx, cy, coreR * scale)
            JudeTheme.SUBMARINE -> drawPorthole(canvas, cx, cy, coreR * scale)
            JudeTheme.LET_IT_BE -> drawCandle(canvas, cx, cy, coreR * scale, t)
            JudeTheme.PENNY_LANE -> drawPaperSun(canvas, cx, cy, coreR * scale, t)
            JudeTheme.PAPER -> drawPaperSun(canvas, cx, cy, coreR * scale, t)
        }

        postInvalidateOnAnimation()
    }

    private fun drawPaperSun(canvas: Canvas, cx: Float, cy: Float, r: Float, t: Float) {
        detailPaint.strokeWidth = dp(1.2f)
        detailPaint.color = withAlpha(rim, 150)
        detailPaint.pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(3.5f)), 0f)
        canvas.drawCircle(cx, cy, r + dp(5f), detailPaint)
        detailPaint.pathEffect = null

        if (theme == JudeTheme.PENNY_LANE) {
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

        corePaint.shader = RadialGradient(
            cx - r * 0.28f,
            cy - r * 0.34f,
            r * 1.08f,
            intArrayOf(accentA, accentB),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, corePaint)
        corePaint.shader = null

        highlightPaint.shader = RadialGradient(
            cx - r * 0.3f, cy - r * 0.45f, r * 0.95f,
            withAlpha(Color.WHITE, 48), withAlpha(Color.WHITE, 0),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, highlightPaint)
        highlightPaint.shader = null

        ringPaint.strokeWidth = dp(1f)
        ringPaint.color = withAlpha(rim, 90)
        canvas.drawCircle(cx, cy, r + dp(1.5f), ringPaint)

        drawMic(canvas, cx, cy, r * 0.60f)
    }

    private fun drawPorthole(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        corePaint.shader = RadialGradient(
            cx - r * 0.2f,
            cy - r * 0.25f,
            r,
            intArrayOf(rim, Color.rgb(214, 158, 46)),
            null,
            Shader.TileMode.CLAMP,
        )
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
        corePaint.shader = RadialGradient(
            cx - glass * 0.28f,
            cy - glass * 0.32f,
            glass * 1.1f,
            intArrayOf(accentA, accentB),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, glass, corePaint)
        corePaint.shader = null

        detailPaint.strokeWidth = dp(2f)
        detailPaint.color = palette.stroke
        canvas.drawCircle(cx, cy, glass, detailPaint)

        highlightPaint.shader = RadialGradient(
            cx - glass * 0.3f, cy - glass * 0.4f, glass,
            withAlpha(Color.WHITE, 70), withAlpha(Color.WHITE, 0),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, glass, highlightPaint)
        highlightPaint.shader = null

        drawMic(canvas, cx, cy, glass * 0.62f)
    }

    private fun drawCandle(canvas: Canvas, cx: Float, cy: Float, r: Float, t: Float) {
        corePaint.shader = RadialGradient(
            cx - r * 0.25f,
            cy - r * 0.3f,
            r * 1.1f,
            intArrayOf(accentA, accentB),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, corePaint)
        corePaint.shader = null

        ringPaint.strokeWidth = dp(1f)
        ringPaint.color = withAlpha(rim, 80)
        canvas.drawCircle(cx, cy, r + dp(6f), ringPaint)
        ringPaint.color = withAlpha(rim, 36)
        canvas.drawCircle(cx, cy, r + dp(13f), ringPaint)

        highlightPaint.shader = RadialGradient(
            cx - r * 0.2f, cy - r * 0.3f, r,
            withAlpha(Color.WHITE, 120), withAlpha(Color.WHITE, 0),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, highlightPaint)
        highlightPaint.shader = null

        drawMic(canvas, cx, cy, r * 0.54f)
    }

    private fun drawRecord(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        corePaint.shader = RadialGradient(
            cx - r * 0.25f,
            cy - r * 0.3f,
            r,
            intArrayOf(Color.rgb(28, 23, 18), Color.rgb(12, 9, 7)),
            null,
            Shader.TileMode.CLAMP,
        )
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

        highlightPaint.shader = RadialGradient(
            cx - label * 0.3f, cy - label * 0.35f, label,
            withAlpha(Color.WHITE, 70), withAlpha(Color.WHITE, 0),
            Shader.TileMode.CLAMP,
        )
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
        val arc = Path()
        arc.moveTo(cx - s * 0.34f, cy - s * 0.14f)
        arc.cubicTo(
            cx - s * 0.34f, cy + s * 0.40f,
            cx + s * 0.34f, cy + s * 0.40f,
            cx + s * 0.34f, cy - s * 0.14f,
        )
        canvas.drawPath(arc, micPaint)
        canvas.drawLine(cx, cy + s * 0.27f, cx, cy + s * 0.52f, micPaint)
    }

    private var downX = 0f
    private var downY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pressed = true
                animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                pressed = false
                animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                invalidate()
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (dx <= touchSlop && dy <= touchSlop) performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false
                animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
