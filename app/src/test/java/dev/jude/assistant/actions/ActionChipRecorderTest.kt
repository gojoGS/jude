package dev.jude.assistant.actions

import dev.jude.contracts.CalendarWriteResult
import dev.jude.contracts.ConfirmationResult
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ActionChipRecorderTest {

    @Test
    fun `an executed action is appended to the active conversation`() = runTest {
        val source = FakeSource()
        val writes = mutableListOf<Pair<String, ActionChip>>()
        val recorder = ActionChipRecorder(
            events = source,
            scope = this,
            conversationId = { "conv-1" },
            append = { id, chip -> writes += id to chip },
        )

        recorder.start()
        source.emit(
            ActionEvent(
                tool = "update_event",
                ok = true,
                message = "Event updated",
                data = ToolPayloads.encodeResult(CalendarWriteResult(title = "Dentist")),
            ),
        )
        advanceUntilIdle()

        assertEquals("conv-1", writes.single().first)
        assertEquals("Event changed · Dentist", writes.single().second.text)
        assertTrue(writes.single().second.ok)
    }

    @Test
    fun `a declined confirmation becomes a declined chip`() = runTest {
        val source = FakeSource()
        val writes = mutableListOf<ActionChip>()
        val recorder = ActionChipRecorder(
            events = source,
            scope = this,
            conversationId = { "conv-1" },
            append = { _, chip -> writes += chip },
        )

        recorder.start()
        source.emit(
            ActionEvent(
                tool = "request_confirmation",
                ok = true,
                message = "The user declined \"File bug\".",
                data = ToolPayloads.encodeResult(
                    ConfirmationResult(allowed = false, declined = true, title = "File bug"),
                ),
            ),
        )
        advanceUntilIdle()

        assertEquals("Declined · File bug", writes.single().text)
        assertFalse(writes.single().ok)
    }

    @Test
    fun `a pure read never leaves a chip`() = runTest {
        val source = FakeSource()
        val writes = mutableListOf<ActionChip>()
        val recorder = ActionChipRecorder(
            events = source,
            scope = this,
            conversationId = { "conv-1" },
            append = { _, chip -> writes += chip },
        )

        recorder.start()
        source.emit(ActionEvent("device_status", true, "Battery 80%"))
        advanceUntilIdle()

        assertTrue(writes.isEmpty())
    }

    @Test
    fun `no chip is written before the conversation is known`() = runTest {
        val source = FakeSource()
        val writes = mutableListOf<ActionChip>()
        val recorder = ActionChipRecorder(
            events = source,
            scope = this,
            conversationId = { "" },
            append = { _, chip -> writes += chip },
        )

        recorder.start()
        source.emit(
            ActionEvent(
                tool = "update_event",
                ok = true,
                message = "Event updated",
                data = ToolPayloads.encodeResult(CalendarWriteResult(title = "Dentist")),
            ),
        )
        advanceUntilIdle()

        assertTrue(writes.isEmpty())
    }

    @Test
    fun `stopping removes the listener`() = runTest {
        val source = FakeSource()
        val recorder = ActionChipRecorder(
            events = source,
            scope = this,
            conversationId = { "conv-1" },
            append = { _, _ -> },
        )

        recorder.start()
        assertEquals(1, source.listeners.size)
        recorder.stop()
        assertTrue(source.listeners.isEmpty())
    }

    private class FakeSource : ActionEventSource {
        val listeners = mutableListOf<(ActionEvent) -> Unit>()

        override fun addListener(listener: (ActionEvent) -> Unit) {
            listeners += listener
        }

        override fun removeListener(listener: (ActionEvent) -> Unit) {
            listeners -= listener
        }

        fun emit(event: ActionEvent) {
            listeners.toList().forEach { it(event) }
        }
    }
}
