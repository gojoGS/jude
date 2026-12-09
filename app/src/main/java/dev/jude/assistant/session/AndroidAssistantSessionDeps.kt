package dev.jude.assistant.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.backend.TokenProvider
import dev.jude.assistant.capture.AttachmentFlow
import dev.jude.assistant.conversation.ChatTransport
import dev.jude.assistant.conversation.OutboxEntry
import dev.jude.assistant.conversation.OutboxQueueResult
import dev.jude.assistant.conversation.OutboxScheduler
import dev.jude.assistant.conversation.OutboxWorker
import dev.jude.assistant.conversation.ReplyTurn
import dev.jude.assistant.conversation.TurnContextBuilder
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.voice.BargeInCapture
import dev.jude.assistant.voice.SonioxTtsEngine
import dev.jude.assistant.voice.SpeechQueue
import dev.jude.assistant.voice.VoiceSettings
import dev.jude.assistant.voice.VoiceTurnController
import dev.jude.assistant.voice.VoiceTurnOrigin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Production wiring: one process-lifetime scope and the existing Android engines. */
internal class AndroidAssistantSessionDeps(
    private val context: Context,
    override val conversations: ConversationRepository,
    settings: SettingsRepository,
    private val outboxRepository: dev.jude.assistant.data.OutboxRepository,
) : AssistantSessionDeps {

    override val settings = object : SessionSettings {
        override fun connection(): BackendConnection = settings.connection()
    }

    override val strings = SessionStrings(context::getString)

    override val voiceInput = object : SessionVoiceSettings {
        override fun continuousMode(): Boolean = VoiceSettings.continuousMode(context)

        override fun spokenReplies(): Boolean = VoiceSettings.spokenReplies(context)
    }

    override val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override val io: CoroutineDispatcher = Dispatchers.IO

    override val log = object : SessionLog {
        override fun add(message: String) = EventLog.add(message)

        override fun addAction(tool: String, ok: Boolean, summary: String) =
            EventLog.addAction(context, tool, ok, summary)
    }

    override val turnPresence = object : TurnPresence {
        override fun active() = dev.jude.assistant.conversation.TurnService.active(context)
        override fun idle() = dev.jude.assistant.conversation.TurnService.idle(context)
    }

    override val outbox = object : OutboxPort {
        override suspend fun enqueue(entry: OutboxEntry, bytes: ByteArray?): OutboxQueueResult =
            outboxRepository.enqueue(entry, bytes)

        override suspend fun remove(requestId: String): OutboxEntry? =
            outboxRepository.remove(requestId)

        override suspend fun markForRetry(requestId: String): OutboxEntry? =
            outboxRepository.markForRetry(requestId)

        override fun armNext() = OutboxScheduler(context).armNext()

        override fun attemptNow() = OutboxWorker.attemptNow(context, "manual retry")
    }

    override fun tokens(connection: BackendConnection): TokenProvider = TokenProvider(connection)

    override fun backend(connection: BackendConnection): BackendPort {
        val client = JudeBackend(connection) { TurnContextBuilder.build(context, null) }
        return object : BackendPort {
            override val configured: Boolean get() = client.isConfigured
            override val transport: ChatTransport get() = client
            override val raw: JudeBackend get() = client
            override fun probe(onResult: (Boolean) -> Unit) = client.probe(onResult)
        }
    }

    override fun voice(
        tokens: () -> TokenProvider,
        callbacks: VoiceTurnController.Callbacks,
    ): VoicePort = VoiceAdapter(VoiceTurnController(context, tokens, callbacks))

    /** The barge-in monitor reports on the main thread; it holds no session state itself. */
    override fun bargeIn(callbacks: BargeInPort.Callbacks): BargeInPort {
        val main = Handler(Looper.getMainLooper())
        val capture = BargeInCapture(
            context,
            object : BargeInCapture.Listener {
                override fun onBargeIn(preRoll: List<ByteArray>) {
                    main.post { callbacks.onBargeIn(preRoll) }
                }
            },
        )
        return object : BargeInPort {
            override fun start() {
                capture.start()
            }

            override fun stop() = capture.stop()
        }
    }

    override fun speech(
        tokens: () -> TokenProvider,
        callbacks: SpeechQueue.Callbacks,
    ): SpeechPort = SpeechAdapter(SpeechQueue(context, tokens, SonioxTtsEngine(), callbacks))

    override fun reply(
        backend: () -> ChatTransport,
        callbacks: ReplyTurn.Callbacks,
        post: (Runnable) -> Unit,
    ): ReplyPort = ReplyAdapter(ReplyTurn(backend, callbacks, post))

    override fun attachments(
        backend: () -> JudeBackend,
        callbacks: AttachmentFlow.Callbacks,
    ): AttachmentPort = AttachmentAdapter(AttachmentFlow(context, backend, callbacks))
}

