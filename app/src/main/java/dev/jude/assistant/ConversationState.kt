package dev.jude.assistant

import dev.jude.contracts.Card


/** One thing the attached screen must draw; every event is safe to receive at any time. */
internal sealed interface ConversationUiEvent {

    /** Cached `/health` answer, or null before the first probe of this screen. */
    data class Reachable(val reachable: Boolean?) : ConversationUiEvent

    data class StateChanged(val state: AssistantState) : ConversationUiEvent

    data class ModeChanged(val text: Boolean, val animate: Boolean) : ConversationUiEvent

    /** Label under the busy dots: Sending, Thinking, Transcribing, or a tool status. */
    data class Busy(val label: String) : ConversationUiEvent

    data class Partial(val text: String) : ConversationUiEvent

    /** A one-off hint override, such as "nothing heard", that outlives the state change. */
    data class Notice(val text: String) : ConversationUiEvent

    /** A notice persisted as a transcript chip, such as "Session reset". */
    data class TranscriptNotice(val text: String) : ConversationUiEvent

    /** A transcript chip with its own tap target, such as a recalled conversation. */
    data class TranscriptChip(val chip: ActionChip) : ConversationUiEvent

    /** A structured card for the reply in flight; attached above its streaming text. */
    data class TranscriptCardEvent(val card: Card) : ConversationUiEvent

    data class Failed(val message: String, val offline: Boolean) : ConversationUiEvent

    data object ReplyStarted : ConversationUiEvent

    /** Rewrite the bubble with this id instead of opening a new one (regenerate). */
    data class RegenerateStarted(val messageId: Long) : ConversationUiEvent

    data class ReplyDelta(val text: String) : ConversationUiEvent

    data class ReplyFinished(
        val text: String,
        val usage: TurnUsage? = null,
    ) : ConversationUiEvent

    data class ReplySettled(
        val text: String,
        val usage: TurnUsage? = null,
    ) : ConversationUiEvent

    data class UserTurn(
        val text: String,
        val attachment: AttachmentMeta?,
        val requestId: String? = null,
    ) : ConversationUiEvent

    /** Delivery state of a queued user turn changed (waiting, failed, or cancelled). */
    data class PendingChanged(
        val requestId: String,
        val delivery: MessageDelivery?,
        val error: String? = null,
    ) : ConversationUiEvent

    data class AttachmentUploaded(val attachment: AttachmentMeta) : ConversationUiEvent

    data object PendingAttachmentChanged : ConversationUiEvent

    /** One on-demand screen read is attached to the next turn; [appLabel] names its source app. */
    data class ScreenAttached(val appLabel: String) : ConversationUiEvent

    /** The attached screen text was used, dismissed, or dropped with its turn. */
    data object ScreenCleared : ConversationUiEvent

    data class Level(val level: Float) : ConversationUiEvent

    data class DictationUi(val active: Boolean) : ConversationUiEvent

    data class DictationPartial(val merged: String) : ConversationUiEvent

    data class DictationFinished(val merged: String?) : ConversationUiEvent

    data object DictationFinishing : ConversationUiEvent
}

/** The screen half of the holder: a single funnel so attach/detach has nothing to enumerate. */
internal fun interface ConversationUi {
    fun onEvent(event: ConversationUiEvent)
}

/**
 * The conversation's user-visible state, held by [ConversationHolder] instead of the activity.
 *
 * A screen attaches when it starts and detaches when it stops. Anything that happens while no
 * screen is attached still lands here, and [attach] replays the current state so the next screen
 * draws the same streaming text, status, and mode. Rendering stays in the screen: this class never
 * touches a view and has no Android types, so a plain JUnit test can drive a rotation.
 */
internal class ConversationState(initialConversationId: String) {

    /** Local history id, sent to the backend as the conversation id. */
    var activeConversationId: String = initialConversationId
        private set

    var assistantState: AssistantState = AssistantState.IDLE
        private set

    /** Live voice transcript, kept so a rotated screen shows the words already spoken. */
    var partial: String = ""
        private set

    /** Busy label under the dots; only meaningful in SENDING and THINKING. */
    var busyStatus: String = ""
        private set

    /** Bottom bar shows the composer instead of the orb. */
    var textMode: Boolean = false
        private set

    var devTestsShown: Boolean = false
        private set

    var backendReachable: Boolean? = null
        private set

    /** True while the error on screen is the "laptop offline" block, so a probe can clear it. */
    var offlineBlocked: Boolean = false
        private set

    /** The error copy currently on screen; null unless [assistantState] is ERROR. */
    var error: String? = null
        private set

    /** A one-off hint below the orb that replaced the state's own hint. */
    var notice: String? = null
        private set

    /** True while a reply is streaming into the transcript; false before a turn or after it ends. */
    var replyStreaming: Boolean = false
        private set

    /** App label of the one-turn screen capture currently attached, or null when none is. */
    var screenLabel: String? = null
        private set

    private val replyText = StringBuilder()

    /** Full text streamed so far; the transcript writes it only when the reply finishes. */
    val replyTextSnapshot: String get() = replyText.toString()

    private var ui: ConversationUi? = null

    fun attach(newUi: ConversationUi) {
        ui = newUi
        render(newUi)
    }

    fun detach(oldUi: ConversationUi) {
        if (ui === oldUi) ui = null
    }

    /** Controllers report through the holder; with no screen attached the event is simply dropped. */
    fun emit(event: ConversationUiEvent) {
        ui?.onEvent(event)
    }

