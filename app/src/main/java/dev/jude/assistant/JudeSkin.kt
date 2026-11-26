package dev.jude.assistant

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.WindowCompat
import kotlin.math.max

/**
 * Turns a [JudeTheme] into Android drawables and applies the small set of shapes that color
 * attributes cannot express: hard shadows, dashed scraps, hairline speech rules, and the
 * hand-built orb.
 */
class JudeSkin(val context: Context) {

    val theme: JudeTheme = ThemeStore.current(context)
    val palette = JudePalette(context)

    /** Loaded on first text use; orb-only consumers such as the backdrop and mic never pay for it. */
    val type: JudeType by lazy { JudeType(context) }

    private val spec = SkinSpec.of(theme)

    /** Empty-state greeting size in sp; themes differ only by how loud the greeting is. */
    val greetingSize: Float = spec.greetingSizeSp

    /** Status line color; submarine puts cream type on the accent pill. */
    val statusTextColor: Int =
        if (spec.statusTextUsesUserColor) palette.userText else palette.textSecondary

    private val density = context.resources.displayMetrics.density
    private fun px(value: Float): Float = value * density

    private val orbBody: OrbBody = when (spec.orbBody) {
        SkinSpec.OrbBody.PAPER_SUN -> PaperSunOrb
        SkinSpec.OrbBody.PENNY_SUN -> PennySunOrb
        SkinSpec.OrbBody.PORTHOLE -> PortholeOrb
        SkinSpec.OrbBody.CANDLE -> CandleOrb
        SkinSpec.OrbBody.RECORD -> RecordOrb
    }
    private val orbPainter = OrbPainter(palette, density)

    /** Body radius before the view applies its breathing and press scale. */
    fun orbRadius(base: Float): Float = base * spec.orbCoreScale

    /** Draws the theme's orb body; the view owns only motion, glow, and rings. */
    fun drawOrb(canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) {
        orbBody.draw(orbPainter, canvas, cx, cy, radius, t)
    }

    private fun radii(tl: Float, tr: Float, br: Float, bl: Float): FloatArray {
        val a = px(tl)
        val b = px(tr)
        val c = px(br)
        val d = px(bl)
        return floatArrayOf(a, a, b, b, c, c, d, d)
    }

    private fun inkShadow(alpha: Int): Int =
        Color.argb(alpha, Color.red(palette.stroke), Color.green(palette.stroke), Color.blue(palette.stroke))

    private fun subtleShadow(alpha: Int): Int =
        Color.argb(alpha, Color.red(palette.textPrimary), Color.green(palette.textPrimary), Color.blue(palette.textPrimary))

    fun backdrop(): Drawable = JudeBackdropDrawable(context, theme, palette)

    fun bubbleAssistant(): Drawable = when (theme) {
        JudeTheme.PAPER -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(20f, 20f, 20f, 6f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
            shadowColor = subtleShadow(20),
            shadowDy = px(1.5f),
        )
        JudeTheme.SUBMARINE -> JudeSurfaceDrawable(
            fill = palette.surfaceHigh,
            radii = radii(16f, 16f, 16f, 5f),
            strokeColor = palette.stroke,
            strokeWidth = px(2f),
            shadowColor = inkShadow(160),
            shadowDx = px(3f),
            shadowDy = px(3f),
        )
        JudeTheme.LET_IT_BE -> JudeSurfaceDrawable(
            fill = Color.TRANSPARENT,
            radii = radii(0f, 0f, 0f, 0f),
            leftRuleColor = palette.accentAlt,
            leftRuleWidth = px(1f),
        )
        JudeTheme.PENNY_LANE -> JudeSurfaceDrawable(
            fill = palette.accentSoft,
            radii = radii(16f, 10f, 15f, 8f),
            strokeColor = palette.stroke,
            strokeWidth = px(1.5f),
            dashed = true,
        )
        JudeTheme.SEVEN_INCH -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(4f, 14f, 14f, 14f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
    }

    fun bubbleUser(): Drawable = when (theme) {
        JudeTheme.PAPER -> JudeSurfaceDrawable(
            fill = palette.userA,
            fillEnd = palette.userB,
            radii = radii(20f, 20f, 6f, 20f),
        )
        JudeTheme.SUBMARINE -> JudeSurfaceDrawable(
            fill = palette.userA,
            radii = radii(16f, 16f, 5f, 16f),
            strokeColor = palette.stroke,
            strokeWidth = px(2f),
            shadowColor = inkShadow(150),
            shadowDx = px(3f),
            shadowDy = px(3f),
        )
        JudeTheme.LET_IT_BE -> JudeSurfaceDrawable(
            fill = palette.userA,
            radii = radii(17f, 17f, 5f, 17f),
        )
        JudeTheme.PENNY_LANE -> JudeSurfaceDrawable(
            fill = palette.userA,
            fillEnd = palette.userB,
            radii = radii(14f, 16f, 8f, 15f),
            strokeColor = palette.stroke,
            strokeWidth = px(1.5f),
        )
        JudeTheme.SEVEN_INCH -> JudeSurfaceDrawable(
            fill = palette.userA,
            fillEnd = palette.userB,
            radii = radii(14f, 14f, 4f, 14f),
            strokeColor = Color.argb(90, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent)),
            strokeWidth = px(1f),
        )
    }

