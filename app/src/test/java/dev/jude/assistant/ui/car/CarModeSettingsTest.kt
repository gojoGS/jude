package dev.jude.assistant.ui.car

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.voice.VoiceSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CarModeSettingsTest {

    private lateinit var context: Context
    private lateinit var settings: CarModeSettings

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        settings = CarModeSettings(context)
        // Drop a stale "active" flag a killed process could have left behind.
        settings.releaseStaleBorrow()
        VoiceSettings.setSpokenReplies(context, true)
    }

    @Test
    fun `entering turns spoken replies on and leaving restores off`() {
        VoiceSettings.setSpokenReplies(context, false)
        settings.enter()
        assertTrue(VoiceSettings.spokenReplies(context))
        settings.leave()
        assertFalse(VoiceSettings.spokenReplies(context))
    }

    @Test
    fun `leaving keeps an already-on setting on`() {
        settings.enter()
        assertTrue(VoiceSettings.spokenReplies(context))
        settings.leave()
        assertTrue(VoiceSettings.spokenReplies(context))
    }

    @Test
    fun `a second enter does not overwrite the remembered value`() {
        VoiceSettings.setSpokenReplies(context, false)
        settings.enter()
        settings.enter()
        settings.leave()
        assertFalse(VoiceSettings.spokenReplies(context))
    }

    @Test
    fun `a process start releases a borrow left by a killed car mode`() {
        VoiceSettings.setSpokenReplies(context, false)
        settings.enter()
        assertTrue(VoiceSettings.spokenReplies(context))

        // A fresh instance is what a cold process constructs before any screen exists.
        CarModeSettings(context).releaseStaleBorrow()
        assertFalse(VoiceSettings.spokenReplies(context))
    }

    @Test
    fun `a second process-start release leaves a setting the user turned on alone`() {
        VoiceSettings.setSpokenReplies(context, false)
        settings.enter()
        CarModeSettings(context).releaseStaleBorrow()

        // The user switches readback on afterwards; a later cold start must not undo that.
        VoiceSettings.setSpokenReplies(context, true)
        CarModeSettings(context).releaseStaleBorrow()
        assertTrue(VoiceSettings.spokenReplies(context))
    }
}
