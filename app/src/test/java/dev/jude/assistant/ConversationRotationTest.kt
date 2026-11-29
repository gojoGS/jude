package dev.jude.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.jude.contracts.Card


/**
 * The holder's reply wiring without Android: a real [ReplyTurn] and [ConversationState] driven by
 * a fake transport, forwarded exactly as [ConversationHolder] forwards them. Detaching and
 * reattaching the fake UI stands in for a rotation.
 */
class ConversationRotationTest {

    @Test
    fun `a streaming reply survives a detach and reattach`() {
        val state = ConversationState("conv-1")
        val first = RecordingUi()
        state.attach(first)
        val transport = FakeTransport()
        val wiring = ReplyWiring(transport, state)

        wiring.reply.start("Hello", "en")
        assertEquals(1, wiring.reply.turnGeneration)
        assertEquals(AssistantState.SENDING, state.assistantState)
        assertEquals(1, transport.chatCalls)

        // Rotation: the screen detaches, nothing about the turn may change.
        state.detach(first)
        val listener = transport.listener ?: throw AssertionError("no chat listener")
        listener.onStart()
        listener.onDelta("Szia ")
        listener.onDelta("Jude")

        assertEquals("Szia Jude", state.replyTextSnapshot)
        assertEquals(AssistantState.THINKING, state.assistantState)
        assertTrue(wiring.reply.awaiting)
        assertEquals(1, wiring.reply.turnGeneration)

        // The next screen draws the reply that came in while it was gone.
        val second = RecordingUi()
        state.attach(second)
        assertEquals("Szia Jude", second.first<ConversationUiEvent.ReplyDelta>().text)
        assertEquals(
            AssistantState.THINKING,
            second.events.filterIsInstance<ConversationUiEvent.StateChanged>().last().state,
        )

        listener.onDone("Szia Jude")
        assertEquals("Szia Jude", wiring.stored.single())
        assertFalse(wiring.reply.awaiting)
        assertEquals(AssistantState.IDLE, state.assistantState)
        // No new generation was minted and nothing was cancelled by the rotation.
        assertEquals(1, wiring.reply.turnGeneration)
        assertFalse(transport.cancelled)
        assertEquals(1, transport.chatCalls)
    }

    @Test
    fun `a cancellation delivered while detached reaches the reattached screen`() {
        val state = ConversationState("conv-1")
        val first = RecordingUi()
        state.attach(first)
        val transport = FakeTransport()
        val wiring = ReplyWiring(transport, state)

        wiring.reply.start("Hello", "en")
        state.detach(first)
        val listener = transport.listener ?: throw AssertionError("no chat listener")
        listener.onDelta("half")
        listener.onCancelled("half")

        val second = RecordingUi()
        state.attach(second)
        // The cancelled text is stored and the screen is idle; a finished reply is not replayed
        // as a stream, so the transcript loads it from the store instead.
        assertFalse(state.replyStreaming)
        assertEquals(AssistantState.IDLE, state.assistantState)
        assertEquals("half", wiring.stored.single())
        assertTrue(second.events.none { it is ConversationUiEvent.ReplyDelta })
        assertEquals(1, wiring.reply.turnGeneration)
    }

    private class ReplyWiring(
        private val transport: FakeTransport,
        private val state: ConversationState,
    ) {
        val stored = mutableListOf<String>()

        val reply = ReplyTurn(
            backend = { transport },
            callbacks = object : ReplyTurn.Callbacks {
                override fun conversationId(): String = state.activeConversationId

                override fun isActive(): Boolean = true

                override fun onTurnStarted(language: String) = state.beginReply()

                override fun onState(state: AssistantState) =
                    this@ReplyWiring.state.setState(state)

                override fun onDelta(delta: String, text: String) =
                    this@ReplyWiring.state.appendReply(text)

                override fun onCard(card: Card) = Unit

                override fun onActionLog(tool: String, summary: String, ok: Boolean) = Unit

                override fun onFinished(text: String) = finish(text)

                override fun onCancelled(text: String) = finish(text)

                override fun onTool(name: String, running: Boolean) = Unit

                override fun onError(message: String) = Unit

                override fun storeAttachmentId(conversationId: String, id: String): Conversation? =
                    null

                override fun onAttachmentUploaded(
                    attachment: ChatAttachment,
                    conversationId: String,
                ) = Unit

                override fun storeAssistant(
                    conversationId: String,
                    text: String,
                    usage: TurnUsage?,
                ): Conversation? = null

                override fun push(conversation: Conversation?) = Unit
            },
            post = { runnable -> runnable.run() },
        )

        private fun finish(text: String) {
            state.finishReply(text)
            stored += text
            state.setState(AssistantState.IDLE)
        }
    }

    private class FakeTransport : ChatTransport {
        var listener: JudeBackend.Listener? = null
        var chatCalls = 0
        var cancelled = false

        override fun uploadAttachment(
            attachment: ChatAttachment,
            onResult: (Result<String>) -> Unit,
        ) = onResult(Result.success("uploaded"))

        override fun chat(
            conversationId: String,
            text: String,
            attachment: ChatAttachment?,
            language: String?,
            listener: JudeBackend.Listener,
            requestId: String?,
        ) {
            chatCalls++
            this.listener = listener
        }

        override fun cancel(conversationId: String) {
            cancelled = true
        }
    }

    private class RecordingUi : ConversationUi {
        val events = mutableListOf<ConversationUiEvent>()

        override fun onEvent(event: ConversationUiEvent) {
            events += event
        }

        inline fun <reified T : ConversationUiEvent> first(): T =
            events.filterIsInstance<T>().first()
    }
}