    fun card(selected: Boolean = false): Drawable = when (theme) {
        JudeTheme.SUBMARINE -> JudeSurfaceDrawable(
            fill = if (selected) palette.accentSoft else palette.surface,
            radii = radii(15f, 15f, 15f, 15f),
            strokeColor = palette.stroke,
            strokeWidth = px(2f),
            shadowColor = inkShadow(130),
            shadowDx = px(3f),
            shadowDy = px(3f),
        )
        JudeTheme.PAPER -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(18f, 18f, 18f, 12f),
            strokeColor = if (selected) palette.accent else palette.stroke,
            strokeWidth = px(if (selected) 1.5f else 1f),
            shadowColor = subtleShadow(18),
            shadowDy = px(2f),
        )
        JudeTheme.LET_IT_BE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(4f, 4f, 4f, 4f),
            strokeColor = if (selected) palette.accent else palette.stroke,
            strokeWidth = px(if (selected) 1.5f else 1f),
        )
        JudeTheme.PENNY_LANE -> JudeSurfaceDrawable(
            fill = if (selected) palette.accentSoft else palette.surface,
            radii = radii(15f, 9f, 14f, 10f),
            strokeColor = palette.stroke,
            strokeWidth = px(1.5f),
            dashed = !selected,
        )
        JudeTheme.SEVEN_INCH -> JudeSurfaceDrawable(
            fill = if (selected) palette.accentSoft else palette.surface,
            radii = radii(4f, 4f, 4f, 4f),
            strokeColor = if (selected) palette.accent else palette.stroke,
            strokeWidth = px(1f),
        )
    }

    fun iconButton(): Drawable = when (theme) {
        JudeTheme.PAPER -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(50f, 50f, 50f, 50f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
        JudeTheme.SUBMARINE -> JudeSurfaceDrawable(
            fill = palette.accentSoft,
            radii = radii(50f, 50f, 50f, 50f),
            strokeColor = palette.stroke,
            strokeWidth = px(2f),
            shadowColor = inkShadow(150),
            shadowDx = px(2f),
            shadowDy = px(2f),
        )
        JudeTheme.LET_IT_BE -> JudeSurfaceDrawable(
            fill = Color.TRANSPARENT,
            radii = radii(50f, 50f, 50f, 50f),
        )
        JudeTheme.PENNY_LANE -> JudeSurfaceDrawable(
            fill = palette.accentSoft,
            radii = radii(13f, 9f, 14f, 10f),
            strokeColor = palette.stroke,
            strokeWidth = px(1.5f),
        )
        JudeTheme.SEVEN_INCH -> JudeSurfaceDrawable(
            fill = Color.TRANSPARENT,
            radii = radii(50f, 50f, 50f, 50f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
    }

    fun sendButton(): Drawable = when (theme) {
        JudeTheme.SUBMARINE -> JudeSurfaceDrawable(
            fill = palette.accent,
            radii = radii(50f, 50f, 50f, 50f),
            strokeColor = palette.stroke,
            strokeWidth = px(2f),
            shadowColor = inkShadow(150),
            shadowDx = px(2f),
            shadowDy = px(2f),
        )
        JudeTheme.PENNY_LANE -> JudeSurfaceDrawable(
            fill = palette.accent,
            radii = radii(50f, 50f, 50f, 50f),
            strokeColor = palette.stroke,
            strokeWidth = px(1.5f),
        )
        JudeTheme.LET_IT_BE -> JudeSurfaceDrawable(
            fill = palette.accent,
            radii = radii(50f, 50f, 50f, 50f),
        )
        JudeTheme.PAPER -> JudeSurfaceDrawable(
            fill = palette.accent,
            fillEnd = palette.accentAlt,
            radii = radii(50f, 50f, 50f, 50f),
            shadowColor = subtleShadow(30),
            shadowDy = px(2f),
        )
        JudeTheme.SEVEN_INCH -> JudeSurfaceDrawable(
            fill = palette.accent,
            radii = radii(50f, 50f, 50f, 50f),
        )
    }

    fun input(): Drawable = when (theme) {
        JudeTheme.PAPER -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(22f, 22f, 22f, 22f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
        JudeTheme.SUBMARINE -> JudeSurfaceDrawable(
            fill = palette.surfaceHigh,
            radii = radii(20f, 20f, 20f, 20f),
            strokeColor = palette.stroke,
            strokeWidth = px(2f),
        )
        JudeTheme.LET_IT_BE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(3f, 3f, 3f, 3f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
        JudeTheme.PENNY_LANE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(13f, 10f, 14f, 11f),
            strokeColor = palette.stroke,
            strokeWidth = px(1.5f),
            dashed = true,
        )
        JudeTheme.SEVEN_INCH -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(3f, 3f, 3f, 3f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
    }

    fun sheet(): Drawable = when (theme) {
        JudeTheme.PAPER -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(28f, 28f, 0f, 0f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
        JudeTheme.SUBMARINE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(22f, 22f, 0f, 0f),
            strokeColor = palette.stroke,
            strokeWidth = px(2f),
        )
        JudeTheme.LET_IT_BE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(6f, 6f, 0f, 0f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
        JudeTheme.PENNY_LANE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(20f, 16f, 0f, 0f),
            strokeColor = palette.stroke,
            strokeWidth = px(1.5f),
            dashed = true,
        )
        JudeTheme.SEVEN_INCH -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(6f, 6f, 0f, 0f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
    }

    /** Legacy AlertDialogs get the same surface language as the confirmation sheet. */
    fun dialog(): Drawable = when (theme) {
        JudeTheme.PAPER -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(18f, 18f, 18f, 18f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
            shadowColor = subtleShadow(26),
            shadowDy = px(2f),
        )
        JudeTheme.SUBMARINE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(20f, 20f, 20f, 20f),
            strokeColor = palette.stroke,
            strokeWidth = px(2f),
            shadowColor = inkShadow(150),
            shadowDx = px(3f),
            shadowDy = px(3f),
        )
        JudeTheme.LET_IT_BE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(6f, 6f, 6f, 6f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
        JudeTheme.PENNY_LANE -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(18f, 13f, 20f, 14f),
            strokeColor = palette.stroke,
            strokeWidth = px(1.5f),
            dashed = true,
        )
        JudeTheme.SEVEN_INCH -> JudeSurfaceDrawable(
            fill = palette.surface,
            radii = radii(8f, 8f, 8f, 8f),
            strokeColor = palette.stroke,
            strokeWidth = px(1f),
        )
    }

    fun fields(): Drawable = JudeSurfaceDrawable(
        fill = palette.surfaceHigh,
        radii = radii(
            if (theme == JudeTheme.SUBMARINE) 12f else if (theme == JudeTheme.SEVEN_INCH) 3f else 10f,
            if (theme == JudeTheme.SUBMARINE) 12f else if (theme == JudeTheme.SEVEN_INCH) 3f else 10f,
            if (theme == JudeTheme.SUBMARINE) 12f else if (theme == JudeTheme.SEVEN_INCH) 3f else 10f,
            if (theme == JudeTheme.SUBMARINE) 12f else if (theme == JudeTheme.SEVEN_INCH) 3f else 10f,
        ),
        strokeColor = palette.stroke,
        strokeWidth = px(if (theme == JudeTheme.SUBMARINE) 1.5f else 1f),
    )

    fun allowButton(): Drawable = JudeSurfaceDrawable(
        fill = palette.accent,
        radii = radii(50f, 50f, 50f, 50f),
        strokeColor = if (theme == JudeTheme.SUBMARINE) palette.stroke else Color.TRANSPARENT,
        strokeWidth = if (theme == JudeTheme.SUBMARINE) px(2f) else 0f,
    )

    fun cancelButton(): Drawable = JudeSurfaceDrawable(
        fill = palette.surfaceHigh,
        radii = radii(50f, 50f, 50f, 50f),
        strokeColor = palette.stroke,
        strokeWidth = px(if (theme == JudeTheme.SUBMARINE) 2f else 1f),
    )

    fun partial(): Drawable = JudeSurfaceDrawable(
        fill = palette.surface,
        radii = radii(16f, 16f, 16f, 16f),
        strokeColor = palette.stroke,
        strokeWidth = px(if (theme == JudeTheme.SUBMARINE) 1.5f else 1f),
        dashed = theme == JudeTheme.PENNY_LANE,
    )

    fun pill(): Drawable = JudeSurfaceDrawable(
        fill = if (theme == JudeTheme.SUBMARINE) palette.accent else palette.surfaceHigh,
        radii = radii(50f, 50f, 50f, 50f),
        strokeColor = if (theme == JudeTheme.SUBMARINE || theme == JudeTheme.PENNY_LANE) palette.stroke else Color.TRANSPARENT,
        strokeWidth = if (theme == JudeTheme.SUBMARINE) px(2f) else if (theme == JudeTheme.PENNY_LANE) px(1.5f) else 0f,
    )

    fun dot(color: Int): Drawable = JudeSurfaceDrawable(
        fill = color,
        radii = radii(50f, 50f, 50f, 50f),
    )

    fun handle(): Drawable = JudeSurfaceDrawable(
        fill = palette.stroke,
        radii = radii(50f, 50f, 50f, 50f),
    )

    fun chip(expanded: Boolean): Drawable = JudeSurfaceDrawable(
        fill = palette.surfaceHigh,
        radii = radii(18f, 18f, 18f, 18f),
        strokeColor = palette.stroke,
        strokeWidth = px(if (theme == JudeTheme.SUBMARINE) 2f else 1f),
        dashed = theme == JudeTheme.PENNY_LANE,
        shadowColor = if (theme == JudeTheme.SUBMARINE) inkShadow(120) else Color.TRANSPARENT,
        shadowDx = if (theme == JudeTheme.SUBMARINE) px(2f) else 0f,
        shadowDy = if (theme == JudeTheme.SUBMARINE) px(2f) else 0f,
    )

    private fun ripple(content: Drawable): Drawable =
        RippleDrawable(ColorStateList.valueOf(palette.ripple), content, null)

    fun applyScreen(activity: Activity, root: View) {
        root.background = backdrop()

        val window = activity.window
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !theme.isDark
            isAppearanceLightNavigationBars = !theme.isDark
        }

        applyIcons(root)
        applyTextColors(root)
    }

    private val borderlessIcons = setOf(
        R.id.dictate,
        R.id.attachComposer,
        R.id.removeAttachment,
        R.id.searchClear,
    )

    private fun applyIcons(view: View) {
        if (view is ImageButton) {
            when {
                view.id == R.id.send -> {
                    view.background = ripple(sendButton())
                    view.imageTintList = ColorStateList.valueOf(palette.sendIcon)
                }
                view.id in borderlessIcons -> {
                    view.imageTintList = ColorStateList.valueOf(palette.textSecondary)
                }
                else -> {
                    view.background = ripple(iconButton())
                    view.imageTintList = ColorStateList.valueOf(palette.textSecondary)
                }
            }
        }
        if (view is ImageView && view !is ImageButton) {
            view.imageTintList = ColorStateList.valueOf(palette.textMuted)
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) applyIcons(view.getChildAt(index))
        }
    }

    /** Text colors are already theme attributes; this catches programmatic views and hints. */
    private fun applyTextColors(view: View) {
        when (view) {
            is EditText -> {
                view.setTextColor(palette.textPrimary)
                view.setHintTextColor(palette.textMuted)
                view.typeface = type.body
            }
            is TextView -> {
                when (view.tag) {
                    "jude_title" -> view.typeface = type.title
                    "jude_ui" -> view.typeface = type.ui
                    "jude_body" -> view.typeface = type.body
                }
                if (view.id == R.id.useText || view.id == R.id.attachmentOpen) {
                    view.setTextColor(palette.link)
                }
                if (view.id == R.id.hint) view.setTextColor(palette.textMuted)
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) applyTextColors(view.getChildAt(index))
        }
    }

    /** Confirmation bottom sheet lives in its own dialog window, so it gets its own pass. */
    fun applyConfirmation(root: View) {
        root.background = sheet()
        root.findViewById<View>(R.id.confirmHandle)?.background = handle()
        root.findViewById<View>(R.id.confirmFields)?.background = fields()

        root.findViewById<TextView>(R.id.confirmKind)?.apply {
            typeface = type.ui
            setTextColor(palette.textMuted)
        }
        root.findViewById<TextView>(R.id.confirmTitle)?.apply {
            typeface = type.title
            setTextColor(palette.textPrimary)
        }
        root.findViewById<TextView>(R.id.confirmMessage)?.apply {
            typeface = type.body
            setTextColor(palette.textSecondary)
        }
        root.findViewById<TextView>(R.id.confirmNoteText)?.apply {
            typeface = type.body
            setTextColor(palette.textMuted)
        }
        root.findViewById<TextView>(R.id.confirmAllow)?.apply {
            background = ripple(allowButton())
            typeface = type.ui
            setTextColor(palette.sendIcon)
        }
        root.findViewById<TextView>(R.id.confirmCancel)?.apply {
            background = ripple(cancelButton())
            typeface = type.ui
            setTextColor(palette.textPrimary)
        }
    }

    fun styleChip(view: TextView, expanded: Boolean) {
        view.background = chip(expanded)
    }

    /**
     * AppCompat AlertDialogs are built from platform layouts, so their window background stays
     * Material grey unless the surface is replaced after show(). The inset keeps the panel at a
     * dialog-like distance from the screen edges.
     */
    fun applyDialog(dialog: Dialog) {
        val window = dialog.window ?: return
        val inset = px(16f).toInt()
        window.setBackgroundDrawable(InsetDrawable(dialog(), inset, inset, inset, inset))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        (window.decorView as? ViewGroup)?.let { applyDialogType(it) }
    }

    private fun applyDialogType(view: View) {
        if (view is TextView) {
            when (view.id) {
                androidx.appcompat.R.id.alertTitle -> {
                    view.typeface = type.title
                    view.setTextColor(palette.textPrimary)
                }
                android.R.id.button1, android.R.id.button2, android.R.id.button3 ->
                    view.typeface = type.ui
                android.R.id.message, android.R.id.text1, android.R.id.text2 ->
                    view.typeface = type.body
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) applyDialogType(view.getChildAt(index))
        }
    }
}

/**
 * A rounded rectangle with the small physical differences that make the five themes distinct:
 * fills, hairline or inked strokes, dashed paper edges, left rules, and hard offset shadows.
 */
class JudeSurfaceDrawable(
    private val fill: Int,
    private val fillEnd: Int = fill,
    private val radii: FloatArray,
    private val strokeColor: Int = Color.TRANSPARENT,
    private val strokeWidth: Float = 0f,
    private val dashed: Boolean = false,
    private val shadowColor: Int = Color.TRANSPARENT,
    private val shadowDx: Float = 0f,
    private val shadowDy: Float = 0f,
    private val leftRuleColor: Int = Color.TRANSPARENT,
    private val leftRuleWidth: Float = 0f,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val boundsF = RectF()
    private val shapeRadii = FloatArray(8)
    private var shader: Shader? = null
    private var outlinePath: Path? = null
    private var gutter = 0f

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        // A stroke centred on the drawable edge loses its outer half to clipping, which flattens
        // the tangents of every rounded corner. Offset shadows need the same room.
        gutter = max(strokeWidth / 2f, max(shadowDx, shadowDy))
        boundsF.set(
            bounds.left + gutter,
            bounds.top + gutter,
            bounds.right - gutter,
            bounds.bottom - gutter,
        )
        if (boundsF.width() <= 0f || boundsF.height() <= 0f) {
            gutter = 0f
            boundsF.set(bounds)
        }
        for (index in radii.indices) {
            shapeRadii[index] = (radii[index] - gutter).coerceAtLeast(0f)
        }
        path.reset()
        path.addRoundRect(boundsF, shapeRadii, Path.Direction.CW)
        shader = if (fill != fillEnd && boundsF.width() > 0) {
            LinearGradient(
                boundsF.left,
                boundsF.top,
                boundsF.right,
                boundsF.bottom,
                fill,
                fillEnd,
                Shader.TileMode.CLAMP,
            )
        } else {
            null
        }
        outlinePath = Path(path)
    }

    override fun draw(canvas: Canvas) {
        if (boundsF.isEmpty) return

        if (Color.alpha(shadowColor) != 0) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = shadowColor
            canvas.save()
            canvas.translate(shadowDx, shadowDy)
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        if (Color.alpha(fill) != 0) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = fill
            paint.shader = shader
            canvas.drawPath(path, paint)
        }

        if (Color.alpha(leftRuleColor) != 0 && leftRuleWidth > 0f) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = leftRuleColor
            canvas.save()
            canvas.clipPath(path)
            canvas.drawRect(boundsF.left, boundsF.top, boundsF.left + leftRuleWidth, boundsF.bottom, paint)
            canvas.restore()
        }

        if (Color.alpha(strokeColor) != 0 && strokeWidth > 0f) {
            paint.reset()
            paint.isAntiAlias = true
            paint.color = strokeColor
            if (dashed) {
                paint.style = Paint.Style.FILL
                drawDashes(canvas)
            } else {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeWidth
                canvas.drawPath(path, paint)
            }
        }
    }

    /**
     * PathMeasure segments and DashPathEffect both leave spikes or blobs where a dash crosses the
     * conic corners of addRoundRect. Stamping each dash as a small rotated pill follows the corner
     * exactly and keeps every dash the same weight.
     */
    private fun drawDashes(canvas: Canvas) {
        val dash = strokeWidth * 2.4f
        val gap = strokeWidth * 2.2f
        val measure = android.graphics.PathMeasure(path, false)
        val length = measure.length
        val point = FloatArray(2)
        val tangent = FloatArray(2)
        val half = strokeWidth / 2f
        var start = 0f
        while (start + dash <= length) {
            if (measure.getPosTan(start + dash / 2f, point, tangent)) {
                canvas.save()
                canvas.translate(point[0], point[1])
                canvas.rotate(
                    Math.toDegrees(
                        kotlin.math.atan2(tangent[1], tangent[0]).toDouble(),
                    ).toFloat(),
                )
                canvas.drawRoundRect(-dash / 2f, -half, dash / 2f, half, half, half, paint)
                canvas.restore()
            }
            start += dash + gap
        }
    }

    override fun getOutline(outline: Outline) {
        super.getOutline(outline)
        if (boundsF.width() <= 0f || boundsF.height() <= 0f) return
        outline.setRoundRect(
            android.graphics.Rect(
                boundsF.left.toInt(),
                boundsF.top.toInt(),
                max(boundsF.left.toInt() + 1, boundsF.right.toInt()),
                max(boundsF.top.toInt() + 1, boundsF.bottom.toInt()),
            ),
            shapeRadii.getOrElse(0) { 0f },
        )
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Full-screen atmosphere: base color, one warm light, and a texture that belongs to the theme.
 * Drawn behind every screen so the selected direction reads before any component does.
 */
class JudeBackdropDrawable(
    context: Context,
    private val theme: JudeTheme,
    private val palette: JudePalette,
) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private fun px(value: Float): Float = value * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var glow: Shader? = null
    private var glowCenterX = 0f
    private var glowCenterY = 0f
    private var glowRadius = 1f

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        val (cx, cy) = when (theme) {
            JudeTheme.SEVEN_INCH -> width * 0.82f to height * 0.02f
            JudeTheme.PAPER -> width * 0.88f to height * 0.01f
            JudeTheme.SUBMARINE -> width * 0.86f to height * 0.0f
            JudeTheme.LET_IT_BE -> width * 0.5f to height * 0.02f
            JudeTheme.PENNY_LANE -> width * 0.12f to height * 0.02f
        }
        glowCenterX = cx
        glowCenterY = cy
        glowRadius = max(width, height) * 0.72f
        glow = RadialGradient(
            cx,
            cy,
            glowRadius,
            intArrayOf(withAlpha(palette.bgGlow, 160), withAlpha(palette.bgGlow, 0)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        canvas.drawColor(palette.bg)

        glow?.let {
            paint.reset()
            paint.shader = it
            canvas.drawRect(bounds, paint)
        }

        when (theme) {
            JudeTheme.PAPER -> {
                paint.reset()
                paint.color = withAlpha(palette.textMuted, 18)
                paint.strokeWidth = px(1f)
                var y = px(36f)
                while (y < bounds.height()) {
                    canvas.drawLine(0f, y, bounds.width().toFloat(), y, paint)
                    y += px(46f)
                }
            }
            JudeTheme.SUBMARINE -> {
                paint.reset()
                paint.color = withAlpha(palette.stroke, 18)
                val step = px(24f)
                var y = step
                while (y < bounds.height()) {
                    var x = step
                    while (x < bounds.width()) {
                        canvas.drawCircle(x, y, px(1.1f), paint)
                        x += step
                    }
                    y += step
                }
            }
            JudeTheme.LET_IT_BE -> {
                paint.reset()
                paint.color = withAlpha(palette.textMuted, 13)
                var y = px(52f)
                while (y < bounds.height()) {
                    canvas.drawLine(0f, y, bounds.width().toFloat(), y, paint)
                    y += px(48f)
                }
            }
            JudeTheme.PENNY_LANE -> {
                paint.reset()
                paint.color = withAlpha(palette.stroke, 16)
                val step = px(28f)
                var y = step
                while (y < bounds.height()) {
                    var x = step
                    while (x < bounds.width()) {
                        canvas.drawCircle(x, y, px(1f), paint)
                        x += step
                    }
                    y += step
                }
                paint.color = withAlpha(palette.accentSoft, 95)
                canvas.drawCircle(bounds.width() * 0.02f, bounds.height() * 0.92f, bounds.width() * 0.3f, paint)
                paint.color = withAlpha(palette.userA, 80)
                canvas.drawCircle(bounds.width() * 0.98f, bounds.height() * 0.08f, bounds.width() * 0.22f, paint)
            }
            JudeTheme.SEVEN_INCH -> {
                paint.reset()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = px(1f)
                paint.color = withAlpha(palette.accent, 18)
                val cx = bounds.width() * 0.88f
                val cy = -bounds.height() * 0.04f
                var radius = px(34f)
                while (radius < bounds.width() * 0.95f) {
                    canvas.drawCircle(cx, cy, radius, paint)
                    radius += px(30f)
                }
                paint.style = Paint.Style.FILL
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
