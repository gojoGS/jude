package dev.jude.assistant.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.SharedMotionSpec
import dev.jude.assistant.theme.ThemeMode

/**
 * Applies the persisted theme to [content] and repaints it when the user selects another one.
 *
 * Reading the store once in `onCreate` left the Compose root on the old theme until the activity
 * was recreated by a rotation. The repository emits every write, so the root follows a selection.
 * A selection fades the root out and back in over the theme's fast fade token instead of snapping.
 */
@Composable
fun JudeThemeHost(
    repository: SettingsRepository,
    content: @Composable (JudeTheme) -> Unit,
) {
    val theme by repository.observeTheme()
        .collectAsStateWithLifecycle(initialValue = repository.theme())
    val mode by repository.observeThemeMode()
        .collectAsStateWithLifecycle(initialValue = repository.themeMode())
    val dark = mode.isDark(isSystemInDarkTheme())

    var shownTheme by remember { mutableStateOf(theme) }
    var shownDark by remember { mutableStateOf(dark) }
    val transitionAlpha = remember { Animatable(1f) }
    LaunchedEffect(theme, dark) {
        val half = (SharedMotionSpec.themeFadeDurationMs / 2).coerceAtLeast(1)
        val spec = tween<Float>(half, easing = FastOutSlowInEasing)
        if (theme == shownTheme && dark == shownDark) {
            if (transitionAlpha.value < 1f) transitionAlpha.animateTo(1f, spec)
            return@LaunchedEffect
        }
        transitionAlpha.animateTo(0f, spec)
        shownTheme = theme
        shownDark = dark
        transitionAlpha.animateTo(1f, spec)
    }
    JudeTheme(theme = shownTheme, dark = shownDark) {
        Box(modifier = Modifier.graphicsLayer { alpha = transitionAlpha.value }) {
            content(shownTheme)
        }
    }
}
