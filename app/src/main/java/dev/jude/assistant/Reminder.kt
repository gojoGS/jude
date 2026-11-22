package dev.jude.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/** A timer or alarm owned by Jude, so it survives the app being backgrounded or killed. */
data class Reminder(
    val id: Long,
    val kind: String,
    val triggerAt: Long,
    val label: String,
    val days: List<Int> = emptyList(),
    val hour: Int = -1,
    val minute: Int = -1,
    val createdAt: Long = System.currentTimeMillis(),
)

class ReminderStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("jude_reminders", Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<Reminder> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let(::fromJson)
            }.sortedBy { it.triggerAt }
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
        val array = JSONArray()
        reminders.forEach { array.put(toJson(it)) }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    private fun toJson(reminder: Reminder): JSONObject = JSONObject()
        .put("id", reminder.id)
        .put("kind", reminder.kind)
        .put("triggerAt", reminder.triggerAt)
        .put("label", reminder.label)
        .put("days", JSONArray(reminder.days))
        .put("hour", reminder.hour)
        .put("minute", reminder.minute)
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
            days = days,
            hour = json.optInt("hour", -1),
            minute = json.optInt("minute", -1),
            createdAt = json.optLong("createdAt"),
        )
    }

    private companion object {
        const val KEY = "reminders"
    }
}
