package dev.jude.assistant

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One persisted action-history record. Only what the history screen shows is stored. */
data class ActionLogEntry(
    val at: Long,
    val tool: String,
    val ok: Boolean,
    val summary: String,
)

/**
 * In-memory + logcat event log so spike results are observable both on screen
 * and via `adb logcat -s JUDE`. Action results are also kept in shared preferences
 * (last [MAX_ACTIONS]) for the Action history screen.
 */
object EventLog {
    private const val TAG = "JUDE"
    private const val MAX_LINES = 300

    private const val PREFS = "jude_event_log"
    private const val KEY_ACTIONS = "action_history"
    private const val MAX_ACTIONS = 50

    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Volatile
    var onChange: ((String) -> Unit)? = null

    fun add(message: String) {
        val line = "${fmt.format(Date())} $message"
        Log.i(TAG, message)
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
        onChange?.invoke(line)
    }

    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

    /** Record an executed phone action: logcat keeps the detail, history keeps the essentials. */
    fun addAction(context: Context, tool: String, ok: Boolean, message: String) {
        add("Action $tool: ${if (ok) "ok" else "failed"} - $message")
        val entry = ActionLogEntry(
            at = System.currentTimeMillis(),
            tool = tool,
            ok = ok,
            summary = ActionCopy.clip(message, 180),
        )
        synchronized(lines) {
            val entries = readActions(context).toMutableList()
            entries.add(0, entry)
            while (entries.size > MAX_ACTIONS) entries.removeAt(entries.lastIndex)
            writeActions(context, entries)
        }
    }

    fun actionHistory(context: Context): List<ActionLogEntry> =
        synchronized(lines) { readActions(context) }

    fun clearActions(context: Context) {
        synchronized(lines) { writeActions(context, emptyList()) }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readActions(context: Context): List<ActionLogEntry> {
        val raw = prefs(context).getString(KEY_ACTIONS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                ActionLogEntry(
                    at = item.optLong("at", 0L),
                    tool = item.optString("tool"),
                    ok = item.optBoolean("ok", false),
                    summary = item.optString("summary"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun writeActions(context: Context, entries: List<ActionLogEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("at", entry.at)
                    .put("tool", entry.tool)
                    .put("ok", entry.ok)
                    .put("summary", entry.summary),
            )
        }
        prefs(context).edit().putString(KEY_ACTIONS, array.toString()).apply()
    }
}
