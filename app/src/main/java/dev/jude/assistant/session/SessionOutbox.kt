package dev.jude.assistant.session

import android.util.Base64
import dev.jude.assistant.R
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.capture.AttachmentLimits
import dev.jude.assistant.conversation.ConversationUiEvent
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.conversation.OutboxAttachment
import dev.jude.assistant.conversation.OutboxBackoff
import dev.jude.assistant.conversation.OutboxEntry
import dev.jude.assistant.conversation.OutboxQueueResult
import dev.jude.assistant.data.ConversationRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hands a turn that never reached the backend to the persisted outbox and owns its delivery
 * updates, retry, and cancel paths.
 */
internal class SessionOutbox(
    private val conversations: ConversationRepository,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val log: SessionLog,
    private val port: OutboxPort,
    private val events: MutableSharedFlow<ConversationUiEvent>,
    private val strings: SessionStrings,
    private val configured: () -> Boolean,
    private val showError: (String, Boolean) -> Unit,
) {

    /** Copies the turn into the outbox off the main thread, then applies its delivery state. */
    fun queue(
        conversationId: String,
        requestId: String,
        userText: String,
        language: String,
        attachment: ChatAttachment?,
    ) {
        scope.launch {
            val outcome = withContext(io) {
                queueTurn(conversationId, requestId, userText, language, attachment)
            }
            onQueued(outcome, requestId, conversationId)
        }
    }

    /** The transcript's Cancel action on a waiting or failed turn. */
    fun cancel(requestId: String) {
        scope.launch {
            val entry = port.remove(requestId) ?: return@launch
            setDelivery(entry.conversationId, requestId, MessageDelivery.NOT_SENT)
            events.tryEmit(ConversationUiEvent.PendingChanged(requestId, MessageDelivery.NOT_SENT, null))
            port.armNext()
            log.add("Outbox entry cancelled")
        }
    }

    /** The transcript's Retry action on a definitively failed turn. */
    fun retry(requestId: String) {
        scope.launch {
            val entry = port.markForRetry(requestId) ?: return@launch
            setDelivery(entry.conversationId, requestId, MessageDelivery.WAITING)
            events.tryEmit(ConversationUiEvent.PendingChanged(requestId, MessageDelivery.WAITING, null))
            port.attemptNow()
        }
    }

    private enum class QueueOutcome { QUEUED, FULL, ATTACHMENT_FAILED }

    /**
     * Copies a turn into the outbox. Runs off the main thread: an attachment can be several
     * megabytes of Base64. The stored entry keeps the request id the live send already used.
     */
    private suspend fun queueTurn(
        conversationId: String,
        requestId: String,
        userText: String,
        language: String,
        attachment: ChatAttachment?,
    ): QueueOutcome {
        var bytes: ByteArray? = null
        if (attachment != null) {
            if (attachment.base64.isBlank()) return QueueOutcome.ATTACHMENT_FAILED
            bytes = runCatching { Base64.decode(attachment.base64, Base64.NO_WRAP) }.getOrNull()
                ?: return QueueOutcome.ATTACHMENT_FAILED
            if (!AttachmentLimits.withinCap(bytes.size.toLong())) {
                return QueueOutcome.ATTACHMENT_FAILED
            }
        }
        val entry = OutboxEntry(
            id = requestId,
            conversationId = conversationId,
            text = userText.trim(),
            language = language,
            attachment = attachment?.let {
                OutboxAttachment(
                    name = it.name,
                    mime = it.mime,
                    size = it.size,
                    // Replaced with the real path once the write succeeds.
                    path = "",
                )
            },
            createdAt = System.currentTimeMillis(),
            // The live send already counted as the first attempt.
            attempts = 1,
            nextAttemptAt = System.currentTimeMillis() + OutboxBackoff.delayFor(1),
        )
        return when (port.enqueue(entry, bytes)) {
            is OutboxQueueResult.Queued -> QueueOutcome.QUEUED
            OutboxQueueResult.Full -> QueueOutcome.FULL
            OutboxQueueResult.AttachmentFailed -> QueueOutcome.ATTACHMENT_FAILED
        }
    }

    private fun onQueued(outcome: QueueOutcome, requestId: String, conversationId: String) {
        when (outcome) {
            QueueOutcome.QUEUED -> {
                log.add("Turn queued in the outbox")
                setDelivery(conversationId, requestId, MessageDelivery.WAITING)
                events.tryEmit(
                    ConversationUiEvent.PendingChanged(requestId, MessageDelivery.WAITING, null),
                )
                if (configured()) port.armNext()
            }
            QueueOutcome.FULL -> showError(strings.get(R.string.outbox_full), true)
            QueueOutcome.ATTACHMENT_FAILED ->
                showError(strings.get(R.string.outbox_attachment_failed), false)
        }
    }

    private fun setDelivery(conversationId: String, requestId: String, delivery: MessageDelivery) {
        scope.launch {
            conversations.setDelivery(conversationId, requestId, delivery, null)
                ?.let { conversations.push(it) }
        }
    }
}
