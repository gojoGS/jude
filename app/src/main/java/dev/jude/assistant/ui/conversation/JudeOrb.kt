package dev.jude.assistant.ui.conversation

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.ContextThemeWrapper
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.theme.CandleOrb
import dev.jude.assistant.theme.JudePalette
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.OrbBody
import dev.jude.assistant.theme.OrbPainter
import dev.jude.assistant.theme.PaperSunOrb
import dev.jude.assistant.theme.PennySunOrb
import dev.jude.assistant.theme.PortholeOrb
import dev.jude.assistant.theme.RecordOrb
import dev.jude.assistant.theme.SkinSpec
import dev.jude.assistant.ui.theme.JudeTheme as JudeThemeWrapper
import dev.jude.assistant.ui.theme.LocalJudeTheme
import kotlin.math.min
import kotlin.math.sin

/**
 * The assistant orb as Compose content.
 *
 * The five silhouettes are still painted by [OrbPainter]'s bodies; this composable owns only the
 * motion that used to live in `MicOrbView`: the state-dependent glow, the listening rings, the
 * thinking arc, breathing, the level response, and the press scale.
 */
@Composable
fun JudeOrb(
    state: AssistantState,
    level: Float,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalJudeTheme.current
    val context = LocalContext.current
    val renderer = remember(theme.theme) { OrbRenderer(context, theme.theme) }
    val inspecting = LocalInspectionMode.current
    val windowSize = LocalWindowInfo.current.containerSize

    val time = remember { mutableFloatStateOf(0f) }
    var visible by remember { mutableStateOf(false) }

    val amplitude by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 90),
        label = "orbLevel",
    )
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(durationMillis = if (pressed) 90 else 120),
        label = "orbPress",
    )

    // Infinite animations are disabled by the inspection/test policy, which also keeps previews
    // and Robolectric tests from spinning the frame clock. The loop is keyed on visibility so a
    // composed-but-hidden orb does not breathe in the background.
    LaunchedEffect(visible, inspecting) {
        if (inspecting || !visible) return@LaunchedEffect
        val resumedAt = time.floatValue
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) {
            withInfiniteAnimationFrameNanos { frame ->
                time.floatValue =
                    (resumedAt + (frame - start) / NANOS_PER_SECOND) % SECONDS_PER_CYCLE
            }
        }
    }

    val talkLabel = stringResource(R.string.conversation_orb_talk)
    val stateLabel = stringResource(orbStateDescription(state))
    Box(
        modifier = modifier
            .sizeIn(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
            .onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                visible = bounds.width > 0f &&
                    bounds.height > 0f &&
                    bounds.overlaps(Rect(Offset.Zero, Size(windowSize.width.toFloat(), windowSize.height.toFloat())))
            }
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = talkLabel
                stateDescription = stateLabel
                role = Role.Button
                if (!enabled) disabled()
            }
            .drawBehind {
                drawIntoCanvas { canvas ->
                    renderer.draw(
                        canvas = canvas.nativeCanvas,
                        width = size.width,
                        height = size.height,
                        state = state,
                        level = amplitude,
                        time = time.floatValue,
                        pressed = pressed,
                    )
                }
            },
    )
}

private const val NANOS_PER_SECOND = 1_000_000_000f
private const val SECONDS_PER_CYCLE = 600f
private val MIN_TOUCH_TARGET = 48.dp

/** Maps the conversation lifecycle onto the orb's three spoken states. */
private fun orbStateDescription(state: AssistantState): Int = when (state) {
    AssistantState.IDLE, AssistantState.ERROR, AssistantState.PAUSED -> R.string.orb_state_idle
    AssistantState.ARMED, AssistantState.LISTENING -> R.string.orb_state_listening
    AssistantState.CONNECTING, AssistantState.SENDING, AssistantState.THINKING, AssistantState.SPEAKING ->
        R.string.orb_state_busy
}

/**
 * Holds the paints and gradient shaders for one theme. The bodies themselves are the existing
 * [OrbBody] objects, selected through [SkinSpec] exactly as `JudeSkin` selects them; [JudeSkin]
 * cannot be used directly because it takes its body and radius from the persisted `ThemeStore`,
 * which would disagree with the Compose theme in a preview or a theme-switching test.
 */
