package dev.jude.assistant.ui.conversation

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
 * ViewModel only exposes the four entry points the screen calls.
 */
internal class ReadScreenController(
    private val session: ConversationSessionPort,
    private val screenCapture: ScreenCaptureGateway,
    private val viewState: MutableStateFlow<ViewState>,
    private val scope: CoroutineScope,
) {

    /** Recomputes the action's availability; also drops a stale capture when the opt-in is off. */
    fun refresh() {
        val enabled = screenCapture.isEnabled()
        val available = enabled && screenCapture.isConnected()
        if (!enabled && session.screenLabel.value != null) session.clearScreen()
        viewState.update {
            if (it.readScreenAvailable == available) it else it.copy(readScreenAvailable = available)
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

    fun confirm() {
        if (!viewState.value.readScreenConfirm) return
        viewState.update { it.copy(readScreenConfirm = false) }
        capture()
    }

    fun dismiss() = viewState.update { it.copy(readScreenConfirm = false) }

    /** Accessibility traversal can block briefly, so the gateway moves it to IO. */
    private fun capture() {
        viewState.update { it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.READING)) }
        scope.launch {
            val result = screenCapture.capture()
            when (result.status) {
                ScreenCaptureStatus.CAPTURED -> {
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

                ScreenCaptureStatus.BLOCKED -> viewState.update {
                    it.copy(
                        screenMessage = ReadScreenMessage(
                            ReadScreenHint.BLOCKED,
                            result.appLabel.ifBlank { result.packageName },
                        ),
                    )
                }

                ScreenCaptureStatus.OWN_APP -> viewState.update {
                    it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.OWN_APP))
                }

                ScreenCaptureStatus.EMPTY -> viewState.update {
                    it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.EMPTY))
                }
            }
        }
    }
}
