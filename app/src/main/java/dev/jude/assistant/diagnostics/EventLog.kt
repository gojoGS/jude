package dev.jude.assistant.diagnostics

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import dev.jude.assistant.actions.ActionCopy
import dev.jude.assistant.data.LocalJson
import kotlinx.serialization.Serializable

/** One persisted action-history record. Only what the history screen shows is stored. */
@Serializable
data class ActionLogEntry(
    val at: Long = 0L,
    val tool: String = "",
    val ok: Boolean = false,
    val summary: String = "",
)

/** One persisted event line: a timestamp and the same message that reaches logcat. */
@Serializable
data class EventLogEntry(
    val at: Long = 0L,
    val message: String = "",
)

/**
 * Logcat event log for `adb logcat -s JUDE`, plus a short persisted ring buffer so Diagnostics can
 * show what happened without a cable. Action results are also kept in shared preferences
 * (last [MAX_ACTIONS]) for the Action history screen.
 *
 * Messages may contain an error string but never a token; pass user speech to [addPrivate], which
 * stays out of the persisted buffer.
 */
object EventLog {
    private const val TAG = "JUDE"

    private const val PREFS = "jude_event_log"
    private const val KEY_ACTIONS = "action_history"
    private const val KEY_EVENTS = "events"
    private const val SCHEMA_VERSION = 1
    private const val MAX_ACTIONS = 50
    private const val MAX_EVENTS = 100
    private const val MAX_EVENT_CHARS = 200

    private val lock = Any()

    /** Set once by the application so background receivers can persist without a Context. */
    @Volatile
    private var appContext: Context? = null

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    fun add(message: String) {
        Log.i(TAG, message)
        persist(message)
    }

    /** Logcat only: for messages whose text is user content, such as a dictated segment. */
    fun addPrivate(message: String) {
        Log.i(TAG, message)
    }

    /** Record an executed phone action: logcat keeps the detail, history keeps the essentials. */
    fun addAction(context: Context, tool: String, ok: Boolean, message: String) {
        add("Action $tool: ${if (ok) "ok" else "failed"} - $message")
        val entry = ActionLogEntry(
            at = System.currentTimeMillis(),
            tool = tool,
            ok = ok,
            summary = ActionCopy.clip(message, 180),
        )
        synchronized(lock) {
            val entries = readActions(context).toMutableList()
            entries.add(0, entry)
            while (entries.size > MAX_ACTIONS) entries.removeAt(entries.lastIndex)
            writeActions(context, entries)
        }
    }

    fun actionHistory(context: Context): List<ActionLogEntry> =
        synchronized(lock) { readActions(context) }

    fun clearActions(context: Context) {
        synchronized(lock) { writeActions(context, emptyList()) }
    }

    /** Newest first, capped by the caller's limit as well as the stored ring. */
    fun recent(context: Context, limit: Int = 20): List<EventLogEntry> =
        synchronized(lock) { readEvents(context) }.take(limit.coerceAtLeast(0))

    fun clearEvents(context: Context) {
        synchronized(lock) { writeEvents(context, emptyList()) }
    }

    private fun persist(message: String) {
        val context = appContext ?: return
        val cleaned = message.replace('\n', ' ').replace('\r', ' ').trim()
        if (cleaned.isEmpty()) return
        val entry = EventLogEntry(
            at = System.currentTimeMillis(),
            message = cleaned.take(MAX_EVENT_CHARS),
        )
        synchronized(lock) {
            val entries = readEvents(context).toMutableList()
            entries.add(0, entry)
            while (entries.size > MAX_EVENTS) entries.removeAt(entries.lastIndex)
            writeEvents(context, entries)
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .also { LocalJson.ensureVersion(it, PREFS, SCHEMA_VERSION) }

    private fun readActions(context: Context): List<ActionLogEntry> =
        LocalJson.decodeEach(prefs(context).getString(KEY_ACTIONS, null), ActionLogEntry.serializer())

    private fun writeActions(context: Context, entries: List<ActionLogEntry>) {
        prefs(context).edit {
            putString(KEY_ACTIONS, LocalJson.encodeEach(ActionLogEntry.serializer(), entries))
        }
    }

    private fun readEvents(context: Context): List<EventLogEntry> =
        LocalJson.decodeEach(prefs(context).getString(KEY_EVENTS, null), EventLogEntry.serializer())

    private fun writeEvents(context: Context, entries: List<EventLogEntry>) {
        prefs(context).edit {
            putString(KEY_EVENTS, LocalJson.encodeEach(EventLogEntry.serializer(), entries))
        }
    }
}
