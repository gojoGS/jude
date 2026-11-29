package dev.jude.assistant

import android.content.Context
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import dev.jude.assistant.databinding.ActivityConversationBinding
import dev.jude.contracts.Card


/**
 * Owns the transcript list: the in-memory messages, the adapter, the streaming bubble, and the
 * scroll/follow rules. It never persists anything; the screen decides what to store.
 */
internal class TranscriptView(
    context: Context,
    private val binding: ActivityConversationBinding,
    skin: JudeSkin,
    onOpenAttachment: (AttachmentMeta) -> Unit,
    onRegenerate: (Long) -> Unit = {},
    onOpenConversation: (String) -> Unit = {},
    onOutboxRetry: (String) -> Unit = {},
    onOutboxCancel: (String) -> Unit = {},
    onCancelTimer: (Long) -> Unit = {},
) {

    private val adapter = ConversationAdapter(skin)
    private val messages = mutableListOf<Message>()
    private var nextMessageId = 0L
    private var streamingMessageId: Long? = null

    init {
        adapter.onOpenAttachment = onOpenAttachment
        adapter.onRegenerate = onRegenerate
        adapter.onOpenConversation = onOpenConversation
        adapter.onOutboxRetry = onOutboxRetry
        adapter.onOutboxCancel = onOutboxCancel
        adapter.onCancelTimer = onCancelTimer
        binding.messages.layoutManager = LinearLayoutManager(context).apply { stackFromEnd = true }
        binding.messages.adapter = adapter
        binding.messages.itemAnimator = DefaultItemAnimator().apply {
            addDuration = 180
            changeDuration = 110
        }
        binding.emptyState.alpha = 1f
    }

    /** Direct transcript load: never calls the persisting add path. */
    fun load(conversation: Conversation) {
        messages.clear()
        nextMessageId = 0
        for (stored in conversation.messages) {
            messages.add(
                Message(
                    id = nextMessageId++,
                    fromUser = stored.fromUser,
                    text = stored.text,
                    chip = stored.chip?.let { ActionChip(it.text, it.ok, it.detail, it.conversationId) },
                    attachment = stored.attachment,
                    usage = stored.usage,
                    delivery = stored.delivery,
                    deliveryError = stored.deliveryError,
                    requestId = stored.requestId,
                    card = stored.card,
                ),
            )
        }
        streamingMessageId = null
        // Opening or switching conversations always starts at the newest message.
        submit(follow = true)
    }

    fun add(
        fromUser: Boolean,
        text: String,
        chip: ActionChip? = null,
        attachment: AttachmentMeta? = null,
        usage: TurnUsage? = null,
        requestId: String? = null,
        card: Card? = null,
    ): Long {
        val message = Message(
            nextMessageId++,
            fromUser,
            text,
            chip,
            attachment,
            usage,
            requestId = requestId,
            card = card,
        )
        messages.add(message)
        submit()
        return message.id
    }

    /** Updates the queued turn with [requestId] after a queue, failure, cancel, or retry. */
    fun setDelivery(requestId: String?, delivery: MessageDelivery?, error: String?) {
        if (requestId.isNullOrBlank()) return
        val index = messages.indexOfLast { it.requestId == requestId }
        if (index < 0) return
        val message = messages[index]
        if (message.delivery == delivery && message.deliveryError == error) return
        messages[index] = message.copy(delivery = delivery, deliveryError = error)
        submit()
    }

    fun update(id: Long, text: String, usage: TurnUsage? = null) {
        val index = messages.indexOfFirst { it.id == id }
        if (index < 0) return
        messages[index] = messages[index].copy(text = text, usage = usage)
        submit()
    }

    /** A streamed delta: reuse the streaming bubble, or open one on the first delta. */
    fun stream(text: String): Long {
        val bubble = streamingMessageId
        streamingMessageId = if (bubble == null) {
            add(fromUser = false, text = text)
        } else {
            update(bubble, text)
            bubble
        }
        return streamingMessageId ?: 0L
    }

    fun resetStream() {
        streamingMessageId = null
    }

    /**
     * Attaches a card to the streaming reply, opening an empty bubble when the card arrives before
     * the first delta so the card always sits above the answer.
     */
    fun card(card: Card): Long {
        val bubble = streamingMessageId ?: add(fromUser = false, text = "").also {
            streamingMessageId = it
        }
        val index = messages.indexOfFirst { it.id == bubble }
        if (index >= 0) {
            messages[index] = messages[index].copy(card = card)
            submit()
        }
        return bubble
    }

    /** Regenerate: the next deltas overwrite this existing assistant bubble. */
    fun beginReplacement(id: Long) {
        streamingMessageId = id
        val index = messages.indexOfFirst { it.id == id }
        if (index < 0) return
        messages[index] = messages[index].copy(text = "", usage = null, card = null)
        submit()
    }

    /** The reply ended: write the final text into the streaming bubble (or open one). */
    fun complete(text: String, usage: TurnUsage? = null) {
        val bubble = streamingMessageId
        if (bubble == null && text.isNotBlank()) {
            add(fromUser = false, text = text, usage = usage)
        } else if (bubble != null) {
            update(bubble, text, usage)
        }
    }

    /** Interrupt: keep the partial text visible, then drop the streaming ownership. */
    fun settleStream(text: String, usage: TurnUsage? = null) {
        val bubble = streamingMessageId
        if (bubble != null && text.isNotBlank()) update(bubble, text, usage)
        streamingMessageId = null
    }

    /** Replaces the local badge metadata once the upload returned a backend id. */
    fun replaceLastUserAttachment(attachment: AttachmentMeta) {
        val index = messages.indexOfLast { it.fromUser }
        if (index < 0) return
        messages[index] = messages[index].copy(attachment = attachment)
        submit()
    }

    /** The in-memory transcript, used by regenerate to find the user turn behind a bubble. */
    fun snapshot(): List<Message> = messages.toList()

    /**
     * Publishes the in-memory transcript to the adapter. [follow] is read before submitting
     * because ListAdapter diffs asynchronously: only the committed list describes where the user is.
     */
    fun submit(follow: Boolean = isPinnedToBottom()) {
        adapter.submitList(messages.toList()) {
            if (follow) scrollToNewest()
        }
        binding.emptyState.animate()
            .alpha(if (messages.isEmpty()) 1f else 0f)
            .setDuration(160)
            .start()
    }

    private fun isPinnedToBottom(): Boolean {
        val layoutManager = binding.messages.layoutManager as? LinearLayoutManager ?: return true
        return TranscriptScrollPolicy.shouldFollow(
            lastVisiblePosition = layoutManager.findLastVisibleItemPosition(),
            itemCount = adapter.itemCount,
        )
    }

    /** Called after the diff commit; the post lets the new rows lay out before scrolling. */
    private fun scrollToNewest() {
        binding.messages.post {
            val count = adapter.itemCount
            if (count > 0) binding.messages.scrollToPosition(count - 1)
        }
    }
}
