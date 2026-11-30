package dev.jude.assistant.actions

import android.content.Context
import android.provider.ContactsContract
import java.util.Locale

/** One address-book match, capped to a handful of numbers and addresses. */
data class ContactEntry(
    val id: Long,
    val name: String,
    val phones: List<String>,
    val emails: List<String>,
)

/**
 * Address-book lookup for `search_contacts` and recipient resolution.
 *
 * Queries are small and bounded: a name or number filter, at most [limit] contacts, and at most
 * three numbers plus three addresses per contact. Callers check READ_CONTACTS first.
 */
object ContactLookup {

    private const val MAX_CONTACTS = 10
    private const val MAX_CONTACT_VALUES = 3

    fun search(context: Context, query: String, limit: Int): List<ContactEntry> {
        val capped = limit.coerceIn(1, MAX_CONTACTS)
        val nameFilter = "%${query.replace("%", "").replace("_", "")}%"
        val ids = LinkedHashSet<Long>()

        context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID),
            "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?",
            arrayOf(nameFilter),
            "${ContactsContract.Contacts.DISPLAY_NAME} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext() && ids.size < capped) {
                ids.add(cursor.getLong(0))
            }
        }

        val digits = query.filter { it.isDigit() }
        if (digits.length >= 3 && ids.size < capped) {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.CONTACT_ID),
                "${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?",
                arrayOf("%$digits%"),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext() && ids.size < capped) {
                    ids.add(cursor.getLong(0))
                }
            }
        }

        return ids.mapNotNull { readContact(context, it) }
    }

    private fun readContact(context: Context, id: Long): ContactEntry? {
        var name = ""
        context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts.DISPLAY_NAME),
            "${ContactsContract.Contacts._ID} = ?",
            arrayOf(id.toString()),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) name = cursor.getString(0).orEmpty()
        }

        val phones = ArrayList<String>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
            arrayOf(id.toString()),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext() && phones.size < MAX_CONTACT_VALUES) {
                cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let(phones::add)
            }
        }

        val emails = ArrayList<String>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?",
            arrayOf(id.toString()),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext() && emails.size < MAX_CONTACT_VALUES) {
                cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let(emails::add)
            }
        }

        if (name.isBlank() && phones.isEmpty()) return null
        return ContactEntry(
            id = id,
            name = name.ifBlank { phones.firstOrNull().orEmpty() },
            phones = phones.distinct(),
            emails = emails.distinct(),
        )
    }

    /** Digits only, for comparing the same number written in different formats. */
    fun normalizedNumber(raw: String): String = raw.filter { it.isDigit() }

    fun sameNumber(left: String, right: String): Boolean {
        val a = normalizedNumber(left)
        val b = normalizedNumber(right)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val tail = 9
        return a.length >= tail && b.length >= tail && a.takeLast(tail) == b.takeLast(tail)
    }

    fun displayName(entry: ContactEntry): String =
        entry.name.ifBlank { entry.phones.firstOrNull().orEmpty() }.trim()

    fun phoneLabel(entry: ContactEntry): String = entry.phones.firstOrNull().orEmpty()

    fun key(entry: ContactEntry): String =
        "${displayName(entry).lowercase(Locale.US)}|${normalizedNumber(phoneLabel(entry))}"
}
