package dev.jude.assistant.devices

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeClientSlotsTest {

    @Test
    fun `a replaced client may not report after its successor claimed the slot`() {
        val slots = BridgeClientSlots()
        val first = slots.claim()
        assertTrue(slots.isCurrent(first))

        val second = slots.claim()
        // The old client's tail callback lands after the new one connected.
        assertFalse(slots.isCurrent(first))
        assertTrue(slots.isCurrent(second))
    }

    @Test
    fun `reports from the live client are kept`() {
        val slots = BridgeClientSlots()
        val only = slots.claim()
        assertTrue(slots.isCurrent(only))
        assertTrue(slots.isCurrent(only))
    }
}
