package dev.jude.assistant.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.jude.assistant.backend.TokenProvider
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.diagnostics.EventLog


/**
 * Owns spoken replies: the sentence buffer, the queue, key prefetching, and playback.
 *
 * The screen decides when a delta arrives and when a reply ends; every state change is reported
 * through [Callbacks]. Queue order and generation checks live in [SpeechQueueState], which is
 * plain JUnit-testable; this wrapper only drives the TTS engine and the main-thread callbacks.
 */
internal class SpeechQueue(
    private val context: Context,
    private val tokens: () -> TokenProvider,
    private val tts: SonioxTtsEngine,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun isListening(): Boolean

        fun isReplyComplete(): Boolean

        fun currentState(): AssistantState

        fun onState(state: AssistantState)

        fun onError(message: String)

        /** TTS audio has actually reached the speaker, so barge-in may start listening. */
        fun onSpeakingBegan()

        /** Playback finished, failed, or was cancelled; barge-in must stop listening. */
        fun onSpeakingStopped()

        /** The queue drained after a complete reply: session may reopen the mic for hands-free. */
        fun onReplySpoken()
    }

    private val handler = Handler(Looper.getMainLooper())
    private val queue = SpeechQueueState()
    private val buffer = SentenceBuffer()
    private var disposed = false

    /** Current reply language; the screen sets it when a turn starts. */
    var replyLanguage: String = "en"

    val active: Boolean get() = queue.active
    val hasPending: Boolean get() = !queue.isEmpty()

    /** A streamed delta: flush every complete sentence it completes. */
    fun appendReply(delta: String) {
        val sentences = buffer.append(delta)
        sentences.forEach { enqueue(it, replyLanguage) }
    }

    /** The reply ended: speak the remaining tail, even without punctuation. */
    fun finishReply() {
        val tail = buffer.finish()
        tail.forEach { enqueue(it, replyLanguage) }
    }

    fun resetBuffer() {
        buffer.clear()
    }

    fun enqueue(text: String, language: String, explicit: Boolean = false) {
        if (text.isBlank()) return
        if (!explicit && !spokenRepliesEnabled()) return
        queue.add(SpeechQueueState.Item(text, language, explicit))
        pump()
    }

    private fun pump() {
        if (queue.active || queue.keyFetching || callbacks.isListening()) return
        // A reply queued before the setting changed must not fetch a key or speak.
        queue.dropIneligible(spokenRepliesEnabled())
        if (queue.isEmpty()) return
        val item = queue.removeFirst() ?: return
        val prefetched = queue.takePrefetched()
        if (prefetched != null) {
            startSpeech(item, prefetched)
            return
        }
        val generation = queue.generation
        queue.markKeyFetching()
        tokens().fetch("tts") { result ->
            handler.post {
                if (disposed || !queue.isCurrent(generation)) return@post
                queue.keyFetchSettled()
                result.onSuccess { startSpeech(item, it) }.onFailure { e ->
                    callbacks.onError(voiceKeyError(e))
                    pump()
                }
            }
        }
    }

    private fun startSpeech(item: SpeechQueueState.Item, key: String) {
        queue.markActive()
        callbacks.onState(AssistantState.SPEAKING)
        prefetchNextKey()
        tts.speak(
            item.text,
            item.language,
            VoiceSettings.voiceFor(context, item.language),
            VoiceSettings.speed(context),
            key,
            object : SonioxTtsEngine.Listener {
                override fun onSpeakingStarted() {
                    handler.post {
                        if (disposed) return@post
                        if (!callbacks.isListening()) callbacks.onState(AssistantState.SPEAKING)
                        callbacks.onSpeakingBegan()
                    }
                }

                override fun onFinished() {
                    handler.post {
                        if (disposed) return@post
                        queue.markIdle()
                        callbacks.onSpeakingStopped()
                        onSpeechIdle()
                    }
                }

                override fun onError(message: String) {
                    handler.post {
                        if (disposed) return@post
                        queue.markIdle()
                        EventLog.add("TTS error: $message")
                        callbacks.onSpeakingStopped()
                        onSpeechIdle()
                    }
                }
            },
        )
    }

    private fun prefetchNextKey() {
        if (queue.isEmpty() || queue.prefetchedKey != null || queue.keyFetching) return
        val generation = queue.generation
        queue.markKeyFetching()
        tokens().fetch("tts") { result ->
            handler.post {
                if (disposed || !queue.isCurrent(generation)) return@post
                result.onSuccess {
                    queue.prefetch(it)
                    if (!queue.active) pump()
                }.onFailure {
                    queue.keyFetchSettled()
                    if (!queue.active) pump()
                }
            }
        }
    }

    private fun onSpeechIdle() {
        if (!queue.isEmpty()) {
            pump()
            return
        }
        val complete = callbacks.isReplyComplete()
        if (complete &&
            !callbacks.isListening() &&
            callbacks.currentState() == AssistantState.SPEAKING
        ) {
            callbacks.onState(AssistantState.IDLE)
        }
        // Only a naturally drained queue reaches here; a cancel clears the queue and never does.
        if (complete) callbacks.onReplySpoken()
    }

    /** Drops queued and prefetched speech, invalidating any key fetch already in flight. */
    fun cancel() {
        queue.cancel()
        tts.stop()
        callbacks.onSpeakingStopped()
    }

    /** Plays a phrase without touching conversation state, so STT can listen to it. */
    fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) {
        tokens().fetch("tts") { result ->
            handler.post {
                if (disposed) return@post
                result.onSuccess { key ->
                    tts.speak(
                        text,
                        language,
                        VoiceSettings.voiceFor(context, language),
                        VoiceSettings.speed(context),
                        key,
                        object : SonioxTtsEngine.Listener {
                            override fun onSpeakingStarted() = Unit
                            override fun onFinished() = Unit
                            override fun onError(message: String) {
                                EventLog.add("Loopback TTS error: $message")
                            }
                        },
                    )
                }.onFailure { e -> onFailure(e) }
            }
        }
    }

    fun dispose() {
        disposed = true
        cancel()
        handler.removeCallbacksAndMessages(null)
    }

    private fun spokenRepliesEnabled(): Boolean = VoiceSettings.spokenReplies(context)
}
