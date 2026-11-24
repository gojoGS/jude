package dev.jude.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationStateTest {

    @Test
    fun `attach replays state and mode in a drawable order`() {
        val state = ConversationState("conv-1")
        state.setState(AssistantState.IDLE)
        state.setPartial("half a sentence")
        state.setTextMode(true)
        state.markDevTestsShown()

        val ui = RecordingUi()
        state.attach(ui)

        assertEquals(AssistantState.IDLE, ui.first<ConversationUiEvent.StateChanged>().state)
        assertTrue(ui.first<ConversationUiEvent.ModeChanged>().text)
        assertFalse(ui.first<ConversationUiEvent.ModeChanged>().animate)
        assertEquals("half a sentence", ui.first<ConversationUiEvent.Partial>().text)
        assertTrue(state.devTestsShown)
    }

    @Test
    fun `a delta delivered while detached is replayed to the next screen`() {
        val state = ConversationState("conv-1")
        val first = RecordingUi()
        state.attach(first)
        state.beginReply()
        state.appendReply("Hello ")

        state.detach(first)
        state.appendReply("Hello world")
        state.setState(AssistantState.SPEAKING)

        val second = RecordingUi()
        state.attach(second)

        assertEquals("Hello world", state.replyTextSnapshot)
        assertEquals("Hello world", second.first<ConversationUiEvent.ReplyDelta>().text)
        assertEquals(
            AssistantState.SPEAKING,
            second.first<ConversationUiEvent.StateChanged>().state,
        )
        // The old screen must not keep receiving events after it detached.
        assertTrue(
            first.events.none {
                it is ConversationUiEvent.StateChanged && it.state == AssistantState.SPEAKING
            },
        )
    }

    @Test
    fun `a partial delivered while detached is not dropped`() {
        val state = ConversationState("conv-1")
        val first = RecordingUi()
        state.attach(first)
        state.detach(first)

        state.setPartial("szia")

        val second = RecordingUi()
        state.attach(second)
        assertEquals("szia", state.partial)
        assertEquals("szia", second.first<ConversationUiEvent.Partial>().text)
    }

    @Test
    fun `detach only clears the screen that owns the attachment`() {
        val state = ConversationState("conv-1")
        val first = RecordingUi()
        val second = RecordingUi()
        state.attach(first)
        state.attach(second)
        state.detach(first)

        state.setPartial("kept")
        assertEquals(1, second.count<ConversationUiEvent.Partial>())
    }

    @Test
    fun `process death restore keeps finished values and drops live ones`() {
        val state = ConversationState("conv-1")
        state.restore(
            ConversationSaved(
                activeConversationId = "conv-9",
                assistantState = AssistantState.SPEAKING,
                partial = "unfinished words",
                busyStatus = "Thinking",
                textMode = true,
                devTestsShown = true,
                backendReachable = false,
            ),
        )

        assertEquals("conv-9", state.activeConversationId)
        assertEquals(AssistantState.IDLE, state.assistantState)
        assertEquals("", state.partial)
        assertEquals("", state.busyStatus)
        assertFalse(state.offlineBlocked)
        assertTrue(state.textMode)
        assertTrue(state.devTestsShown)
        assertEquals(false, state.backendReachable)
    }

    @Test
    fun `process death restore keeps a finished error`() {
        val state = ConversationState("conv-1")
        state.restore(
            ConversationSaved(
                assistantState = AssistantState.ERROR,
                error = "Laptop offline",
                offlineBlocked = true,
            ),
        )

        assertEquals(AssistantState.ERROR, state.assistantState)
        assertEquals("Laptop offline", state.error)
        assertTrue(state.offlineBlocked)
    }

    @Test
    fun `an idle probe clears the offline block`() {
        val state = ConversationState("conv-1")
        state.restore(
            ConversationSaved(
                assistantState = AssistantState.ERROR,
                error = "Laptop offline",
                offlineBlocked = true,
            ),
        )

        state.setState(AssistantState.IDLE)
        assertFalse(state.offlineBlocked)
        assertNull(state.error)
    }

    private class RecordingUi : ConversationUi {
        val events = mutableListOf<ConversationUiEvent>()

        override fun onEvent(event: ConversationUiEvent) {
            events += event
        }

        inline fun <reified T : ConversationUiEvent> first(): T =
            events.filterIsInstance<T>().first()

        inline fun <reified T : ConversationUiEvent> count(): Int =
            events.count { it is T }
    }
}
