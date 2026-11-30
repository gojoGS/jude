package dev.jude.assistant.session

import android.app.Activity
import android.net.Uri
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendSource
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.backend.TokenProvider
import dev.jude.assistant.capture.AttachmentFlow
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.ChatTransport
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationSummary
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.conversation.OutboxEntry
import dev.jude.assistant.conversation.OutboxQueueResult
import dev.jude.assistant.conversation.ReplyTurn
import dev.jude.assistant.conversation.TurnContextBuilder
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.voice.SpeechQueue
import dev.jude.assistant.voice.VoiceTurnController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The process-owned turn state, driven entirely through fakes: no Context, audio, or backend. */
class AssistantSessionTest {

    @Test
    fun `stopEverything clears partial, settles streaming, and returns to IDLE`() {
        val deps = FakeDeps()
        val session = AssistantSession(deps, ConversationSwitcher(), VoiceTestControlsImpl())
        session.busy
        deps.voiceCallbacks?.onPartial("half spoken")
        deps.replyCallbacks?.onTurnStarted("en")
        deps.replyCallbacks?.onState(AssistantState.SENDING)
        deps.replyCallbacks?.onDelta("Hello", "Hello")
        deps.reply.callbackText = "Hello"

        session.stopEverything()

        assertEquals("", session.state.value.partial)
        assertEquals("", session.state.value.streamingText)
        assertNull(session.state.value.streamingTargetOrdinal)
        assertEquals(AssistantState.IDLE, session.state.value.assistantState)
        assertTrue(deps.reply.stopped)
        assertTrue(deps.speech.cancelled)
        assertTrue(deps.voice.interrupted)
    }

    @Test
    fun `showError offline sets offlineBlocked and IDLE clears it`() {
        val session = AssistantSession(FakeDeps(), ConversationSwitcher(), VoiceTestControlsImpl())

        session.showError("Laptop offline", offline = true)

        assertEquals(AssistantState.ERROR, session.state.value.assistantState)
        assertTrue(session.state.value.offlineBlocked)
        assertEquals(UiError("Laptop offline", true), session.state.value.error)

        session.setIdle()

        assertEquals(AssistantState.IDLE, session.state.value.assistantState)
        assertFalse(session.state.value.offlineBlocked)
        assertNull(session.state.value.error)
    }

    @Test
    fun `text mode refuses while a reply is awaiting`() {
        val deps = FakeDeps()
        val session = AssistantSession(deps, ConversationSwitcher(), VoiceTestControlsImpl())
        check(session.state.value.assistantState == AssistantState.IDLE)

        deps.reply.awaiting = true
        assertFalse(session.toggleTextMode())
        assertFalse(session.state.value.textMode)

        deps.reply.awaiting = false
        assertTrue(session.toggleTextMode())
        assertTrue(session.state.value.textMode)
    }

    @Test
    fun `a turn resolves the stored conversation when the session starts empty`() {
        val deps = FakeDeps()
        val session = AssistantSession(deps, ConversationSwitcher(), VoiceTestControlsImpl())

        assertEquals("conv-1", session.state.value.conversationId)
    }

    // ------------------------------------------------------------------ fakes

    private class FakeDeps : AssistantSessionDeps {
        val conversation = Conversation("conv-1", "Test", 0L, emptyList())
        val voice = FakeVoice()
        val speech = FakeSpeech()
        val reply = FakeReply()
        val attachments = FakeAttachments()
        var voiceCallbacks: VoiceTurnController.Callbacks? = null
        var replyCallbacks: ReplyTurn.Callbacks? = null

        override val conversations: ConversationRepository = FakeConversationRepository(conversation)
        override val settings = object : SessionSettings {
            override fun connection(): BackendConnection =
                BackendConnection("", "", BackendSource.DEFAULT)
        }
        override val strings = SessionStrings { id -> "string-$id" }
        override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val log = object : SessionLog {
            override fun add(message: String) = Unit
            override fun addAction(tool: String, ok: Boolean, summary: String) = Unit
        }
        override val outbox = object : OutboxPort {
            override suspend fun enqueue(entry: OutboxEntry, bytes: ByteArray?): OutboxQueueResult =
                OutboxQueueResult.Queued(entry)
            override suspend fun remove(requestId: String): OutboxEntry? = null
            override suspend fun markForRetry(requestId: String): OutboxEntry? = null
            override fun armNext() = Unit
            override fun attemptNow() = Unit
        }

        override fun tokens(connection: BackendConnection): TokenProvider = TokenProvider(null)

        override fun backend(
            connection: BackendConnection,
            screen: () -> TurnContextBuilder.ScreenValues?,
        ): BackendPort = object : BackendPort {
            override val configured: Boolean = false
            override val transport: ChatTransport = FakeTransport
            override val raw: JudeBackend? = null
            override fun probe(onResult: (Boolean) -> Unit) = onResult(false)
        }

        override fun voice(
            tokens: () -> TokenProvider,
            callbacks: VoiceTurnController.Callbacks,
        ): VoicePort {
            voiceCallbacks = callbacks
            return voice
        }

        override fun speech(
            tokens: () -> TokenProvider,
            callbacks: SpeechQueue.Callbacks,
        ): SpeechPort = speech

        override fun reply(
            backend: () -> ChatTransport,
            callbacks: ReplyTurn.Callbacks,
            post: (Runnable) -> Unit,
        ): ReplyPort {
            replyCallbacks = callbacks
            return reply
        }

