package dev.jude.assistant

import dev.jude.assistant.actions.ActionEvent
import dev.jude.assistant.actions.ActionEventBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Pins the [ActionEventBus] delivery contract on the JVM. [ActionEvents] adds only the main looper
 * hop, so the fan-out semantics are testable without Robolectric or a device.
 */
class ActionEventBusTest {

    private val timerSet = ActionEvent(tool = "set_timer", ok = true, message = "Timer set")
    private val alarmSet = ActionEvent(tool = "set_alarm", ok = true, message = "Alarm set")

    @Test
    fun `every registered listener receives the same event in registration order`() {
        val bus = ActionEventBus()
        val order = mutableListOf<String>()
        val events = mutableListOf<ActionEvent>()
        val first: (ActionEvent) -> Unit = { event ->
            order += "first"
            events += event
        }
        val second: (ActionEvent) -> Unit = { event ->
            order += "second"
            events += event
        }
        bus.add(first)
        bus.add(second)

        bus.dispatch(timerSet)

        assertEquals(listOf("first", "second"), order)
        assertEquals(2, events.size)
        assertSame(timerSet, events[0])
        assertSame(timerSet, events[1])
    }

    @Test
    fun `removing one listener leaves the other`() {
        val bus = ActionEventBus()
        val fired = mutableListOf<String>()
        val first: (ActionEvent) -> Unit = { fired += "first" }
        val second: (ActionEvent) -> Unit = { fired += "second" }
        bus.add(first)
        bus.add(second)

        bus.remove(first)
        bus.dispatch(timerSet)

        assertEquals(listOf("second"), fired)
        assertEquals(1, bus.size)
    }

    @Test
    fun `a listener removed during delivery still receives the event in flight`() {
        val bus = ActionEventBus()
        val fired = mutableListOf<String>()
        lateinit var second: (ActionEvent) -> Unit
        val first: (ActionEvent) -> Unit = {
            fired += "first"
            bus.remove(second)
        }
        second = { fired += "second" }
        bus.add(first)
        bus.add(second)

        bus.dispatch(timerSet)
        assertEquals(listOf("first", "second"), fired)

        // The removal took effect for the next event, which is the whole point of the snapshot.
        fired.clear()
        bus.dispatch(alarmSet)
        assertEquals(listOf("first"), fired)
    }

    @Test
    fun `a listener added during delivery starts with the next event`() {
        val bus = ActionEventBus()
        val fired = mutableListOf<String>()
        val late: (ActionEvent) -> Unit = { fired += "late" }
        val first: (ActionEvent) -> Unit = {
            fired += "first"
            bus.add(late)
        }
        bus.add(first)

        bus.dispatch(timerSet)
        assertEquals(listOf("first"), fired)

        fired.clear()
        bus.dispatch(alarmSet)
        assertEquals(listOf("first", "late"), fired)
    }

    @Test
    fun `a throwing listener does not stop the others`() {
        val failures = mutableListOf<Throwable>()
        val bus = ActionEventBus { failures += it }
        val fired = mutableListOf<String>()
        bus.add { fired += "before" }
        bus.add { error("boom") }
        bus.add { fired += "after" }

        bus.dispatch(timerSet)

        assertEquals(listOf("before", "after"), fired)
        assertEquals(1, failures.size)
        assertEquals("boom", failures.single().message)
    }

    @Test
    fun `the registry is empty after the listeners are removed`() {
        val bus = ActionEventBus()
        val first: (ActionEvent) -> Unit = { }
        val second: (ActionEvent) -> Unit = { }
        bus.add(first)
        bus.add(second)
        // A re-add of the same instance is one registration, so add/remove pairs cannot drift.
        bus.add(first)
        assertEquals(2, bus.size)

        bus.remove(first)
        bus.remove(second)

        assertEquals(0, bus.size)
        // Removing twice is a no-op rather than an error.
        bus.remove(second)
        assertEquals(0, bus.size)
    }
}
