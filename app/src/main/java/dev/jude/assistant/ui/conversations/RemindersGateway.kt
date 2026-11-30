package dev.jude.assistant.ui.conversations

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderScheduler
import dev.jude.assistant.reminders.ReminderStore
import java.time.ZoneId
import javax.inject.Inject

/**
 * The local reminder store and its alarms, as one seam.
 *
 * [RemindersViewModel] owns the scheduling rules (when to arm, when to cancel); this gateway only
 * performs the store writes and the AlarmManager calls the activity made, so a fake can record
 * them without an Android alarm service. [now] and [zone] travel with the same seam so the view
 * model's dates are deterministic under test.
 */
internal interface RemindersGateway {

    /** Sorted by trigger time, like [ReminderStore.all]. */
    fun all(): List<Reminder>

    fun nextId(): Long

    fun add(reminder: Reminder)

    fun update(reminder: Reminder)

    fun remove(id: Long)

    fun schedule(reminder: Reminder)

    /** Cancels the pending alarm for [id]; harmless when there is none. */
    fun cancel(id: Long)

    fun now(): Long

    fun zone(): ZoneId
}

internal class RemindersGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : RemindersGateway {

    private val store by lazy { ReminderStore(context) }
    private val scheduler by lazy { ReminderScheduler(context) }

    override fun all(): List<Reminder> = store.all()

    override fun nextId(): Long = store.nextId()

    override fun add(reminder: Reminder) = store.add(reminder)

    override fun update(reminder: Reminder) = store.update(reminder)

    override fun remove(id: Long) = store.remove(id)

    override fun schedule(reminder: Reminder) {
        scheduler.schedule(reminder)
    }

    override fun cancel(id: Long) = scheduler.cancel(id)

    override fun now(): Long = System.currentTimeMillis()

    override fun zone(): ZoneId = ZoneId.systemDefault()
}
