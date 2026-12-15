package dev.jude.assistant.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.ThemeMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsRepositoryTest {

    private lateinit var context: Context
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        for (name in listOf("jude_appearance", "jude_voice", "jude_actions")) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        repository = SettingsRepository(context)
    }

    @Test
    fun `theme round-trips through observeTheme`() = runTest {
        assertEquals(JudeTheme.defaultValue, repository.theme())

        repository.setTheme(JudeTheme.PAPER)

        assertEquals(JudeTheme.PAPER, repository.theme())
        assertEquals(JudeTheme.PAPER, repository.observeTheme().first())
    }

    @Test
    fun `removed theme ids fall back to the default theme`() = runTest {
        context.getSharedPreferences("jude_appearance", Context.MODE_PRIVATE)
            .edit()
            .putString("theme", "seven_inch")
            .commit()
        assertEquals(JudeTheme.defaultValue, repository.theme())

        context.getSharedPreferences("jude_appearance", Context.MODE_PRIVATE)
            .edit()
            .putString("theme", "let_it_be")
            .commit()
        assertEquals(JudeTheme.defaultValue, repository.theme())
    }

    @Test
    fun `theme mode round-trips through observeThemeMode`() = runTest {
        assertEquals(ThemeMode.SYSTEM, repository.themeMode())

        repository.setThemeMode(ThemeMode.DARK)

        assertEquals(ThemeMode.DARK, repository.themeMode())
        assertEquals(ThemeMode.DARK, repository.observeThemeMode().first())
    }

    @Test
    fun `unknown theme mode ids fall back to system`() = runTest {
        context.getSharedPreferences("jude_appearance", Context.MODE_PRIVATE)
            .edit()
            .putString("theme_mode", "sepia")
            .commit()
        assertEquals(ThemeMode.SYSTEM, repository.themeMode())
    }

    @Test
    fun `spoken replies round-trip and emit`() = runTest {
        assertFlowReflectsWrite(
            initial = true,
            observe = repository::observeSpokenReplies,
            read = repository::spokenReplies,
            write = repository::setSpokenReplies,
            next = false,
        )
    }

    @Test
    fun `auto send round-trips and emits`() = runTest {
        assertFlowReflectsWrite(
            initial = false,
            observe = repository::observeAutoSend,
            read = repository::autoSend,
            write = repository::setAutoSend,
            next = true,
        )
    }

    @Test
    fun `vad gate round-trips and emits`() = runTest {
        assertFlowReflectsWrite(
            initial = true,
            observe = repository::observeVadGate,
            read = repository::vadGate,
            write = repository::setVadGate,
            next = false,
        )
    }

    @Test
    fun `actions enabled round-trips and emits`() = runTest {
        assertFlowReflectsWrite(
            initial = true,
            observe = repository::observeActionsEnabled,
            read = repository::actionsEnabled,
            write = repository::setActionsEnabled,
            next = false,
        )
    }

    @Test
    fun `background enabled round-trips and emits`() = runTest {
        assertFlowReflectsWrite(
            initial = true,
            observe = repository::observeBackgroundEnabled,
            read = repository::backgroundEnabled,
            write = repository::setBackgroundEnabled,
            next = false,
        )
    }

    @Test
    fun `voice profile round-trips`() = runTest {
        assertEquals("Adrian", repository.defaultVoice())
        assertEquals(1f, repository.speed(), 0f)

        repository.setDefaultVoice("Maya")
        repository.setLanguageVoice("de-DE", "Maya")
        repository.setSpeed(1.25f)

        assertEquals("Maya", repository.defaultVoice())
        assertEquals("Maya", repository.languageVoice("de"))
        assertEquals("Maya", repository.voiceFor("de-DE"))
        assertEquals(1.25f, repository.speed(), 0f)
    }

    private suspend fun TestScope.assertFlowReflectsWrite(
        initial: Boolean,
        observe: () -> Flow<Boolean>,
        read: () -> Boolean,
        write: suspend (Boolean) -> Unit,
        next: Boolean,
    ) {
        val values = mutableListOf<Boolean>()
        val job = launch { observe().collect { values += it } }
        runCurrent()
        assertEquals(initial, read())

        write(next)
        runCurrent()
        assertEquals(next, read())
        assertTrue(values.contains(next))
        job.cancel()
    }
}