private class OrbRenderer(context: Context, theme: JudeTheme) {

    private val density = context.resources.displayMetrics.density
    private val spec = SkinSpec.of(theme)
    private val palette = JudePalette(ContextThemeWrapper(context, theme.styleRes))
    private val painter = OrbPainter(palette, density)
    private val body: OrbBody = when (spec.orbBody) {
        SkinSpec.OrbBody.PAPER_SUN -> PaperSunOrb
        SkinSpec.OrbBody.PENNY_SUN -> PennySunOrb
        SkinSpec.OrbBody.PORTHOLE -> PortholeOrb
        SkinSpec.OrbBody.CANDLE -> CandleOrb
        SkinSpec.OrbBody.RECORD -> RecordOrb
    }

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

    // Both shaders live in unit-radius coordinates; only the local matrix changes per frame.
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

    init {
        glowPaint.shader = glowShader
        arcPaint.shader = arcShader
    }

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        state: AssistantState,
        level: Float,
        time: Float,
        pressed: Boolean,
    ) {
        val cx = width / 2f
        val cy = height / 2f
        val base = min(width, height) * 0.5f
        val coreR = base * spec.orbCoreScale

        val glow = when (state) {
            AssistantState.IDLE, AssistantState.ERROR -> 0.10f + 0.03f * sin(time * 0.8f)
            AssistantState.CONNECTING -> 0.16f + 0.07f * sin(time * 2.4f)
            AssistantState.ARMED, AssistantState.LISTENING -> 0.16f + 0.30f * level
            AssistantState.PAUSED -> 0.09f
            AssistantState.SENDING, AssistantState.THINKING -> 0.19f + 0.04f * sin(time * 1.2f)
            AssistantState.SPEAKING -> 0.16f + 0.09f * sin(time * 3.2f)
        }
        val glowRadius = min(width, height) * 0.5f
        shaderMatrix.setScale(glowRadius, glowRadius)
        shaderMatrix.postTranslate(cx, cy)
        glowShader.setLocalMatrix(shaderMatrix)
        glowPaint.alpha = (glow * 255f).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        if (state == AssistantState.ARMED || state == AssistantState.LISTENING) {
            ringPaint.strokeWidth = dp(1.2f)
            for (index in 0 until 3) {
                val progress = (time * 0.55f + index / 3f) % 1f
                ringPaint.color = withAlpha(rim, ((1f - progress) * 90f * (0.4f + level)).toInt())
                canvas.drawCircle(cx, cy, coreR * (1.04f + progress * 0.34f), ringPaint)
            }
        }

        if (state == AssistantState.SENDING || state == AssistantState.THINKING) {
            arcPaint.strokeWidth = dp(2.2f)
            shaderMatrix.setTranslate(cx, cy)
            arcShader.setLocalMatrix(shaderMatrix)
            val start = (time * 220f) % 360f
            val inset = coreR + dp(8f)
            canvas.drawArc(cx - inset, cy - inset, cx + inset, cy + inset, start, 120f, false, arcPaint)
        }

        val scale = 1f + when (state) {
            AssistantState.IDLE, AssistantState.ERROR -> 0.015f * sin(time * 0.9f)
            AssistantState.CONNECTING -> 0.03f * sin(time * 2.4f)
            AssistantState.ARMED, AssistantState.LISTENING -> 0.06f * level
            AssistantState.PAUSED -> 0f
            AssistantState.SENDING, AssistantState.THINKING -> 0f
            AssistantState.SPEAKING -> 0.02f * sin(time * 3.2f)
        } - if (pressed) 0.02f else 0f

        body.draw(painter, canvas, cx, cy, coreR * scale, time)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Float): Float = value * density
}

@Preview(showBackground = true)
@Composable
internal fun JudeOrbPreview() = JudeThemeWrapper(JudeTheme.SEVEN_INCH) {
    JudeOrb(
        state = AssistantState.IDLE,
        level = 0f,
        enabled = true,
        onClick = {},
        modifier = Modifier.sizeIn(minWidth = 160.dp, minHeight = 160.dp),
    )
}
