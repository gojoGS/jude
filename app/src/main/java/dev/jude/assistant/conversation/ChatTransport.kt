package dev.jude.assistant.conversation

import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.backend.JudeBackend

/**
 * The reply path's view of the backend: upload, chat, cancel.
 *
 * [JudeBackend] is the only production implementation; the interface exists so the turn's
 * generation and accumulated text can be tested without a socket or a device.
 */
internal interface ChatTransport {

    fun uploadAttachment(attachment: ChatAttachment, onResult: (Result<String>) -> Unit)

    fun chat(
        conversationId: String,
        text: String,
        attachment: ChatAttachment? = null,
        language: String? = null,
        listener: JudeBackend.Listener,
        /** Client-generated id, sent as `requestId` so a retry is not submitted twice. */
        requestId: String? = null,
    )

    fun cancel(conversationId: String)
}
