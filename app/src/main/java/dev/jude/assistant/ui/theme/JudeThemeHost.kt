package dev.jude.assistant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.ThemeMode

/**
 * Applies the persisted theme to [content] and repaints it when the user selects another one.
 *
 * Reading the store once in `onCreate` left the Compose root on the old theme until the activity
 * was recreated by a rotation. The repository emits every write, so the root follows a selection.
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
    JudeTheme(theme = theme, dark = dark) { content(theme) }
}
