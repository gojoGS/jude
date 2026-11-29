package dev.jude.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * A timer, alarm, or task owned by Jude, so it survives the app being backgrounded or killed.
 *
 * [kind] is `timer`, `alarm`, or `task`. [triggerAt] is when the next notification should fire;
 * [days] (1=Sunday … 7=Saturday) plus [hour]/[minute] describe an optional recurrence. [done] is
 * the completed state a task keeps after it is finished; [note] carries the context that would
 * not fit in [label].
 */
data class Reminder(
    val id: Long,
    val kind: String,
    val triggerAt: Long,
    val label: String,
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

    fun encode(reminders: List<Reminder>): String {
        val array = JSONArray()
        reminders.forEach { array.put(toJson(it)) }
        return array.toString()
    }

    fun decode(raw: String): List<Reminder> {
        val array = JSONArray(raw)
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let(::fromJson)
        }
    }

    private fun toJson(reminder: Reminder): JSONObject = JSONObject()
        .put("id", reminder.id)
        .put("kind", reminder.kind)
        .put("triggerAt", reminder.triggerAt)
        .put("label", reminder.label)
        .put("note", reminder.note)
        .put("days", JSONArray(reminder.days))
        .put("hour", reminder.hour)
        .put("minute", reminder.minute)
        .put("done", reminder.done)
        .put("completedAt", reminder.completedAt)
        .put("lastFiredAt", reminder.lastFiredAt)
        .put("createdAt", reminder.createdAt)

    private fun fromJson(json: JSONObject): Reminder {
        val daysJson = json.optJSONArray("days")
        val days = buildList {
            if (daysJson != null) {
                for (i in 0 until daysJson.length()) add(daysJson.optInt(i))
            }
        }
        return Reminder(
            id = json.optLong("id"),
            kind = json.optString("kind", "timer"),
            triggerAt = json.optLong("triggerAt"),
            label = json.optString("label"),
            // Every field below was added after alarms shipped: an old entry loads with defaults.
            note = json.optString("note"),
            days = days,
            hour = json.optInt("hour", -1),
            minute = json.optInt("minute", -1),
            done = json.optBoolean("done", false),
            completedAt = json.optLong("completedAt", 0L),
            lastFiredAt = json.optLong("lastFiredAt", 0L),
            createdAt = json.optLong("createdAt"),
        )
    }
}

class ReminderStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences("jude_reminders", Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<Reminder> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            ReminderJson.decode(raw).sortedBy { it.triggerAt }
        } catch (e: Exception) {
            emptyList()
        }
    }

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

    fun nextId(): Long =
        System.currentTimeMillis() * 1000L + Random.nextInt(1000)

    private fun save(reminders: List<Reminder>) {
        // The prefs file and key are unchanged: an older build still reads this array.
        prefs.edit().putString(KEY, ReminderJson.encode(reminders)).apply()
        // The home-screen widget shows the next reminder, so a save from any path (agent tool,
        // notification action, Knowledge edit, boot reschedule) must redraw it.
        JudeWidgetProvider.requestUpdate(appContext)
    }

    private companion object {
        const val KEY = "reminders"
    }
}
