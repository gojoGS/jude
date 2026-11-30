package dev.jude.assistant.actions

import android.content.Context
import androidx.core.content.edit
import dev.jude.assistant.data.LocalJson

/**
 * Captured texts in SharedPreferences (file `jude_sms`), newest first. SharedPreferences keeps the
 * small list across process death without a database or extra dependency.
 *
 * Only the notification listener writes here. Reads go through [SmsInbox], so filtering and grouping
 * stay pure; the file is capped at [SmsInbox.MAX_MESSAGES] so it cannot grow without bound.
 */
object SmsMessageStore {

    private const val PREFS = "jude_sms"
    private const val KEY_MESSAGES = "messages"

    /** Bump when the stored row changes shape; the store stamps it once. */
    private const val SCHEMA_VERSION = 1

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
            .also { LocalJson.ensureVersion(it, PREFS, SCHEMA_VERSION) }

    private fun read(context: Context): String? = prefs(context).getString(KEY_MESSAGES, null)

    /** Malformed JSON is an empty store; one bad row only drops that row. */
    private fun parse(raw: String?): List<SmsMessage> =
        LocalJson.decodeEach(raw, SmsMessage.serializer())
            .mapNotNull { SmsInbox.message(it.from, it.text, it.at) }

    private fun write(context: Context, messages: List<SmsMessage>) {
        prefs(context).edit {
            putString(KEY_MESSAGES, LocalJson.encodeEach(SmsMessage.serializer(), messages))
        }
    }
}
