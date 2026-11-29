package dev.jude.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.animation.LinearInterpolator
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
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
    private val skin = JudeSkin(context)
    private val palette = skin.palette
    private val accentA = palette.orbCoreA
    private val rim = palette.orbRim

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    /**
     * The glow and the thinking arc are built once in centre-relative coordinates: the glow is a
     * unit-radius gradient that [shaderMatrix] scales to the view and the arc is a sweep gradient
     * that only needs a translation. The glow's own alpha no longer changes with the pulse, so the
     * shader keeps full strength and [Paint.alpha] carries the per-frame amplitude; Skia multiplies
     * paint alpha into the shader's premultiplied output, which is the same product the old
     * constructor put into the colour ramp.
     */
    private val glowShader = RadialGradient(
        0f,
        0f,
        1f,
        intArrayOf(withAlpha(accentA, 255), withAlpha(accentA, 0)),
        floatArrayOf(0.15f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val arcShader = SweepGradient(
        0f,
        0f,
        intArrayOf(
            withAlpha(rim, 0),
            withAlpha(rim, 220),
            withAlpha(accentA, 220),
            withAlpha(rim, 0),
        ),
        floatArrayOf(0f, 0.55f, 0.8f, 1f),
    )
    private val shaderMatrix = Matrix()

    var state: AssistantState = AssistantState.IDLE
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
        glowPaint.shader = glowShader
        arcPaint.shader = arcShader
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
        val coreR = skin.orbRadius(base)

        val glow = when (state) {
            AssistantState.IDLE, AssistantState.ERROR -> 0.10f + 0.03f * sin(t * 0.8f)
            AssistantState.CONNECTING -> 0.16f + 0.07f * sin(t * 2.4f)
            AssistantState.ARMED, AssistantState.LISTENING -> 0.16f + 0.30f * level
            AssistantState.PAUSED -> 0.09f
            AssistantState.SENDING, AssistantState.THINKING -> 0.19f + 0.04f * sin(t * 1.2f)
            AssistantState.SPEAKING -> 0.16f + 0.09f * sin(t * 3.2f)
        }
        val glowRadius = min(width, height) * 0.5f
        shaderMatrix.setScale(glowRadius, glowRadius)
        shaderMatrix.postTranslate(cx, cy)
        glowShader.setLocalMatrix(shaderMatrix)
        glowPaint.alpha = (glow * 255).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        if (state == AssistantState.ARMED || state == AssistantState.LISTENING) {
            ringPaint.strokeWidth = context.dp(1.2f)
            for (i in 0 until 3) {
                val p = (t * 0.55f + i / 3f) % 1f
                ringPaint.color = withAlpha(rim, ((1f - p) * 90 * (0.4f + level)).toInt())
                canvas.drawCircle(cx, cy, coreR * (1.04f + p * 0.34f), ringPaint)
            }
        }

        if (state == AssistantState.SENDING || state == AssistantState.THINKING) {
            arcPaint.strokeWidth = context.dp(2.2f)
            shaderMatrix.setTranslate(cx, cy)
            arcShader.setLocalMatrix(shaderMatrix)
            val start = (t * 220f) % 360f
            val inset = coreR + context.dp(8f)
            canvas.drawArc(cx - inset, cy - inset, cx + inset, cy + inset, start, 120f, false, arcPaint)
        }

        val scale = 1f + when (state) {
            AssistantState.IDLE, AssistantState.ERROR -> 0.015f * sin(t * 0.9f)
            AssistantState.CONNECTING -> 0.03f * sin(t * 2.4f)
            AssistantState.ARMED, AssistantState.LISTENING -> 0.06f * level
            AssistantState.PAUSED -> 0f
            AssistantState.SENDING, AssistantState.THINKING -> 0f
            AssistantState.SPEAKING -> 0.02f * sin(t * 3.2f)
        } - if (pressed) 0.02f else 0f

        skin.drawOrb(canvas, cx, cy, coreR * scale, t)

        postInvalidateOnAnimation()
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
}
