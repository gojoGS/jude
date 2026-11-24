package dev.jude.assistant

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

        /** The reply finished; [text] is the full text, including a done-event fallback. */
        fun onFinished(text: String)

        /** The backend cancelled the reply; speech must stop before [onFinished]. */
        fun onCancelled(text: String)

        fun onTool(name: String, running: Boolean)

        fun onError(message: String)

        /** Persist the uploaded file id on the latest user message. */
        fun storeAttachmentId(conversationId: String, id: String): Conversation?

        /** Replace the local badge metadata with the uploaded id. */
        fun onAttachmentUploaded(attachment: ChatAttachment, conversationId: String)

        /** Persist the completed assistant text. */
        fun storeAssistant(conversationId: String, text: String): Conversation?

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
    var conversationId: String = ConversationStore.INITIAL_ID
        private set

    private val text = StringBuilder()

    val textSnapshot: String get() = text.toString()

    /** Starts a turn, uploading a new attachment first when the backend has no id for it yet. */
    fun start(userText: String, language: String, attachment: ChatAttachment? = null) {
        callbacks.onTurnStarted(language)
        if (attachment == null || !attachment.id.isNullOrBlank()) {
            startNow(userText, language, attachment)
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
                    startNow(userText, language, stored)
                }.onFailure { e ->
                    awaiting = false
                    complete = true
                    EventLog.add("Attachment upload failed: ${e.message}")
                    callbacks.onError("Could not upload attachment: ${e.message}")
                    callbacks.onState(AssistantState.IDLE)
                }
            }
        }
    }

    private fun startNow(userText: String, language: String, attachment: ChatAttachment?) {
        val turn = ++generation
        conversationId = callbacks.conversationId()
        text.setLength(0)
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

                override fun onDelta(delta: String) { post {
                    if (disposed || turn != generation || !awaiting) return@post
                    text.append(delta)
                    callbacks.onDelta(delta, text.toString())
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
            },
        )
    }

    /** Conversation switch or new conversation: every in-flight callback becomes stale. */
    fun invalidate() {
        generation++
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
