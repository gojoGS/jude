package dev.jude.assistant.reminders

import android.content.Context
import androidx.core.content.edit
import dev.jude.assistant.data.LocalJson
import dev.jude.assistant.platform.JudeWidgetProvider
import kotlin.random.Random
import kotlinx.serialization.Serializable

/**
 * A timer, alarm, or task owned by Jude, so it survives the app being backgrounded or killed.
 *
 * [kind] is `timer`, `alarm`, or `task`. [triggerAt] is when the next notification should fire;
 * [days] (1=Sunday … 7=Saturday) plus [hour]/[minute] describe an optional recurrence. [done] is
 * the completed state a task keeps after it is finished; [note] carries the context that would
 * not fit in [label].
 */
@Serializable
data class Reminder(
    val id: Long = 0L,
    val kind: String = "timer",
    val triggerAt: Long = 0L,
    val label: String = "",
    val note: String = "",
    val days: List<Int> = emptyList(),
    val hour: Int = -1,
    val minute: Int = -1,
    val done: Boolean = false,
    val completedAt: Long = 0,
    val lastFiredAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * JSON for the reminder prefs file. Kept free of Android types so the old-format fixture and the
 * round trip are unit-tested on the JVM; the store only supplies the SharedPreferences.
 */
internal object ReminderJson {

    const val PREFS = "jude_reminders"

    /** Bump when the stored row changes shape; the store stamps it once. */
    const val SCHEMA_VERSION = 1

    fun encode(reminders: List<Reminder>): String =
        LocalJson.encodeEach(Reminder.serializer(), reminders)

    fun decode(raw: String?): List<Reminder> =
        LocalJson.decodeEach(raw, Reminder.serializer())
}

class ReminderStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences(ReminderJson.PREFS, Context.MODE_PRIVATE)
        .also { LocalJson.ensureVersion(it, ReminderJson.PREFS, ReminderJson.SCHEMA_VERSION) }

    @Synchronized
    fun all(): List<Reminder> =
        ReminderJson.decode(prefs.getString(KEY, null)).sortedBy { it.triggerAt }

    @Synchronized
    fun get(id: Long): Reminder? = all().firstOrNull { it.id == id }

    @Synchronized
    fun add(reminder: Reminder) {
        save(all() + reminder)
    }

    @Synchronized
    fun update(reminder: Reminder) {
        save(all().map { if (it.id == reminder.id) reminder else it })
    }

    @Synchronized
    fun remove(id: Long) {
        save(all().filterNot { it.id == id })
    }

    /** Restores the backend copy without echoing it straight back as a new push. */
    @Synchronized
    fun replaceAll(reminders: List<Reminder>) {
        save(reminders, mirror = false)
    }

    fun nextId(): Long =
        System.currentTimeMillis() * 1000L + Random.nextInt(1000)

    private fun save(reminders: List<Reminder>, mirror: Boolean = true) {
        // The prefs file and key are unchanged: an older build still reads this array.
        prefs.edit { putString(KEY, ReminderJson.encode(reminders)) }
        // The home-screen widget shows the next reminder, so a save from any path (agent tool,
        // notification action, Knowledge edit, boot reschedule) must redraw it.
        JudeWidgetProvider.requestUpdate(appContext)
        // The backend keeps a durable copy so a reinstall can restore the tasks.
        if (mirror) ReminderSync.pushAsync(appContext, reminders)
    }

    private companion object {
        const val KEY = "reminders"
    }
}
