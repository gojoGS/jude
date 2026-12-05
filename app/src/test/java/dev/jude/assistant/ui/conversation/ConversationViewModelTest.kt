package dev.jude.assistant.ui.conversation

import android.app.Activity
import android.net.Uri
import dev.jude.assistant.actions.ActionChip
import dev.jude.assistant.actions.ActionEvent
import dev.jude.assistant.actions.ActionEventSource
import dev.jude.assistant.actions.MemorySuggestionRef
import dev.jude.assistant.actions.ToolPayloads
import dev.jude.assistant.capture.CaptureStaging
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationSummary
import dev.jude.assistant.conversation.ConversationUiEvent
import dev.jude.assistant.conversation.Message
import dev.jude.assistant.conversation.StoredChip
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.data.ConversationSettings
import dev.jude.assistant.session.AssistantUiState
import dev.jude.assistant.ui.settings.MainDispatcherRule
import dev.jude.contracts.CalendarWriteResult
import dev.jude.contracts.Card
import dev.jude.contracts.CardItem
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversationViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val main = MainDispatcherRule(dispatcher)

    private val session = FakeSession()
    private val repository = FakeRepository()

    @Test
    fun `stored messages map to rows with stable ids`() = runTest(dispatcher.scheduler) {
        repository.conversation.value = conversation()
        val viewModel = viewModel()

        advanceUntilIdle()

        val rows = viewModel.state.value.rows
        assertEquals(3, rows.size)
        assertTrue(rows[0] is TranscriptRow.User)
        assertEquals(0L, rows[0].id)
        assertTrue(rows[1] is TranscriptRow.Assistant)
        assertEquals(1L, rows[1].id)
        assertTrue(rows[2] is TranscriptRow.Chip)
        assertEquals("Opened the camera", (rows[2] as TranscriptRow.Chip).text)
    }

    @Test
    fun `streaming text stays a separate live row`() = runTest(dispatcher.scheduler) {
        repository.conversation.value = conversation()
        session.update { it.copy(streamingText = "Partial answer") }
        val viewModel = viewModel()

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("Partial answer", state.streaming?.text)
        assertEquals(3, state.rows.size)
        assertTrue(state.transcriptItems().last() is TranscriptItem.Live)
    }

    @Test
    fun `two streamed cards stay together while the reply is live`() = runTest(dispatcher.scheduler) {
        repository.conversation.value = conversation()
        val viewModel = viewModel()
        advanceUntilIdle()

        session.emit(ConversationUiEvent.TranscriptCardEvent(fileCard("first-id", "first.pdf")))
        session.emit(ConversationUiEvent.TranscriptCardEvent(fileCard("second-id", "second.pdf")))
        advanceUntilIdle()

        assertEquals(
            listOf("first-id", "second-id"),
            viewModel.state.value.streaming?.cards?.flatMap { card -> card.items }
                ?.map { it.attachmentId },
        )
    }

    private fun fileCard(id: String, name: String): Card = Card(
        kind = Card.FILE,
        items = listOf(CardItem(title = name, attachmentId = id, mime = "application/pdf")),
    )

    @Test
    fun `a regenerate reply replaces its stored row in place`() = runTest(dispatcher.scheduler) {
        repository.conversation.value = conversation(
            messages = listOf(
                StoredMessage(fromUser = true, text = "one"),
                StoredMessage(fromUser = false, text = "first"),
                StoredMessage(fromUser = true, text = "two"),
                StoredMessage(fromUser = false, text = "second"),
            ),
        )
        session.update {
            it.copy(streamingText = "replacement", streamingTargetOrdinal = 1)
        }
        val viewModel = viewModel()

        advanceUntilIdle()

        val items = viewModel.state.value.transcriptItems()
        assertEquals(4, items.size)
        assertTrue(items[3] is TranscriptItem.Live)
        assertEquals("replacement", (items[3] as TranscriptItem.Live).reply.text)
    }

    @Test
    fun `draft loads on init and saves on change`() = runTest(dispatcher.scheduler) {
        repository.drafts["c1"] = "remember me"
        repository.conversation.value = conversation()
        val viewModel = viewModel()

        advanceUntilIdle()

        assertEquals("remember me", viewModel.state.value.composerText)

        viewModel.onCommand(ConversationCommand.SetComposer("new words"))
        advanceUntilIdle()

        assertEquals("new words", repository.drafts["c1"])
    }

    @Test
    fun `send forwards the trimmed text and clears the composer`() = runTest(dispatcher.scheduler) {
        repository.drafts["c1"] = "hello"
        repository.conversation.value = conversation()
        val viewModel = viewModel()

        viewModel.onCommand(ConversationCommand.Send("  hello  "))
        advanceUntilIdle()

        assertEquals(listOf("hello"), session.sent)
        assertEquals("", viewModel.state.value.composerText)
        assertNull(repository.drafts["c1"])
    }

    @Test
    fun `send with only whitespace does not reach the session`() = runTest(dispatcher.scheduler) {
        repository.drafts["c1"] = "   "
        repository.conversation.value = conversation()
        val viewModel = viewModel()

        viewModel.onCommand(ConversationCommand.Send("   "))
        advanceUntilIdle()

        assertTrue(session.sent.isEmpty())
    }

    @Test
    fun `a conversation switch saves the old draft and loads the new one`() =
        runTest(dispatcher.scheduler) {
            repository.drafts["c1"] = "old draft"
            repository.drafts["c2"] = "other draft"
            repository.conversation.value = conversation()
            val viewModel = viewModel()
            advanceUntilIdle()

            repository.conversation.value = conversation(id = "c2")
            session.update { it.copy(conversationId = "c2") }
            advanceUntilIdle()

            assertEquals("old draft", repository.drafts["c1"])
            assertEquals("other draft", viewModel.state.value.composerText)
        }

    @Test
    fun `the screenshot read starts the capture`() =
        runTest(dispatcher.scheduler) {
            var starts = 0
            val viewModel = viewModel(screenshot = { starts++; null })

            viewModel.readScreenScreenshot()
            advanceUntilIdle()

            assertEquals(1, starts)
            assertEquals(null, session.error)
        }

    @Test
    fun `a capture that cannot open reports why`() =
        runTest(dispatcher.scheduler) {
            val viewModel = viewModel(screenshot = { "That needs Jude open on screen." })

            viewModel.readScreenScreenshot()
            advanceUntilIdle()

            assertEquals("That needs Jude open on screen.", session.error)
        }

    @Test
    fun `a pending capture is applied when the screen resumes`() =
        runTest(dispatcher.scheduler) {
            val viewModel = viewModel()
            CaptureStaging.putPending(CaptureStaging.read("from the screen", null))

            viewModel.applyPendingCapture()

            assertEquals("from the screen", viewModel.state.value.composerText)
            assertNull(CaptureStaging.takePending())
        }

    @Test
    fun `a pending screenshot becomes the composer attachment`() =
        runTest(dispatcher.scheduler) {
            val viewModel = viewModel()
            CaptureStaging.putPending(
                CaptureStaging.read(null, listOf("/cache/screenshots/screenshot-1.png")),
            )

            viewModel.applyPendingCapture()

            assertEquals(
                Uri.fromFile(File("/cache/screenshots/screenshot-1.png")),
                session.loadedAttachment,
            )
            assertNull(CaptureStaging.takePending())
        }

    @Test
    fun `a pending screenshot already attached by the intent hand-off is dropped`() =
        runTest(dispatcher.scheduler) {
            val viewModel = viewModel()
            session.update { it.copy(attachment = AttachmentMeta("screenshot-1.png")) }
            CaptureStaging.putPending(
                CaptureStaging.read(null, listOf("/cache/screenshots/screenshot-1.png")),
            )

            viewModel.applyPendingCapture()

            assertNull(CaptureStaging.takePending())
            assertNull(session.loadedAttachment)
        }

    @Test
    fun `a pending screenshot replaces an unrelated attachment`() =
        runTest(dispatcher.scheduler) {
            val viewModel = viewModel()
            session.update { it.copy(attachment = AttachmentMeta("notes.txt", "text/plain")) }
            CaptureStaging.putPending(
                CaptureStaging.read(null, listOf("/cache/screenshots/screenshot-1.png")),
            )

            viewModel.applyPendingCapture()

            assertEquals(
                Uri.fromFile(File("/cache/screenshots/screenshot-1.png")),
                session.loadedAttachment,
            )
        }

    @Test
    fun `taking a photo opens the camera`() =
        runTest(dispatcher.scheduler) {
            var photos = 0
            val viewModel = viewModel(photo = { photos++; null })

            viewModel.onCommand(ConversationCommand.TakePhoto)
            advanceUntilIdle()

            assertEquals(1, photos)
        }

    @Test
    fun `new conversation command starts a fresh thread`() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()

        viewModel.onCommand(ConversationCommand.NewConversation)
        advanceUntilIdle()

        assertEquals(1, session.newConversations)
    }

    @Test
    fun `resume retries the outbox, pulls remote snapshots, and reports visibility`() =
        runTest(dispatcher.scheduler) {
            val gateway = FakeConversationGateway(pulled = true)
            val viewModel = viewModel(gateway = gateway)
            advanceUntilIdle()

            viewModel.onScreenResumed()
            advanceUntilIdle()

            assertEquals(1, gateway.pulls)
            assertEquals(1, gateway.retries)

            viewModel.onScreenVisibility("c1")
            assertEquals("c1", gateway.visibleId)
            assertEquals(true, session.screenVisible)
            viewModel.onScreenVisibility(null)
            assertNull(gateway.visibleId)
            assertEquals(false, session.screenVisible)
        }

    @Test
    fun `resume rebuilds the clients when the endpoint changed`() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()
        advanceUntilIdle()
        session.engineChanged = true

        viewModel.onScreenResumed()
        advanceUntilIdle()

        assertEquals(1, session.engineRefreshes)
        assertEquals(1, session.reachabilityClears)
        assertEquals(1, session.probes)
    }

    @Test
    fun `resume keeps the reachability answer when the endpoint did not change`() =
        runTest(dispatcher.scheduler) {
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.onScreenResumed()
            advanceUntilIdle()

            assertEquals(1, session.engineRefreshes)
            assertEquals(0, session.reachabilityClears)
            assertEquals(0, session.probes)
        }

    @Test
    fun `entry applies the stored auto-send preference`() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel(settings = ConversationSettings { true })
        advanceUntilIdle()

        assertEquals(false, viewModel.state.value.autoSend)

        viewModel.applyAutoSend()

        assertTrue(viewModel.state.value.autoSend)
    }

    @Test
    fun `starting the screen registers action chips`() = runTest(dispatcher.scheduler) {
        repository.conversation.value = conversation()
        val events = FakeActionSource()
        val viewModel = viewModel()

        viewModel.startActionChips(events)
        events.emit(
            ActionEvent(
                tool = "update_event",
                ok = true,
                message = "Event updated",
                data = ToolPayloads.encodeResult(CalendarWriteResult(title = "Dentist")),
            ),
        )
        advanceUntilIdle()

        assertEquals("Event changed · Dentist", repository.appendedChipText)
        viewModel.stopActionChips()
        assertTrue(events.listeners.isEmpty())
    }

    private fun viewModel(
        gateway: ConversationGateway = ConversationGateway.Noop,
        settings: ConversationSettings = ConversationSettings.Off,
        screenshot: ScreenshotCaptureGateway = ScreenshotCaptureGateway.Noop,
        photo: PhotoCaptureGateway = PhotoCaptureGateway.Noop,
        acceptSuggestion: suspend (Long) -> Result<Unit> = {
            Result.failure(IllegalStateException("not paired"))
        },
    ): ConversationViewModel =
        ConversationViewModel(
            session = session,
            repository = repository,
            gateway = gateway,
            settings = settings,
            screenshotCapture = screenshot,
            photoCapture = photo,
            acceptSuggestion = acceptSuggestion,
        )

    private fun suggestionEvent(
        id: Long = 7L,
        key: String = "sister's birthday",
        value: String = "May 3",
    ) = ConversationUiEvent.TranscriptChip(
        ActionChip(text = key, ok = true, suggestion = MemorySuggestionRef(id, key, value)),
    )

    @Test
    fun `a memory suggestion event shows a pending live chip`() = runTest(dispatcher.scheduler) {
        repository.conversation.value = conversation()
        val viewModel = viewModel()

        session.emit(suggestionEvent())
        advanceUntilIdle()

        val chip = viewModel.state.value.suggestion
        assertEquals(7L, chip?.id)
        assertEquals(SuggestionPhase.PENDING, chip?.phase)
        val row = viewModel.state.value.transcriptItems().last() as TranscriptItem.Stored
        assertEquals(SUGGESTION_ROW_ID, row.row.id)
        assertTrue((row.row as TranscriptRow.Chip).suggestion != null)
    }

    @Test
    fun `accepting the chip remembers it and keeps the chip text`() = runTest(dispatcher.scheduler) {
        repository.conversation.value = conversation()
        var accepted: Long? = null
        val viewModel = viewModel(acceptSuggestion = { id ->
            accepted = id
            Result.success(Unit)
        })

        session.emit(suggestionEvent())
        advanceUntilIdle()
        viewModel.acceptMemorySuggestion(7L, "Remembered \"sister's birthday: May 3\"")
        advanceUntilIdle()

        assertEquals(7L, accepted)
        val chip = viewModel.state.value.suggestion
        assertEquals(SuggestionPhase.REMEMBERED, chip?.phase)
        assertEquals("Remembered \"sister's birthday: May 3\"", chip?.storedText)
        assertEquals("Remembered \"sister's birthday: May 3\"", repository.appendedChipText)
    }

    @Test
    fun `a failed accept keeps the chip and says so`() = runTest(dispatcher.scheduler) {
        repository.conversation.value = conversation()
        val viewModel = viewModel(acceptSuggestion = { Result.failure(java.io.IOException("offline")) })

        session.emit(suggestionEvent())
        advanceUntilIdle()
        viewModel.acceptMemorySuggestion(7L, "Remembered \"sister's birthday: May 3\"")
        advanceUntilIdle()

        assertEquals(SuggestionPhase.FAILED, viewModel.state.value.suggestion?.phase)
        assertNull(repository.appendedChipText)
    }

    @Test
    fun `the stored remembered chip does not draw twice beside the live chip`() =
        runTest(dispatcher.scheduler) {
            val remembered = "Remembered \"sister's birthday: May 3\""
            val viewModel = viewModel(acceptSuggestion = { Result.success(Unit) })
            repository.conversation.value = conversation()

            session.emit(suggestionEvent())
            advanceUntilIdle()
            viewModel.acceptMemorySuggestion(7L, remembered)
            advanceUntilIdle()
            repository.conversation.value = conversation(
                messages = listOf(
                    StoredMessage(fromUser = false, text = "Noted."),
                    StoredMessage(fromUser = false, text = "", chip = StoredChip(remembered, true)),
                ),
            )
            advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.rows.none { it is TranscriptRow.Chip })
            val last = state.transcriptItems().last() as TranscriptItem.Stored
            assertEquals(SUGGESTION_ROW_ID, last.row.id)
        }

    private fun conversation(
        id: String = "c1",
        messages: List<StoredMessage> = listOf(
            StoredMessage(fromUser = true, text = "Turn on the light"),
            StoredMessage(fromUser = false, text = "It is on."),
            StoredMessage(
                fromUser = false,
                text = "",
                chip = StoredChip(text = "Opened the camera", ok = true),
            ),
        ),
    ): Conversation = Conversation(
        id = id,
        title = "Lights",
        updatedAt = 1_000L,
        messages = messages,
    )

    private class FakeActionSource : ActionEventSource {
        val listeners = mutableListOf<(ActionEvent) -> Unit>()

        override fun addListener(listener: (ActionEvent) -> Unit) {
            listeners += listener
        }

        override fun removeListener(listener: (ActionEvent) -> Unit) {
            listeners -= listener
        }

        fun emit(event: ActionEvent) {
            listeners.toList().forEach { it(event) }
        }
    }

    private class FakeSession : ConversationSessionPort {

        var newConversations = 0

        var engineRefreshes = 0

        var engineChanged = false

        var reachabilityClears = 0

        var probes = 0

        var error: String? = null

        var loadedAttachment: Uri? = null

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

        override val state: StateFlow<AssistantUiState> = uiState.asStateFlow()

        fun update(block: (AssistantUiState) -> AssistantUiState) {
            uiState.value = block(uiState.value)
        }

        private val eventFlow = MutableSharedFlow<ConversationUiEvent>(replay = 4)

        val sent = mutableListOf<String>()

        override val events: SharedFlow<ConversationUiEvent> get() = eventFlow.asSharedFlow()

        fun emit(event: ConversationUiEvent) {
            eventFlow.tryEmit(event)
        }

        override val listening: Boolean get() = uiState.value.assistantState == AssistantState.LISTENING

        override val devTestsShown: Boolean get() = false

        override val replyAwaiting: Boolean get() = false

        override val busy: Boolean get() = false

        override val isConfigured: Boolean get() = true

        override fun sendTyped(text: String) {
            sent += text
        }

        override fun canSend(text: String): Boolean =
            text.isNotBlank() || uiState.value.attachment != null

        override fun stopEverything() = Unit

        override fun cancelVoiceTurn() = Unit

        override fun stopListening() = Unit

        override fun pauseListening() = Unit

        override fun resumeListening() = Unit

        override fun startListening() = Unit

        override fun startDictation(base: String) = Unit

        override fun stopDictation() = Unit

        override fun cancelDictation() = Unit

        override fun chooseAttachment(launch: (Array<String>) -> Unit) = Unit

        override fun setTextMode(text: Boolean, animate: Boolean) = Unit

        override fun toggleTextMode(): Boolean = true

        override fun setActiveConversationId(id: String) = Unit

        override suspend fun newConversation(): Conversation {
            newConversations++
            return Conversation("c2", "New", 0L, emptyList())
        }

        var screenVisible: Boolean? = null

        override fun setConversationVisible(visible: Boolean) {
            screenVisible = visible
        }

        override fun retryQueued(requestId: String) = Unit

        override fun cancelQueued(requestId: String) = Unit

        override fun regenerate(assistantId: Long, messages: List<Message>): Boolean = false

        override fun probe(onResult: (Boolean) -> Unit) {
            probes++
        }

        override fun onProbeResult(reachable: Boolean) = Unit

        override fun blockForOffline() = Unit

        override fun refreshEnginesIfEndpointChanged(): Boolean {
            engineRefreshes++
            return engineChanged
        }

        override fun clearReachability() {
            reachabilityClears++
        }

        override fun markDevTestsShown() = Unit

        override fun setSpeechLanguage(language: String) = Unit

        override fun speak(text: String, language: String, explicit: Boolean) = Unit

        override fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) = Unit

        override fun settleReply() = Unit

        override fun showError(message: String) {
            error = message
        }

        override fun clearAttachment() = Unit

        override fun loadAttachment(uri: Uri) {
            loadedAttachment = uri
        }

        override fun openAttachment(activity: Activity, attachment: AttachmentMeta) = Unit

        override fun saveAttachment(activity: Activity, attachment: AttachmentMeta) = Unit
    }

    private class FakeRepository : ConversationRepository {
        val conversation = MutableStateFlow<Conversation?>(null)

        val drafts = mutableMapOf<String, String>()

        var appendedChipText: String? = null

        override fun observeAll(): Flow<List<Conversation>> =
            MutableStateFlow(conversation.value?.let(::listOf).orEmpty())

        override fun observeSummaries(): Flow<List<ConversationSummary>> =
            MutableStateFlow(
                conversation.value?.let { stored ->
                    listOf(
                        ConversationSummary(
                            id = stored.id,
                            title = stored.title,
                            titleOverride = stored.titleOverride,
                            updatedAt = stored.updatedAt,
                            pinned = stored.pinned,
                            rowCount = stored.messages.size,
                            turnCount = stored.messages.count { it.chip == null },
                        ),
                    )
                }.orEmpty(),
            )

        override fun observe(id: String): Flow<Conversation?> = conversation

        override fun observeActive(): Flow<Conversation> = conversation.filterNotNull()

        override suspend fun activeId(): String = conversation.value?.id ?: "c1"

        override suspend fun select(id: String): Conversation? = conversation.value

        override suspend fun create(): Conversation = checkNotNull(conversation.value)

        override suspend fun appendUser(
            conversationId: String,
            text: String,
            attachment: AttachmentMeta?,
            requestId: String,
        ): Conversation = checkNotNull(conversation.value)

        override suspend fun appendChip(
            conversationId: String,
            text: String,
            ok: Boolean,
            detailJson: String?,
            conversationIdLink: String?,
        ): Conversation {
            appendedChipText = text
            return checkNotNull(conversation.value)
        }

        override suspend fun upsertAssistant(
            conversationId: String,
            text: String,
            usage: dev.jude.assistant.conversation.TurnUsage?,
            cardsJson: String?,
        ): Conversation = checkNotNull(conversation.value)

        override suspend fun replaceAssistant(
            conversationId: String,
            ordinalFromEnd: Int,
            text: String,
            usage: dev.jude.assistant.conversation.TurnUsage?,
            cardsJson: String?,
        ): Conversation? = null

        override suspend fun setDelivery(
            conversationId: String,
            requestId: String,
            delivery: dev.jude.assistant.conversation.MessageDelivery?,
            error: String?,
        ): Conversation? = null

        override suspend fun addUsage(conversationId: String, usage: dev.jude.assistant.conversation.TurnUsage) =
            Unit

        override suspend fun setAttachmentId(
            conversationId: String,
            attachmentId: String,
        ): Conversation? = null

        override suspend fun pruneEmpty(keepId: String?): Int = 0

        override suspend fun push(conversation: Conversation) = Unit

        override suspend fun draft(conversationId: String): String = drafts[conversationId].orEmpty()

        override suspend fun saveDraft(conversationId: String, text: String) {
            if (text.isBlank()) drafts.remove(conversationId) else drafts[conversationId] = text
        }

        override suspend fun setTitleOverride(conversationId: String, title: String?) = Unit

        override suspend fun ensureConversation(id: String, title: String): Conversation? = null

        override suspend fun delete(id: String): Boolean = false

        override suspend fun setPinned(id: String, pinned: Boolean) = Unit

        override suspend fun insertAssistantAfter(
            conversationId: String,
            requestId: String,
            text: String,
            usage: dev.jude.assistant.conversation.TurnUsage?,
        ): Conversation? = null

        override suspend fun updateTitle(conversationId: String, title: String): Conversation? = null
    }

    private class FakeConversationGateway(private val pulled: Boolean) : ConversationGateway {
        var pulls = 0
        var retries = 0
        var visibleId: String? = null

        override suspend fun pullRemote(): Boolean {
            pulls++
            return pulled
        }

        override fun retryOutbox() {
            retries++
        }

        override fun setVisible(conversationId: String?) {
            visibleId = conversationId
        }
    }
}
