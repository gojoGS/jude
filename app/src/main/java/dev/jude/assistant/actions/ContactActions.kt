package dev.jude.assistant.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import dev.jude.assistant.platform.CapabilityState
import dev.jude.contracts.CallContactArgs
import dev.jude.contracts.CallResult
import dev.jude.contracts.ComposeSmsArgs
import dev.jude.contracts.ComposeSmsResult
import dev.jude.contracts.ContactItem
import dev.jude.contracts.ContactsResult
import dev.jude.contracts.RecipientCandidate
import dev.jude.contracts.RecipientCandidatesResult
import dev.jude.contracts.SearchContactsArgs

/** Contact lookup plus the two actions that need a resolved person: calling and pre-filled texts. */
class ContactActions(context: Context) {

    private val context = context.applicationContext

    fun searchContacts(args: SearchContactsArgs): ActionResult {
        val query = args.query.trim()
        if (query.isEmpty() || query.length > 80) {
            return ActionResult(false, "Contact search needs 1 to 80 characters.")
        }
        val limit = args.limit ?: 5
        if (limit !in 1..10) {
            return ActionResult(false, "Contact limit must be between 1 and 10.")
        }
        if (!CapabilityState.contactsGranted(context)) {
            return ActionResult(
                false,
                "Jude does not have contacts permission. Open Jude settings, Actions, Access, and grant contacts.",
            )
        }
        val matches = ContactLookup.search(context, query, limit)
        if (matches.isEmpty()) {
            return ActionResult(
                true,
                "No contacts match \"$query\".",
                ContactsResult(contacts = emptyList()),
            )
        }
        return ActionResult(
            true,
            "Found ${matches.size} contact${if (matches.size == 1) "" else "s"} matching \"$query\".",
            ContactsResult(contacts = matches.map { contactJson(it) }),
        )
    }

    fun callContact(args: CallContactArgs): ActionResult {
        val resolved = resolveRecipient(
            args.name.trim(),
            args.number.trim(),
        )
        when (resolved) {
            is Recipient.Failed -> return ActionResult(false, resolved.message)
            is Recipient.Ambiguous -> return ambiguousRecipient("call", resolved.candidates)
            is Recipient.One -> Unit
        }
        val target = resolved as Recipient.One
        if (!CapabilityState.callGranted(context)) {
            return ActionResult(
                false,
                "Jude does not have phone-call permission. Open Jude settings, Actions, Access, and allow Phone.",
            )
        }
        val uri = ("tel:" + dialableNumber(target.number)).toUri()
        return ActionLaunch.open(context, listOf(Intent(Intent.ACTION_CALL, uri)), "Calling ${target.name}.", {
            CallResult(name = target.name, number = target.number)
        })
    }

    fun composeSms(args: ComposeSmsArgs): ActionResult {
        val body = args.body.trim()
        if (body.length > 2000) {
            return ActionResult(false, "Message body can be at most 2000 characters.")
        }
        val name = args.name.trim()
        val number = args.number.trim()
        var recipient = ""
        if (name.isNotBlank() || number.isNotBlank()) {
            when (val resolved = resolveRecipient(name, number)) {
                is Recipient.Failed -> return ActionResult(false, resolved.message)
                is Recipient.Ambiguous -> return ambiguousRecipient("message", resolved.candidates)
                is Recipient.One -> recipient = resolved.number
            }
        }
        val uri = ("smsto:" + dialableNumber(recipient)).toUri()
        val intent = Intent(Intent.ACTION_SENDTO, uri)
            .putExtra("sms_body", body)
        return ActionLaunch.open(context, listOf(intent), "Opened the message composer.", {
            ComposeSmsResult(number = recipient, hasBody = body.isNotEmpty())
        })
    }

    private fun contactJson(entry: ContactEntry): ContactItem = ContactItem(
        name = ContactLookup.displayName(entry),
        phones = entry.phones,
        emails = entry.emails,
    )

    private sealed class Recipient {
        data class One(val name: String, val number: String) : Recipient()
        data class Ambiguous(val candidates: List<Pair<String, String>>) : Recipient()
        data class Failed(val message: String) : Recipient()
    }

    /**
     * Resolve "call Anna" or "call Anna at +36..." to exactly one number. Ambiguity is returned to
     * the agent as candidates; nothing is guessed.
     */
    private fun resolveRecipient(name: String, number: String): Recipient {
        if (name.isBlank() && number.isBlank()) {
            return Recipient.Failed("A contact name or phone number is required.")
        }
        if (number.isNotBlank()) return recipientForNumber(name, number)

        if (!CapabilityState.contactsGranted(context)) {
            return Recipient.Failed(
                "Jude does not have contacts permission. Open Jude settings, Actions, Access, and grant contacts.",
            )
        }
        val entries = ContactLookup.search(context, name, 10)
            .filter { it.phones.isNotEmpty() }
        if (entries.isEmpty()) return Recipient.Failed("No contact with a phone number matches \"$name\".")

        val candidates = entries
            .flatMap { entry -> entry.phones.map { phone -> ContactLookup.displayName(entry) to phone } }
            .distinctBy { (_, phone) -> ContactLookup.normalizedNumber(phone) }
        return when (candidates.size) {
            0 -> Recipient.Failed("No contact with a phone number matches \"$name\".")
            1 -> candidates.first().let { Recipient.One(it.first, it.second) }
            else -> Recipient.Ambiguous(candidates.take(5))
        }
    }

    /** The number path: validate it, then match it against the contact when a name is also given. */
    private fun recipientForNumber(name: String, number: String): Recipient {
        val digits = ContactLookup.normalizedNumber(number)
        if (digits.length < 3 || digits.length > 20) {
            return Recipient.Failed("That phone number does not look valid.")
        }
        if (name.isBlank()) return Recipient.One(number.trim(), number.trim())
        if (!CapabilityState.contactsGranted(context)) {
            return Recipient.Failed(
                "Jude does not have contacts permission. Open Jude settings, Actions, Access, and grant contacts.",
            )
        }
        val entries = ContactLookup.search(context, name, 10)
        for (entry in entries) {
            entry.phones.firstOrNull { ContactLookup.sameNumber(it, number) }?.let {
                return Recipient.One(ContactLookup.displayName(entry), it)
            }
        }
        return Recipient.Failed("No number matching $number was found for \"$name\".")
    }

    private fun dialableNumber(raw: String): String {
        val digits = ContactLookup.normalizedNumber(raw)
        return if (raw.trim().startsWith("+")) "+$digits" else digits
    }

    private fun ambiguousRecipient(verb: String, candidates: List<Pair<String, String>>): ActionResult {
        val names = candidates.joinToString(", ") { "${it.first} (${it.second})" }
        return ActionResult(
            false,
            "Several contacts match that $verb request: $names. Ask which one the user meant.",
            RecipientCandidatesResult(
                candidates = candidates.map { RecipientCandidate(it.first, it.second) },
            ),
        )
    }
}
