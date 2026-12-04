package dev.jude.assistant.conversation
import dev.jude.assistant.backend.BackendUnreachableException
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.contracts.Card



/**
 * Owns one assistant reply: the upload-before-chat step, the SSE listener, the accumulated text,
 * and the generation that invalidates callbacks after a switch or a new turn.
 *
 * Rendering, persistence, and speech stay on the screen through [Callbacks]. The invalidation
 * points are unchanged: [start] and [startNow] mint a new generation, the conversation
 * switch/new-turn paths call [invalidate], and a cancelled turn deliberately keeps its
 * generation until the next turn starts, exactly as before.
 *
 * [post] is the main-thread hop, injected so a plain JUnit test can run the turn synchronously.
 */
internal class ReplyTurn(
    private val backend: () -> ChatTransport,
    private val callbacks: Callbacks,
    private val post: (Runnable) -> Unit,
) {

    interface Callbacks {
        /** The active conversation id, captured when the turn starts. */
        fun conversationId(): String

        /** False once the screen is finishing or destroyed; the upload callback must not touch it. */
        fun isActive(): Boolean

        /** A new turn: reset the speech buffer and the streaming bubble. */
        fun onTurnStarted(language: String)

        fun onState(state: AssistantState)

        /** One streamed delta and the full accumulated text. */
        fun onDelta(delta: String, text: String)

        /** A structured card for this reply; drawn above the text, never spoken. */
        fun onCard(card: Card)

        /** A backend write for the user; recorded in the phone's action history. */
        fun onActionLog(tool: String, summary: String, ok: Boolean)

        /** The reply finished; [text] is the full text, including a done-event fallback. */
        fun onFinished(text: String)

        /** The backend cancelled the reply; speech must stop before [onFinished]. */
        fun onCancelled(text: String)

        fun onTool(name: String, running: Boolean)

        /** Cost/tokens reported for the reply; shown as metadata, never spoken. */
        fun onUsage(usage: TurnUsage) {}

        /** Informational transcript line, such as a reset session; never spoken. */
        fun onNotice(text: String, ok: Boolean = true) {}

        /** One earlier conversation the agent recalled; drawn as a chip that opens it. */
        fun onRecall(conversationId: String, title: String, updatedAt: Long, snippet: String) {}

        /** One queued memory suggestion; drawn as a tap-to-accept chip and never spoken. */
        fun onMemorySuggestion(id: Long, key: String, value: String) {}

        fun onError(message: String)

        /** Persist the uploaded file id on the latest user message. */
        fun storeAttachmentId(conversationId: String, id: String): Conversation?

        /** Replace the local badge metadata with the uploaded id. */
        fun onAttachmentUploaded(attachment: ChatAttachment, conversationId: String)

        /** Persist the completed assistant text, with its usage when reported. */
        fun storeAssistant(
            conversationId: String,
            text: String,
            usage: TurnUsage? = null,
        ): Conversation?

        /**
         * The request never reached an HTTP response. Returns true when the caller took ownership
         * (queued the turn or showed its own error), so no generic error is drawn.
         */
        fun onUnreachable(
            requestId: String?,
            userText: String,
            language: String,
            attachment: ChatAttachment?,
        ): Boolean = false

        fun push(conversation: Conversation?)
    }

    private var disposed = false

    /** Invalidates late backend callbacks after the user switches or starts a new conversation. */
    private var generation = 0

    /** Read-only view for the lifecycle test: attach/detach must never mint a generation. */
    internal val turnGeneration: Int get() = generation

    var awaiting = false
        private set
    var complete = true
        private set

    /** Conversation that owns the reply currently streaming, even if the user switches away. */
    var conversationId: String = ""
        private set

    private val text = StringBuilder()

    private var usage: TurnUsage? = null

    /** Set for a regenerate: the assistant turn to rewrite in place, counted from the end. */
    var replaceOrdinal: Int? = null
        private set

    val textSnapshot: String get() = text.toString()

    val reportedUsage: TurnUsage? get() = usage

    /** Starts a turn, uploading a new attachment first when the backend has no id for it yet. */
    fun start(
        userText: String,
        language: String,
        attachment: ChatAttachment? = null,
        replaceOrdinal: Int? = null,
        requestId: String? = null,
    ) {
        callbacks.onTurnStarted(language)
        if (attachment == null || !attachment.id.isNullOrBlank()) {
            startNow(userText, language, attachment, replaceOrdinal, requestId)
            return
        }
        // Store the file on the backend before the turn, so the transcript only needs its id.
        val turn = ++generation
        conversationId = callbacks.conversationId()
        text.setLength(0)
        awaiting = true
        complete = false
        callbacks.onState(AssistantState.SENDING)
        backend().uploadAttachment(attachment) { result ->
            post {
                if (disposed) return@post
                if (!callbacks.isActive()) return@post
                if (turn != generation || !awaiting) return@post
                result.onSuccess { id ->
                    val stored = attachment.copy(id = id)
                    callbacks.push(callbacks.storeAttachmentId(conversationId, id))
                    callbacks.onAttachmentUploaded(stored, conversationId)
                    startNow(userText, language, stored, replaceOrdinal, requestId)
                }.onFailure { e ->
                    awaiting = false
                    complete = true
                    EventLog.add("Attachment upload failed: ${e.message}")
                    if (e is BackendUnreachableException &&
                        callbacks.onUnreachable(requestId, userText, language, attachment)
                    ) {
                        callbacks.onState(AssistantState.IDLE)
                        return@onFailure
                    }
                    callbacks.onError("Could not upload attachment: ${e.message}")
                    callbacks.onState(AssistantState.IDLE)
                }
            }
        }
    }

    private fun startNow(
        userText: String,
        language: String,
        attachment: ChatAttachment?,
        replaceOrdinal: Int? = null,
        requestId: String? = null,
    ) {
        val turn = ++generation
        conversationId = callbacks.conversationId()
        text.setLength(0)
        usage = null
        this.replaceOrdinal = replaceOrdinal
        awaiting = true
        complete = false
        callbacks.onState(AssistantState.SENDING)

        backend().chat(
            conversationId,
            userText,
            attachment,
            language,
            object : JudeBackend.Listener {
                override fun onStart() { post {
                    if (disposed || turn != generation || !awaiting) return@post
                    callbacks.onState(AssistantState.THINKING)
                } }

                override fun onTool(name: String, running: Boolean) { post {
                    if (disposed || turn != generation || !awaiting) return@post
                    callbacks.onTool(name, running)
                } }

                override fun onUsage(usage: TurnUsage) { post {
                    if (disposed || turn != generation || !awaiting) return@post
                    this@ReplyTurn.usage = usage
                    callbacks.onUsage(usage)
                } }

                override fun onNotice(text: String, ok: Boolean) { post {
                    if (disposed || turn != generation || !awaiting) return@post
                    callbacks.onNotice(text, ok)
                } }

                override fun onRecall(
                    conversationId: String,
                    title: String,
                    updatedAt: Long,
                    snippet: String,
                ) { post {
                    if (disposed || turn != generation) return@post
                    callbacks.onRecall(conversationId, title, updatedAt, snippet)
                } }

                override fun onDelta(delta: String) { post {
                    if (disposed || turn != generation || !awaiting) return@post
                    text.append(delta)
                    callbacks.onDelta(delta, text.toString())
                } }

                override fun onCard(card: Card) { post {
                    if (disposed || turn != generation) return@post
                    callbacks.onCard(card)
                } }

                override fun onMemorySuggestion(id: Long, key: String, value: String) { post {
                    if (disposed || turn != generation) return@post
                    callbacks.onMemorySuggestion(id, key, value)
                } }

                override fun onActionLog(tool: String, summary: String, ok: Boolean) { post {
                    if (disposed || turn != generation) return@post
                    callbacks.onActionLog(tool, summary, ok)
                } }

                override fun onDone(text: String) { post {
                    if (disposed || turn != generation) return@post
                    if (this@ReplyTurn.text.isEmpty() && text.isNotEmpty()) this@ReplyTurn.text.append(text)
                    awaiting = false
                    complete = true
                    callbacks.onFinished(this@ReplyTurn.text.toString())
                } }

                override fun onCancelled(text: String) { post {
                    if (disposed || turn != generation) return@post
                    if (this@ReplyTurn.text.isEmpty() && text.isNotEmpty()) this@ReplyTurn.text.append(text)
                    awaiting = false
                    complete = true
                    callbacks.onCancelled(this@ReplyTurn.text.toString())
                } }

                override fun onError(message: String) { post {
                    if (disposed || turn != generation) return@post
                    awaiting = false
                    complete = true
                    EventLog.add("Chat error: $message")
                    callbacks.onError("Could not reach the assistant: $message")
                } }

                override fun onUnreachable(message: String) { post {
                    if (disposed || turn != generation) return@post
                    awaiting = false
                    complete = true
                    EventLog.add("Chat unreachable: $message")
                    if (requestId != null &&
                        callbacks.onUnreachable(requestId, userText, language, attachment)
                    ) {
                        callbacks.onState(AssistantState.IDLE)
                    } else {
                        callbacks.onError("Could not reach the assistant: $message")
                    }
                } }
            },
            requestId = requestId,
        )
    }

    /** Conversation switch or new conversation: every in-flight callback becomes stale. */
    fun invalidate() {
        generation++
    }

    /** Clears the regenerate target after a completed or abandoned replacement. */
    fun clearReplacement() {
        replaceOrdinal = null
    }

    /** User interrupt: drop the turn state and ask the backend to cancel, without a new generation. */
    fun stop() {
        awaiting = false
        complete = true
        backend().cancel(callbacks.conversationId())
    }

    fun clearText() {
        text.setLength(0)
    }

    /** Error paths and developer tests: no turn is in flight any more. */
    fun settle() {
        awaiting = false
        complete = true
    }

    fun dispose() {
        disposed = true
    }
}
