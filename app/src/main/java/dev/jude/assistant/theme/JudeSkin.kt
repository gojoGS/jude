package dev.jude.assistant.theme

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.WindowCompat

/**
 * Turns a [JudeTheme] into the screen background and the small set of platform-level details that
 * color attributes cannot express: insets, status bar appearance, and legacy dialog skinning.
 */
class JudeSkin(val context: Context) {

    val theme: JudeTheme = ThemeStore.current(context)
    private val darkMode: Boolean = ThemeStore.isDark(context)
    val palette = JudePalette(context)

    /** Loaded on first text use. */
    val type: JudeType by lazy { JudeType(context) }

    private val spec = SkinSpec.of(theme)

    /** Empty-state greeting size in sp. */
    val greetingSize: Float = spec.greetingSizeSp

    /** Status line color. */
    val statusTextColor: Int =
        if (spec.statusTextUsesUserColor) palette.onBubbleUser else palette.onSurfaceVariant

    private val density = context.resources.displayMetrics.density
    private fun px(value: Float): Float = value * density

    private val orbBody: OrbBody = when (spec.orbBody) {
        SkinSpec.OrbBody.PAPER_SUN -> PaperSunOrb
        SkinSpec.OrbBody.PENNY_SUN -> PennySunOrb
        SkinSpec.OrbBody.PORTHOLE -> PortholeOrb
    }
    private val orbPainter = OrbPainter(palette, density)

    /** Body radius before the view applies its press scale. */
    fun orbRadius(base: Float): Float = base * spec.orbCoreScale

    /** Draws the theme's orb body. */
    fun drawOrb(canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float) {
        orbBody.draw(orbPainter, canvas, cx, cy, radius, t)
    }

    fun backdrop(): Drawable = JudeBackdropDrawable(palette)

    fun applyScreen(activity: Activity, root: View) {
        root.background = backdrop()

        val window = activity.window
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkMode
            isAppearanceLightNavigationBars = !darkMode
        }

        applyIcons(root)
        applyTextColors(root)
    }

    private fun ripple(content: Drawable): Drawable =
        RippleDrawable(ColorStateList.valueOf(palette.statePressed), content, null)

    private fun iconButton(): Drawable =
        JudeShapeDrawable(palette.surfaceContainerHigh, px(spec.shapes.iconButtonDp), palette.outline, px(1f))

    private fun applyIcons(view: View) {
        if (view is ImageButton) {
            view.background = ripple(iconButton())
            view.imageTintList = ColorStateList.valueOf(palette.onSurfaceVariant)
        }
        if (view is ImageView && view !is ImageButton) {
            view.imageTintList = ColorStateList.valueOf(palette.onSurfaceMuted)
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) applyIcons(view.getChildAt(index))
        }
    }

    /** Text colors are already theme attributes; this catches programmatic views and hints. */
    private fun applyTextColors(view: View) {
        when (view) {
            is EditText -> {
                view.setTextColor(palette.onSurface)
                view.setHintTextColor(palette.onSurfaceMuted)
                view.typeface = type.body
            }
            is TextView -> {
                when (view.tag) {
                    "jude_title" -> view.typeface = type.title
                    "jude_ui" -> view.typeface = type.ui
                    "jude_body" -> view.typeface = type.body
                }
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) applyTextColors(view.getChildAt(index))
        }
    }

    /**
     * AppCompat AlertDialogs are built from platform layouts, so their window background stays
     * Material grey unless the surface is replaced after show().
     */
    fun applyDialog(dialog: Dialog) {
        val window = dialog.window ?: return
        val inset = px(spec.componentSpacing.dialogPaddingDp).toInt()
        val shape = JudeShapeDrawable(
            palette.surface,
            px(spec.shapes.inputDp),
            palette.outline,
            px(1f),
        )
        window.setBackgroundDrawable(InsetDrawable(shape, inset, inset, inset, inset))
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
        (window.decorView as? ViewGroup)?.let { applyDialogType(it) }
    }

    private fun applyDialogType(view: View) {
        if (view is TextView) {
            when (view.id) {
                androidx.appcompat.R.id.alertTitle -> {
                    view.typeface = type.title
                    view.setTextColor(palette.onSurface)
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

/** A flat filled rounded rectangle with an optional hairline stroke. */
class JudeShapeDrawable(
    private val fill: Int,
    private val radius: Float,
    private val strokeColor: Int = Color.TRANSPARENT,
    private val strokeWidth: Float = 0f,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var alphaValue = 255

    override fun draw(canvas: Canvas) {
        val inset = strokeWidth / 2f
        val rect = android.graphics.RectF(
            bounds.left + inset,
            bounds.top + inset,
            bounds.right - inset,
            bounds.bottom - inset,
        )
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = fill
        paint.alpha = alphaValue
        canvas.drawRoundRect(rect, radius, radius, paint)
        if (strokeWidth > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeWidth
            paint.color = strokeColor
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }

    override fun getOutline(outline: Outline) {
        super.getOutline(outline)
        outline.setRoundRect(bounds, radius)
    }

    override fun setAlpha(alpha: Int) {
        alphaValue = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Full-screen flat background: the theme color, nothing behind it. */
class JudeBackdropDrawable(
    private val palette: JudePalette,
) : Drawable() {

    override fun draw(canvas: Canvas) {
        canvas.drawColor(palette.background)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
