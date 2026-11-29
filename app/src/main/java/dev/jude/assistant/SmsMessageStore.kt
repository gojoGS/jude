package dev.jude.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Captured texts in SharedPreferences (file `jude_sms`), newest first. SharedPreferences keeps the
 * small list across process death without a database or extra dependency, like [ConversationStore].
 *
 * Only the notification listener writes here. Reads go through [SmsInbox], so filtering and grouping
 * stay pure; the file is capped at [SmsInbox.MAX_MESSAGES] so it cannot grow without bound.
 */
object SmsMessageStore {

    private const val PREFS = "jude_sms"
    private const val KEY_MESSAGES = "messages"

    private val lock = Any()

    fun all(context: Context): List<SmsMessage> = synchronized(lock) {
        parse(read(context))
    }

    fun add(context: Context, message: SmsMessage) {
        addAll(context, listOf(message))
    }

    /** Merges a batch (for example the active-notification seed) in one write. */
    fun addAll(
        context: Context,
        messages: List<SmsMessage>,
        collapseReposts: Boolean = false,
    ) {
        if (messages.isEmpty()) return
        synchronized(lock) {
            val merged = SmsInbox.merge(
                existing = parse(read(context)),
                incoming = messages,
                collapseReposts = collapseReposts,
            )
            write(context, merged)
        }
    }

    /** Filtered, newest first, limited before returning to the executor. */
    fun query(
        context: Context,
        contact: String? = null,
        query: String? = null,
        limit: Int = 10,
    ): List<SmsMessage> = synchronized(lock) {
        SmsInbox.filter(parse(read(context)), contact, query).take(limit)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(context: Context): String? = prefs(context).getString(KEY_MESSAGES, null)

    /** Malformed JSON is an empty store, never a crash. */
    private fun parse(raw: String?): List<SmsMessage> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    SmsInbox.message(
                        from = item.optString("from"),
                        text = item.optString("text"),
                        at = item.optLong("at", 0L),
                    )?.let { add(it) }
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun write(context: Context, messages: List<SmsMessage>) {
        val array = JSONArray()
        for (message in messages) {
            array.put(
                JSONObject()
                    .put("from", message.from)
                    .put("text", message.text)
                    .put("at", message.at),
            )
        }
        prefs(context).edit().putString(KEY_MESSAGES, array.toString()).apply()
    }
}