    /**
     * Restores the process-death bundle into a fresh holder. A turn that was in flight cannot
     * survive process death, so its live states collapse to IDLE and the text they owned is
     * dropped; a finished error or hint is still worth showing.
     */
    fun restore(saved: ConversationSaved) {
        saved.activeConversationId?.let { activeConversationId = it }
        val live = saved.assistantState.isLive()
        assistantState = if (live) AssistantState.IDLE else saved.assistantState
        partial = if (live) "" else saved.partial
        busyStatus = if (assistantState == AssistantState.SENDING ||
            assistantState == AssistantState.THINKING
        ) {
            saved.busyStatus
        } else {
            ""
        }
        textMode = saved.textMode
        devTestsShown = saved.devTestsShown
        backendReachable = saved.backendReachable
        offlineBlocked = !live && saved.offlineBlocked
        error = if (live) null else saved.error
        notice = if (live) null else saved.notice
    }

    fun setState(newState: AssistantState) {
        assistantState = newState
        error = null
        notice = null
        if (newState == AssistantState.IDLE) offlineBlocked = false
        emit(ConversationUiEvent.StateChanged(newState))
    }

    fun setPartial(text: String) {
        partial = text
        emit(ConversationUiEvent.Partial(text))
    }

    fun setBusy(label: String) {
        busyStatus = label
        emit(ConversationUiEvent.Busy(label))
    }

    /** Records the label the screen will derive from a state change, without drawing it twice. */
    fun adoptBusy(label: String) {
        busyStatus = label
    }

    fun showNotice(text: String) {
        notice = text
        emit(ConversationUiEvent.Notice(text))
    }

    fun showError(message: String, offline: Boolean = false) {
        assistantState = AssistantState.ERROR
        error = message
        notice = null
        offlineBlocked = offline
        emit(ConversationUiEvent.Failed(message, offline))
    }

    fun setTextMode(text: Boolean, animate: Boolean = true) {
        textMode = text
        emit(ConversationUiEvent.ModeChanged(text, animate))
    }

    fun markDevTestsShown() {
        devTestsShown = true
    }

    /** Attaches a screen read and draws its persistent banner for the next turn. */
    fun setScreen(label: String) {
        screenLabel = label
        emit(ConversationUiEvent.ScreenAttached(label))
    }

    /** Drops the banner and the text with it; the holder owns the captured text itself. */
    fun clearScreen() {
        if (screenLabel == null) return
        screenLabel = null
        emit(ConversationUiEvent.ScreenCleared)
    }

    fun setReachable(reachable: Boolean) {
        backendReachable = reachable
        emit(ConversationUiEvent.Reachable(reachable))
    }

    /** Endpoint changed in Settings: the cached health answer no longer describes this backend. */
    fun clearReachable() {
        backendReachable = null
        emit(ConversationUiEvent.Reachable(null))
    }

    fun setActiveConversationId(id: String) {
        activeConversationId = id
    }

    /** A new reply owns the stream and the transcript bubble. */
    fun beginReply(replaceMessageId: Long? = null) {
        replyText.setLength(0)
        replyStreaming = true
        if (replaceMessageId != null) {
            emit(ConversationUiEvent.RegenerateStarted(replaceMessageId))
        } else {
            emit(ConversationUiEvent.ReplyStarted)
        }
    }

    /** [text] is the full accumulated reply, not the delta. */
    fun appendReply(text: String) {
        replyText.setLength(0)
        replyText.append(text)
        emit(ConversationUiEvent.ReplyDelta(text))
    }

    fun finishReply(text: String, usage: TurnUsage? = null) {
        replyStreaming = false
        replyText.setLength(0)
        emit(ConversationUiEvent.ReplyFinished(text, usage))
    }

    /** Interrupt: keep the partial bubble visible on the current screen, stop streaming. */
    fun settleReply(text: String, usage: TurnUsage? = null) {
        replyStreaming = false
        replyText.setLength(0)
        emit(ConversationUiEvent.ReplySettled(text, usage))
    }

    private fun render(target: ConversationUi) {
        target.onEvent(ConversationUiEvent.Reachable(backendReachable))
        target.onEvent(ConversationUiEvent.StateChanged(assistantState))
        target.onEvent(ConversationUiEvent.ModeChanged(textMode, animate = false))
        if (assistantState == AssistantState.SENDING || assistantState == AssistantState.THINKING) {
            target.onEvent(ConversationUiEvent.Busy(busyStatus))
        }
        if (partial.isNotEmpty()) target.onEvent(ConversationUiEvent.Partial(partial))
        if (replyStreaming && replyText.isNotEmpty()) {
            target.onEvent(ConversationUiEvent.ReplyDelta(replyText.toString()))
        }
        error?.let { target.onEvent(ConversationUiEvent.Failed(it, offlineBlocked)) }
        notice?.let { target.onEvent(ConversationUiEvent.Notice(it)) }
        screenLabel?.let { target.onEvent(ConversationUiEvent.ScreenAttached(it)) }
    }
}

/** True while the turn owns a socket, a capture, or the mic: none of that survives the process. */
internal fun AssistantState.isLive(): Boolean = when (this) {
    AssistantState.ARMED,
    AssistantState.CONNECTING,
    AssistantState.LISTENING,
    AssistantState.PAUSED,
    AssistantState.SENDING,
    AssistantState.THINKING,
    AssistantState.SPEAKING,
    -> true
    AssistantState.IDLE, AssistantState.ERROR -> false
}
