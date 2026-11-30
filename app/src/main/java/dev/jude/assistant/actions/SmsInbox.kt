package dev.jude.assistant.actions

import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.Serializable


/** One text captured from an SMS notification. */
@Serializable
data class SmsMessage(
    val from: String = "",
    val text: String = "",
    val at: Long = 0L,
)

/** One sender's summary row, newest messages first. */
data class SmsConversation(
    val from: String,
    val lastAt: Long,
    val count: Int,
)

/**
 * Pure SMS-inbox logic: normalize, merge/dedupe, cap, filter, and group. The Android store and the
 * `read_sms` executor both go through this object so the behavior is unit-testable without Android.
 */
object SmsInbox {

    const val MAX_MESSAGES = 300
    const val MAX_FROM_CHARS = 80
    const val MAX_TEXT_CHARS = 500

    /**
     * A debug adb re-post gets a fresh timestamp for the same text, so the test seam can opt into
     * collapsing identical sender+text inside this window. Production dedupe stays exact.
     */
    const val REPOST_WINDOW_MS = 2 * 60 * 1000L

    private val whitespace = Regex("\\s+")

    /** Returns null when either side is blank, so empty notification payloads never reach the store. */
    fun message(from: String?, text: String?, at: Long): SmsMessage? {
        val sender = collapse(from).take(MAX_FROM_CHARS)
        val body = collapse(text).take(MAX_TEXT_CHARS)
        if (sender.isEmpty() || body.isEmpty() || at <= 0L) return null
        return SmsMessage(sender, body, at)
    }

    /**
     * Newest first, capped. [collapseReposts] is only for the debug `com.android.shell` test seam:
     * production merges by exact sender, text, and timestamp, so two genuine identical texts are
     * both kept and a stable-timestamp notification update does not duplicate.
     */
    fun merge(
        existing: List<SmsMessage>,
        incoming: List<SmsMessage>,
        cap: Int = MAX_MESSAGES,
        collapseReposts: Boolean = false,
    ): List<SmsMessage> {
        val merged = ArrayList<SmsMessage>(existing.size + incoming.size)
        merged.addAll(existing)
        for (candidate in incoming) {
            if (candidate.at <= 0L) continue
            val duplicate = merged.any { stored -> sameMessage(stored, candidate, collapseReposts) }
            if (!duplicate) merged.add(candidate)
        }
        return merged.sortedByDescending { it.at }.take(cap)
    }

    /**
     * Accent- and case-insensitive substring match on sender and text; blank filters match
     * everything. Hungarian texts often mix accents (ö/ő, á/à), so folding both sides matches
     * "idopont" to "idöpont" and "pszichiátria" to "Pszichiàtria".
     */
    fun filter(
        messages: List<SmsMessage>,
        contact: String? = null,
        query: String? = null,
    ): List<SmsMessage> {
        val who = fold(contact.orEmpty())
        val words = fold(query.orEmpty())
        return messages
            .asSequence()
            .filter { who.isEmpty() || fold(it.from).contains(who) }
            .filter { words.isEmpty() || fold(it.text).contains(words) }
            .sortedByDescending { it.at }
            .toList()
    }

    /** Distinct senders with their last message time and count, most recent conversation first. */
    fun conversations(messages: List<SmsMessage>, limit: Int = 10): List<SmsConversation> =
        messages
            .groupBy { it.from.lowercase(Locale.US) }
            .values
            .map { group ->
                SmsConversation(
                    from = group.first().from,
                    lastAt = group.maxOf { it.at },
                    count = group.size,
                )
            }
            .sortedByDescending { it.lastAt }
            .take(limit)

    private fun sameMessage(
        first: SmsMessage,
        second: SmsMessage,
        collapseReposts: Boolean,
    ): Boolean {
        if (first.from != second.from || first.text != second.text) return false
        if (first.at == second.at) return true
        return collapseReposts && kotlin.math.abs(first.at - second.at) <= REPOST_WINDOW_MS
    }

    private fun collapse(value: String?): String =
        value?.replace(whitespace, " ")?.trim().orEmpty()

    private val marks = Regex("\\p{M}+")

    private fun fold(value: String): String =
        Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
            .replace(marks, "")
            .lowercase(Locale.US)
}
