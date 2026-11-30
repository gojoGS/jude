package dev.jude.assistant.ui.car

import dev.jude.assistant.conversation.AssistantState
import org.junit.Assert.assertEquals
import org.junit.Test

class CarModeStateTest {

    @Test
    fun `every conversation state maps to one car phase`() {
        val expected = mapOf(
            AssistantState.IDLE to CarPhase.IDLE,
            AssistantState.ARMED to CarPhase.LISTENING,
            AssistantState.CONNECTING to CarPhase.LISTENING,
            AssistantState.LISTENING to CarPhase.LISTENING,
            AssistantState.PAUSED to CarPhase.LISTENING,
            AssistantState.SENDING to CarPhase.THINKING,
            AssistantState.THINKING to CarPhase.THINKING,
            AssistantState.SPEAKING to CarPhase.SPEAKING,
            AssistantState.ERROR to CarPhase.ERROR,
        )
        expected.forEach { (state, phase) ->
            assertEquals(state.name, phase, carModeUi(state).phase)
        }
    }

    @Test
    fun `primary target talks unless a turn is in flight`() {
        assertTalk(AssistantState.IDLE)
        assertTalk(AssistantState.SPEAKING)
        assertTalk(AssistantState.ERROR)
        assertStop(AssistantState.ARMED)
        assertStop(AssistantState.CONNECTING)
        assertStop(AssistantState.LISTENING)
        assertStop(AssistantState.PAUSED)
        assertStop(AssistantState.SENDING)
        assertStop(AssistantState.THINKING)
    }

    private fun assertTalk(state: AssistantState) =
        assertEquals(state.name, CarAction.TALK, carModeUi(state).action)

    private fun assertStop(state: AssistantState) =
        assertEquals(state.name, CarAction.STOP, carModeUi(state).action)
}
