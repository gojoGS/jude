package dev.jude.assistant.ui.car

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.session.AssistantUiState
import dev.jude.assistant.ui.settings.MainDispatcherRule
import dev.jude.assistant.voice.VoiceSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
class CarModeViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var session: FakeCarModeSession
    private lateinit var settings: CarModeSettings

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        session = FakeCarModeSession()
        settings = CarModeSettings(context)
        settings.leave()
        VoiceSettings.setSpokenReplies(context, true)
    }

    @Test
    fun `an idle primary target starts a turn`() {
        val viewModel = CarModeViewModel(session, settings)
        viewModel.onPrimary()
        assertEquals(1, session.starts)
    }

    @Test
    fun `a listening primary target stops the turn`() {
        session.ui.value = session.ui.value.copy(assistantState = AssistantState.LISTENING)
        val viewModel = CarModeViewModel(session, settings)
        viewModel.onPrimary()
        assertEquals(1, session.stops)
    }

    @Test
    fun `a thinking primary target stops the whole turn`() {
        session.ui.value = session.ui.value.copy(assistantState = AssistantState.THINKING)
        val viewModel = CarModeViewModel(session, settings)
        viewModel.onPrimary()
        assertEquals(1, session.stopAlls)
    }

    @Test
    fun `silence cancels speech`() {
        val viewModel = CarModeViewModel(session, settings)
        viewModel.onSilence()
        assertEquals(1, session.silences)
    }

    @Test
    fun `pause restores spoken replies and releases capture`() {
        VoiceSettings.setSpokenReplies(context, false)
        val viewModel = CarModeViewModel(session, settings)
        viewModel.onScreenResumed()
        assertTrue(VoiceSettings.spokenReplies(context))
        viewModel.onScreenPaused()
        assertFalse(VoiceSettings.spokenReplies(context))
        assertEquals(1, session.capturePauses)
    }

    @Test
    fun `an unreachable backend blocks the turn and probes instead`() {
        session.ui.value = session.ui.value.copy(backendReachable = false)
        val viewModel = CarModeViewModel(session, settings)
        viewModel.onPrimary()
        assertEquals(0, session.starts)
        assertEquals(1, session.offlineBlocks)
        assertEquals(1, session.probes)
        assertEquals(listOf(true), session.probeResults)
    }

    private class FakeCarModeSession : CarModeSession {

        val ui = MutableStateFlow(
            AssistantUiState(
                conversationId = "conversation",
                assistantState = AssistantState.IDLE,
                partial = "",
                busyLabel = "",
                textMode = false,
                dictationActive = false,
                dictationFinishing = false,
                attachment = null,
                backendReachable = true,
                offlineBlocked = false,
                error = null,
                notice = null,
                streamingText = "",
                streamingTargetOrdinal = null,
                replyUsage = null,
            ),
        )

        override val state: StateFlow<AssistantUiState> = ui

        var starts = 0
        var stops = 0
        var stopAlls = 0
        var silences = 0
        var capturePauses = 0
        var offlineBlocks = 0
        var probes = 0
        val probeResults = mutableListOf<Boolean>()

        override fun startListening() {
            starts++
        }

        override fun stopListening() {
            stops++
        }

        override fun stopEverything() {
            stopAlls++
        }

        override fun stopSpeech() {
            silences++
        }

        override fun onCapturePause() {
            capturePauses++
        }

        override fun blockForOffline() {
            offlineBlocks++
        }

        override fun probe(onResult: (Boolean) -> Unit) {
            probes++
            onResult(true)
        }

        override fun onProbeResult(reachable: Boolean) {
            probeResults += reachable
        }
    }
}
