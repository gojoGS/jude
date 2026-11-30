package dev.jude.assistant.actions

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.net.toUri
import dev.jude.assistant.platform.CapabilityState

/**
 * Reads the device SMS inbox through the Telephony provider.
 *
 * This path needs `READ_SMS`, a restricted permission: Android only grants it to the default SMS
 * app or to a sideloaded build that was granted it with adb (`pm grant`). Without it the tool falls
 * back to [SmsMessageStore], which only holds texts captured from notifications. Jude never sends
 * SMS and never becomes the default messaging app.
 */
object SmsInboxReader {

    /** Newest-first bound; the executor applies its own smaller limit after filtering. */
    private const val MAX_ROWS = 500

    private val inboxUri: Uri = "content://sms/inbox".toUri()

    fun hasAccess(context: Context): Boolean = CapabilityState.smsGranted(context)

    /** Newest-first inbox rows, with contact names resolved when READ_CONTACTS is granted. */
    fun recent(context: Context, max: Int = MAX_ROWS): List<SmsMessage> {
        if (!hasAccess(context)) return emptyList()
        val resolver = context.contentResolver
        val names = HashMap<String, String>()
        val messages = ArrayList<SmsMessage>()
        try {
            resolver.query(
                inboxUri,
                arrayOf("address", "body", "date"),
                null,
                null,
                "date DESC",
            )?.use { cursor ->
                val addressColumn = cursor.getColumnIndex("address")
                val bodyColumn = cursor.getColumnIndex("body")
                val dateColumn = cursor.getColumnIndex("date")
                if (addressColumn < 0 || bodyColumn < 0 || dateColumn < 0) return emptyList()
                while (cursor.moveToNext() && messages.size < max) {
                    val address = cursor.getString(addressColumn).orEmpty()
                    val body = cursor.getString(bodyColumn)
                    val at = cursor.getLong(dateColumn)
                    val from = sender(context, address, names)
                    SmsInbox.message(from, body, at)?.let { messages.add(it) }
                }
            }
        } catch (e: SecurityException) {
            return emptyList()
        } catch (e: Exception) {
            return emptyList()
        }
        return messages
    }

    /**
     * A shortcode or an unknown number stays readable as the address itself. PhoneLookup is a cheap
     * per-number filter, and results are cached because a conversation repeats the same address.
     */
    private fun sender(
        context: Context,
        address: String,
        cache: MutableMap<String, String>,
    ): String {
        val number = address.trim()
        if (number.isEmpty()) return "Unknown"
        cache[number]?.let { return it }
        val name = if (CapabilityState.contactsGranted(context)) {
            lookupName(context.contentResolver, number)
        } else {
            null
        }
        val resolved = name?.takeIf { it.isNotBlank() } ?: number
        cache[number] = resolved
        return resolved
    }

    private fun lookupName(resolver: ContentResolver, number: String): String? = try {
        resolver.query(
            Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
            arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }
}
