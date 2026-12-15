package dev.jude.assistant.ui.theme

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.theme.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JudeThemeHostTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("jude_appearance", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun `selecting a theme repaints the root without recreating the activity`() {
        var applied: JudeThemeId? = null
        compose.setContent {
            JudeThemeHost(repository) {
                applied = LocalJudeTheme.current.theme
            }
        }
        compose.waitForIdle()
        assertEquals(JudeThemeId.defaultValue, applied)

        runBlocking { repository.setTheme(JudeThemeId.PAPER) }

        compose.waitForIdle()
        assertEquals(JudeThemeId.PAPER, applied)
    }

    @Test
    fun `selecting a mode repaints the root dark and light without recreating the activity`() {
        var dark: Boolean? = null
        compose.setContent {
            JudeThemeHost(repository) {
                dark = LocalJudeTheme.current.isDark
            }
        }
        compose.waitForIdle()
        assertFalse(dark ?: true)

        runBlocking { repository.setThemeMode(ThemeMode.DARK) }

        compose.waitForIdle()
        assertTrue(dark == true)

        runBlocking { repository.setThemeMode(ThemeMode.LIGHT) }

        compose.waitForIdle()
        assertFalse(dark ?: true)
    }
}
