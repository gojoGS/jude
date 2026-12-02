package dev.jude.assistant.ui.conversation

import android.app.Activity
import android.net.Uri
import dev.jude.assistant.capture.ScreenCaptureResult
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationUiEvent
import dev.jude.assistant.conversation.Message
import dev.jude.assistant.conversation.RegenerateTargets
import dev.jude.assistant.session.AssistantSession
import dev.jude.assistant.session.AssistantUiState
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The session surface the ViewModel needs.
 *
 * The production adapter forwards to the application-scoped [AssistantSession]; tests supply a
 * fake. The ViewModel never constructs an engine, never owns the turn, and never keeps a screen
 * reference past a call.
 */
internal interface ConversationSessionPort :
    ConversationPortTurnCommands,
    ConversationPortQueueCommands,
    ConversationPortDevCommands {

    val state: StateFlow<AssistantUiState>

    val events: SharedFlow<ConversationUiEvent>

    val listening: Boolean

    val devTestsShown: Boolean

    /** App whose visible text is attached to the next turn, or null. */
    val screenLabel: StateFlow<String?>

    /** True while the session still owns a reply; a remote pull must not reload under it. */
    val replyAwaiting: Boolean

    /** The conversation that owns the streaming reply, even after the screen switches away. */
    val replyConversationId: String
        get() = state.value.conversationId

    /** True while a turn, reply, dictation, or speech is in flight. */
    val busy: Boolean

    /** False when no backend URL/token is saved. */
    val isConfigured: Boolean
}

/** Turn and mode commands; one call each, forwarded verbatim. */
internal interface ConversationPortTurnCommands {

    fun sendTyped(text: String)

    fun canSend(text: String): Boolean

    fun stopEverything()

    fun cancelVoiceTurn()

    fun stopListening()

    fun pauseListening()

    fun resumeListening()

    fun startListening()

    fun startDictation(base: String)

    fun stopDictation()

    fun cancelDictation()

    fun setTextMode(text: Boolean, animate: Boolean)

    fun toggleTextMode(): Boolean

    fun setActiveConversationId(id: String)

    suspend fun newConversation(): Conversation

    /** Drops the attached screen text at the user's request. */
    fun clearScreen()

    /** Attaches one capture to the next turn; false when the session is busy. */
    fun attachScreen(result: ScreenCaptureResult): Boolean

    /** Whether the conversation screen is in front; hands-free never opens the mic behind it. */
    fun setConversationVisible(visible: Boolean)
}

/** Transcript and attachment commands. */
internal interface ConversationPortQueueCommands {

    fun retryQueued(requestId: String)

    fun cancelQueued(requestId: String)

    fun regenerate(assistantId: Long, messages: List<Message>): Boolean

    fun clearAttachment()

    fun chooseAttachment(launch: (Array<String>) -> Unit)

    /** Loads the picked document bytes into the pending attachment. */
    fun loadAttachment(uri: Uri)

    /** Downloads (when needed) and opens an attachment with an external viewer. */
    fun openAttachment(activity: Activity, attachment: AttachmentMeta)
}

/** Reachability probing and the developer voice tests. */
internal interface ConversationPortDevCommands {

    fun probe(onResult: (Boolean) -> Unit)

    fun onProbeResult(reachable: Boolean)

    fun blockForOffline()

    /** Rebuilds the clients after Settings changed the endpoint; false when nothing changed. */
    fun refreshEnginesIfEndpointChanged(): Boolean

    /** Drops the cached reachability answer so the next probe decides the hint. */
    fun clearReachability()

    fun markDevTestsShown()

    fun setSpeechLanguage(language: String)

    fun speak(text: String, language: String, explicit: Boolean)

    fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit)

    fun settleReply()

    fun showError(message: String)
}

/** Forwards every port call to the process-scoped session. */
internal class AssistantSessionPort(private val session: AssistantSession) : ConversationSessionPort {

    override val state: StateFlow<AssistantUiState> get() = session.state

    override val events: SharedFlow<ConversationUiEvent> get() = session.events

    override val listening: Boolean get() = session.listening

    override val devTestsShown: Boolean get() = session.devTestsShown

    override val screenLabel: StateFlow<String?> get() = session.screenLabel

    override val replyAwaiting: Boolean get() = session.replyAwaiting

    override val replyConversationId: String get() = session.replyConversationId

    override val busy: Boolean get() = session.busy

    override val isConfigured: Boolean get() = session.isConfigured

    override fun sendTyped(text: String) = session.sendTyped(text)

    override fun canSend(text: String): Boolean = session.canSend(text)

    override fun stopEverything() = session.stopEverything()

    override fun cancelVoiceTurn() = session.cancelVoiceTurn()

    override fun stopListening() = session.stopListening()

    override fun pauseListening() = session.pauseListening()

    override fun resumeListening() = session.resumeListening()

    override fun startListening() = session.startListening()

    override fun startDictation(base: String) = session.startDictation(base)

    override fun stopDictation() = session.stopDictation()

    override fun cancelDictation() = session.cancelDictation()

    override fun chooseAttachment(launch: (Array<String>) -> Unit) = session.chooseAttachment(launch)

    override fun setTextMode(text: Boolean, animate: Boolean) = session.setTextMode(text, animate)

    override fun toggleTextMode(): Boolean = session.toggleTextMode()

    override fun setActiveConversationId(id: String) = session.setActiveConversationId(id)

    override suspend fun newConversation(): Conversation = session.newConversation()

    override fun clearScreen() = session.clearScreen()

    override fun attachScreen(result: ScreenCaptureResult): Boolean =
        session.attachScreen(result)

    override fun setConversationVisible(visible: Boolean) =
        session.setConversationVisible(visible)

    override fun retryQueued(requestId: String) = session.retryQueued(requestId)

    override fun cancelQueued(requestId: String) = session.cancelQueued(requestId)

    override fun regenerate(assistantId: Long, messages: List<Message>): Boolean {
        val target = RegenerateTargets.find(messages, assistantId) ?: return false
        return session.regenerate(target.assistantOrdinalFromEnd, messages)
    }

    override fun probe(onResult: (Boolean) -> Unit) = session.probe(onResult)

    override fun onProbeResult(reachable: Boolean) = session.onProbeResult(reachable)

    override fun blockForOffline() = session.blockForOffline()

    override fun refreshEnginesIfEndpointChanged(): Boolean =
        session.refreshEnginesIfEndpointChanged()

    override fun clearReachability() = session.clearReachability()

    override fun markDevTestsShown() = session.markDevTestsShown()

    override fun setSpeechLanguage(language: String) = session.setSpeechLanguage(language)

    override fun speak(text: String, language: String, explicit: Boolean) =
        session.speak(text, language, explicit)

    override fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) =
        session.playPhrase(text, language, onFailure)

    override fun settleReply() = session.settleReply()

    override fun showError(message: String) = session.showError(message)

    override fun clearAttachment() = session.clearAttachment()

    override fun loadAttachment(uri: Uri) = session.loadAttachment(uri)

    override fun openAttachment(activity: Activity, attachment: AttachmentMeta) =
        session.openAttachment(activity, attachment)
}
