package dev.jude.assistant.session

import android.app.Activity
import android.net.Uri
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.backend.TokenProvider
import dev.jude.assistant.capture.AttachmentFlow
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.ChatTransport
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.OutboxEntry
import dev.jude.assistant.conversation.OutboxQueueResult
import dev.jude.assistant.conversation.ReplyTurn
import dev.jude.assistant.conversation.TurnContextBuilder
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.voice.SpeechQueue
import dev.jude.assistant.voice.VoiceTurnController
import dev.jude.assistant.voice.VoiceTurnOrigin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** String lookup, so session logic stays testable without a Context. */
internal fun interface SessionStrings {
    fun get(id: Int): String
}

/** The one settings value the session needs: the effective backend endpoint. */
internal interface SessionSettings {
    fun connection(): BackendConnection
}

/** Persisted event log, injected so tests never touch the Android ring buffer. */
internal interface SessionLog {
    fun add(message: String)

    fun addAction(tool: String, ok: Boolean, summary: String)
}

/** The offline queue operations a turn can trigger. */
internal interface OutboxPort {
    suspend fun enqueue(entry: OutboxEntry, bytes: ByteArray?): OutboxQueueResult

    suspend fun remove(requestId: String): OutboxEntry?

    suspend fun markForRetry(requestId: String): OutboxEntry?

    fun armNext()

    fun attemptNow()
}

/** The microphone turn, narrowed to what the session drives. */
internal interface VoicePort {
    val listening: Boolean
    val dictating: Boolean
    val active: Boolean

    /**
     * Opens the microphone. [origin] picks the silent-wait timeout (a barge-in also skips the VAD
     * wait because speech was already confirmed); [preRoll] seeds capture with audio already
     * captured by the barge-in monitor.
     */
    fun startTurn(
        origin: VoiceTurnOrigin = VoiceTurnOrigin.TAP,
        preRoll: List<ByteArray> = emptyList(),
    )

    fun stopListening()
    fun pauseListening()
    fun resumeListening()
    fun cancelTurn()
    fun startDictation(base: String)
    fun stopDictation()
    fun cancelDictation()
    fun onPauseCapture()
    fun stopCaptureForInterrupt()
    fun abort()
    fun mergeDictation(text: String): String
}

/** The local microphone monitor that hears speech over a spoken reply. */
internal interface BargeInPort {
    fun start()

    fun stop()

    interface Callbacks {
        /** Speech over playback was confirmed; [preRoll] is oldest-first PCM16. */
        fun onBargeIn(preRoll: List<ByteArray>)
    }
}

/** The voice preferences the session reads while a conversation is live. */
internal interface SessionVoiceSettings {
    /** Hands-free: reopen the mic after a reply, and listen for barge-in during playback. */
    fun continuousMode(): Boolean

    /** Spoken replies. Turning this off mid-reply must not leave a hidden mic listening. */
    fun spokenReplies(): Boolean
}

/** Spoken replies, narrowed to what the session drives. */
internal interface SpeechPort {
    var replyLanguage: String
    val active: Boolean
    val hasPending: Boolean

    fun appendReply(delta: String)
    fun finishReply()
    fun resetBuffer()
    fun enqueue(text: String, language: String, explicit: Boolean)
    fun cancel()
    fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit)
}

/** One streaming assistant reply, narrowed to what the session drives. */
internal interface ReplyPort {
    val awaiting: Boolean
    val complete: Boolean
    val conversationId: String
    val textSnapshot: String
    val reportedUsage: TurnUsage?
    val replaceOrdinal: Int?

    fun start(
        userText: String,
        language: String,
        attachment: ChatAttachment?,
        replaceOrdinal: Int?,
        requestId: String?,
    )

    fun stop()
    fun settle()
    fun invalidate()
    fun clearText()
    fun clearReplacement()
}

/** The pending attachment, narrowed to what the session drives. */
internal interface AttachmentPort {
    val pending: ChatAttachment?

    fun choose(launch: (Array<String>) -> Unit)
    fun load(uri: Uri)
    fun open(activity: Activity, attachment: AttachmentMeta)
    fun save(activity: Activity, attachment: AttachmentMeta)
    fun clear()
    fun restore(meta: AttachmentMeta?)
}

/** Backend clients the session rebuilds when the endpoint changes. */
internal interface BackendPort {
    val configured: Boolean
    val transport: ChatTransport

    /** The concrete client, needed only by attachment upload and download. */
    val raw: JudeBackend?

    fun probe(onResult: (Boolean) -> Unit)
}

/** Process-level hold for one running turn; production raises a foreground notification. */
internal interface TurnPresence {
    fun active()
    fun idle()
}

internal object NoTurnPresence : TurnPresence {
    override fun active() = Unit
    override fun idle() = Unit
}

/**
 * Android-free seam for [AssistantSession].
 *
 * Production supplies [AndroidAssistantSessionDeps]; JVM tests supply fakes, so no audio engine,
 * no Context, and no real backend is touched.
 */
internal interface AssistantSessionDeps {
    val conversations: ConversationRepository
    val settings: SessionSettings
    val voiceInput: SessionVoiceSettings
    val strings: SessionStrings
    val scope: CoroutineScope
    val io: CoroutineDispatcher
    val log: SessionLog
    val outbox: OutboxPort

    /** No-op in JVM tests; production raises the turn notification. */
    val turnPresence: TurnPresence get() = NoTurnPresence

    fun tokens(connection: BackendConnection): TokenProvider

    fun backend(connection: BackendConnection): BackendPort

    fun voice(
        tokens: () -> TokenProvider,
        callbacks: VoiceTurnController.Callbacks,
    ): VoicePort

    fun bargeIn(callbacks: BargeInPort.Callbacks): BargeInPort

    fun speech(
        tokens: () -> TokenProvider,
        callbacks: SpeechQueue.Callbacks,
    ): SpeechPort

    fun reply(
        backend: () -> ChatTransport,
        callbacks: ReplyTurn.Callbacks,
        post: (Runnable) -> Unit,
    ): ReplyPort

    fun attachments(
        backend: () -> JudeBackend,
        callbacks: AttachmentFlow.Callbacks,
    ): AttachmentPort
}
