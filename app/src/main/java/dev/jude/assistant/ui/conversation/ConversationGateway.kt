package dev.jude.assistant.ui.conversation

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.conversation.ConversationSync
import dev.jude.assistant.conversation.OutboxWorker
import dev.jude.assistant.platform.AppVisibility
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The process-wide work the old conversation activity did on resume.
 *
 * The screen and the ViewModel call this seam instead of reaching into the sync client or the
 * outbox worker; it owns no state and no coroutine scope.
 */
internal interface ConversationGateway {

    /** Pulls newer backend snapshots; true when the local store changed. */
    suspend fun pullRemote(): Boolean

    /** A resume is one of the outbox retry points; a due turn may already be waiting. */
    fun retryOutbox()

    /** Tells services whether a conversation is on screen, and which one. */
    fun setVisible(conversationId: String?)

    /** No-op used by tests that do not exercise resume or visibility work. */
    companion object {
        val Noop: ConversationGateway = object : ConversationGateway {
            override suspend fun pullRemote(): Boolean = false
            override fun retryOutbox() = Unit
            override fun setVisible(conversationId: String?) = Unit
        }
    }
}

@Singleton
internal class ConversationGatewayImpl @Inject constructor(
    @ApplicationContext context: Context,
    private val sync: ConversationSync,
) : ConversationGateway {

    private val appContext: Context = context.applicationContext

    override suspend fun pullRemote(): Boolean = sync.pullAll()

    override fun retryOutbox() = OutboxWorker.attemptNow(appContext, OUTBOX_REASON)

    override fun setVisible(conversationId: String?) {
        AppVisibility.visible = conversationId != null
        AppVisibility.conversationId = conversationId?.takeIf { it.isNotBlank() }
    }

    private companion object {
        const val OUTBOX_REASON = "screen resume"
    }
}
