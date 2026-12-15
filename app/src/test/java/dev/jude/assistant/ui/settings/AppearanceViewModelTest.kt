package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppearanceViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("jude_appearance", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun `selecting a theme writes it immediately`() {
        val viewModel = AppearanceViewModel(repository)
        viewModel.select(JudeTheme.PAPER)
        assertEquals(JudeTheme.PAPER, repository.theme())
    }

    @Test
    fun `selecting a mode writes it immediately`() {
        val viewModel = AppearanceViewModel(repository)
        viewModel.selectMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, repository.themeMode())
    }
}
