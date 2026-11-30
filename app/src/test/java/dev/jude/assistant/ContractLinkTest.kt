package dev.jude.assistant

import dev.jude.assistant.actions.PhoneAction
import dev.jude.assistant.actions.ToolPayloads
import dev.jude.contracts.AutomationHook as SharedHook
import dev.jude.contracts.PhoneTools
import dev.jude.contracts.ToolWire
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    fun `every action has a typed args payload on both sides`() {
        for (action in PhoneAction.entries) {
            assertNotNull(action.id, ToolWire.argsSerializer(action.id))
            assertNotNull(action.id, ToolPayloads.args(action.id, JsonObject(emptyMap())))
        }
    }

    @Test
    fun `every data-producing action has a typed result payload`() {
        // Cancelling a reminder is the one tool that answers with a message only.
        val noData = setOf("cancel_reminder")
        for (action in PhoneAction.entries.filter { it.id !in noData }) {
            assertNotNull(action.id, ToolWire.resultSerializer(action.id))
        }
    }
}