private class VoiceAdapter(private val delegate: VoiceTurnController) : VoicePort {
    override val listening: Boolean get() = delegate.listening
    override val dictating: Boolean get() = delegate.dictating
    override val active: Boolean get() = delegate.active

    override fun startTurn(origin: VoiceTurnOrigin, preRoll: List<ByteArray>) =
        delegate.startTurn(origin, preRoll)
    override fun stopListening() = delegate.stopListening()
    override fun pauseListening() = delegate.pauseListening()
    override fun resumeListening() = delegate.resumeListening()
    override fun cancelTurn() = delegate.cancelTurn()
    override fun startDictation(base: String) = delegate.startDictation(base)
    override fun stopDictation() = delegate.stopDictation()
    override fun cancelDictation() = delegate.cancelDictation()
    override fun onPauseCapture() = delegate.onPauseCapture()
    override fun stopCaptureForInterrupt() = delegate.stopCaptureForInterrupt()
    override fun abort() = delegate.abort()
    override fun mergeDictation(text: String): String = delegate.mergeDictation(text)
}

private class SpeechAdapter(private val delegate: SpeechQueue) : SpeechPort {
    override var replyLanguage: String
        get() = delegate.replyLanguage
        set(value) {
            delegate.replyLanguage = value
        }
    override val active: Boolean get() = delegate.active
    override val hasPending: Boolean get() = delegate.hasPending

    override fun appendReply(delta: String) = delegate.appendReply(delta)
    override fun finishReply() = delegate.finishReply()
    override fun resetBuffer() = delegate.resetBuffer()
    override fun enqueue(text: String, language: String, explicit: Boolean) =
        delegate.enqueue(text, language, explicit)

    override fun cancel() = delegate.cancel()
    override fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) =
        delegate.playPhrase(text, language, onFailure)
}

private class ReplyAdapter(private val delegate: ReplyTurn) : ReplyPort {
    override val awaiting: Boolean get() = delegate.awaiting
    override val complete: Boolean get() = delegate.complete
    override val conversationId: String get() = delegate.conversationId
    override val textSnapshot: String get() = delegate.textSnapshot
    override val reportedUsage: TurnUsage? get() = delegate.reportedUsage
    override val replaceOrdinal: Int? get() = delegate.replaceOrdinal

    override fun start(
        userText: String,
        language: String,
        attachment: ChatAttachment?,
        replaceOrdinal: Int?,
        requestId: String?,
    ) = delegate.start(userText, language, attachment, replaceOrdinal, requestId)

    override fun stop() = delegate.stop()
    override fun settle() = delegate.settle()
    override fun invalidate() = delegate.invalidate()
    override fun clearText() = delegate.clearText()
    override fun clearReplacement() = delegate.clearReplacement()
}

private class AttachmentAdapter(private val delegate: AttachmentFlow) : AttachmentPort {
    override val pending: ChatAttachment? get() = delegate.pending

    override fun choose(launch: (Array<String>) -> Unit) = delegate.choose(launch)
    override fun load(uri: android.net.Uri) = delegate.load(uri)
    override fun open(activity: android.app.Activity, attachment: dev.jude.assistant.conversation.AttachmentMeta) =
        delegate.open(activity, attachment)

    override fun save(activity: android.app.Activity, attachment: dev.jude.assistant.conversation.AttachmentMeta) =
        delegate.save(activity, attachment)

    override fun clear() = delegate.clear()
    override fun restore(meta: dev.jude.assistant.conversation.AttachmentMeta?) = delegate.restore(meta)
}
