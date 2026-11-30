package dev.jude.assistant.actions
import dev.jude.contracts.ReplyLimits



/**
 * Argument rules for `reply_notification`, kept pure so they run without Android.
 *
 * A quick reply is one message through the notification's own RemoteInput action. The key comes
 * from `list_notifications`; the text is the user's reply, capped at [MAX_TEXT].
 */
object NotificationReply {

    const val MAX_KEY = ReplyLimits.MAX_KEY
    const val MAX_TEXT = ReplyLimits.MAX_TEXT

    sealed interface Validation {
        data class Valid(val key: String, val text: String) : Validation
        data class Invalid(val message: String) : Validation
    }

    fun validate(rawKey: String, rawText: String): Validation {
        val key = rawKey.trim()
        val text = rawText.trim()
        return when {
            key.isEmpty() -> Validation.Invalid("A notification key is required.")
            key.length > MAX_KEY ->
                Validation.Invalid("That notification key is too long.")
            text.isEmpty() -> Validation.Invalid("A reply needs some text.")
            text.length > MAX_TEXT ->
                Validation.Invalid("A reply can be at most $MAX_TEXT characters.")
            else -> Validation.Valid(key, text)
        }
    }
}
