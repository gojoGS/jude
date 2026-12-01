package dev.jude.assistant.actions

import dev.jude.assistant.diagnostics.EventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Turns executed phone actions into transcript chips. The conversation screen registers one of
 * these for as long as it is alive, so every mutating action leaves a badge even when its reply
 * lands later.
 */
internal class ActionChipRecorder(
    private val events: ActionEventSource,
    private val scope: CoroutineScope,
    private val conversationId: () -> String,
    private val append: suspend (conversationId: String, chip: ActionChip) -> Unit,
) {

    private val listener: (ActionEvent) -> Unit = { event -> record(event) }

    fun start() {
        events.addListener(listener)
    }

    fun stop() {
        events.removeListener(listener)
    }

    private fun record(event: ActionEvent) {
        val chip = ActionCopy.chip(event) ?: return
        val target = conversationId()
        if (target.isBlank()) return
        scope.launch {
            runCatching { append(target, chip) }
                .onFailure { EventLog.add("Action chip not saved: ${it.message}") }
        }
    }
}
