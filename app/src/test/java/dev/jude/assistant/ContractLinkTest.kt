package dev.jude.assistant

import dev.jude.contracts.PhoneTools
import dev.jude.contracts.WireEvents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone and the backend share string contracts that no compiler checks: a tool id or an SSE
 * `type` that drifts here fails only at runtime, in front of the user.
 */
class ContractLinkTest {

    @Test
    fun `phone handles exactly the advertised tools`() {
        assertEquals(
            PhoneTools.all.map { it.name }.toSet(),
            PhoneAction.entries.map { it.id }.toSet(),
        )
    }

    @Test
    fun `every action has user copy`() {
        for (action in PhoneAction.entries) {
            assertTrue(action.id, action.settingsLabel.isNotBlank())
            assertTrue(action.id, action.chipLabel.isNotBlank())
            assertTrue(action.id, action.description.isNotBlank())
        }
    }

    @Test
    fun `sse event names match the contract`() {
        assertEquals(WireEvents.ALL, SseEvent.ALL)
    }

    @Test
    fun `tool phases match the contract`() {
        assertEquals(WireEvents.RUNNING, SseEvent.RUNNING)
        assertEquals(WireEvents.FINISHED, SseEvent.FINISHED)
    }
}
