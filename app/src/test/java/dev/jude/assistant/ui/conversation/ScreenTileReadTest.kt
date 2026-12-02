package dev.jude.assistant.ui.conversation

import android.app.Activity
import android.net.Uri
import dev.jude.assistant.capture.ScreenCaptureResult
import dev.jude.assistant.capture.ScreenCaptureStatus
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationUiEvent
import dev.jude.assistant.conversation.Message
import dev.jude.assistant.session.AssistantUiState
import dev.jude.assistant.ui.settings.MainDispatcherRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenTileReadTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val main = MainDispatcherRule(dispatcher)

    private val session = FakeScreenSession()
    private val gateway = FakeScreenGateway()
    private val viewState = MutableStateFlow(ViewState(conversationId = "c1"))

    private val captured = ScreenCaptureResult(
        status = ScreenCaptureStatus.CAPTURED,
        appLabel = "Chrome",
        packageName = "com.android.chrome",
        text = "Visible text",
    )

    private fun controller(scope: CoroutineScope) =
        ReadScreenController(session, gateway, viewState, scope)

    @Test
    fun `a tile capture attaches directly when asking is off`() = runTest(dispatcher.scheduler) {
        gateway.askEveryTime = false

        controller(this).acceptStaged(captured)

        assertEquals(captured, session.attached)
        assertEquals(0, gateway.captures)
        assertEquals(ReadScreenHint.ATTACHED, viewState.value.screenMessage?.hint)
        assertEquals("Chrome", viewState.value.screenMessage?.label)
    }

    @Test
    fun `a tile capture is confirmed before attaching when asking is on`() =
        runTest(dispatcher.scheduler) {
            gateway.askEveryTime = true
            val controller = controller(this)

            controller.acceptStaged(captured)

            assertTrue(viewState.value.readScreenConfirm)
            assertNull(session.attached)

            controller.confirm()

            assertFalse(viewState.value.readScreenConfirm)
            assertEquals(captured, session.attached)
            assertEquals(0, gateway.captures)
        }

    @Test
    fun `declining the confirmation discards the staged tile capture`() =
        runTest(dispatcher.scheduler) {
            gateway.askEveryTime = true
            val controller = controller(this)
            controller.acceptStaged(captured)

            controller.dismiss()
            controller.confirm()

            assertFalse(viewState.value.readScreenConfirm)
            assertNull(session.attached)
            assertEquals(0, gateway.captures)
        }

    @Test
    fun `a blocked tile capture shows the blocked copy and never attaches`() =
        runTest(dispatcher.scheduler) {
            gateway.askEveryTime = false
            val blocked = captured.copy(status = ScreenCaptureStatus.BLOCKED, appLabel = "Bank")

            controller(this).acceptStaged(blocked)

            assertNull(session.attached)
            assertEquals(ReadScreenHint.BLOCKED, viewState.value.screenMessage?.hint)
            assertEquals("Bank", viewState.value.screenMessage?.label)
        }

    @Test
    fun `a tile capture is dropped when the feature is off`() = runTest(dispatcher.scheduler) {
        gateway.enabled = false

        controller(this).acceptStaged(captured)

        assertNull(session.attached)
        assertEquals(ReadScreenHint.OFF, viewState.value.screenMessage?.hint)
    }

    private class FakeScreenGateway : ScreenCaptureGateway {
        var enabled: Boolean = true
        var connected: Boolean = true
        var askEveryTime: Boolean = true
        var captures: Int = 0

        override fun isEnabled(): Boolean = enabled

        override fun isConnected(): Boolean = connected

        override fun askEveryTime(): Boolean = askEveryTime

        override suspend fun capture(): ScreenCaptureResult {
            captures++
            return ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        }
    }

    private class FakeScreenSession : ConversationSessionPort {

        private val uiState = MutableStateFlow(
            AssistantUiState(
                conversationId = "c1",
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

        var attached: ScreenCaptureResult? = null

        override val state: StateFlow<AssistantUiState> = uiState.asStateFlow()

        override val events: SharedFlow<ConversationUiEvent> =
            MutableSharedFlow<ConversationUiEvent>().asSharedFlow()

        override val listening: Boolean get() = false

        override val devTestsShown: Boolean get() = false

        override val screenLabel: StateFlow<String?> = MutableStateFlow(null)

        override val replyAwaiting: Boolean get() = false

        override val busy: Boolean get() = false

        override val isConfigured: Boolean get() = true

        override fun attachScreen(result: ScreenCaptureResult): Boolean {
            attached = result
            return true
        }

        override fun clearScreen() = Unit

        override fun setConversationVisible(visible: Boolean) = Unit

        override fun sendTyped(text: String) = Unit

        override fun canSend(text: String): Boolean = text.isNotBlank()

        override fun stopEverything() = Unit

        override fun cancelVoiceTurn() = Unit

        override fun stopListening() = Unit

        override fun pauseListening() = Unit

        override fun resumeListening() = Unit

        override fun startListening() = Unit

        override fun startDictation(base: String) = Unit

        override fun stopDictation() = Unit

        override fun cancelDictation() = Unit

        override fun setTextMode(text: Boolean, animate: Boolean) = Unit

        override fun toggleTextMode(): Boolean = true

        override fun setActiveConversationId(id: String) = Unit

        override suspend fun newConversation(): Conversation =
            Conversation("c1", "", 0L, emptyList())

        override fun retryQueued(requestId: String) = Unit

        override fun cancelQueued(requestId: String) = Unit

        override fun regenerate(assistantId: Long, messages: List<Message>): Boolean = false

        override fun clearAttachment() = Unit

        override fun chooseAttachment(launch: (Array<String>) -> Unit) = Unit

        override fun loadAttachment(uri: Uri) = Unit

        override fun openAttachment(activity: Activity, attachment: AttachmentMeta) = Unit

        override fun probe(onResult: (Boolean) -> Unit) = Unit

        override fun onProbeResult(reachable: Boolean) = Unit

        override fun blockForOffline() = Unit

        override fun refreshEnginesIfEndpointChanged(): Boolean = false

        override fun clearReachability() = Unit

        override fun markDevTestsShown() = Unit

        override fun setSpeechLanguage(language: String) = Unit

        override fun speak(text: String, language: String, explicit: Boolean) = Unit

        override fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) = Unit

        override fun settleReply() = Unit

        override fun showError(message: String) = Unit
    }
}
