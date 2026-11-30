package dev.jude.assistant.ui.conversation

import dev.jude.assistant.capture.ScreenCaptureResult
import dev.jude.assistant.capture.ScreenCaptureStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Read screen action: availability, the ask-every-time gate, the capture itself, and the one
 * message the orb hint shows afterwards.
 *
 * Split from the ViewModel because it is a self-contained flow with its own status vocabulary; the
 * ViewModel only exposes the entry points the screen calls. [acceptStaged] is the Quick Settings
 * tile path: the capture already happened in another app, so it only gates, confirms, and attaches.
 */
internal class ReadScreenController(
    private val session: ConversationSessionPort,
    private val screenCapture: ScreenCaptureGateway,
    private val viewState: MutableStateFlow<ViewState>,
    private val scope: CoroutineScope,
) {

    /** A tile capture waiting for the ask-every-time answer; never persisted. */
    private var staged: ScreenCaptureResult? = null

    /** Recomputes the action's availability; also drops a stale capture when the opt-in is off. */
    fun refresh() {
        val enabled = screenCapture.isEnabled()
        val available = enabled && screenCapture.isConnected()
        if (!enabled) {
            staged = null
            if (session.screenLabel.value != null) session.clearScreen()
        }
        val confirm = viewState.value.readScreenConfirm && enabled
        viewState.update {
            if (it.readScreenAvailable == available && it.readScreenConfirm == confirm) {
                it
            } else {
                it.copy(readScreenAvailable = available, readScreenConfirm = confirm)
            }
        }
    }

    /** The Read screen tap: availability first, then busy, then the ask-every-time gate. */
    fun read() {
        if (!screenCapture.isEnabled() || !screenCapture.isConnected()) {
            viewState.update { it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.OFF)) }
            refresh()
            return
        }
        if (session.busy) {
            viewState.update { it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.BUSY)) }
            return
        }
        if (!screenCapture.askEveryTime()) {
            capture()
            return
        }
        viewState.update { it.copy(readScreenConfirm = true) }
    }

    /**
     * A capture handed over by the Quick Settings tile. It was taken before Jude came forward, so
     * there is nothing left to read: ask first if configured, otherwise attach it directly.
     */
    fun acceptStaged(result: ScreenCaptureResult) {
        if (!screenCapture.isEnabled() || !screenCapture.isConnected()) {
            viewState.update { it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.OFF)) }
            refresh()
            return
        }
        if (result.status == ScreenCaptureStatus.CAPTURED && screenCapture.askEveryTime()) {
            staged = result
            viewState.update { it.copy(readScreenConfirm = true) }
            return
        }
        showResult(result)
    }

    fun confirm() {
        if (!viewState.value.readScreenConfirm) return
        viewState.update { it.copy(readScreenConfirm = false) }
        val pending = staged
        staged = null
        if (pending != null) attach(pending) else capture()
    }

    /** Declining the confirmation discards a staged tile capture as well as a live read. */
    fun dismiss() {
        staged = null
        viewState.update { it.copy(readScreenConfirm = false) }
    }

    /** Accessibility traversal can block briefly, so the gateway moves it to IO. */
    private fun capture() {
        viewState.update { it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.READING)) }
        scope.launch {
            showResult(screenCapture.capture())
        }
    }

    private fun showResult(result: ScreenCaptureResult) {
        if (result.status == ScreenCaptureStatus.CAPTURED) {
            attach(result)
            return
        }
        val message = when (result.status) {
            ScreenCaptureStatus.BLOCKED -> ReadScreenMessage(
                ReadScreenHint.BLOCKED,
                result.appLabel.ifBlank { result.packageName },
            )

            ScreenCaptureStatus.OWN_APP -> ReadScreenMessage(ReadScreenHint.OWN_APP)
            ScreenCaptureStatus.EMPTY -> ReadScreenMessage(ReadScreenHint.EMPTY)
            ScreenCaptureStatus.CAPTURED -> return
        }
        viewState.update { it.copy(screenMessage = message) }
    }

    private fun attach(result: ScreenCaptureResult) {
        val attached = session.attachScreen(result)
        viewState.update {
            it.copy(
                screenMessage = if (attached) {
                    ReadScreenMessage(ReadScreenHint.ATTACHED, result.appLabel)
                } else {
                    ReadScreenMessage(ReadScreenHint.BUSY)
                },
            )
        }
    }
}