        override fun attachments(
            backend: () -> JudeBackend,
            callbacks: AttachmentFlow.Callbacks,
        ): AttachmentPort = attachments
    }

    private class FakeVoice : VoicePort {
        override val listening = false
        override val dictating = false
        override val active = false
        var interrupted = false

        override fun startTurn() = Unit
        override fun stopListening() = Unit
        override fun pauseListening() = Unit
        override fun resumeListening() = Unit
        override fun cancelTurn() = Unit
        override fun startDictation(base: String) = Unit
        override fun stopDictation() = Unit
        override fun cancelDictation() = Unit
        override fun onPauseCapture() = Unit
        override fun stopCaptureForInterrupt() {
            interrupted = true
        }
        override fun abort() = Unit
        override fun mergeDictation(text: String): String = text
    }

    private class FakeSpeech : SpeechPort {
        override var replyLanguage: String = "en"
        override val active = false
        override val hasPending = false
        var cancelled = false

        override fun appendReply(delta: String) = Unit
        override fun finishReply() = Unit
        override fun resetBuffer() = Unit
        override fun enqueue(text: String, language: String, explicit: Boolean) = Unit
        override fun cancel() {
            cancelled = true
        }
        override fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) = Unit
    }

    private class FakeReply : ReplyPort {
        override var awaiting = false
        override val complete = true
        override val conversationId = "conv-1"
        var callbackText = ""
        override val textSnapshot: String get() = callbackText
        override val reportedUsage: TurnUsage? = null
        override val replaceOrdinal: Int? = null
        var stopped = false

        override fun start(
            userText: String,
            language: String,
            attachment: ChatAttachment?,
            replaceOrdinal: Int?,
            requestId: String?,
        ) = Unit

        override fun stop() {
            stopped = true
        }
        override fun settle() = Unit
        override fun invalidate() = Unit
        override fun clearText() = Unit
        override fun clearReplacement() = Unit
    }

    private class FakeAttachments : AttachmentPort {
        override val pending: ChatAttachment? = null

        override fun choose(launch: (Array<String>) -> Unit) = Unit
        override fun load(uri: Uri) = Unit
        override fun open(activity: Activity, attachment: AttachmentMeta) = Unit
        override fun clear() = Unit
        override fun restore(meta: AttachmentMeta?) = Unit
    }

    private object FakeTransport : ChatTransport {
        override fun uploadAttachment(
            attachment: ChatAttachment,
            onResult: (Result<String>) -> Unit,
        ) = Unit

        override fun chat(
            conversationId: String,
            text: String,
            attachment: ChatAttachment?,
            language: String?,
            listener: JudeBackend.Listener,
            requestId: String?,
        ) = Unit

        override fun cancel(conversationId: String) = Unit
    }

    private class FakeConversationRepository(
        private val conversation: Conversation,
    ) : ConversationRepository {
        override fun observeAll(): Flow<List<Conversation>> = flowOf(listOf(conversation))

        override fun observeSummaries(): Flow<List<ConversationSummary>> = flowOf(
            listOf(
                ConversationSummary(
                    id = conversation.id,
                    title = conversation.title,
                    titleOverride = conversation.titleOverride,
                    updatedAt = conversation.updatedAt,
                    pinned = conversation.pinned,
                    rowCount = conversation.messages.size,
                    turnCount = conversation.messages.count { it.chip == null },
                ),
            ),
        )
        override fun observe(id: String): Flow<Conversation?> = flowOf(conversation)
        override fun observeActive(): Flow<Conversation> = flowOf(conversation)
        override suspend fun activeId(): String = conversation.id
        override suspend fun select(id: String): Conversation? = conversation
        override suspend fun create(): Conversation = conversation

        override suspend fun appendUser(
            conversationId: String,
            text: String,
            attachment: AttachmentMeta?,
            requestId: String,
        ): Conversation = conversation

        override suspend fun appendChip(
            conversationId: String,
            text: String,
            ok: Boolean,
            detailJson: String?,
            conversationIdLink: String?,
        ): Conversation = conversation

        override suspend fun upsertAssistant(
            conversationId: String,
            text: String,
            usage: TurnUsage?,
            cardJson: String?,
        ): Conversation = conversation

        override suspend fun replaceAssistant(
            conversationId: String,
            ordinalFromEnd: Int,
            text: String,
            usage: TurnUsage?,
            cardJson: String?,
        ): Conversation? = conversation

        override suspend fun setDelivery(
            conversationId: String,
            requestId: String,
            delivery: MessageDelivery?,
            error: String?,
        ): Conversation? = conversation

        override suspend fun addUsage(conversationId: String, usage: TurnUsage) = Unit
        override suspend fun setAttachmentId(conversationId: String, attachmentId: String): Conversation? =
            conversation

        override suspend fun pruneEmpty(keepId: String?): Int = 0
        override suspend fun push(conversation: Conversation) = Unit
        override suspend fun draft(conversationId: String): String = ""
        override suspend fun saveDraft(conversationId: String, text: String) = Unit
        override suspend fun setTitleOverride(conversationId: String, title: String?) = Unit
        override suspend fun ensureConversation(id: String, title: String): Conversation? = conversation
        override suspend fun delete(id: String): Boolean = false
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun insertAssistantAfter(
            conversationId: String,
            requestId: String,
            text: String,
            usage: TurnUsage?,
        ): Conversation? = conversation
        override suspend fun updateTitle(conversationId: String, title: String): Conversation? =
            conversation
    }
}
