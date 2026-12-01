package dev.jude.assistant.devices

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceBridgePolicyTest {

    @Test
    fun `a foreground start needs actions and a configured backend`() {
        assertTrue(DeviceBridgePolicy.canRun(configured = true, actionsEnabled = true))
        assertFalse(DeviceBridgePolicy.canRun(configured = false, actionsEnabled = true))
        assertFalse(DeviceBridgePolicy.canRun(configured = true, actionsEnabled = false))
    }

    @Test
    fun `a background start also needs the background switch`() {
        assertTrue(
            DeviceBridgePolicy.canRunInBackground(
                configured = true,
                actionsEnabled = true,
                backgroundEnabled = true,
            ),
        )
        assertFalse(
            DeviceBridgePolicy.canRunInBackground(
                configured = true,
                actionsEnabled = true,
                backgroundEnabled = false,
            ),
        )
        assertFalse(
            DeviceBridgePolicy.canRunInBackground(
                configured = true,
                actionsEnabled = false,
                backgroundEnabled = true,
            ),
        )
    }
}
