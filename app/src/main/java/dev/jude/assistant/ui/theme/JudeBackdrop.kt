package dev.jude.assistant.ui.theme

import android.view.ContextThemeWrapper
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import dev.jude.assistant.theme.JudeBackdropDrawable
import dev.jude.assistant.theme.JudePalette

/**
 * Paints the selected theme's flat background behind a Compose subtree. The drawable is shared with
 * every activity, so the Compose shell and the legacy screens keep one backdrop.
 */
fun Modifier.judeBackdrop(): Modifier = composed {
    val context = LocalContext.current
    val spec = LocalJudeTheme.current
    val drawable = remember(context, spec.theme, spec.isDark) {
        val themed = ContextThemeWrapper(context, spec.theme.styleRes(spec.isDark))
        JudeBackdropDrawable(JudePalette(themed))
    }
    drawBehind {
        val width = size.width.toInt()
        val height = size.height.toInt()
        if (width <= 0 || height <= 0) return@drawBehind
        drawable.setBounds(0, 0, width, height)
        drawIntoCanvas { drawable.draw(it.nativeCanvas) }
    }
}
