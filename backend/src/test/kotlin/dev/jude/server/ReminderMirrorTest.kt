package dev.jude.server

import dev.jude.contracts.ReminderRecord
import dev.jude.contracts.RemindersUpdate
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The durable reminder copy a reinstall restores: validation, trimming, and round-trip. */
class ReminderMirrorTest {

    private fun mirror(): Pair<ReminderMirror, java.nio.file.Path> {
        val dir = Files.createTempDirectory("jude-reminders")
        val file = dir.resolve("reminders.json")
        return ReminderMirror(file) to file
    }

    private fun task(id: Long, label: String = "Pay the bill", kind: String = "task") = ReminderRecord(
        id = id,
        kind = kind,
        triggerAt = 1_786_000_000_000L,
        label = label,
        note = " account 1234 ",
        createdAt = 1_767_000_000_000L,
    )

    @Test
    fun `a replace is what the next snapshot reads`() {
        val (store, file) = mirror()

        val saved = store.replace(RemindersUpdate(listOf(task(1L), task(2L, "Call the landlord"))))

        assertEquals(2, saved.reminders.size)
        assertTrue(Files.isRegularFile(file))
        assertEquals(saved.reminders, store.snapshot().reminders)
        assertEquals("account 1234", store.snapshot().reminders.first().note)
    }

    @Test
    fun `an empty replace deletes the mirrored rows`() {
        val (store, _) = mirror()
        store.replace(RemindersUpdate(listOf(task(1L))))

        val saved = store.replace(RemindersUpdate(emptyList()))

        assertTrue(saved.reminders.isEmpty())
        assertTrue(store.snapshot().reminders.isEmpty())
    }

    @Test
    fun `a duplicate id keeps the last row`() {
        val (store, _) = mirror()

        val saved = store.replace(
            RemindersUpdate(listOf(task(1L, "old"), task(1L, "new"))),
        )

        assertEquals(listOf("new"), saved.reminders.map { it.label })
    }

    @Test
    fun `a timer or alarm may be stored but a bad row is rejected`() {
        val (store, _) = mirror()
        assertEquals("timer", store.replace(RemindersUpdate(listOf(task(1L, kind = "timer")))).reminders.single().kind)

        assertFailsWith<IllegalArgumentException> {
            store.replace(RemindersUpdate(listOf(task(2L, kind = "meeting"))))
        }
        assertFailsWith<IllegalArgumentException> {
            store.replace(RemindersUpdate(listOf(task(0L))))
        }
    }

    @Test
    fun `an unreadable file is an empty mirror`() {
        val dir = Files.createTempDirectory("jude-reminders-broken")
        val file = dir.resolve("reminders.json")
        Files.writeString(file, "not json")

        assertTrue(ReminderMirror(file).snapshot().reminders.isEmpty())
    }

    @Test
    fun `a row without a due time is rejected`() {
        val (store, _) = mirror()

        assertFailsWith<IllegalArgumentException> {
            store.replace(RemindersUpdate(listOf(task(1L).copy(triggerAt = 0L))))
        }
    }
}
