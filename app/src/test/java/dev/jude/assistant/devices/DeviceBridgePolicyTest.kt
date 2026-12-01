package dev.jude.assistant.devices

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceBridgePolicyTest {

    @Test
    fun `a foreground start needs actions and a configured backend`() {
        assertTrue(
            DeviceBridgePolicy.canRun(configured = true, actionsEnabled = true, stopped = false),
        )
        assertFalse(
            DeviceBridgePolicy.canRun(configured = false, actionsEnabled = true, stopped = false),
        )
        assertFalse(
            DeviceBridgePolicy.canRun(configured = true, actionsEnabled = false, stopped = false),
        )
    }

    @Test
    fun `a stop from the notification outranks every automatic start`() {
        assertFalse(
            DeviceBridgePolicy.canRun(configured = true, actionsEnabled = true, stopped = true),
        )
        assertFalse(
            DeviceBridgePolicy.canRunInBackground(
                configured = true,
                actionsEnabled = true,
                backgroundEnabled = true,
                stopped = true,
            ),
        )
    }

    @Test
    fun `a background start also needs the background switch`() {
        assertTrue(
            DeviceBridgePolicy.canRunInBackground(
                configured = true,
                actionsEnabled = true,
                backgroundEnabled = true,
                stopped = false,
            ),
        )
        assertFalse(
            DeviceBridgePolicy.canRunInBackground(
                configured = true,
                actionsEnabled = true,
                backgroundEnabled = false,
                stopped = false,
            ),
        )
        assertFalse(
            DeviceBridgePolicy.canRunInBackground(
                configured = true,
                actionsEnabled = false,
                backgroundEnabled = true,
                stopped = false,
            ),
        )
    }
}
